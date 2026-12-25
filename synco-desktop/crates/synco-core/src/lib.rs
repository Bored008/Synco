//! Pure wire protocol, control JSON, URI, clock sync, and DSP math for Synco.

pub mod clock_sync;
pub mod control_message;
pub mod latency_tracker;
pub mod resampler;
pub mod room_link;
pub mod wire_protocol;

pub use clock_sync::{compute_drift_ratio, select_best_sync_sample, KalmanClockSync, SyncSample};
pub use control_message::{ControlError, ControlMessage, RoomClient};
pub use latency_tracker::{HostLatencyTracker, LatencyTelemetry};
pub use resampler::{LinearResampler, PcmRingBuffer};
pub use room_link::{RoomLink, RoomLinkError};
pub use wire_protocol::{AudioHeader, SyncPacket, WireError};
