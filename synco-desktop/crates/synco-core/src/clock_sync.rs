//! 2D Kalman clock synchronization and drift controller matching `KalmanClockSync.kt`.

pub const MIN_DRIFT_RATIO: f64 = 0.995;
pub const MAX_DRIFT_RATIO: f64 = 1.005;
const CONVERGENCE_MIN_SAMPLES: u32 = 3;
const CONVERGENCE_MAX_P00: f64 = 2.5e7; // std dev < 5 ms
const Q_OFFSET: f64 = 1.0;
const Q_DRIFT: f64 = 0.05;
const MIN_R_VAR: f64 = 2_500.0;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SyncSample {
    pub offset_us: f64,
    pub max_error_us: f64,
    pub t4_client_recv_us: i64,
}

impl SyncSample {
    /// Computes offset & half-RTT error bound from a 4-timestamp exchange.
    /// Returns `None` when the calculated error bound is non-positive.
    pub fn from_exchange(t1: i64, t2: i64, t3: i64, t4: i64) -> Option<Self> {
        let max_error_us = ((t4 - t1) - (t3 - t2)) as f64 / 2.0;
        if !max_error_us.is_finite() || max_error_us <= 0.0 {
            return None;
        }
        let offset_us = ((t2 - t1) + (t3 - t4)) as f64 / 2.0;
        if !offset_us.is_finite() {
            return None;
        }
        Some(Self {
            offset_us,
            max_error_us,
            t4_client_recv_us: t4,
        })
    }
}

/// Picks the probe sample with the smallest positive `max_error_us`.
pub fn select_best_sync_sample(samples: &[SyncSample]) -> Option<SyncSample> {
    samples
        .iter()
        .copied()
        .filter(|s| s.max_error_us > 0.0 && s.max_error_us.is_finite())
        .min_by(|a, b| a.max_error_us.total_cmp(&b.max_error_us))
}

#[derive(Debug, Clone)]
pub struct KalmanClockSync {
    pub offset_us: f64,
    pub drift_us_per_sec: f64,
    pub sample_count: u32,
    p00: f64,
    p01: f64,
    p10: f64,
    p11: f64,
    last_update_us: i64,
}

impl Default for KalmanClockSync {
    fn default() -> Self {
        Self::new()
    }
}

impl KalmanClockSync {
    pub fn new() -> Self {
        Self {
            offset_us: 0.0,
            drift_us_per_sec: 0.0,
            sample_count: 0,
            p00: 1e12,
            p01: 0.0,
            p10: 0.0,
            p11: 1e4,
            last_update_us: 0,
        }
    }

    pub fn reset(&mut self) {
        *self = Self::new();
    }

    pub fn is_converged(&self) -> bool {
        self.sample_count >= CONVERGENCE_MIN_SAMPLES && self.p00.abs() < CONVERGENCE_MAX_P00
    }

    pub fn p00(&self) -> f64 {
        self.p00
    }

    pub fn update(&mut self, sample: SyncSample) {
        if sample.max_error_us <= 0.0 || !sample.max_error_us.is_finite() {
            return;
        }
        let r_var = (sample.max_error_us * sample.max_error_us).max(MIN_R_VAR);

        if self.sample_count == 0 {
            self.offset_us = sample.offset_us;
            self.drift_us_per_sec = 0.0;
            self.p00 = r_var;
            self.p01 = 0.0;
            self.p10 = 0.0;
            self.p11 = 1e4;
            self.last_update_us = sample.t4_client_recv_us;
            self.sample_count = 1;
            return;
        }

        let dt_sec = ((sample.t4_client_recv_us - self.last_update_us).max(0)) as f64 / 1e6;
        self.last_update_us = sample.t4_client_recv_us;

        // Predict
        let pred_offset = self.offset_us + self.drift_us_per_sec * dt_sec;
        let pred_drift = self.drift_us_per_sec;

        let p00 = self.p00 + dt_sec * (self.p10 + self.p01) + dt_sec * dt_sec * self.p11 + Q_OFFSET;
        let p01 = self.p01 + dt_sec * self.p11;
        let p10 = self.p10 + dt_sec * self.p11;
        let p11 = self.p11 + Q_DRIFT;

        // Update
        let innov = sample.offset_us - pred_offset;
        let s = p00 + r_var;
        if s <= 0.0 || !s.is_finite() {
            return;
        }
        let k0 = p00 / s;
        let k1 = p10 / s;

        self.offset_us = pred_offset + k0 * innov;
        self.drift_us_per_sec = pred_drift + k1 * innov;
        self.p00 = (1.0 - k0) * p00;
        self.p01 = (1.0 - k0) * p01;
        self.p10 = p10 - k1 * p00;
        self.p11 = p11 - k1 * p01;
        self.sample_count = self.sample_count.saturating_add(1);
    }

    /// Converts a host monotonic timestamp to local monotonic time (microseconds).
    pub fn host_to_local_us(&self, target_play_time_us: i64, earbud_offset_ms: i32) -> i64 {
        (target_play_time_us as f64 - self.offset_us) as i64 + i64::from(earbud_offset_ms) * 1_000
    }

    /// Proportional + feedforward drift ratio clamped to `[0.995, 1.005]`.
    pub fn drift_ratio(
        &self,
        target_local_us: i64,
        now_local_us: i64,
        target_play_delay_ms: u32,
    ) -> f64 {
        compute_drift_ratio(
            self.drift_us_per_sec,
            target_local_us,
            now_local_us,
            target_play_delay_ms,
        )
    }
}

pub fn compute_drift_ratio(
    drift_us_per_sec: f64,
    target_local_us: i64,
    now_local_us: i64,
    target_play_delay_ms: u32,
) -> f64 {
    let drift_feedforward = -drift_us_per_sec / 1_000_000.0;
    let target_lead_us = i64::from(target_play_delay_ms) * 1_000;
    let timing_error_us = (target_local_us - now_local_us) - target_lead_us;
    let proportional = -(timing_error_us as f64) * 1e-7;
    (1.0 + drift_feedforward + proportional).clamp(MIN_DRIFT_RATIO, MAX_DRIFT_RATIO)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converges_on_low_jitter_samples() {
        let mut kf = KalmanClockSync::new();
        assert!(!kf.is_converged());

        for i in 0..4 {
            let t1 = i * 250_000;
            let host_offset = 50_000;
            let rtt_half = 500;
            let t2 = t1 + host_offset + rtt_half;
            let t3 = t2 + 100;
            let t4 = t1 + 2 * rtt_half + 100;
            let sample = SyncSample::from_exchange(t1, t2, t3, t4).unwrap();
            kf.update(sample);
        }

        assert!(kf.is_converged());
        assert!((kf.offset_us - 50_000.0).abs() < 100.0);
        assert_eq!(kf.host_to_local_us(130_000, 10), 90_000);
    }

    #[test]
    fn does_not_converge_on_huge_jitter() {
        let mut kf = KalmanClockSync::new();
        for i in 0..3 {
            kf.update(SyncSample {
                offset_us: 1_000.0,
                max_error_us: 50_000.0,
                t4_client_recv_us: i * 250_000,
            });
        }
        assert!(!kf.is_converged());
    }

    #[test]
    fn drift_ratio_clamps_correctly() {
        assert_eq!(compute_drift_ratio(0.0, 1_000_000, 0, 80), MIN_DRIFT_RATIO);
        assert_eq!(compute_drift_ratio(0.0, -1_000_000, 0, 80), MAX_DRIFT_RATIO);
        let nominal = compute_drift_ratio(0.0, 80_000, 0, 80);
        assert!((nominal - 1.0).abs() < 1e-12);
    }

    #[test]
    fn selects_lowest_error_sample() {
        let best = select_best_sync_sample(&[
            SyncSample {
                offset_us: 100.0,
                max_error_us: 4_000.0,
                t4_client_recv_us: 1,
            },
            SyncSample {
                offset_us: 102.0,
                max_error_us: 400.0,
                t4_client_recv_us: 2,
            },
            SyncSample {
                offset_us: 99.0,
                max_error_us: 1_200.0,
                t4_client_recv_us: 3,
            },
        ])
        .unwrap();
        assert_eq!(best.t4_client_recv_us, 2);
    }
}
