//! Desktop Host engine (PC -> Phone streaming + optional Remote DJ relay).

use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;

use synco_audio::{
    AudioPlayer, LoopbackCapture, OpusDecoder, OpusEncoder, SilenceDetector,
    SystemVolumeController, DEFAULT_OPUS_BITRATE,
};
use synco_core::control_message::{
    clamp_earbud_offset_ms, is_host_source_id, DEFAULT_TARGET_PLAY_DELAY_MS,
};
use synco_core::wire_protocol::{
    AUDIO_HEADER_BYTES, AUDIO_PORT, CHANNELS, CONTROL_PORT, DEFAULT_TARGET_PLAY_DELAY_US,
    FLAG_SILENCE, FRAME_FLOATS, FRAME_MS, FRAME_SAMPLES, MAX_OPUS_PAYLOAD_BYTES, SAMPLE_RATE,
    SYNC_PORT,
};
use synco_core::{
    AudioHeader, ControlMessage, HostLatencyTracker, LatencyTelemetry, RoomClient, RoomLink,
};
use tokio::sync::{watch, Mutex, RwLock};
use tracing::{debug, info, warn};
use uuid::Uuid;

use crate::discovery::MdnsHostAdvertiser;
use crate::tcp_server::{TcpClientConn, TcpControlServer};
use crate::udp_sync::{bind_reusable_udp, UdpSyncResponder};
use crate::{detect_local_ip, MonotonicClock, NetError};

const REMOTE_DJ_TARGET_FLOATS: usize = 2_400; // 25 ms at 48 kHz stereo
const REMOTE_DJ_MAX_FLOATS: usize = 9_600; // 100 ms hard clear cap
const REMOTE_DJ_PLC_THRESHOLD_FLOATS: usize = 1_920; // 20 ms
const REMOTE_DJ_DRIFT_GAIN: f64 = 2e-6;
const REMOTE_DJ_ACTIVE_WINDOW_MS: u64 = 1_500;
const MAX_PLC_FRAMES: u32 = 1;

#[derive(Debug, Clone)]
pub struct HostConfig {
    pub host_name: String,
    pub host_avatar_id: u32,
    pub loopback_device: Option<String>,
    pub monitor_device: Option<String>,
    pub control_port: u16,
    pub sync_port: u16,
    pub audio_port: u16,
}

impl Default for HostConfig {
    fn default() -> Self {
        Self {
            host_name: "Synco Desktop".into(),
            host_avatar_id: 0,
            loopback_device: None,
            monitor_device: None,
            control_port: CONTROL_PORT,
            sync_port: SYNC_PORT,
            audio_port: AUDIO_PORT,
        }
    }
}

#[derive(Debug, Clone, Default)]
pub struct HostSnapshot {
    pub running: bool,
    pub room_id: String,
    pub room_uri: String,
    pub local_ip: String,
    pub control_port: u16,
    pub host_name: String,
    pub playing: bool,
    pub global_gain: f64,
    pub active_source_id: String,
    pub clients: Vec<RoomClient>,
    pub audio_level: f32,
    pub capture_error: Option<String>,
    pub latency: LatencyTelemetry,
    pub status: String,
    pub error: Option<String>,
}

struct ConnectedClient {
    conn: Arc<TcpClientConn>,
    info: RoomClient,
    audio_target: SocketAddr,
}

struct HostSharedState {
    room_id: String,
    host_name: String,
    host_avatar_id: u32,
    global_gain: f64,
    active_source_id: String,
    playing: bool,
    clients: HashMap<String, ConnectedClient>,
    last_dj_packet_ms: AtomicU64,
}

pub struct HostEngine {
    running: Arc<AtomicBool>,
    state: Arc<RwLock<HostSharedState>>,
    system_volume: Arc<std::sync::Mutex<Option<SystemVolumeController>>>,
    clock: MonotonicClock,
    snapshot_rx: watch::Receiver<HostSnapshot>,
    snapshot_tx: watch::Sender<HostSnapshot>,
    mdns: Mutex<Option<MdnsHostAdvertiser>>,
    room_uri: String,
    local_ip: IpAddr,
    control_port: u16,
}

impl HostEngine {
    pub async fn start(config: HostConfig) -> Result<Arc<Self>, NetError> {
        let local_ip = detect_local_ip();
        let room_id: String = Uuid::new_v4().to_string().chars().take(8).collect();
        let room_link = RoomLink {
            host: local_ip.to_string(),
            port: config.control_port,
            pin: None,
            name: Some(config.host_name.clone()),
            ssid: None,
            password: None,
            security: None,
        };
        let room_uri = room_link.format();
        let clock = MonotonicClock::new();
        let running = Arc::new(AtomicBool::new(true));

        let tcp_server = TcpControlServer::bind(config.control_port)?;
        let sync_responder = UdpSyncResponder::bind(config.sync_port, clock.clone())?;
        let audio_socket = Arc::new(bind_reusable_udp(SocketAddr::new(
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            config.audio_port,
        ))?);
        info!(
            "UDP audio socket listening on {}",
            audio_socket.local_addr()?
        );

        let sys_vol = SystemVolumeController::open(config.loopback_device.as_deref());
        let initial_gain = sys_vol
            .as_ref()
            .and_then(|v| v.get_effective_volume())
            .unwrap_or(1.0) as f64;
        let system_volume = Arc::new(std::sync::Mutex::new(sys_vol));

        let mdns = MdnsHostAdvertiser::start(&config.host_name, local_ip, config.control_port).ok();

        let state = Arc::new(RwLock::new(HostSharedState {
            room_id: room_id.clone(),
            host_name: config.host_name.clone(),
            host_avatar_id: config.host_avatar_id,
            global_gain: initial_gain,
            active_source_id: String::new(),
            playing: true,
            clients: HashMap::new(),
            last_dj_packet_ms: AtomicU64::new(0),
        }));

        let initial = HostSnapshot {
            running: true,
            room_id,
            room_uri: room_uri.clone(),
            local_ip: local_ip.to_string(),
            control_port: config.control_port,
            host_name: config.host_name.clone(),
            playing: true,
            global_gain: initial_gain,
            active_source_id: String::new(),
            clients: Vec::new(),
            audio_level: 0.0,
            capture_error: None,
            latency: LatencyTelemetry::default(),
            status: "Hosting".into(),
            error: None,
        };
        let (snapshot_tx, snapshot_rx) = watch::channel(initial);

        let engine = Arc::new(Self {
            running: Arc::clone(&running),
            state: Arc::clone(&state),
            system_volume: Arc::clone(&system_volume),
            clock: clock.clone(),
            snapshot_rx,
            snapshot_tx,
            mdns: Mutex::new(mdns),
            room_uri,
            local_ip,
            control_port: config.control_port,
        });

        // 1. UDP sync responder
        tokio::spawn(sync_responder.run(Arc::clone(&running)));

        // 2. TCP control accept loop
        let accept_engine = Arc::clone(&engine);
        tokio::spawn(async move {
            while accept_engine.running.load(Ordering::Relaxed) {
                let Ok(conn) = tcp_server.accept().await else {
                    break;
                };
                let client_engine = Arc::clone(&accept_engine);
                tokio::spawn(async move {
                    client_engine.handle_client(conn).await;
                });
            }
        });

        // 3. Shared packet sequence counter for host capture + DJ relay
        let audio_seq = Arc::new(AtomicU32::new(0));

        // 4. Loopback capture -> Opus encode -> UDP fan-out (dedicated OS thread)
        let cap_running = Arc::clone(&running);
        let cap_state = Arc::clone(&state);
        let cap_sock = Arc::clone(&audio_socket);
        let cap_clock = clock.clone();
        let cap_seq = Arc::clone(&audio_seq);
        let cap_device = config.loopback_device.clone();
        let cap_tx = engine.snapshot_tx.clone();
        let cap_sys_vol = Arc::clone(&system_volume);
        let rt_handle = tokio::runtime::Handle::current();

        std::thread::Builder::new()
            .name("synco-host-audio".into())
            .spawn(move || {
                run_host_capture_loop(
                    cap_device,
                    cap_running,
                    cap_state,
                    cap_sock,
                    cap_clock,
                    cap_seq,
                    cap_tx,
                    cap_sys_vol,
                    rt_handle,
                );
            })
            .map_err(NetError::Io)?;

        // 5. Remote DJ UDP uplink receiver + relay
        let dj_engine = Arc::clone(&engine);
        let dj_sock = Arc::clone(&audio_socket);
        let dj_seq = Arc::clone(&audio_seq);
        let monitor_device = config.monitor_device.clone();
        tokio::spawn(async move {
            dj_engine
                .run_remote_dj_relay(dj_sock, dj_seq, monitor_device)
                .await;
        });

        Ok(engine)
    }

    pub fn subscribe(&self) -> watch::Receiver<HostSnapshot> {
        self.snapshot_rx.clone()
    }

    pub fn room_uri(&self) -> &str {
        &self.room_uri
    }

    pub fn local_ip(&self) -> IpAddr {
        self.local_ip
    }

    pub async fn set_global_gain(&self, gain: f64) {
        if !gain.is_finite() {
            return;
        }
        let local_vol = gain.clamp(0.0, 1.0) as f32;
        if let Ok(mut guard) = self.system_volume.lock() {
            if let Some(ctrl) = guard.as_mut() {
                if let Err(e) = ctrl.set_volume(local_vol) {
                    warn!("failed to set Windows output volume to {local_vol:.2}: {e}");
                }
            }
        }
        {
            let mut st = self.state.write().await;
            st.global_gain = local_vol as f64;
        }
        // Update local UI snapshot without spamming listeners: RoomState always sends
        // unity gain (1.0) so connected devices keep independent volume control.
        let mut snap = self.snapshot_rx.borrow().clone();
        snap.global_gain = local_vol as f64;
        let _ = self.snapshot_tx.send(snap);
    }

    pub async fn set_active_source(&self, target_client_id: String) {
        {
            let mut st = self.state.write().await;
            st.active_source_id = target_client_id;
        }
        self.broadcast_room_state().await;
    }

    pub async fn kick_client(&self, client_id: &str) {
        let removed = {
            let mut st = self.state.write().await;
            if st.active_source_id == client_id {
                st.active_source_id.clear();
            }
            st.clients.remove(client_id)
        };
        if let Some(client) = removed {
            let _ = client
                .conn
                .send_message(&ControlMessage::Kick {
                    client_id: client_id.to_string(),
                    reason: "Removed by host".into(),
                })
                .await;
        }
        self.broadcast_room_state().await;
    }

    pub async fn stop(&self) {
        self.running.store(false, Ordering::Relaxed);
        if let Ok(mut guard) = self.system_volume.lock() {
            if let Some(ctrl) = guard.as_mut() {
                ctrl.restore();
            }
        }
        if let Some(adv) = self.mdns.lock().await.take() {
            adv.stop();
        }
        let mut snap = self.snapshot_rx.borrow().clone();
        snap.running = false;
        snap.status = "Stopped".into();
        let _ = self.snapshot_tx.send(snap);
    }

    async fn handle_client(&self, conn: Arc<TcpClientConn>) {
        let mut registered_id: Option<String> = None;

        while self.running.load(Ordering::Relaxed) {
            let Ok(msg) = conn.read_message().await else {
                break;
            };
            match msg {
                ControlMessage::Join {
                    client_id,
                    device_name,
                    udp_audio_port,
                    earbud_offset_ms,
                    avatar_id,
                } => {
                    if udp_audio_port == 0 {
                        warn!("rejecting JOIN from {client_id}: udpAudioPort is 0");
                        break;
                    }
                    let audio_target = SocketAddr::new(conn.peer_ip(), udp_audio_port);
                    let info = RoomClient {
                        client_id: client_id.clone(),
                        device_name,
                        udp_audio_port,
                        earbud_offset_ms: clamp_earbud_offset_ms(earbud_offset_ms),
                        avatar_id,
                    };
                    let welcome = {
                        let mut st = self.state.write().await;
                        st.clients.insert(
                            client_id.clone(),
                            ConnectedClient {
                                conn: Arc::clone(&conn),
                                info,
                                audio_target,
                            },
                        );
                        ControlMessage::Welcome {
                            room_id: st.room_id.clone(),
                            host_name: st.host_name.clone(),
                            sample_rate: SAMPLE_RATE,
                            channels: CHANNELS as u8,
                            frame_ms: FRAME_MS,
                            opus_bitrate: DEFAULT_OPUS_BITRATE as u32,
                            target_play_delay_ms: DEFAULT_TARGET_PLAY_DELAY_MS,
                            host_avatar_id: st.host_avatar_id,
                        }
                    };
                    registered_id = Some(client_id);
                    let _ = conn.send_message(&welcome).await;
                    self.broadcast_room_state().await;
                }
                ControlMessage::Leave { client_id, .. } => {
                    self.remove_if_same_conn(&client_id, conn.conn_id()).await;
                    break;
                }
                ControlMessage::SetClientDelay {
                    client_id,
                    earbud_offset_ms,
                } => {
                    let mut st = self.state.write().await;
                    if let Some(c) = st.clients.get_mut(&client_id) {
                        c.info.earbud_offset_ms = clamp_earbud_offset_ms(earbud_offset_ms);
                    }
                    drop(st);
                    self.broadcast_room_state().await;
                }
                ControlMessage::SetAudioSource { target_client_id } => {
                    let should_broadcast = {
                        let mut st = self.state.write().await;
                        let sender = registered_id.as_deref().unwrap_or("");
                        if !sender.is_empty()
                            && st.active_source_id == sender
                            && target_client_id.is_empty()
                        {
                            st.active_source_id.clear();
                            true
                        } else {
                            false
                        }
                    };
                    if should_broadcast {
                        self.broadcast_room_state().await;
                    }
                }
                _ => {}
            }
        }

        if let Some(cid) = registered_id {
            self.remove_if_same_conn(&cid, conn.conn_id()).await;
        }
    }

    /// Race-safe removal matching `HostAudioService.kt:349-360`.
    async fn remove_if_same_conn(&self, client_id: &str, conn_id: u64) {
        let removed = {
            let mut st = self.state.write().await;
            let same = st
                .clients
                .get(client_id)
                .map(|c| c.conn.conn_id() == conn_id)
                .unwrap_or(false);
            if same {
                if st.active_source_id == client_id {
                    st.active_source_id.clear();
                }
                st.clients.remove(client_id).is_some()
            } else {
                false
            }
        };
        if removed {
            self.broadcast_room_state().await;
        }
    }

    async fn broadcast_room_state(&self) {
        let (msg, targets, snap) = {
            let st = self.state.read().await;
            let clients: Vec<RoomClient> = st.clients.values().map(|c| c.info.clone()).collect();
            let targets: Vec<Arc<TcpClientConn>> =
                st.clients.values().map(|c| Arc::clone(&c.conn)).collect();
            let msg = ControlMessage::RoomState {
                playing: st.playing,
                // Always send unity gain so every connected device keeps independent volume control.
                global_gain: 1.0,
                host_name: st.host_name.clone(),
                host_avatar_id: st.host_avatar_id,
                active_source_id: st.active_source_id.clone(),
                clients: clients.clone(),
            };
            let prev_snap = self.snapshot_rx.borrow();
            let snap = HostSnapshot {
                running: self.running.load(Ordering::Relaxed),
                room_id: st.room_id.clone(),
                room_uri: self.room_uri.clone(),
                local_ip: self.local_ip.to_string(),
                control_port: self.control_port,
                host_name: st.host_name.clone(),
                playing: st.playing,
                global_gain: st.global_gain,
                active_source_id: st.active_source_id.clone(),
                clients,
                audio_level: prev_snap.audio_level,
                capture_error: prev_snap.capture_error.clone(),
                latency: prev_snap.latency.clone(),
                status: format!("Hosting ({} connected)", targets.len()),
                error: None,
            };
            drop(prev_snap);
            (msg, targets, snap)
        };
        let _ = self.snapshot_tx.send(snap);
        if targets.is_empty() {
            return;
        }
        for conn in targets {
            let _ = conn.send_message(&msg).await;
        }
    }

    async fn run_remote_dj_relay(
        &self,
        socket: Arc<tokio::net::UdpSocket>,
        audio_seq: Arc<AtomicU32>,
        monitor_device: Option<String>,
    ) {
        let mut buf = vec![0u8; 2048];
        let mut relay_pkt = Vec::with_capacity(1500);
        let mut pcm_buf = vec![0.0f32; FRAME_FLOATS];
        let mut decoder = OpusDecoder::new().ok();
        let mut dj_latency = HostLatencyTracker::default();
        let mut last_seq: Option<u32> = None;
        let mut player: Option<AudioPlayer> = None;
        let mut player_init_failed = false;

        while self.running.load(Ordering::Relaxed) {
            let recv_res =
                tokio::time::timeout(Duration::from_millis(200), socket.recv_from(&mut buf)).await;
            let Ok(Ok((len, src))) = recv_res else {
                continue;
            };
            let Ok(hdr) = AudioHeader::decode(&buf[..len]) else {
                continue;
            };

            let (dj_id, global_gain, targets) = {
                let st = self.state.read().await;
                if is_host_source_id(&st.active_source_id) {
                    continue;
                }
                let Some(dj) = st.clients.get(&st.active_source_id) else {
                    continue;
                };
                if src.ip() != dj.audio_target.ip() {
                    continue;
                }
                st.last_dj_packet_ms
                    .store(self.clock.now_ms() as u64, Ordering::Relaxed);
                let others: Vec<SocketAddr> = st
                    .clients
                    .iter()
                    .filter(|(id, _)| *id != &st.active_source_id)
                    .map(|(_, c)| c.audio_target)
                    .collect();
                (st.active_source_id.clone(), st.global_gain as f32, others)
            };

            let payload =
                &buf[AUDIO_HEADER_BYTES..AUDIO_HEADER_BYTES + usize::from(hdr.payload_len)];

            if let Some(j_ms) = dj_latency.record_packet(self.clock.now_ms(), hdr.is_silence()) {
                let mut snap = self.snapshot_tx.borrow().clone();
                snap.latency = LatencyTelemetry {
                    samples_ms: dj_latency.samples().iter().copied().collect(),
                    current_ms: j_ms,
                    drift_us_per_sec: 0.0,
                    is_locked: true,
                };
                let _ = self.snapshot_tx.send(snap);
            }

            // Relay to all other listeners preserving flags and frameDurationSamples.
            let seq = audio_seq.fetch_add(1, Ordering::Relaxed);
            let relay_hdr = AudioHeader::new(
                hdr.flags,
                seq,
                self.clock.now_us() + DEFAULT_TARGET_PLAY_DELAY_US,
                hdr.payload_len,
                hdr.frame_duration_samples,
            );
            if relay_hdr.encode_packet(payload, &mut relay_pkt).is_ok() {
                for target in targets {
                    let _ = socket.send_to(&relay_pkt, target).await;
                }
            }

            // Local monitor playback via RemoteDjRelay buffer policy.
            if player.is_none() && !player_init_failed {
                match AudioPlayer::start(monitor_device.as_deref()) {
                    Ok(p) => player = Some(p),
                    Err(e) => {
                        warn!("failed to start DJ monitor playback: {e}");
                        player_init_failed = true;
                    }
                }
            }
            if let (Some(dec), Some(p)) = (decoder.as_mut(), player.as_ref()) {
                // On Windows, SystemVolumeController already sets the output endpoint
                // volume, so keep monitor PCM at unity to avoid double attenuation.
                let has_sys_vol = self
                    .system_volume
                    .lock()
                    .map(|g| g.is_some())
                    .unwrap_or(false);
                p.set_global_gain(if has_sys_vol { 1.0 } else { global_gain });
                if let Some(prev) = last_seq {
                    let gap = hdr.seq.wrapping_sub(prev.wrapping_add(1));
                    if gap > 0 && gap < 100 && p.buffered_floats() < REMOTE_DJ_PLC_THRESHOLD_FLOATS
                    {
                        for _ in 0..gap.min(MAX_PLC_FRAMES) {
                            if dec.decode_plc(&mut pcm_buf).is_ok() {
                                p.enqueue_pcm(&pcm_buf);
                            }
                        }
                    }
                }
                last_seq = Some(hdr.seq);
                if !hdr.is_silence() && !payload.is_empty() {
                    if let Ok(frames) = dec.decode(
                        payload,
                        usize::from(hdr.frame_duration_samples),
                        &mut pcm_buf,
                    ) {
                        if p.buffered_floats() > REMOTE_DJ_MAX_FLOATS {
                            p.clear();
                        }
                        let err = p.buffered_floats() as f64 - REMOTE_DJ_TARGET_FLOATS as f64;
                        p.set_drift_ratio(1.0 + err * REMOTE_DJ_DRIFT_GAIN);
                        let slice = &pcm_buf[..(frames * CHANNELS).min(FRAME_FLOATS)];
                        p.enqueue_pcm(slice);
                        let rms = rms_level(slice);
                        let mut snap = self.snapshot_tx.borrow().clone();
                        snap.audio_level = snap.audio_level * 0.7 + rms * 0.3;
                        let _ = self.snapshot_tx.send(snap);
                    }
                }
            }
            debug!("relayed DJ packet from {dj_id} ({} B)", hdr.payload_len);
        }
    }
}

fn rms_level(pcm: &[f32]) -> f32 {
    if pcm.is_empty() {
        return 0.0;
    }
    let sum_sq: f32 = pcm.iter().map(|&s| s * s).sum();
    (sum_sq / pcm.len() as f32).sqrt().min(1.0)
}

#[allow(clippy::too_many_arguments)]
fn run_host_capture_loop(
    device_name: Option<String>,
    running: Arc<AtomicBool>,
    state: Arc<RwLock<HostSharedState>>,
    socket: Arc<tokio::net::UdpSocket>,
    clock: MonotonicClock,
    audio_seq: Arc<AtomicU32>,
    snapshot_tx: watch::Sender<HostSnapshot>,
    system_volume: Arc<std::sync::Mutex<Option<SystemVolumeController>>>,
    rt: tokio::runtime::Handle,
) {
    let (capture, rx) = match LoopbackCapture::start(device_name.as_deref()) {
        Ok(res) => res,
        Err(e) => {
            warn!("failed to start loopback capture for host: {e}");
            let mut snap = snapshot_tx.borrow().clone();
            snap.capture_error = Some(format!("Loopback capture failed: {e}"));
            let _ = snapshot_tx.send(snap);
            return;
        }
    };
    let Ok(mut encoder) = OpusEncoder::new(DEFAULT_OPUS_BITRATE) else {
        warn!("failed to create Opus encoder for host");
        let mut snap = snapshot_tx.borrow().clone();
        snap.capture_error = Some("Failed to initialize Opus encoder".into());
        let _ = snapshot_tx.send(snap);
        return;
    };
    let mut silence = SilenceDetector::default();
    let mut capture_jitter = HostLatencyTracker::default();
    let mut opus_buf = vec![0u8; MAX_OPUS_PAYLOAD_BYTES];
    let mut pkt_buf = Vec::with_capacity(1500);
    let mut level_acc = 0.0f32;
    let mut frames_since_ui = 0u32;
    let mut frames_since_vol_poll = 0u32;

    while running.load(Ordering::Relaxed) {
        let Ok(frame) = rx.recv_timeout(Duration::from_millis(100)) else {
            continue;
        };

        frames_since_vol_poll += 1;
        if frames_since_vol_poll >= 50 {
            frames_since_vol_poll = 0;
            let polled = system_volume
                .lock()
                .ok()
                .and_then(|g| g.as_ref().and_then(|v| v.get_effective_volume()));
            if let Some(os_vol) = polled {
                let mut snap = snapshot_tx.borrow().clone();
                if (snap.global_gain as f32 - os_vol).abs() > 0.015 {
                    snap.global_gain = os_vol as f64;
                    let _ = snapshot_tx.send(snap);
                    rt.block_on(async {
                        state.write().await.global_gain = os_vol as f64;
                    });
                }
            }
        }

        let (is_host_dj, targets) = rt.block_on(async {
            let st = state.read().await;
            let host_dj = is_host_source_id(&st.active_source_id);
            let addrs: Vec<SocketAddr> = st.clients.values().map(|c| c.audio_target).collect();
            (host_dj, addrs)
        });

        let now_ms = clock.now_ms();
        if !is_host_dj {
            let last_dj =
                rt.block_on(async { state.read().await.last_dj_packet_ms.load(Ordering::Relaxed) });
            let dj_active = (now_ms as u64).saturating_sub(last_dj) <= REMOTE_DJ_ACTIVE_WINDOW_MS;
            rt.block_on(async {
                let mut st = state.write().await;
                st.playing = dj_active;
            });
            continue;
        }

        let is_silent = silence.process_frame(&frame.pcm);
        let rms = rms_level(&frame.pcm);
        level_acc = level_acc * 0.75 + rms * 0.25;
        frames_since_ui += 1;

        let new_jitter = capture_jitter.record_packet(now_ms, false);
        if frames_since_ui >= 10 || new_jitter.is_some() {
            frames_since_ui = 0;
            let mut snap = snapshot_tx.borrow().clone();
            snap.audio_level = level_acc;
            if let Some(j_ms) = new_jitter {
                snap.latency = LatencyTelemetry {
                    samples_ms: capture_jitter.samples().iter().copied().collect(),
                    current_ms: j_ms,
                    drift_us_per_sec: 0.0,
                    is_locked: !targets.is_empty(),
                };
            }
            let _ = snapshot_tx.send(snap);
        }

        if targets.is_empty() {
            continue;
        }

        let seq = audio_seq.fetch_add(1, Ordering::Relaxed);
        let target_play_us = clock.now_us() + DEFAULT_TARGET_PLAY_DELAY_US;

        let encoded = if is_silent {
            let hdr = AudioHeader::new(FLAG_SILENCE, seq, target_play_us, 0, FRAME_SAMPLES as u16);
            hdr.encode_packet(&[], &mut pkt_buf).is_ok()
        } else if let Ok(len) = encoder.encode(&frame.pcm, &mut opus_buf) {
            let hdr = AudioHeader::new(0, seq, target_play_us, len as u16, FRAME_SAMPLES as u16);
            hdr.encode_packet(&opus_buf[..len], &mut pkt_buf).is_ok()
        } else {
            false
        };

        if encoded {
            let pkt_clone = pkt_buf.clone();
            let sock = Arc::clone(&socket);
            rt.block_on(async move {
                for addr in targets {
                    let _ = sock.send_to(&pkt_clone, addr).await;
                }
            });
        }
    }

    capture.stop();
}
