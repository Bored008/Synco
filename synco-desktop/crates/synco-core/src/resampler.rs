//! Interleaved stereo linear resampler and bounded PCM buffer matching `resampler.h`.

use std::collections::VecDeque;

use crate::clock_sync::{MAX_DRIFT_RATIO, MIN_DRIFT_RATIO};

/// Linear drift-compensating stereo resampler (`ratio` clamped to `[0.995, 1.005]`).
#[derive(Debug, Clone)]
pub struct LinearResampler {
    ratio: f64,
    phase: f64,
    prev_l: f32,
    prev_r: f32,
    initialized: bool,
}

impl Default for LinearResampler {
    fn default() -> Self {
        Self::new()
    }
}

impl LinearResampler {
    pub fn new() -> Self {
        Self {
            ratio: 1.0,
            phase: 0.0,
            prev_l: 0.0,
            prev_r: 0.0,
            initialized: false,
        }
    }

    pub fn set_ratio(&mut self, ratio: f64) {
        if ratio.is_finite() {
            self.ratio = ratio.clamp(MIN_DRIFT_RATIO, MAX_DRIFT_RATIO);
        }
    }

    pub fn ratio(&self) -> f64 {
        self.ratio
    }

    pub fn reset(&mut self) {
        self.phase = 0.0;
        self.prev_l = 0.0;
        self.prev_r = 0.0;
        self.initialized = false;
    }

    /// Reads interleaved stereo `f32` frames from `ring` into `out`, returning the number of frames produced.
    /// Fills any remaining output frames with silence on underrun.
    pub fn process_from_ring(&mut self, ring: &mut PcmRingBuffer, out: &mut [f32]) -> usize {
        let out_frames = out.len() / 2;
        if out_frames == 0 {
            return 0;
        }
        let mut produced = 0;

        for i in 0..out_frames {
            while !self.initialized || self.phase >= 1.0 {
                let Some((l, r)) = ring.pop_frame() else {
                    for s in &mut out[produced * 2..] {
                        *s = 0.0;
                    }
                    return produced;
                };
                if !self.initialized {
                    self.prev_l = l;
                    self.prev_r = r;
                    self.initialized = true;
                    break;
                }
                self.prev_l = l;
                self.prev_r = r;
                self.phase -= 1.0;
            }

            let Some((next_l, next_r)) = ring.peek_frame() else {
                out[i * 2] = self.prev_l;
                out[i * 2 + 1] = self.prev_r;
                produced += 1;
                for s in &mut out[produced * 2..] {
                    *s = 0.0;
                }
                return produced;
            };

            let frac = self.phase as f32;
            out[i * 2] = self.prev_l + (next_l - self.prev_l) * frac;
            out[i * 2 + 1] = self.prev_r + (next_r - self.prev_r) * frac;
            self.phase += self.ratio;
            produced += 1;
        }
        produced
    }
}

/// Bounded interleaved stereo `f32` buffer matching Android's drop-on-overflow semantics.
#[derive(Debug, Clone)]
pub struct PcmRingBuffer {
    buf: VecDeque<f32>,
    max_floats: usize,
}

impl PcmRingBuffer {
    pub fn new(max_floats: usize) -> Self {
        let aligned = max_floats - (max_floats % 2);
        Self {
            buf: VecDeque::with_capacity(aligned),
            max_floats: aligned,
        }
    }

    pub fn len_floats(&self) -> usize {
        self.buf.len()
    }

    pub fn free_floats(&self) -> usize {
        self.max_floats.saturating_sub(self.buf.len())
    }

    pub fn clear(&mut self) {
        self.buf.clear();
    }

    /// Writes as many whole stereo frames as fit; silently drops excess samples on overflow.
    pub fn write(&mut self, interleaved: &[f32]) -> usize {
        let available = self.free_floats();
        let to_write = interleaved.len().min(available);
        let aligned = to_write - (to_write % 2);
        self.buf.extend(&interleaved[..aligned]);
        aligned
    }

    pub fn pop_frame(&mut self) -> Option<(f32, f32)> {
        if self.buf.len() < 2 {
            return None;
        }
        let l = self.buf.pop_front()?;
        let r = self.buf.pop_front()?;
        Some((l, r))
    }

    pub fn peek_frame(&self) -> Option<(f32, f32)> {
        if self.buf.len() < 2 {
            return None;
        }
        Some((*self.buf.front()?, *self.buf.get(1)?))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ring_drops_excess_and_handles_underrun() {
        let mut ring = PcmRingBuffer::new(4);
        assert_eq!(ring.write(&[1.0, 2.0, 3.0, 4.0, 5.0, 6.0]), 4);
        assert_eq!(ring.pop_frame(), Some((1.0, 2.0)));
        assert_eq!(ring.pop_frame(), Some((3.0, 4.0)));
        assert_eq!(ring.pop_frame(), None);
    }

    #[test]
    fn resampler_clamps_ratio_and_outputs_silence_on_empty() {
        let mut ring = PcmRingBuffer::new(256);
        let mut rs = LinearResampler::new();
        rs.set_ratio(2.0);
        assert_eq!(rs.ratio(), MAX_DRIFT_RATIO);
        rs.set_ratio(0.5);
        assert_eq!(rs.ratio(), MIN_DRIFT_RATIO);

        let mut out = [1.0f32; 8];
        let produced = rs.process_from_ring(&mut ring, &mut out);
        assert_eq!(produced, 0);
        assert!(out.iter().all(|&s| s == 0.0));
    }

    #[test]
    fn resampler_unity_passes_frames_through() {
        let mut ring = PcmRingBuffer::new(256);
        ring.write(&[0.0, 0.0, 0.25, -0.25, 0.5, -0.5, 0.75, -0.75]);
        let mut rs = LinearResampler::new();
        let mut out = [0.0f32; 6];
        let produced = rs.process_from_ring(&mut ring, &mut out);
        assert_eq!(produced, 3);
        assert!((out[0] - 0.0).abs() < 1e-6);
        assert!((out[2] - 0.25).abs() < 1e-6);
        assert!((out[4] - 0.5).abs() < 1e-6);
    }
}
