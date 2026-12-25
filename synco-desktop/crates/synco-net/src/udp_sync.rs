//! UDP clock sync responder (`:49153`) and burst probe client matching `UdpSync*.kt`.

use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use socket2::{Domain, Protocol, Socket, Type};
use synco_core::clock_sync::{select_best_sync_sample, SyncSample};
use synco_core::wire_protocol::SYNC_PACKET_BYTES;
use synco_core::SyncPacket;
use tokio::net::UdpSocket;
use tokio::time::timeout;
use tracing::{debug, info};

use crate::{MonotonicClock, NetError};

pub const DEFAULT_PROBE_COUNT: u32 = 8;
pub const DEFAULT_SO_TIMEOUT_MS: u64 = 200;
pub const SYNC_RETRY_MS: u64 = 250;
pub const SYNC_INTERVAL_MS: u64 = 10_000;

pub fn bind_reusable_udp(addr: SocketAddr) -> Result<UdpSocket, NetError> {
    let domain = Domain::for_address(addr);
    let socket = Socket::new(domain, Type::DGRAM, Some(Protocol::UDP))?;
    socket.set_reuse_address(true)?;
    socket.set_nonblocking(true)?;
    socket.bind(&addr.into())?;
    let std_udp: std::net::UdpSocket = socket.into();
    Ok(UdpSocket::from_std(std_udp)?)
}

pub struct UdpSyncResponder {
    socket: UdpSocket,
    clock: MonotonicClock,
}

impl UdpSyncResponder {
    pub fn bind(port: u16, clock: MonotonicClock) -> Result<Self, NetError> {
        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), port);
        Self::bind_addr(addr, clock)
    }

    pub fn bind_addr(addr: SocketAddr, clock: MonotonicClock) -> Result<Self, NetError> {
        let socket = bind_reusable_udp(addr)?;
        info!("UDP sync responder listening on {}", socket.local_addr()?);
        Ok(Self { socket, clock })
    }

    pub fn local_addr(&self) -> Result<SocketAddr, NetError> {
        Ok(self.socket.local_addr()?)
    }

    pub async fn run(self, running: Arc<AtomicBool>) {
        let mut buf = [0u8; 64];
        while running.load(Ordering::Relaxed) {
            let recv_res =
                timeout(Duration::from_millis(200), self.socket.recv_from(&mut buf)).await;
            let Ok(Ok((len, src))) = recv_res else {
                continue;
            };
            let t2 = self.clock.now_us();
            let Ok(mut pkt) = SyncPacket::decode(&buf[..len]) else {
                continue;
            };
            pkt.t2_host_recv_us = t2;
            pkt.t3_host_send_us = self.clock.now_us();
            let reply = pkt.encode();
            let _ = self.socket.send_to(&reply, src).await;
        }
        debug!("UDP sync responder stopped");
    }
}

#[derive(Debug, Clone, Copy)]
pub struct SyncClientConfig {
    pub probe_count: u32,
    pub timeout_ms: u64,
}

impl Default for SyncClientConfig {
    fn default() -> Self {
        Self {
            probe_count: DEFAULT_PROBE_COUNT,
            timeout_ms: DEFAULT_SO_TIMEOUT_MS,
        }
    }
}

pub struct UdpSyncClient {
    host_addr: SocketAddr,
    clock: MonotonicClock,
    config: SyncClientConfig,
}

impl UdpSyncClient {
    pub fn new(host_addr: SocketAddr, clock: MonotonicClock, config: SyncClientConfig) -> Self {
        Self {
            host_addr,
            clock,
            config,
        }
    }

    /// Runs an 8-probe burst over a fresh ephemeral socket and returns the best sample.
    pub async fn probe_burst(&self) -> Result<Option<SyncSample>, NetError> {
        let local_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), 0);
        let socket = bind_reusable_udp(local_addr)?;
        let mut samples = Vec::with_capacity(self.config.probe_count as usize);
        let mut buf = [0u8; 64];

        for seq in 0..self.config.probe_count {
            let t1 = self.clock.now_us();
            let req = SyncPacket::new_request(seq, t1).encode();
            if socket.send_to(&req, self.host_addr).await.is_err() {
                continue;
            }
            let recv_res = timeout(
                Duration::from_millis(self.config.timeout_ms),
                socket.recv_from(&mut buf),
            )
            .await;
            let t4 = self.clock.now_us();
            let Ok(Ok((len, _))) = recv_res else {
                continue;
            };
            if len < SYNC_PACKET_BYTES {
                continue;
            }
            let Ok(resp) = SyncPacket::decode(&buf[..len]) else {
                continue;
            };
            if resp.seq != seq {
                continue;
            }
            if let Some(sample) =
                SyncSample::from_exchange(t1, resp.t2_host_recv_us, resp.t3_host_send_us, t4)
            {
                samples.push(sample);
            }
        }

        Ok(select_best_sync_sample(&samples))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use synco_core::KalmanClockSync;

    #[tokio::test]
    async fn localhost_sync_converges_quickly() {
        let host_clock = MonotonicClock::new();
        let client_clock = MonotonicClock::new();
        let responder =
            UdpSyncResponder::bind_addr("127.0.0.1:0".parse().unwrap(), host_clock).unwrap();
        let addr = responder.local_addr().unwrap();
        let running = Arc::new(AtomicBool::new(true));
        let task = tokio::spawn(responder.run(Arc::clone(&running)));

        let client = UdpSyncClient::new(addr, client_clock, SyncClientConfig::default());
        let mut kf = KalmanClockSync::new();
        for _ in 0..3 {
            let sample = client
                .probe_burst()
                .await
                .unwrap()
                .expect("expected sample");
            kf.update(sample);
        }
        running.store(false, Ordering::Relaxed);
        task.await.unwrap();

        assert!(kf.is_converged());
    }
}
