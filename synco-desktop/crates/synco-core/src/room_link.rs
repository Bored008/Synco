//! `synco://` QR / deep-link URI parser and formatter matching `RoomLink.kt`.

use thiserror::Error;

use crate::wire_protocol::CONTROL_PORT;

pub const SYNCO_SCHEME: &str = "synco://";

#[derive(Debug, Error, PartialEq, Eq)]
pub enum RoomLinkError {
    #[error("URI must start with synco://")]
    InvalidScheme,
    #[error("missing host in URI")]
    MissingHost,
    #[error("invalid port: {0}")]
    InvalidPort(String),
    #[error("unclosed IPv6 bracket")]
    UnclosedIpv6Bracket,
    #[error("invalid percent encoding")]
    InvalidPercentEncoding,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoomLink {
    pub host: String,
    pub port: u16,
    pub pin: Option<String>,
    pub name: Option<String>,
    pub ssid: Option<String>,
    pub password: Option<String>,
    pub security: Option<String>,
}

impl RoomLink {
    pub fn new(host: impl Into<String>, port: u16) -> Self {
        Self {
            host: host.into(),
            port,
            pin: None,
            name: None,
            ssid: None,
            password: None,
            security: None,
        }
    }

    pub fn format(&self) -> String {
        let host_part = if self.host.contains(':') && !self.host.starts_with('[') {
            format!("[{}]", self.host)
        } else {
            self.host.clone()
        };
        let mut out = format!("{SYNCO_SCHEME}{host_part}:{}", self.port);
        let mut params: Vec<(&str, &str)> = Vec::new();
        if let Some(v) = self.pin.as_deref().filter(|s| !s.is_empty()) {
            params.push(("pin", v));
        }
        if let Some(v) = self.name.as_deref().filter(|s| !s.is_empty()) {
            params.push(("name", v));
        }
        if let Some(v) = self.ssid.as_deref().filter(|s| !s.is_empty()) {
            params.push(("ssid", v));
        }
        if let Some(v) = self.password.as_deref().filter(|s| !s.is_empty()) {
            params.push(("pw", v));
        }
        if let Some(v) = self.security.as_deref().filter(|s| !s.is_empty()) {
            params.push(("sec", v));
        }
        if !params.is_empty() {
            out.push('?');
            for (i, (k, v)) in params.iter().enumerate() {
                if i > 0 {
                    out.push('&');
                }
                out.push_str(k);
                out.push('=');
                out.push_str(&percent_encode(v));
            }
        }
        out
    }

    pub fn parse(raw: &str) -> Result<Self, RoomLinkError> {
        let trimmed = raw.trim();
        let rest = trimmed
            .strip_prefix(SYNCO_SCHEME)
            .ok_or(RoomLinkError::InvalidScheme)?;
        let (authority, query) = match rest.split_once('?') {
            Some((a, q)) => (a, Some(q)),
            None => (rest, None),
        };
        let authority = authority.split('/').next().unwrap_or(authority);
        if authority.is_empty() {
            return Err(RoomLinkError::MissingHost);
        }

        let (host, port) = if let Some(after_bracket) = authority.strip_prefix('[') {
            let (ipv6, tail) = after_bracket
                .split_once(']')
                .ok_or(RoomLinkError::UnclosedIpv6Bracket)?;
            let port = if let Some(p) = tail.strip_prefix(':') {
                parse_port(p)?
            } else {
                CONTROL_PORT
            };
            (ipv6.to_string(), port)
        } else if let Some((h, p)) = authority.rsplit_once(':') {
            (h.to_string(), parse_port(p)?)
        } else {
            (authority.to_string(), CONTROL_PORT)
        };

        if host.is_empty() {
            return Err(RoomLinkError::MissingHost);
        }

        let mut link = Self::new(host, port);
        if let Some(q) = query {
            for pair in q.split('&').filter(|p| !p.is_empty()) {
                let (k, v) = pair.split_once('=').unwrap_or((pair, ""));
                let decoded = percent_decode(v)?;
                match k {
                    "pin" => link.pin = Some(decoded),
                    "name" => link.name = Some(decoded),
                    "ssid" => link.ssid = Some(decoded),
                    "pw" => link.password = Some(decoded),
                    "sec" => link.security = Some(decoded),
                    _ => {}
                }
            }
        }
        Ok(link)
    }
}

fn parse_port(raw: &str) -> Result<u16, RoomLinkError> {
    let p: u16 = raw
        .parse()
        .map_err(|_| RoomLinkError::InvalidPort(raw.to_string()))?;
    if p == 0 {
        return Err(RoomLinkError::InvalidPort(raw.to_string()));
    }
    Ok(p)
}

fn percent_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for &b in input.as_bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push('%');
            const HEX: &[u8; 16] = b"0123456789ABCDEF";
            out.push(HEX[(b >> 4) as usize] as char);
            out.push(HEX[(b & 0x0F) as usize] as char);
        }
    }
    out
}

fn percent_decode(input: &str) -> Result<String, RoomLinkError> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return Err(RoomLinkError::InvalidPercentEncoding);
            }
            let hi = from_hex(bytes[i + 1]).ok_or(RoomLinkError::InvalidPercentEncoding)?;
            let lo = from_hex(bytes[i + 2]).ok_or(RoomLinkError::InvalidPercentEncoding)?;
            out.push((hi << 4) | lo);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).map_err(|_| RoomLinkError::InvalidPercentEncoding)
}

fn from_hex(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'A'..=b'F' => Some(b - b'A' + 10),
        b'a'..=b'f' => Some(b - b'a' + 10),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ipv4_and_params_round_trip() {
        let link = RoomLink {
            host: "192.168.1.42".into(),
            port: 49152,
            pin: Some("4829".into()),
            name: Some("Himanshu PC".into()),
            ssid: Some("DIRECT-Synco".into()),
            password: Some("p@ss word&1".into()),
            security: Some("WPA2".into()),
        };
        let uri = link.format();
        assert_eq!(
            uri,
            "synco://192.168.1.42:49152?pin=4829&name=Himanshu%20PC&ssid=DIRECT-Synco&pw=p%40ss%20word%261&sec=WPA2"
        );
        assert_eq!(RoomLink::parse(&uri).unwrap(), link);
    }

    #[test]
    fn ipv6_and_default_port() {
        let parsed = RoomLink::parse("synco://[fe80::1]?name=Lab").unwrap();
        assert_eq!(parsed.host, "fe80::1");
        assert_eq!(parsed.port, CONTROL_PORT);
        assert_eq!(parsed.name.as_deref(), Some("Lab"));
        assert_eq!(parsed.format(), "synco://[fe80::1]:49152?name=Lab");
    }

    #[test]
    fn rejects_invalid_uris() {
        assert_eq!(
            RoomLink::parse("http://192.168.1.1:49152"),
            Err(RoomLinkError::InvalidScheme)
        );
        assert_eq!(
            RoomLink::parse("synco://:49152"),
            Err(RoomLinkError::MissingHost)
        );
        assert_eq!(
            RoomLink::parse("synco://[fe80::1"),
            Err(RoomLinkError::UnclosedIpv6Bracket)
        );
        assert!(matches!(
            RoomLink::parse("synco://10.0.0.1:0"),
            Err(RoomLinkError::InvalidPort(_))
        ));
    }
}
