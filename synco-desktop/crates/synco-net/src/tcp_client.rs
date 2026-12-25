//! Length-prefixed TCP control client matching `TcpControlClient.kt`.

use std::net::SocketAddr;
use std::time::Duration;

use synco_core::wire_protocol::{decode_tcp_frame_len, encode_tcp_frame};
use synco_core::ControlMessage;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::tcp::{OwnedReadHalf, OwnedWriteHalf};
use tokio::net::TcpStream;
use tokio::sync::Mutex;
use tokio::time::timeout;

use crate::NetError;

pub const CONNECT_TIMEOUT: Duration = Duration::from_millis(5_000);
pub const RECONNECT_INITIAL_MS: u64 = 500;
pub const RECONNECT_MAX_MS: u64 = 8_000;

pub async fn read_control_frame<R: AsyncReadExt + Unpin>(
    reader: &mut R,
) -> Result<ControlMessage, NetError> {
    let mut prefix = [0u8; 4];
    match reader.read_exact(&mut prefix).await {
        Ok(_) => {}
        Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => return Err(NetError::Closed),
        Err(e) => return Err(NetError::Io(e)),
    }
    let len = decode_tcp_frame_len(prefix)?;
    let mut buf = vec![0u8; len];
    reader.read_exact(&mut buf).await?;
    let text = String::from_utf8(buf)
        .map_err(|e| NetError::Io(std::io::Error::new(std::io::ErrorKind::InvalidData, e)))?;
    Ok(ControlMessage::from_json(&text)?)
}

pub async fn write_control_frame<W: AsyncWriteExt + Unpin>(
    writer: &mut W,
    msg: &ControlMessage,
) -> Result<(), NetError> {
    let json = msg.to_json()?;
    let frame = encode_tcp_frame(json.as_bytes())?;
    writer.write_all(&frame).await?;
    writer.flush().await?;
    Ok(())
}

pub struct TcpControlClient {
    reader: Mutex<OwnedReadHalf>,
    writer: Mutex<OwnedWriteHalf>,
    peer_addr: SocketAddr,
}

impl TcpControlClient {
    pub async fn connect(addr: SocketAddr) -> Result<Self, NetError> {
        let stream = timeout(CONNECT_TIMEOUT, TcpStream::connect(addr))
            .await
            .map_err(|_| NetError::Timeout)??;
        let _ = stream.set_nodelay(true);
        let (read_half, write_half) = stream.into_split();
        Ok(Self {
            reader: Mutex::new(read_half),
            writer: Mutex::new(write_half),
            peer_addr: addr,
        })
    }

    pub fn peer_addr(&self) -> SocketAddr {
        self.peer_addr
    }

    pub async fn send(&self, msg: &ControlMessage) -> Result<(), NetError> {
        let mut w = self.writer.lock().await;
        write_control_frame(&mut *w, msg).await
    }

    pub async fn recv(&self) -> Result<ControlMessage, NetError> {
        let mut r = self.reader.lock().await;
        read_control_frame(&mut *r).await
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tcp_server::TcpControlServer;
    use synco_core::ControlMessage;

    #[tokio::test]
    async fn join_welcome_delay_and_kick_round_trip() {
        let server = TcpControlServer::bind_addr("127.0.0.1:0".parse().unwrap()).unwrap();
        let addr = server.local_addr().unwrap();

        let server_task = tokio::spawn(async move {
            let conn = server.accept().await.unwrap();
            let join = conn.read_message().await.unwrap();
            assert!(matches!(join, ControlMessage::Join { .. }));

            conn.send_message(&ControlMessage::Welcome {
                room_id: "deadbeef".into(),
                host_name: "Synco Host".into(),
                sample_rate: 48_000,
                channels: 2,
                frame_ms: 10,
                opus_bitrate: 128_000,
                target_play_delay_ms: 80,
                host_avatar_id: 1,
            })
            .await
            .unwrap();

            let delay = conn.read_message().await.unwrap();
            assert!(matches!(
                delay,
                ControlMessage::SetClientDelay {
                    earbud_offset_ms: 25,
                    ..
                }
            ));

            conn.send_message(&ControlMessage::Kick {
                client_id: "c1".into(),
                reason: "Removed by host".into(),
            })
            .await
            .unwrap();
        });

        let client = TcpControlClient::connect(addr).await.unwrap();
        client
            .send(&ControlMessage::Join {
                client_id: "c1".into(),
                device_name: "TestPC".into(),
                udp_audio_port: 54321,
                earbud_offset_ms: 0,
                avatar_id: 0,
            })
            .await
            .unwrap();

        let welcome = client.recv().await.unwrap();
        assert!(matches!(welcome, ControlMessage::Welcome { .. }));

        client
            .send(&ControlMessage::SetClientDelay {
                client_id: "c1".into(),
                earbud_offset_ms: 25,
            })
            .await
            .unwrap();

        let kick = client.recv().await.unwrap();
        assert!(matches!(kick, ControlMessage::Kick { .. }));
        server_task.await.unwrap();
    }
}
