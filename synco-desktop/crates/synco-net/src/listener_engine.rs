//! Desktop Listener engine (Phone -> PC playback + optional DJ uplink).

use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use synco_audio::{
    AudioPlayer, LoopbackCapture, OpusDecoder, OpusEncoder, SilenceDetector, DEFAULT_OPUS_BITRATE,
};
use synco_core::control_message::{clamp_earbud_offset_ms, DEFAULT_TARGET_PLAY_DELAY_MS};
use synco_core::wire_protocol::{
    AUDIO_HEADER_BYTES, AUDIO_PORT, CONTROL_PORT, FLAG_SILENCE, FRAME_FLOATS, FRAME_SAMPLES,
    MAX_OPUS_PAYLOAD_BYTES, SYNC_PORT,
};
use synco_core::{
    AudioHeader, ControlMessage, HostLatencyTracker, KalmanClockSync, LatencyTelemetry, RoomClient,
};
use tokio::sync::watch;
use tracing::{info, warn};
use uuid::Uuid;

use crate::tcp_client::{TcpControlClient, RECONNECT_INITIAL_MS, RECONNECT_MAX_MS};
use crate::udp_sync::{
    bind_reusable_udp, SyncClientConfig, UdpSyncClient, SYNC_INTERVAL_MS, SYNC_RETRY_MS,
};
use crate::{MonotonicClock, NetError};

const MAX_PLC_FRAMES: u32 = 1;
const MAX_LATENCY_SAMPLES: usize = 30;

#[derive(Debug, Clone)]
pub struct ListenerConfig {
    pub host_ip: IpAddr,
    pub control_port: u16,
    pub sync_port: u16,
    pub audio_port: u16,
    pub device_name: String,
    pub avatar_id: u32,
    pub earbud_offset_ms: i32,
    pub output_device: Option<String>,
    pub dj_loopback_device: Option<String>,
}

impl ListenerConfig {
    pub fn new(host_ip: IpAddr, device_name: impl Into<String>) -> Self {
        Self {
            host_ip,
            control_port: CONTROL_PORT,
            sync_port: SYNC_PORT,
            audio_port: AUDIO_PORT,
            device_name: device_name.into(),
            avatar_id: 0,
            earbud_offset_ms: 0,
            output_device: None,
            dj_loopback_device: None,
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct ListenerSnapshot {
    pub running: bool,
    pub connected: bool,
    pub kicked: bool,
    pub host_name: String,
    pub host_addr: String,
    pub playing: bool,
    pub global_gain: f32,
    pub local_gain: f32,
    pub earbud_offset_ms: i32,
    pub synced: bool,
    pub is_dj: bool,
    pub audio_level: f32,
    pub audio_error: Option<String>,
    pub latency: LatencyTelemetry,
    pub jitter_ms: f32,
    pub jitter_history: Vec<f32>,
    pub clients: Vec<RoomClient>,
    pub active_source_id: String,
    pub status: String,
}

pub struct ListenerEngine {
    running: Arc<AtomicBool>,
    client_id: String,
    earbud_offset_ms: Arc<AtomicI32>,
    target_play_delay_ms: Arc<AtomicU32>,
    local_gain: Arc<Mutex<f32>>,
    player: Arc<Mutex<Option<AudioPlayer>>>,
    control_client: Arc<tokio::sync::Mutex<Option<Arc<TcpControlClient>>>>,
    snapshot_rx: watch::Receiver<ListenerSnapshot>,
    snapshot_tx: watch::Sender<ListenerSnapshot>,
}

impl ListenerEngine {
    pub async fn start(config: ListenerConfig) -> Result<Arc<Self>, NetError> {
        let client_id = Uuid::new_v4().to_string();
        let running = Arc::new(AtomicBool::new(true));
        let earbud_offset_ms = Arc::new(AtomicI32::new(clamp_earbud_offset_ms(
            config.earbud_offset_ms,
        )));
        let target_play_delay_ms = Arc::new(AtomicU32::new(DEFAULT_TARGET_PLAY_DELAY_MS));
        let local_gain = Arc::new(Mutex::new(1.0f32));
        let (player_opt, audio_error) = match AudioPlayer::start(config.output_device.as_deref()) {
            Ok(p) => (Some(p), None),
            Err(e) => {
                warn!("failed to start audio playback: {e}");
                (None, Some(format!("Audio output error: {e}")))
            }
        };
        let player_slot = Arc::new(Mutex::new(player_opt));
        let control_client = Arc::new(tokio::sync::Mutex::new(None));

        let initial = ListenerSnapshot {
            running: true,
            host_addr: format!("{}:{}", config.host_ip, config.control_port),
            local_gain: 1.0,
            global_gain: 1.0,
            earbud_offset_ms: clamp_earbud_offset_ms(config.earbud_offset_ms),
            audio_error,
            status: "Connecting...".into(),
            ..Default::default()
        };
        let (snapshot_tx, snapshot_rx) = watch::channel(initial);

        let engine = Arc::new(Self {
            running: Arc::clone(&running),
            client_id: client_id.clone(),
            earbud_offset_ms: Arc::clone(&earbud_offset_ms),
            target_play_delay_ms: Arc::clone(&target_play_delay_ms),
            local_gain: Arc::clone(&local_gain),
            player: Arc::clone(&player_slot),
            control_client: Arc::clone(&control_client),
            snapshot_rx,
            snapshot_tx,
        });

        let audio_socket = Arc::new(bind_reusable_udp(SocketAddr::new(
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            0,
        ))?);
        let local_udp_port = audio_socket.local_addr()?.port();
        let clock = MonotonicClock::new();
        let kalman = Arc::new(Mutex::new(KalmanClockSync::new()));

        // 1. UDP sync loop
        let sync_running = Arc::clone(&running);
        let sync_kalman = Arc::clone(&kalman);
        let sync_clock = clock.clone();
        let sync_addr = SocketAddr::new(config.host_ip, config.sync_port);
        let sync_tx = engine.snapshot_tx.clone();
        tokio::spawn(async move {
            let sync_client =
                UdpSyncClient::new(sync_addr, sync_clock, SyncClientConfig::default());
            let mut rtt_samples = std::collections::VecDeque::with_capacity(MAX_LATENCY_SAMPLES);
            while sync_running.load(Ordering::Relaxed) {
                let probe_sample = sync_client.probe_burst().await.ok().flatten();
                let (converged, drift) = {
                    let mut kf = sync_kalman.lock().unwrap();
                    if let Some(sample) = probe_sample {
                        kf.update(sample);
                    }
                    (kf.is_converged(), kf.drift_us_per_sec)
                };
                if let Some(sample) = probe_sample {
                    let rtt_ms = ((sample.max_error_us * 2.0) / 1000.0).max(0.0) as f32;
                    if rtt_samples.len() >= MAX_LATENCY_SAMPLES {
                        rtt_samples.pop_front();
                    }
                    rtt_samples.push_back(rtt_ms);
                    let mut snap = sync_tx.borrow().clone();
                    snap.synced = converged;
                    snap.latency = LatencyTelemetry {
                        samples_ms: rtt_samples.iter().copied().collect(),
                        current_ms: rtt_ms,
                        drift_us_per_sec: drift,
                        is_locked: converged,
                    };
                    let _ = sync_tx.send(snap);
                } else {
                    let mut snap = sync_tx.borrow().clone();
                    if snap.synced != converged {
                        snap.synced = converged;
                        let _ = sync_tx.send(snap);
                    }
                }
                let wait_ms = if converged {
                    SYNC_INTERVAL_MS
                } else {
                    SYNC_RETRY_MS
                };
                tokio::time::sleep(Duration::from_millis(wait_ms)).await;
            }
        });

        // 2. UDP audio receive + Opus decode loop
        let aud_running = Arc::clone(&running);
        let aud_kalman = Arc::clone(&kalman);
        let aud_clock = clock.clone();
        let aud_player = Arc::clone(&player_slot);
        let aud_offset = Arc::clone(&earbud_offset_ms);
        let aud_delay = Arc::clone(&target_play_delay_ms);
        let aud_tx = engine.snapshot_tx.clone();
        tokio::spawn(async move {
            let mut decoder = match OpusDecoder::new() {
                Ok(d) => d,
                Err(e) => {
                    warn!("failed to create Opus decoder: {e}");
                    return;
                }
            };
            let mut latency = HostLatencyTracker::default();
            let mut buf = vec![0u8; 2048];
            let mut pcm_buf = vec![0.0f32; FRAME_FLOATS];
            let mut last_seq: Option<u32> = None;
            let mut level_acc = 0.0f32;
            let mut frames_since_ui = 0u32;

            while aud_running.load(Ordering::Relaxed) {
                let recv_res = tokio::time::timeout(
                    Duration::from_millis(200),
                    audio_socket.recv_from(&mut buf),
                )
                .await;
                let Ok(Ok((len, _))) = recv_res else {
                    continue;
                };
                let Ok(hdr) = AudioHeader::decode(&buf[..len]) else {
                    continue;
                };

                if let Some(j) = latency.record_packet(aud_clock.now_ms(), hdr.is_silence()) {
                    let mut snap = aud_tx.borrow().clone();
                    snap.jitter_ms = j;
                    snap.jitter_history = latency.samples().iter().copied().collect();
                    let _ = aud_tx.send(snap);
                }

                // Android drops audio while !kalman.isConverged
                let (converged, target_local_us, drift_ratio) = {
                    let kf = aud_kalman.lock().unwrap();
                    if !kf.is_converged() {
                        last_seq = Some(hdr.seq);
                        continue;
                    }
                    let offset = aud_offset.load(Ordering::Relaxed);
                    let target = kf.host_to_local_us(hdr.target_play_time_us, offset);
                    let delay_ms = aud_delay.load(Ordering::Relaxed);
                    let ratio = kf.drift_ratio(target, aud_clock.now_us(), delay_ms);
                    (true, target, ratio)
                };
                let _ = (converged, target_local_us);

                if let Some(prev) = last_seq {
                    let gap = hdr.seq.wrapping_sub(prev.wrapping_add(1));
                    if gap > 0 && gap < 100 {
                        for _ in 0..gap.min(MAX_PLC_FRAMES) {
                            if decoder.decode_plc(&mut pcm_buf).is_ok() {
                                if let Some(p) = aud_player.lock().unwrap().as_ref() {
                                    p.enqueue_pcm(&pcm_buf);
                                }
                            }
                        }
                    }
                }
                last_seq = Some(hdr.seq);

                if hdr.is_silence() || hdr.payload_len == 0 {
                    continue;
                }
                let payload =
                    &buf[AUDIO_HEADER_BYTES..AUDIO_HEADER_BYTES + usize::from(hdr.payload_len)];
                let frame_samples = usize::from(hdr.frame_duration_samples).clamp(1, FRAME_SAMPLES);
                if let Ok(frames) = decoder.decode(payload, frame_samples, &mut pcm_buf) {
                    let slice = &pcm_buf[..(frames * 2).min(FRAME_FLOATS)];
                    if let Some(p) = aud_player.lock().unwrap().as_ref() {
                        p.set_drift_ratio(drift_ratio);
                        p.enqueue_pcm(slice);
                    }
                    let rms = (slice.iter().map(|&s| s * s).sum::<f32>() / slice.len().max(1) as f32)
                        .sqrt()
                        .min(1.0);
                    level_acc = level_acc * 0.75 + rms * 0.25;
                    frames_since_ui += 1;
                    if frames_since_ui >= 10 {
                        frames_since_ui = 0;
                        let mut snap = aud_tx.borrow().clone();
                        snap.audio_level = level_acc;
                        let _ = aud_tx.send(snap);
                    }
                }
            }
        });

        // 3. TCP control loop with reconnect backoff + DJ uplink toggle
        let ctrl_engine = Arc::clone(&engine);
        let ctrl_cfg = config.clone();
        tokio::spawn(async move {
            ctrl_engine.run_control_loop(ctrl_cfg, local_udp_port).await;
        });

        Ok(engine)
    }

    pub fn subscribe(&self) -> watch::Receiver<ListenerSnapshot> {
        self.snapshot_rx.clone()
    }

    pub fn set_local_gain(&self, gain: f32) {
        let clamped = gain.max(0.0);
        if let Ok(mut g) = self.local_gain.lock() {
            *g = clamped;
        }
        if let Some(p) = self.player.lock().unwrap().as_ref() {
            p.set_local_gain(clamped);
        }
        let mut snap = self.snapshot_rx.borrow().clone();
        snap.local_gain = clamped;
        let _ = self.snapshot_tx.send(snap);
    }

    pub async fn set_earbud_offset_ms(&self, offset_ms: i32) {
        let clamped = clamp_earbud_offset_ms(offset_ms);
        self.earbud_offset_ms.store(clamped, Ordering::Relaxed);
        let mut snap = self.snapshot_rx.borrow().clone();
        snap.earbud_offset_ms = clamped;
        let _ = self.snapshot_tx.send(snap);

        if let Some(client) = self.control_client.lock().await.as_ref() {
            let _ = client
                .send(&ControlMessage::SetClientDelay {
                    client_id: self.client_id.clone(),
                    earbud_offset_ms: clamped,
                })
                .await;
        }
    }

    pub async fn release_dj_role(&self) {
        if let Some(client) = self.control_client.lock().await.as_ref() {
            let _ = client
                .send(&ControlMessage::SetAudioSource {
                    target_client_id: String::new(),
                })
                .await;
        }
    }

    pub async fn stop(&self) {
        self.running.store(false, Ordering::Relaxed);
        if let Some(client) = self.control_client.lock().await.take() {
            let _ = client
                .send(&ControlMessage::Leave {
                    client_id: self.client_id.clone(),
                    device_name: String::new(),
                    udp_audio_port: 0,
                    earbud_offset_ms: 0,
                    avatar_id: 0,
                })
                .await;
        }
        if let Some(player) = self.player.lock().unwrap().take() {
            player.stop();
        }
        let mut snap = self.snapshot_rx.borrow().clone();
        snap.running = false;
        snap.connected = false;
        snap.status = "Disconnected".into();
        let _ = self.snapshot_tx.send(snap);
    }

    async fn run_control_loop(&self, config: ListenerConfig, local_udp_port: u16) {
        let addr = SocketAddr::new(config.host_ip, config.control_port);
        let mut backoff_ms = RECONNECT_INITIAL_MS;
        let dj_running = Arc::new(AtomicBool::new(false));

        while self.running.load(Ordering::Relaxed) {
            let client = match TcpControlClient::connect(addr).await {
                Ok(c) => Arc::new(c),
                Err(_) => {
                    let mut snap = self.snapshot_rx.borrow().clone();
                    snap.connected = false;
                    snap.status = format!("Reconnecting in {} ms...", backoff_ms);
                    let _ = self.snapshot_tx.send(snap);
                    tokio::time::sleep(Duration::from_millis(backoff_ms)).await;
                    backoff_ms = (backoff_ms * 2).min(RECONNECT_MAX_MS);
                    continue;
                }
            };

            backoff_ms = RECONNECT_INITIAL_MS;
            *self.control_client.lock().await = Some(Arc::clone(&client));

            let join = ControlMessage::Join {
                client_id: self.client_id.clone(),
                device_name: config.device_name.clone(),
                udp_audio_port: local_udp_port,
                earbud_offset_ms: self.earbud_offset_ms.load(Ordering::Relaxed),
                avatar_id: config.avatar_id,
            };
            if client.send(&join).await.is_err() {
                continue;
            }

            let mut was_kicked = false;
            while self.running.load(Ordering::Relaxed) {
                let Ok(msg) = client.recv().await else {
                    break;
                };
                match msg {
                    ControlMessage::Welcome {
                        host_name,
                        target_play_delay_ms,
                        ..
                    }
                    | ControlMessage::Hello {
                        host_name,
                        target_play_delay_ms,
                        ..
                    } => {
                        if target_play_delay_ms > 0 {
                            self.target_play_delay_ms
                                .store(target_play_delay_ms, Ordering::Relaxed);
                        }
                        let mut snap = self.snapshot_rx.borrow().clone();
                        snap.connected = true;
                        snap.host_name = host_name.clone();
                        snap.status = format!("Connected to {host_name}");
                        let _ = self.snapshot_tx.send(snap);
                    }
                    ControlMessage::RoomState {
                        playing,
                        global_gain,
                        host_name,
                        active_source_id,
                        clients,
                        ..
                    } => {
                        let gain = (global_gain as f32).max(0.0);
                        // Keep listener playback volume independent from the host's local slider.
                        let is_dj = active_source_id == self.client_id;
                        if is_dj && !dj_running.swap(true, Ordering::Relaxed) {
                            spawn_dj_uplink(
                                SocketAddr::new(config.host_ip, config.audio_port),
                                config.dj_loopback_device.clone(),
                                Arc::clone(&dj_running),
                            );
                        } else if !is_dj && dj_running.swap(false, Ordering::Relaxed) {
                            info!("stopped desktop DJ uplink");
                        }
                        let mut snap = self.snapshot_rx.borrow().clone();
                        snap.connected = true;
                        snap.playing = playing;
                        snap.global_gain = gain;
                        snap.host_name = host_name;
                        snap.active_source_id = active_source_id;
                        snap.is_dj = is_dj;
                        snap.clients = clients;
                        let _ = self.snapshot_tx.send(snap);
                    }
                    ControlMessage::Kick { client_id, reason }
                        if client_id.is_empty() || client_id == self.client_id =>
                    {
                        info!("kicked by host: {reason}");
                        was_kicked = true;
                        break;
                    }
                    _ => {}
                }
            }

            dj_running.store(false, Ordering::Relaxed);
            *self.control_client.lock().await = None;

            if was_kicked {
                self.running.store(false, Ordering::Relaxed);
                let mut snap = self.snapshot_rx.borrow().clone();
                snap.running = false;
                snap.connected = false;
                snap.kicked = true;
                snap.status = "Removed by host".into();
                let _ = self.snapshot_tx.send(snap);
                break;
            }
        }
    }
}

fn spawn_dj_uplink(
    host_audio_addr: SocketAddr,
    loopback_device: Option<String>,
    running: Arc<AtomicBool>,
) {
    std::thread::Builder::new()
        .name("synco-dj-uplink".into())
        .spawn(move || {
            let Ok(sock) = std::net::UdpSocket::bind("0.0.0.0:0") else {
                running.store(false, Ordering::Relaxed);
                return;
            };
            let Ok((capture, rx)) = LoopbackCapture::start(loopback_device.as_deref()) else {
                warn!("failed to start loopback capture for DJ uplink");
                running.store(false, Ordering::Relaxed);
                return;
            };
            let Ok(mut encoder) = OpusEncoder::new(DEFAULT_OPUS_BITRATE) else {
                running.store(false, Ordering::Relaxed);
                return;
            };
            let clock = MonotonicClock::new();
            let mut silence = SilenceDetector::default();
            let mut opus_buf = vec![0u8; MAX_OPUS_PAYLOAD_BYTES];
            let mut pkt_buf = Vec::with_capacity(1500);
            let mut seq = 0u32;

            info!("started desktop DJ uplink to {host_audio_addr}");
            while running.load(Ordering::Relaxed) {
                let Ok(frame) = rx.recv_timeout(Duration::from_millis(100)) else {
                    continue;
                };
                let is_silent = silence.process_frame(&frame.pcm);
                let ts = clock.now_us();
                let ok = if is_silent {
                    AudioHeader::new(FLAG_SILENCE, seq, ts, 0, FRAME_SAMPLES as u16)
                        .encode_packet(&[], &mut pkt_buf)
                        .is_ok()
                } else if let Ok(len) = encoder.encode(&frame.pcm, &mut opus_buf) {
                    AudioHeader::new(0, seq, ts, len as u16, FRAME_SAMPLES as u16)
                        .encode_packet(&opus_buf[..len], &mut pkt_buf)
                        .is_ok()
                } else {
                    false
                };
                seq = seq.wrapping_add(1);
                if ok {
                    let _ = sock.send_to(&pkt_buf, host_audio_addr);
                }
            }
            capture.stop();
        })
        .ok();
}
