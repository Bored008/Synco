//! Length-prefixed TCP control server on `:49152` matching `TcpControlServer.kt`.

use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::Arc;

use socket2::{Domain, Protocol, Socket, Type};
use synco_core::ControlMessage;
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::Mutex;
use tracing::{debug, info};

use crate::tcp_client::{read_control_frame, write_control_frame};
use crate::NetError;

pub struct TcpClientConn {
    id: u64,
    peer_addr: SocketAddr,
    writer: Mutex<tokio::net::tcp::OwnedWriteHalf>,
    reader: Mutex<tokio::net::tcp::OwnedReadHalf>,
}

impl TcpClientConn {
    pub fn conn_id(&self) -> u64 {
        self.id
    }

    pub fn peer_addr(&self) -> SocketAddr {
        self.peer_addr
    }

    pub fn peer_ip(&self) -> IpAddr {
        self.peer_addr.ip()
    }

    pub async fn read_message(&self) -> Result<ControlMessage, NetError> {
        let mut r = self.reader.lock().await;
        read_control_frame(&mut *r).await
    }

    pub async fn send_message(&self, msg: &ControlMessage) -> Result<(), NetError> {
        let mut w = self.writer.lock().await;
        write_control_frame(&mut *w, msg).await
    }
}

pub struct TcpControlServer {
    listener: TcpListener,
    next_id: std::sync::atomic::AtomicU64,
}

impl TcpControlServer {
    pub fn bind(port: u16) -> Result<Self, NetError> {
        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), port);
        Self::bind_addr(addr)
    }

    pub fn bind_addr(addr: SocketAddr) -> Result<Self, NetError> {
        let domain = Domain::for_address(addr);
        let socket = Socket::new(domain, Type::STREAM, Some(Protocol::TCP))?;
        socket.set_reuse_address(true)?;
        socket.set_nodelay(true)?;
        socket.set_nonblocking(true)?;
        socket.bind(&addr.into())?;
        socket.listen(64)?;
        let std_listener: std::net::TcpListener = socket.into();
        let listener = TcpListener::from_std(std_listener)?;
        info!("TCP control server listening on {}", listener.local_addr()?);
        Ok(Self {
            listener,
            next_id: std::sync::atomic::AtomicU64::new(1),
        })
    }

    pub fn local_addr(&self) -> Result<SocketAddr, NetError> {
        Ok(self.listener.local_addr()?)
    }

    pub async fn accept(&self) -> Result<Arc<TcpClientConn>, NetError> {
        let (stream, peer_addr) = self.listener.accept().await?;
        let _ = stream.set_nodelay(true);
        let (read_half, write_half) = stream.into_split();
        let id = self
            .next_id
            .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        debug!("accepted TCP control client #{id} from {peer_addr}");
        Ok(Arc::new(TcpClientConn {
            id,
            peer_addr,
            writer: Mutex::new(write_half),
            reader: Mutex::new(read_half),
        }))
    }
}

/// Convenience helper for localhost/unit tests.
pub async fn connect_raw(addr: SocketAddr) -> Result<TcpStream, NetError> {
    let stream = TcpStream::connect(addr).await?;
    let _ = stream.set_nodelay(true);
    Ok(stream)
}
