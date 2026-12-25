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

/// Summary telemetry matching `shared/src/commonMain/kotlin/com/synco/protocol/LatencyTelemetry.kt`.
#[derive(Debug, Clone, Default)]
pub struct LatencyTelemetry {
    pub samples_ms: Vec<f32>,
    pub current_ms: f32,
    pub drift_us_per_sec: f64,
    pub is_locked: bool,
}

impl LatencyTelemetry {
    pub fn min_ms(&self) -> f32 {
        self.samples_ms
            .iter()
            .copied()
            .reduce(f32::min)
            .unwrap_or(0.0)
    }

    pub fn max_ms(&self) -> f32 {
        self.samples_ms
            .iter()
            .copied()
            .reduce(f32::max)
            .unwrap_or(0.0)
    }

    pub fn avg_ms(&self) -> f32 {
        if self.samples_ms.is_empty() {
            0.0
        } else {
            self.samples_ms.iter().sum::<f32>() / self.samples_ms.len() as f32
        }
    }

    pub fn jitter_ms(&self) -> f32 {
        if self.samples_ms.len() < 2 {
            return 0.0;
        }
        let mut total = 0.0f32;
        for w in self.samples_ms.windows(2) {
            total += (w[1] - w[0]).abs();
        }
        total / (self.samples_ms.len() - 1) as f32
    }

    pub fn quality_label(&self) -> &'static str {
        if self.samples_ms.is_empty() {
            "Waiting"
        } else if self.current_ms < 20.0 && self.jitter_ms() < 8.0 {
            "Smooth"
        } else if self.current_ms < 45.0 && self.jitter_ms() < 18.0 {
            "Good"
        } else {
            "Unstable"
        }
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

    #[test]
    fn latency_telemetry_stats_and_quality_labels() {
        let empty = LatencyTelemetry::default();
        assert_eq!(empty.quality_label(), "Waiting");
        assert_eq!(empty.min_ms(), 0.0);
        assert_eq!(empty.jitter_ms(), 0.0);

        let smooth = LatencyTelemetry {
            samples_ms: vec![4.0, 6.0, 8.0, 6.0],
            current_ms: 6.0,
            drift_us_per_sec: -1.2,
            is_locked: true,
        };
        assert_eq!(smooth.min_ms(), 4.0);
        assert_eq!(smooth.max_ms(), 8.0);
        assert!((smooth.avg_ms() - 6.0).abs() < 1e-5);
        assert!((smooth.jitter_ms() - 2.0).abs() < 1e-5);
        assert_eq!(smooth.quality_label(), "Smooth");

        let good = LatencyTelemetry {
            samples_ms: vec![20.0, 32.0, 28.0],
            current_ms: 28.0,
            ..Default::default()
        };
        assert_eq!(good.quality_label(), "Good");

        let unstable = LatencyTelemetry {
            samples_ms: vec![10.0, 60.0, 15.0],
            current_ms: 52.0,
            ..Default::default()
        };
        assert_eq!(unstable.quality_label(), "Unstable");
    }
}
