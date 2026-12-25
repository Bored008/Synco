//! System audio loopback capture (Windows WASAPI via `cpal`) and silence detection.

use std::collections::VecDeque;
use std::sync::mpsc;
use std::sync::{Arc, Mutex};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{Device, SampleFormat, Stream, StreamConfig};
use synco_core::wire_protocol::{CHANNELS, FRAME_FLOATS, FRAME_SAMPLES, SAMPLE_RATE};
use tracing::{info, warn};

use crate::AudioError;

pub const DEFAULT_SILENCE_FRAME_THRESHOLD: u32 = 50; // ~500 ms at 10 ms/frame

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AudioDeviceInfo {
    pub name: String,
    pub is_default: bool,
}

/// Lists available output devices (used both for loopback capture and listener playback).
pub fn list_output_devices() -> Vec<AudioDeviceInfo> {
    let host = cpal::default_host();
    let default_name = host.default_output_device().and_then(|d| d.name().ok());
    let Ok(devices) = host.output_devices() else {
        return Vec::new();
    };
    devices
        .filter_map(|d| {
            let name = d.name().ok()?;
            let is_default = default_name.as_deref() == Some(name.as_str());
            Some(AudioDeviceInfo { name, is_default })
        })
        .collect()
}

pub(crate) fn find_output_device(preferred_name: Option<&str>) -> Result<Device, AudioError> {
    let host = cpal::default_host();
    if let Some(target) = preferred_name.filter(|s| !s.is_empty()) {
        if let Ok(mut devices) = host.output_devices() {
            if let Some(found) = devices.find(|d| d.name().ok().as_deref() == Some(target)) {
                return Ok(found);
            }
        }
        warn!("preferred audio device '{target}' not found; falling back to default");
    }
    host.default_output_device()
        .ok_or(AudioError::DeviceNotFound)
}

/// Matches Android's `AudioCaptureSource` silence detector (`50` consecutive all-zero frames).
#[derive(Debug, Clone)]
pub struct SilenceDetector {
    threshold: u32,
    consecutive_silent: u32,
}

impl Default for SilenceDetector {
    fn default() -> Self {
        Self::new(DEFAULT_SILENCE_FRAME_THRESHOLD)
    }
}

impl SilenceDetector {
    pub fn new(threshold: u32) -> Self {
        Self {
            threshold: threshold.max(1),
            consecutive_silent: 0,
        }
    }

    /// Returns `true` when the frame qualifies as part of an active silence run.
    pub fn process_frame(&mut self, pcm_interleaved: &[f32]) -> bool {
        let is_zero = pcm_interleaved.iter().all(|&s| s.abs() < 1e-6);
        if is_zero {
            self.consecutive_silent = self.consecutive_silent.saturating_add(1);
        } else {
            self.consecutive_silent = 0;
        }
        self.consecutive_silent >= self.threshold
    }

    pub fn is_silent(&self) -> bool {
        self.consecutive_silent >= self.threshold
    }
}

/// Captured 10 ms stereo `48 kHz` PCM frame chunk.
#[derive(Debug, Clone)]
pub struct CapturedFrame {
    pub pcm: [f32; FRAME_FLOATS],
}

enum CaptureBackend {
    Cpal(Stream),
    #[cfg(windows)]
    WinProcessLoopback(crate::win_loopback::ProcessLoopbackStream),
}

/// Captures system playback audio via loopback into fixed `480`-frame (`10 ms`) stereo `f32` chunks.
///
/// On Windows, when capturing the default output device, prefers WASAPI Process Loopback
/// (excluding Synco's own PID) so audio continues streaming at full level even when the
/// laptop's speaker volume is turned to 0% or muted.
pub struct LoopbackCapture {
    backend: CaptureBackend,
}

impl LoopbackCapture {
    pub fn start(
        device_name: Option<&str>,
    ) -> Result<(Self, mpsc::Receiver<CapturedFrame>), AudioError> {
        #[cfg(windows)]
        {
            let use_default = match device_name.map(str::trim).filter(|s| !s.is_empty()) {
                None => true,
                Some(name) => cpal::default_host()
                    .default_output_device()
                    .and_then(|d| d.name().ok())
                    .as_deref()
                    == Some(name),
            };
            if use_default {
                match crate::win_loopback::ProcessLoopbackStream::start() {
                    Ok((stream, rx)) => {
                        return Ok((
                            Self {
                                backend: CaptureBackend::WinProcessLoopback(stream),
                            },
                            rx,
                        ));
                    }
                    Err(e) => {
                        warn!(
                            "Windows process loopback unavailable ({e}); falling back to standard WASAPI endpoint loopback"
                        );
                    }
                }
            } else {
                info!(
                    "non-default loopback device {:?} selected; using standard endpoint loopback",
                    device_name
                );
            }
        }

        Self::start_cpal(device_name)
    }

    fn start_cpal(
        device_name: Option<&str>,
    ) -> Result<(Self, mpsc::Receiver<CapturedFrame>), AudioError> {
        let device = find_output_device(device_name)?;
        let selected_name = device.name().unwrap_or_else(|_| "Unknown Output".into());
        let supported = device
            .default_output_config()
            .map_err(|e| AudioError::Device(e.to_string()))?;

        let sample_format = supported.sample_format();
        let src_rate = supported.sample_rate().0;
        let src_channels = supported.channels() as usize;
        let config: StreamConfig = supported.into();

        info!(
            "starting loopback capture on '{selected_name}' ({src_rate} Hz, {src_channels} ch, {sample_format:?})"
        );

        let (tx, rx) = mpsc::sync_channel::<CapturedFrame>(32);
        let state = Arc::new(Mutex::new(CaptureResampleState::new(
            src_rate,
            src_channels,
        )));

        let err_fn = |err| warn!("loopback capture stream error: {err}");
        let stream = match sample_format {
            SampleFormat::F32 => {
                let state = Arc::clone(&state);
                let tx = tx.clone();
                device.build_input_stream(
                    &config,
                    move |data: &[f32], _| {
                        if let Ok(mut st) = state.lock() {
                            st.push_interleaved(data, &tx);
                        }
                    },
                    err_fn,
                    None,
                )
            }
            SampleFormat::I16 => {
                let state = Arc::clone(&state);
                let tx = tx.clone();
                device.build_input_stream(
                    &config,
                    move |data: &[i16], _| {
                        if let Ok(mut st) = state.lock() {
                            let converted: Vec<f32> =
                                data.iter().map(|&s| s as f32 / i16::MAX as f32).collect();
                            st.push_interleaved(&converted, &tx);
                        }
                    },
                    err_fn,
                    None,
                )
            }
            SampleFormat::U16 => {
                let state = Arc::clone(&state);
                let tx = tx.clone();
                device.build_input_stream(
                    &config,
                    move |data: &[u16], _| {
                        if let Ok(mut st) = state.lock() {
                            let converted: Vec<f32> = data
                                .iter()
                                .map(|&s| (s as f32 - 32768.0) / 32768.0)
                                .collect();
                            st.push_interleaved(&converted, &tx);
                        }
                    },
                    err_fn,
                    None,
                )
            }
            other => {
                return Err(AudioError::UnsupportedConfig(format!(
                    "unsupported loopback sample format: {other:?}"
                )));
            }
        }
        .map_err(|e| AudioError::Device(e.to_string()))?;

        stream
            .play()
            .map_err(|e| AudioError::Device(e.to_string()))?;

        Ok((
            Self {
                backend: CaptureBackend::Cpal(stream),
            },
            rx,
        ))
    }

    pub fn stop(self) {
        match self.backend {
            CaptureBackend::Cpal(stream) => drop(stream),
            #[cfg(windows)]
            CaptureBackend::WinProcessLoopback(stream) => stream.stop(),
        }
    }
}

/// Converts arbitrary input rate/channels into fixed `48 kHz` stereo `480`-frame chunks.
pub(crate) struct CaptureResampleState {
    src_channels: usize,
    ratio: f64, // src_rate / 48_000.0
    phase: f64,
    pending_stereo: VecDeque<(f32, f32)>,
    frame_buf: Vec<f32>,
}

impl CaptureResampleState {
    pub(crate) fn new(src_rate: u32, src_channels: usize) -> Self {
        Self {
            src_channels: src_channels.max(1),
            ratio: src_rate as f64 / SAMPLE_RATE as f64,
            phase: 0.0,
            pending_stereo: VecDeque::with_capacity(FRAME_SAMPLES * 4),
            frame_buf: Vec::with_capacity(FRAME_FLOATS),
        }
    }

    pub(crate) fn push_interleaved(&mut self, data: &[f32], tx: &mpsc::SyncSender<CapturedFrame>) {
        let ch = self.src_channels;
        for frame in data.chunks_exact(ch) {
            let l = frame[0];
            let r = if ch >= CHANNELS { frame[1] } else { l };
            self.pending_stereo.push_back((l, r));
        }

        while self.pending_stereo.len() >= 2 {
            let idx = self.phase.floor() as usize;
            if idx + 1 >= self.pending_stereo.len() {
                break;
            }
            let frac = (self.phase - idx as f64) as f32;
            let (l0, r0) = self.pending_stereo[idx];
            let (l1, r1) = self.pending_stereo[idx + 1];
            self.frame_buf.push(l0 + (l1 - l0) * frac);
            self.frame_buf.push(r0 + (r1 - r0) * frac);
            self.phase += self.ratio;

            if self.phase >= 1.0 {
                let drop_count = self.phase.floor() as usize;
                let drain = drop_count.min(self.pending_stereo.len().saturating_sub(1));
                self.pending_stereo.drain(..drain);
                self.phase -= drain as f64;
            }

            if self.frame_buf.len() == FRAME_FLOATS {
                let mut pcm = [0.0f32; FRAME_FLOATS];
                pcm.copy_from_slice(&self.frame_buf);
                self.frame_buf.clear();
                let _ = tx.try_send(CapturedFrame { pcm });
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn silence_detector_triggers_at_threshold_and_resets() {
        let mut det = SilenceDetector::new(DEFAULT_SILENCE_FRAME_THRESHOLD);
        let zeros = [0.0f32; FRAME_FLOATS];
        for _ in 0..(DEFAULT_SILENCE_FRAME_THRESHOLD - 1) {
            assert!(!det.process_frame(&zeros));
        }
        assert!(det.process_frame(&zeros));
        assert!(det.is_silent());

        let mut loud = zeros;
        loud[0] = 0.25;
        assert!(!det.process_frame(&loud));
        assert!(!det.is_silent());
    }

    #[test]
    fn resampler_emits_480_stereo_frames_at_48khz() {
        let (tx, rx) = mpsc::sync_channel(4);
        let mut st = CaptureResampleState::new(SAMPLE_RATE, 2);
        let input = vec![0.25f32; FRAME_FLOATS + 2];
        st.push_interleaved(&input, &tx);
        let frame = rx.try_recv().expect("expected one 10 ms frame");
        assert_eq!(frame.pcm.len(), FRAME_FLOATS);
        assert!((frame.pcm[0] - 0.25).abs() < 1e-6);
    }
}
