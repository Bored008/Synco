//! RFC 3550-style smoothed inter-arrival jitter tracker matching `HostLatencyTracker.kt`.

use std::collections::VecDeque;

pub const DEFAULT_EXPECTED_FRAME_MS: f32 = 10.0;
pub const DEFAULT_MAX_SAMPLES: usize = 30;
pub const DEFAULT_EMIT_EVERY_PACKETS: u32 = 25;
pub const DEFAULT_MAX_CONTINUOUS_GAP_MS: f32 = 250.0;

#[derive(Debug, Clone)]
pub struct HostLatencyTracker {
    expected_frame_ms: f32,
    max_samples: usize,
    emit_every_packets: u32,
    max_continuous_gap_ms: f32,
    last_arrival_ms: Option<f64>,
    jitter_ms: f32,
    packets_since_emit: u32,
    samples: VecDeque<f32>,
}

impl Default for HostLatencyTracker {
    fn default() -> Self {
        Self::new(
            DEFAULT_EXPECTED_FRAME_MS,
            DEFAULT_MAX_SAMPLES,
            DEFAULT_EMIT_EVERY_PACKETS,
            DEFAULT_MAX_CONTINUOUS_GAP_MS,
        )
    }
}

impl HostLatencyTracker {
    pub fn new(
        expected_frame_ms: f32,
        max_samples: usize,
        emit_every_packets: u32,
        max_continuous_gap_ms: f32,
    ) -> Self {
        Self {
            expected_frame_ms,
            max_samples: max_samples.max(1),
            emit_every_packets: emit_every_packets.max(1),
            max_continuous_gap_ms,
            last_arrival_ms: None,
            jitter_ms: 0.0,
            packets_since_emit: 0,
            samples: VecDeque::with_capacity(max_samples.max(1)),
        }
    }

    pub fn reset(&mut self) {
        self.last_arrival_ms = None;
        self.jitter_ms = 0.0;
        self.packets_since_emit = 0;
        self.samples.clear();
    }

    pub fn jitter_ms(&self) -> f32 {
        self.jitter_ms
    }

    pub fn samples(&self) -> &VecDeque<f32> {
        &self.samples
    }

    /// Records a packet arrival timestamp in milliseconds. Returns `Some(jitter_ms)` when a new sample is emitted.
    pub fn record_packet(&mut self, arrival_ms: f64, is_silence: bool) -> Option<f32> {
        if is_silence {
            return None;
        }
        let Some(prev) = self.last_arrival_ms else {
            self.last_arrival_ms = Some(arrival_ms);
            return None;
        };
        let delta_ms = (arrival_ms - prev) as f32;
        self.last_arrival_ms = Some(arrival_ms);

        if delta_ms < 0.0 || delta_ms > self.max_continuous_gap_ms {
            self.packets_since_emit = 0;
            return None;
        }

        let dev = (delta_ms - self.expected_frame_ms).abs();
        self.jitter_ms += (dev - self.jitter_ms) / 16.0;
        self.packets_since_emit += 1;

        if self.packets_since_emit >= self.emit_every_packets {
            self.packets_since_emit = 0;
            if self.samples.len() >= self.max_samples {
                self.samples.pop_front();
            }
            self.samples.push_back(self.jitter_ms);
            return Some(self.jitter_ms);
        }
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn steady_stream_has_near_zero_jitter_and_skips_silence() {
        let mut tracker = HostLatencyTracker::default();
        assert_eq!(tracker.record_packet(0.0, true), None);
        assert_eq!(tracker.record_packet(10.0, false), None);

        let mut emitted = None;
        for i in 2..=26 {
            emitted = tracker.record_packet((i * 10) as f64, false);
        }
        assert!(emitted.is_some());
        assert!(emitted.unwrap() < 0.01);
        assert_eq!(tracker.samples().len(), 1);
    }

    #[test]
    fn spike_increases_jitter_and_large_gap_resets_counter() {
        let mut tracker = HostLatencyTracker::default();
        tracker.record_packet(0.0, false);
        tracker.record_packet(40.0, false); // +30ms deviation
        assert!(tracker.jitter_ms() > 1.0);
        assert_eq!(tracker.record_packet(500.0, false), None);
        assert_eq!(tracker.packets_since_emit, 0);
    }
}
