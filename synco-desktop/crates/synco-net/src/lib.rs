//! TCP control, UDP sync/audio, mDNS discovery, and host/listener engines for Synco.

pub mod discovery;
pub mod host_engine;
pub mod listener_engine;
pub mod tcp_client;
pub mod tcp_server;
pub mod udp_sync;

use std::net::{IpAddr, Ipv4Addr, UdpSocket};
use std::time::Instant;

use thiserror::Error;

pub use discovery::{
    generate_qr_matrix, DiscoveredHost, MdnsBrowser, MdnsHostAdvertiser, QrMatrix,
};
pub use host_engine::{HostConfig, HostEngine, HostSnapshot};
pub use listener_engine::{ListenerConfig, ListenerEngine, ListenerSnapshot};
pub use tcp_client::{read_control_frame, write_control_frame, TcpControlClient};
pub use tcp_server::{TcpClientConn, TcpControlServer};
pub use udp_sync::{SyncClientConfig, UdpSyncClient, UdpSyncResponder};

#[derive(Debug, Error)]
pub enum NetError {
    #[error("I/O error: {0}")]
    Io(#[from] std::io::Error),
    #[error("wire error: {0}")]
    Wire(#[from] synco_core::WireError),
    #[error("control JSON error: {0}")]
    Control(#[from] synco_core::ControlError),
    #[error("audio error: {0}")]
    Audio(#[from] synco_audio::AudioError),
    #[error("mDNS error: {0}")]
    Mdns(String),
    #[error("QR error: {0}")]
    Qr(String),
    #[error("connection closed")]
    Closed,
    #[error("connect timeout")]
    Timeout,
}

/// Process-local monotonic clock in microseconds (equivalent to `System.nanoTime() / 1_000L`).
#[derive(Debug, Clone)]
pub struct MonotonicClock {
    origin: Instant,
}

impl Default for MonotonicClock {
    fn default() -> Self {
        Self::new()
    }
}

impl MonotonicClock {
    pub fn new() -> Self {
        Self {
            origin: Instant::now(),
        }
    }

    pub fn now_us(&self) -> i64 {
        self.origin.elapsed().as_micros() as i64
    }

    pub fn now_ms(&self) -> f64 {
        self.origin.elapsed().as_secs_f64() * 1_000.0
    }
}

/// Detects the primary outbound LAN IPv4 address (no packet is transmitted).
pub fn detect_local_ip() -> IpAddr {
    if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("8.8.8.8:80").is_ok() {
            if let Ok(addr) = sock.local_addr() {
                if !addr.ip().is_loopback() && !addr.ip().is_unspecified() {
                    return addr.ip();
                }
            }
        }
    }
    IpAddr::V4(Ipv4Addr::LOCALHOST)
}
