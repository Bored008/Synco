//! Binary UDP wire protocol and length-prefixed TCP framing matching `WireProtocol.kt`.

use thiserror::Error;

pub const CONTROL_PORT: u16 = 49152;
pub const SYNC_PORT: u16 = 49153;
pub const AUDIO_PORT: u16 = 49154;

pub const SYNC_MAGIC: u32 = 0x5359_4E43; // "SYNC"
pub const AUDIO_MAGIC: u16 = 0x4155; // "AU"
pub const PROTOCOL_VERSION: u8 = 1;

pub const SYNC_PACKET_BYTES: usize = 32;
pub const AUDIO_HEADER_BYTES: usize = 20;
pub const MAX_UDP_PAYLOAD_BYTES: usize = 1500;
pub const MAX_OPUS_PAYLOAD_BYTES: usize = MAX_UDP_PAYLOAD_BYTES - AUDIO_HEADER_BYTES;
pub const MAX_FRAME_BYTES: usize = 65_536;

pub const SAMPLE_RATE: u32 = 48_000;
pub const CHANNELS: usize = 2;
pub const FRAME_MS: u32 = 10;
pub const FRAME_SAMPLES: usize = 480;
pub const FRAME_FLOATS: usize = FRAME_SAMPLES * CHANNELS;

pub const FLAG_KEYFRAME: u8 = 1 << 0;
pub const FLAG_SILENCE: u8 = 1 << 1;

pub const DEFAULT_TARGET_PLAY_DELAY_US: i64 = 80_000;

#[derive(Debug, Error, PartialEq, Eq)]
pub enum WireError {
    #[error("packet too short: expected at least {expected} bytes, got {actual}")]
    TooShort { expected: usize, actual: usize },
    #[error("invalid magic: expected {expected:#x}, got {actual:#x}")]
    InvalidMagic { expected: u32, actual: u32 },
    #[error("unsupported protocol version: {0}")]
    UnsupportedVersion(u8),
    #[error("audio payload length {payload_len} exceeds packet length {packet_len}")]
    PayloadOutOfBounds {
        payload_len: usize,
        packet_len: usize,
    },
    #[error("TCP frame length {0} outside 1..={MAX_FRAME_BYTES}")]
    InvalidFrameLength(usize),
}

/// 32-byte big-endian UDP sync packet (`SYNC_PORT = 49153`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct SyncPacket {
    pub seq: u32,
    pub t1_client_send_us: i64,
    pub t2_host_recv_us: i64,
    pub t3_host_send_us: i64,
}

impl SyncPacket {
    pub fn new_request(seq: u32, t1_client_send_us: i64) -> Self {
        Self {
            seq,
            t1_client_send_us,
            t2_host_recv_us: 0,
            t3_host_send_us: 0,
        }
    }

    pub fn encode(&self) -> [u8; SYNC_PACKET_BYTES] {
        let mut buf = [0u8; SYNC_PACKET_BYTES];
        buf[0..4].copy_from_slice(&SYNC_MAGIC.to_be_bytes());
        buf[4..8].copy_from_slice(&self.seq.to_be_bytes());
        buf[8..16].copy_from_slice(&self.t1_client_send_us.to_be_bytes());
        buf[16..24].copy_from_slice(&self.t2_host_recv_us.to_be_bytes());
        buf[24..32].copy_from_slice(&self.t3_host_send_us.to_be_bytes());
        buf
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, WireError> {
        if bytes.len() < SYNC_PACKET_BYTES {
            return Err(WireError::TooShort {
                expected: SYNC_PACKET_BYTES,
                actual: bytes.len(),
            });
        }
        let magic = u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
        if magic != SYNC_MAGIC {
            return Err(WireError::InvalidMagic {
                expected: SYNC_MAGIC,
                actual: magic,
            });
        }
        Ok(Self {
            seq: u32::from_be_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]),
            t1_client_send_us: i64::from_be_bytes(bytes[8..16].try_into().unwrap()),
            t2_host_recv_us: i64::from_be_bytes(bytes[16..24].try_into().unwrap()),
            t3_host_send_us: i64::from_be_bytes(bytes[24..32].try_into().unwrap()),
        })
    }
}

/// 20-byte big-endian UDP audio header (`AUDIO_PORT = 49154`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AudioHeader {
    pub version: u8,
    pub flags: u8,
    pub seq: u32,
    pub target_play_time_us: i64,
    pub payload_len: u16,
    pub frame_duration_samples: u16,
}

impl AudioHeader {
    pub fn new(
        flags: u8,
        seq: u32,
        target_play_time_us: i64,
        payload_len: u16,
        frame_duration_samples: u16,
    ) -> Self {
        Self {
            version: PROTOCOL_VERSION,
            flags,
            seq,
            target_play_time_us,
            payload_len,
            frame_duration_samples,
        }
    }

    pub fn is_silence(&self) -> bool {
        (self.flags & FLAG_SILENCE) != 0
    }

    pub fn is_keyframe(&self) -> bool {
        (self.flags & FLAG_KEYFRAME) != 0
    }

    pub fn encode(&self) -> [u8; AUDIO_HEADER_BYTES] {
        let mut buf = [0u8; AUDIO_HEADER_BYTES];
        buf[0..2].copy_from_slice(&AUDIO_MAGIC.to_be_bytes());
        buf[2] = self.version;
        buf[3] = self.flags;
        buf[4..8].copy_from_slice(&self.seq.to_be_bytes());
        buf[8..16].copy_from_slice(&self.target_play_time_us.to_be_bytes());
        buf[16..18].copy_from_slice(&self.payload_len.to_be_bytes());
        buf[18..20].copy_from_slice(&self.frame_duration_samples.to_be_bytes());
        buf
    }

    pub fn decode(bytes: &[u8]) -> Result<Self, WireError> {
        if bytes.len() < AUDIO_HEADER_BYTES {
            return Err(WireError::TooShort {
                expected: AUDIO_HEADER_BYTES,
                actual: bytes.len(),
            });
        }
        let magic = u16::from_be_bytes([bytes[0], bytes[1]]);
        if magic != AUDIO_MAGIC {
            return Err(WireError::InvalidMagic {
                expected: u32::from(AUDIO_MAGIC),
                actual: u32::from(magic),
            });
        }
        let version = bytes[2];
        if version != PROTOCOL_VERSION {
            return Err(WireError::UnsupportedVersion(version));
        }
        let payload_len = u16::from_be_bytes([bytes[16], bytes[17]]);
        if AUDIO_HEADER_BYTES + usize::from(payload_len) > bytes.len() {
            return Err(WireError::PayloadOutOfBounds {
                payload_len: usize::from(payload_len),
                packet_len: bytes.len(),
            });
        }
        Ok(Self {
            version,
            flags: bytes[3],
            seq: u32::from_be_bytes([bytes[4], bytes[5], bytes[6], bytes[7]]),
            target_play_time_us: i64::from_be_bytes(bytes[8..16].try_into().unwrap()),
            payload_len,
            frame_duration_samples: u16::from_be_bytes([bytes[18], bytes[19]]),
        })
    }

    /// Encodes header + payload into a single UDP datagram buffer.
    pub fn encode_packet(&self, payload: &[u8], out: &mut Vec<u8>) -> Result<(), WireError> {
        let len = payload.len();
        if len > MAX_OPUS_PAYLOAD_BYTES || len > u16::MAX as usize {
            return Err(WireError::PayloadOutOfBounds {
                payload_len: len,
                packet_len: MAX_UDP_PAYLOAD_BYTES,
            });
        }
        let mut hdr = *self;
        hdr.payload_len = len as u16;
        out.clear();
        out.reserve(AUDIO_HEADER_BYTES + len);
        out.extend_from_slice(&hdr.encode());
        out.extend_from_slice(payload);
        Ok(())
    }
}

/// Decodes and validates a 4-byte big-endian TCP control frame length prefix.
pub fn decode_tcp_frame_len(prefix: [u8; 4]) -> Result<usize, WireError> {
    let len = u32::from_be_bytes(prefix) as usize;
    if len == 0 || len > MAX_FRAME_BYTES {
        return Err(WireError::InvalidFrameLength(len));
    }
    Ok(len)
}

/// Encodes a UTF-8 JSON control payload with its 4-byte big-endian length prefix.
pub fn encode_tcp_frame(payload: &[u8]) -> Result<Vec<u8>, WireError> {
    let len = payload.len();
    if len == 0 || len > MAX_FRAME_BYTES {
        return Err(WireError::InvalidFrameLength(len));
    }
    let mut out = Vec::with_capacity(4 + len);
    out.extend_from_slice(&(len as u32).to_be_bytes());
    out.extend_from_slice(payload);
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sync_packet_golden_round_trip() {
        let pkt = SyncPacket {
            seq: 42,
            t1_client_send_us: 1_000_000,
            t2_host_recv_us: 1_002_500,
            t3_host_send_us: 1_002_700,
        };
        let bytes = pkt.encode();
        assert_eq!(&bytes[0..4], b"SYNC");
        assert_eq!(&bytes[4..8], &42u32.to_be_bytes());
        assert_eq!(bytes.len(), SYNC_PACKET_BYTES);
        assert_eq!(SyncPacket::decode(&bytes).unwrap(), pkt);
    }

    #[test]
    fn sync_packet_rejects_short_and_bad_magic() {
        assert_eq!(
            SyncPacket::decode(&[0u8; 31]),
            Err(WireError::TooShort {
                expected: 32,
                actual: 31
            })
        );
        let mut bad = SyncPacket::new_request(1, 100).encode();
        bad[0] = b'X';
        assert!(matches!(
            SyncPacket::decode(&bad),
            Err(WireError::InvalidMagic { .. })
        ));
    }

    #[test]
    fn audio_header_golden_round_trip() {
        let hdr = AudioHeader::new(FLAG_KEYFRAME, 7, 9_876_543, 3, FRAME_SAMPLES as u16);
        let mut datagram = Vec::new();
        hdr.encode_packet(&[0xAA, 0xBB, 0xCC], &mut datagram)
            .unwrap();
        assert_eq!(&datagram[0..2], b"AU");
        assert_eq!(datagram[2], PROTOCOL_VERSION);
        assert_eq!(datagram[3], FLAG_KEYFRAME);
        assert_eq!(datagram.len(), AUDIO_HEADER_BYTES + 3);
        let decoded = AudioHeader::decode(&datagram).unwrap();
        assert_eq!(decoded, hdr);
        assert!(decoded.is_keyframe());
        assert!(!decoded.is_silence());
    }

    #[test]
    fn audio_header_rejects_bounds_and_version() {
        let hdr = AudioHeader::new(0, 1, 10, 50, 480);
        let bytes = hdr.encode();
        assert!(matches!(
            AudioHeader::decode(&bytes),
            Err(WireError::PayloadOutOfBounds { .. })
        ));

        let mut bad_ver = AudioHeader::new(FLAG_SILENCE, 1, 10, 0, 480).encode();
        bad_ver[2] = 2;
        assert_eq!(
            AudioHeader::decode(&bad_ver),
            Err(WireError::UnsupportedVersion(2))
        );
    }

    #[test]
    fn tcp_frame_codec_bounds() {
        let frame = encode_tcp_frame(br#"{"type":"LEAVE"}"#).unwrap();
        let prefix: [u8; 4] = frame[0..4].try_into().unwrap();
        assert_eq!(decode_tcp_frame_len(prefix).unwrap(), frame.len() - 4);
        assert_eq!(
            decode_tcp_frame_len(0u32.to_be_bytes()),
            Err(WireError::InvalidFrameLength(0))
        );
        assert_eq!(
            decode_tcp_frame_len(((MAX_FRAME_BYTES + 1) as u32).to_be_bytes()),
            Err(WireError::InvalidFrameLength(MAX_FRAME_BYTES + 1))
        );
        assert!(matches!(
            encode_tcp_frame(&[]),
            Err(WireError::InvalidFrameLength(0))
        ));
    }
}
