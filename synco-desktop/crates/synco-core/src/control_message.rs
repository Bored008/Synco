//! JSON control message schemas matching `ControlMessage.kt`.

use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::wire_protocol::{CHANNELS, FRAME_MS, SAMPLE_RATE};

pub const DEFAULT_OPUS_BITRATE: u32 = 128_000;
pub const DEFAULT_TARGET_PLAY_DELAY_MS: u32 = 80;
pub const MIN_EARBUD_OFFSET_MS: i32 = -500;
pub const MAX_EARBUD_OFFSET_MS: i32 = 500;
pub const DEFAULT_HOST_NAME: &str = "Synco Host";

fn default_sample_rate() -> u32 {
    SAMPLE_RATE
}
fn default_channels() -> u8 {
    CHANNELS as u8
}
fn default_frame_ms() -> u32 {
    FRAME_MS
}
fn default_opus_bitrate() -> u32 {
    DEFAULT_OPUS_BITRATE
}
fn default_target_play_delay_ms() -> u32 {
    DEFAULT_TARGET_PLAY_DELAY_MS
}
fn default_host_name() -> String {
    DEFAULT_HOST_NAME.to_string()
}
fn default_global_gain() -> f64 {
    1.0
}

pub fn clamp_earbud_offset_ms(offset_ms: i32) -> i32 {
    offset_ms.clamp(MIN_EARBUD_OFFSET_MS, MAX_EARBUD_OFFSET_MS)
}

/// Returns true when `active_source_id` represents the Host itself.
pub fn is_host_source_id(id: &str) -> bool {
    id.is_empty() || id == "host" || id.starts_with("host-")
}

#[derive(Debug, Error)]
pub enum ControlError {
    #[error("JSON error: {0}")]
    Json(#[from] serde_json::Error),
    #[error("non-finite globalGain: {0}")]
    NonFiniteGain(f64),
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RoomClient {
    pub client_id: String,
    pub device_name: String,
    pub udp_audio_port: u16,
    #[serde(default)]
    pub earbud_offset_ms: i32,
    #[serde(default)]
    pub avatar_id: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "SCREAMING_SNAKE_CASE")]
pub enum ControlMessage {
    #[serde(rename_all = "camelCase")]
    Welcome {
        room_id: String,
        #[serde(default = "default_host_name")]
        host_name: String,
        #[serde(default = "default_sample_rate")]
        sample_rate: u32,
        #[serde(default = "default_channels")]
        channels: u8,
        #[serde(default = "default_frame_ms")]
        frame_ms: u32,
        #[serde(default = "default_opus_bitrate")]
        opus_bitrate: u32,
        #[serde(default = "default_target_play_delay_ms")]
        target_play_delay_ms: u32,
        #[serde(default)]
        host_avatar_id: u32,
    },
    #[serde(rename_all = "camelCase")]
    Hello {
        room_id: String,
        #[serde(default = "default_host_name")]
        host_name: String,
        #[serde(default = "default_sample_rate")]
        sample_rate: u32,
        #[serde(default = "default_channels")]
        channels: u8,
        #[serde(default = "default_frame_ms")]
        frame_ms: u32,
        #[serde(default = "default_opus_bitrate")]
        opus_bitrate: u32,
        #[serde(default = "default_target_play_delay_ms")]
        target_play_delay_ms: u32,
        #[serde(default)]
        host_avatar_id: u32,
    },
    #[serde(rename_all = "camelCase")]
    Join {
        client_id: String,
        device_name: String,
        udp_audio_port: u16,
        #[serde(default)]
        earbud_offset_ms: i32,
        #[serde(default)]
        avatar_id: u32,
    },
    #[serde(rename_all = "camelCase")]
    Leave {
        client_id: String,
        #[serde(default)]
        device_name: String,
        #[serde(default)]
        udp_audio_port: u16,
        #[serde(default)]
        earbud_offset_ms: i32,
        #[serde(default)]
        avatar_id: u32,
    },
    #[serde(rename_all = "camelCase")]
    RoomState {
        #[serde(default)]
        playing: bool,
        #[serde(default = "default_global_gain")]
        global_gain: f64,
        #[serde(default = "default_host_name")]
        host_name: String,
        #[serde(default)]
        host_avatar_id: u32,
        #[serde(default)]
        active_source_id: String,
        #[serde(default)]
        clients: Vec<RoomClient>,
    },
    #[serde(rename_all = "camelCase")]
    SetClientDelay {
        client_id: String,
        earbud_offset_ms: i32,
    },
    #[serde(rename_all = "camelCase")]
    SetAudioSource {
        #[serde(default)]
        target_client_id: String,
    },
    #[serde(rename_all = "camelCase")]
    Kick {
        #[serde(default)]
        client_id: String,
        #[serde(default)]
        reason: String,
    },
}

impl ControlMessage {
    /// Clamps `earbudOffsetMs` fields to `[-500, 500]` and rejects non-finite `globalGain`.
    pub fn normalize(mut self) -> Result<Self, ControlError> {
        match &mut self {
            Self::Join {
                earbud_offset_ms, ..
            }
            | Self::Leave {
                earbud_offset_ms, ..
            }
            | Self::SetClientDelay {
                earbud_offset_ms, ..
            } => {
                *earbud_offset_ms = clamp_earbud_offset_ms(*earbud_offset_ms);
            }
            Self::RoomState {
                global_gain,
                clients,
                ..
            } => {
                if !global_gain.is_finite() {
                    return Err(ControlError::NonFiniteGain(*global_gain));
                }
                for c in clients {
                    c.earbud_offset_ms = clamp_earbud_offset_ms(c.earbud_offset_ms);
                }
            }
            Self::Welcome { .. }
            | Self::Hello { .. }
            | Self::SetAudioSource { .. }
            | Self::Kick { .. } => {}
        }
        Ok(self)
    }

    pub fn from_json(raw: &str) -> Result<Self, ControlError> {
        let msg: Self = serde_json::from_str(raw)?;
        msg.normalize()
    }

    pub fn to_json(&self) -> Result<String, ControlError> {
        let normalized = self.clone().normalize()?;
        Ok(serde_json::to_string(&normalized)?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn welcome_defaults_when_optional_fields_omitted() {
        let msg = ControlMessage::from_json(r#"{"type":"WELCOME","roomId":"abcd1234"}"#).unwrap();
        match msg {
            ControlMessage::Welcome {
                room_id,
                host_name,
                sample_rate,
                channels,
                frame_ms,
                opus_bitrate,
                target_play_delay_ms,
                host_avatar_id,
            } => {
                assert_eq!(room_id, "abcd1234");
                assert_eq!(host_name, DEFAULT_HOST_NAME);
                assert_eq!(sample_rate, 48_000);
                assert_eq!(channels, 2);
                assert_eq!(frame_ms, 10);
                assert_eq!(opus_bitrate, 128_000);
                assert_eq!(target_play_delay_ms, 80);
                assert_eq!(host_avatar_id, 0);
            }
            other => panic!("unexpected variant: {other:?}"),
        }
    }

    #[test]
    fn join_clamps_earbud_offset_and_round_trips() {
        let raw = r#"{"type":"JOIN","clientId":"c1","deviceName":"PC","udpAudioPort":54321,"earbudOffsetMs":999}"#;
        let msg = ControlMessage::from_json(raw).unwrap();
        let json = msg.to_json().unwrap();
        assert!(json.contains("\"earbudOffsetMs\":500"));
        assert!(json.contains("\"type\":\"JOIN\""));
    }

    #[test]
    fn room_state_rejects_non_finite_gain() {
        let bad = ControlMessage::RoomState {
            playing: true,
            global_gain: f64::NAN,
            host_name: "PC".into(),
            host_avatar_id: 0,
            active_source_id: String::new(),
            clients: vec![],
        };
        assert!(matches!(
            bad.normalize(),
            Err(ControlError::NonFiniteGain(_))
        ));
    }

    #[test]
    fn all_variants_round_trip() {
        let messages = vec![
            ControlMessage::Hello {
                room_id: "r1".into(),
                host_name: "H".into(),
                sample_rate: 48_000,
                channels: 2,
                frame_ms: 10,
                opus_bitrate: 128_000,
                target_play_delay_ms: 80,
                host_avatar_id: 2,
            },
            ControlMessage::Leave {
                client_id: "c1".into(),
                device_name: "PC".into(),
                udp_audio_port: 0,
                earbud_offset_ms: -900,
                avatar_id: 1,
            },
            ControlMessage::SetClientDelay {
                client_id: "c1".into(),
                earbud_offset_ms: 42,
            },
            ControlMessage::SetAudioSource {
                target_client_id: String::new(),
            },
            ControlMessage::Kick {
                client_id: "c1".into(),
                reason: "Removed by host".into(),
            },
            ControlMessage::RoomState {
                playing: true,
                global_gain: 0.8,
                host_name: "Desk".into(),
                host_avatar_id: 3,
                active_source_id: "host".into(),
                clients: vec![RoomClient {
                    client_id: "c1".into(),
                    device_name: "Phone".into(),
                    udp_audio_port: 51234,
                    earbud_offset_ms: -15,
                    avatar_id: 4,
                }],
            },
        ];

        for msg in messages {
            let expected = msg.clone().normalize().unwrap();
            let encoded = msg.to_json().unwrap();
            let decoded = ControlMessage::from_json(&encoded).unwrap();
            assert_eq!(decoded, expected);
        }
    }

    #[test]
    fn host_source_id_matching() {
        assert!(is_host_source_id(""));
        assert!(is_host_source_id("host"));
        assert!(is_host_source_id("host-abc123"));
        assert!(!is_host_source_id("client-1"));
    }
}
