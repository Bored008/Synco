//! Opus encoder/decoder matching `androidApp/src/main/cpp/opus_codec.cpp`.

use audiopus::coder::{Decoder, Encoder};
use audiopus::{Application, Bitrate, Channels, SampleRate};
use synco_core::wire_protocol::{FRAME_FLOATS, FRAME_SAMPLES, MAX_OPUS_PAYLOAD_BYTES};

use crate::AudioError;

pub const DEFAULT_OPUS_BITRATE: i32 = 128_000;
pub const OPUS_COMPLEXITY: u8 = 3;

pub struct OpusEncoder {
    inner: Encoder,
}

impl OpusEncoder {
    pub fn new(bitrate: i32) -> Result<Self, AudioError> {
        let mut inner = Encoder::new(SampleRate::Hz48000, Channels::Stereo, Application::LowDelay)?;
        inner.set_bitrate(Bitrate::BitsPerSecond(bitrate))?;
        inner.set_inband_fec(false)?;
        inner.set_complexity(OPUS_COMPLEXITY)?;
        Ok(Self { inner })
    }

    pub fn encode(&mut self, pcm_interleaved: &[f32], out: &mut [u8]) -> Result<usize, AudioError> {
        if pcm_interleaved.len() != FRAME_FLOATS {
            return Err(AudioError::UnsupportedConfig(format!(
                "expected {FRAME_FLOATS} interleaved f32 samples, got {}",
                pcm_interleaved.len()
            )));
        }
        Ok(self.inner.encode_float(pcm_interleaved, out)?)
    }
}

pub struct OpusDecoder {
    inner: Decoder,
}

impl OpusDecoder {
    pub fn new() -> Result<Self, AudioError> {
        let inner = Decoder::new(SampleRate::Hz48000, Channels::Stereo)?;
        Ok(Self { inner })
    }

    /// Decodes a single Opus packet into `FRAME_FLOATS` interleaved stereo `f32` samples.
    pub fn decode(
        &mut self,
        payload: &[u8],
        frame_samples: usize,
        out_pcm: &mut [f32],
    ) -> Result<usize, AudioError> {
        let max_len = (frame_samples.clamp(1, FRAME_SAMPLES)) * 2;
        if out_pcm.len() < max_len {
            return Err(AudioError::UnsupportedConfig(format!(
                "output buffer too small: need {max_len}, got {}",
                out_pcm.len()
            )));
        }
        Ok(self
            .inner
            .decode_float(Some(payload), &mut out_pcm[..max_len], false)?)
    }

    /// Generates one `FRAME_SAMPLES` packet-loss concealment frame.
    pub fn decode_plc(&mut self, out_pcm: &mut [f32]) -> Result<usize, AudioError> {
        if out_pcm.len() < FRAME_FLOATS {
            return Err(AudioError::UnsupportedConfig(format!(
                "PLC output buffer too small: need {FRAME_FLOATS}, got {}",
                out_pcm.len()
            )));
        }
        Ok(self
            .inner
            .decode_float::<&[u8], _>(None, &mut out_pcm[..FRAME_FLOATS], false)?)
    }
}

pub fn max_opus_packet_bytes() -> usize {
    MAX_OPUS_PAYLOAD_BYTES
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opus_round_trip_and_plc() {
        let mut enc = OpusEncoder::new(DEFAULT_OPUS_BITRATE).unwrap();
        let mut dec = OpusDecoder::new().unwrap();

        let mut pcm_in = vec![0.0f32; FRAME_FLOATS];
        for i in 0..FRAME_SAMPLES {
            let s = (2.0 * std::f32::consts::PI * 440.0 * i as f32 / 48_000.0).sin() * 0.5;
            pcm_in[i * 2] = s;
            pcm_in[i * 2 + 1] = s;
        }

        let mut packet = vec![0u8; MAX_OPUS_PAYLOAD_BYTES];
        let encoded_len = enc.encode(&pcm_in, &mut packet).unwrap();
        assert!(encoded_len > 0 && encoded_len < MAX_OPUS_PAYLOAD_BYTES);

        let mut pcm_out = vec![0.0f32; FRAME_FLOATS];
        let decoded_frames = dec
            .decode(&packet[..encoded_len], FRAME_SAMPLES, &mut pcm_out)
            .unwrap();
        assert_eq!(decoded_frames, FRAME_SAMPLES);

        let energy: f32 = pcm_out.iter().map(|s| s * s).sum();
        assert!(energy > 1.0, "expected audible sine energy, got {energy}");

        let mut plc_out = vec![0.0f32; FRAME_FLOATS];
        let plc_frames = dec.decode_plc(&mut plc_out).unwrap();
        assert_eq!(plc_frames, FRAME_SAMPLES);
    }
}
