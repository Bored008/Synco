//! `cpal` stereo output playback backed by `PcmRingBuffer` + `LinearResampler`.

use std::sync::mpsc;
use std::sync::{Arc, Mutex};

use cpal::traits::{DeviceTrait, StreamTrait};
use cpal::{SampleFormat, StreamConfig};
use synco_core::resampler::{LinearResampler, PcmRingBuffer};
use synco_core::wire_protocol::{CHANNELS, FRAME_FLOATS, SAMPLE_RATE};
use tracing::{info, warn};

use crate::capture::find_output_device;
use crate::AudioError;

const DEFAULT_MAX_BUFFER_FLOATS: usize = FRAME_FLOATS * 40; // 400 ms ceiling

pub struct PlaybackState {
    pub ring: PcmRingBuffer,
    pub resampler: LinearResampler,
    pub local_gain: f32,
    pub global_gain: f32,
}

impl PlaybackState {
    pub fn new() -> Self {
        Self {
            ring: PcmRingBuffer::new(DEFAULT_MAX_BUFFER_FLOATS),
            resampler: LinearResampler::new(),
            local_gain: 1.0,
            global_gain: 1.0,
        }
    }

    pub fn effective_gain(&self) -> f32 {
        self.local_gain.max(0.0) * self.global_gain.max(0.0)
    }

    pub fn clear(&mut self) {
        self.ring.clear();
        self.resampler.reset();
    }
}

impl Default for PlaybackState {
    fn default() -> Self {
        Self::new()
    }
}

/// Thread-safe (`Send + Sync`) handle owning a `cpal` output stream on a dedicated thread.
pub struct AudioPlayer {
    stop_tx: Option<mpsc::Sender<()>>,
    state: Arc<Mutex<PlaybackState>>,
}

impl AudioPlayer {
    pub fn start(device_name: Option<&str>) -> Result<Self, AudioError> {
        let state = Arc::new(Mutex::new(PlaybackState::new()));
        let state_bg = Arc::clone(&state);
        let preferred = device_name.map(str::to_string);
        let (ready_tx, ready_rx) = mpsc::sync_channel::<Result<(), AudioError>>(1);
        let (stop_tx, stop_rx) = mpsc::channel::<()>();

        std::thread::Builder::new()
            .name("synco-audio-player".into())
            .spawn(move || {
                let device = match find_output_device(preferred.as_deref()) {
                    Ok(d) => d,
                    Err(e) => {
                        let _ = ready_tx.send(Err(e));
                        return;
                    }
                };
                let selected_name = device.name().unwrap_or_else(|_| "Unknown Output".into());
                let supported = match device.default_output_config() {
                    Ok(c) => c,
                    Err(e) => {
                        let _ = ready_tx.send(Err(AudioError::Device(e.to_string())));
                        return;
                    }
                };

                let sample_format = supported.sample_format();
                let out_channels = supported.channels() as usize;
                let out_rate = supported.sample_rate().0;
                let config: StreamConfig = supported.into();

                info!(
                    "starting audio playback on '{selected_name}' ({out_rate} Hz, {out_channels} ch, {sample_format:?})"
                );

                let err_fn = |err| warn!("audio playback stream error: {err}");
                let stream_res = match sample_format {
                    SampleFormat::F32 => {
                        let st = Arc::clone(&state_bg);
                        device.build_output_stream(
                            &config,
                            move |data: &mut [f32], _| {
                                fill_output(data, out_channels, out_rate, &st);
                            },
                            err_fn,
                            None,
                        )
                    }
                    SampleFormat::I16 => {
                        let st = Arc::clone(&state_bg);
                        device.build_output_stream(
                            &config,
                            move |data: &mut [i16], _| {
                                let mut tmp = vec![0.0f32; data.len()];
                                fill_output(&mut tmp, out_channels, out_rate, &st);
                                for (dst, src) in data.iter_mut().zip(tmp.iter()) {
                                    *dst = (src.clamp(-1.0, 1.0) * i16::MAX as f32) as i16;
                                }
                            },
                            err_fn,
                            None,
                        )
                    }
                    SampleFormat::U16 => {
                        let st = Arc::clone(&state_bg);
                        device.build_output_stream(
                            &config,
                            move |data: &mut [u16], _| {
                                let mut tmp = vec![0.0f32; data.len()];
                                fill_output(&mut tmp, out_channels, out_rate, &st);
                                for (dst, src) in data.iter_mut().zip(tmp.iter()) {
                                    *dst = ((src.clamp(-1.0, 1.0) * 0.5 + 0.5) * u16::MAX as f32)
                                        as u16;
                                }
                            },
                            err_fn,
                            None,
                        )
                    }
                    other => {
                        let _ = ready_tx.send(Err(AudioError::UnsupportedConfig(format!(
                            "unsupported playback sample format: {other:?}"
                        ))));
                        return;
                    }
                };

                let stream = match stream_res {
                    Ok(s) => s,
                    Err(e) => {
                        let _ = ready_tx.send(Err(AudioError::Device(e.to_string())));
                        return;
                    }
                };

                if let Err(e) = stream.play() {
                    let _ = ready_tx.send(Err(AudioError::Device(e.to_string())));
                    return;
                }

                let _ = ready_tx.send(Ok(()));
                let _ = stop_rx.recv();
                drop(stream);
            })
            .map_err(|e| AudioError::Device(e.to_string()))?;

        match ready_rx.recv() {
            Ok(Ok(())) => Ok(Self {
                stop_tx: Some(stop_tx),
                state,
            }),
            Ok(Err(e)) => Err(e),
            Err(_) => Err(AudioError::Device("playback thread exited early".into())),
        }
    }

    pub fn state(&self) -> Arc<Mutex<PlaybackState>> {
        Arc::clone(&self.state)
    }

    pub fn enqueue_pcm(&self, pcm_interleaved: &[f32]) {
        if let Ok(mut st) = self.state.lock() {
            st.ring.write(pcm_interleaved);
        }
    }

    pub fn set_drift_ratio(&self, ratio: f64) {
        if let Ok(mut st) = self.state.lock() {
            st.resampler.set_ratio(ratio);
        }
    }

    pub fn set_global_gain(&self, gain: f32) {
        if let Ok(mut st) = self.state.lock() {
            st.global_gain = gain.max(0.0);
        }
    }

    pub fn set_local_gain(&self, gain: f32) {
        if let Ok(mut st) = self.state.lock() {
            st.local_gain = gain.max(0.0);
        }
    }

    pub fn buffered_floats(&self) -> usize {
        self.state.lock().map(|s| s.ring.len_floats()).unwrap_or(0)
    }

    pub fn clear(&self) {
        if let Ok(mut st) = self.state.lock() {
            st.clear();
        }
    }

    pub fn stop(mut self) {
        if let Some(tx) = self.stop_tx.take() {
            let _ = tx.send(());
        }
    }
}

impl Drop for AudioPlayer {
    fn drop(&mut self) {
        if let Some(tx) = self.stop_tx.take() {
            let _ = tx.send(());
        }
    }
}

fn fill_output(
    out: &mut [f32],
    out_channels: usize,
    out_rate: u32,
    state: &Arc<Mutex<PlaybackState>>,
) {
    let Ok(mut st) = state.lock() else {
        out.fill(0.0);
        return;
    };
    let ch = out_channels.max(1);
    let out_frames = out.len() / ch;
    let rate_scale = SAMPLE_RATE as f64 / out_rate.max(1) as f64;
    let gain = st.effective_gain();

    if ch == CHANNELS && (rate_scale - 1.0).abs() < 1e-6 {
        let state_ref = &mut *st;
        state_ref
            .resampler
            .process_from_ring(&mut state_ref.ring, out);
        if (gain - 1.0).abs() > 1e-6 {
            for s in out.iter_mut() {
                *s *= gain;
            }
        }
        return;
    }

    let mut stereo = vec![0.0f32; out_frames * CHANNELS];
    let state_ref = &mut *st;
    state_ref
        .resampler
        .process_from_ring(&mut state_ref.ring, &mut stereo);
    for i in 0..out_frames {
        let l = stereo[i * 2] * gain;
        let r = stereo[i * 2 + 1] * gain;
        let base = i * ch;
        out[base] = l;
        if ch >= 2 {
            out[base + 1] = r;
        }
        for c in 2..ch {
            out[base + c] = 0.0;
        }
    }
}
