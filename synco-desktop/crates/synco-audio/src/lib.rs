//! Audio capture, Opus codec, and playback primitives for Synco desktop.

pub mod capture;
pub mod opus_codec;
pub mod playback;

pub use capture::{
    list_output_devices, AudioDeviceInfo, LoopbackCapture, SilenceDetector,
    DEFAULT_SILENCE_FRAME_THRESHOLD,
};
pub use opus_codec::{OpusDecoder, OpusEncoder, DEFAULT_OPUS_BITRATE};
pub use playback::AudioPlayer;

use thiserror::Error;

#[derive(Debug, Error)]
pub enum AudioError {
    #[error("Opus error: {0}")]
    Opus(#[from] audiopus::Error),
    #[error("audio device error: {0}")]
    Device(String),
    #[error("unsupported audio configuration: {0}")]
    UnsupportedConfig(String),
    #[error("output device not found")]
    DeviceNotFound,
}
