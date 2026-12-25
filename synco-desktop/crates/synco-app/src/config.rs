//! Local desktop profile & device preferences persisted to `%APPDATA%\Synco\config.json`.

use std::path::PathBuf;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct AppConfig {
    pub display_name: String,
    pub avatar_id: u32,
    pub last_host_addr: String,
    pub preferred_loopback: String,
    pub preferred_output: String,
    pub earbud_offset_ms: i32,
}

impl Default for AppConfig {
    fn default() -> Self {
        let default_name = std::env::var("COMPUTERNAME")
            .ok()
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| "Synco PC".into());
        Self {
            display_name: default_name,
            avatar_id: 0,
            last_host_addr: String::new(),
            preferred_loopback: String::new(),
            preferred_output: String::new(),
            earbud_offset_ms: 0,
        }
    }
}

impl AppConfig {
    fn config_path() -> Option<PathBuf> {
        let base = std::env::var_os("APPDATA")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".config")))?;
        Some(base.join("Synco").join("config.json"))
    }

    pub fn load() -> Self {
        let Some(path) = Self::config_path() else {
            return Self::default();
        };
        let Ok(raw) = std::fs::read_to_string(path) else {
            return Self::default();
        };
        serde_json::from_str(&raw).unwrap_or_default()
    }

    pub fn save(&self) {
        let Some(path) = Self::config_path() else {
            return;
        };
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_string_pretty(self) {
            let _ = std::fs::write(path, json);
        }
    }
}
