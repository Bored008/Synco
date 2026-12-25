//! Non-blocking Desktop update checker scoped strictly to `Desktop-SHA` / `Desktop-Version`.

use std::process::Command;
use std::sync::mpsc;

use serde_json::Value;

const LATEST_RELEASE_API: &str =
    "https://api.github.com/repos/Bored008/Synco/releases/tags/latest";
const EXE_ASSET_NAME: &str = "Synco-Desktop.exe";
const CURRENT_GIT_SHA: &str = env!("SYNCO_GIT_SHA");

#[derive(Debug, Clone)]
pub struct DesktopUpdateInfo {
    pub version: String,
    pub download_url: String,
    pub notes: String,
}

pub fn spawn_update_check() -> mpsc::Receiver<Option<DesktopUpdateInfo>> {
    let (tx, rx) = mpsc::channel();
    if CURRENT_GIT_SHA.trim().is_empty() {
        let _ = tx.send(None);
        return rx;
    }

    std::thread::Builder::new()
        .name("synco-update-check".into())
        .spawn(move || {
            let result = fetch_latest_release()
                .and_then(|json| parse_desktop_update(&json, CURRENT_GIT_SHA));
            let _ = tx.send(result);
        })
        .ok();
    rx
}

fn fetch_latest_release() -> Option<String> {
    #[cfg(windows)]
    let output = {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        Command::new("curl.exe")
            .args([
                "-fsSL",
                "--max-time",
                "10",
                "-H",
                "Accept: application/vnd.github+json",
                "-H",
                "User-Agent: Synco-Desktop",
                LATEST_RELEASE_API,
            ])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .ok()?
    };
    #[cfg(not(windows))]
    let output = Command::new("curl")
        .args([
            "-fsSL",
            "--max-time",
            "10",
            "-H",
            "Accept: application/vnd.github+json",
            "-H",
            "User-Agent: Synco-Desktop",
            LATEST_RELEASE_API,
        ])
        .output()
        .ok()?;

    if !output.status.success() {
        return None;
    }
    String::from_utf8(output.stdout).ok()
}

pub(crate) fn parse_desktop_update(raw_json: &str, current_sha: &str) -> Option<DesktopUpdateInfo> {
    let val: Value = serde_json::from_str(raw_json).ok()?;
    let body = val.get("body").and_then(Value::as_str).unwrap_or("");

    let remote_sha = extract_marker(body, "Desktop-SHA:")?;
    if remote_sha.eq_ignore_ascii_case(current_sha.trim()) {
        return None;
    }

    let version = extract_marker(body, "Desktop-Version:")
        .or_else(|| val.get("tag_name").and_then(Value::as_str).map(str::to_string))
        .unwrap_or_else(|| "new version".to_string());

    let assets = val.get("assets")?.as_array()?;
    let mut download_url = None;
    for asset in assets {
        let name = asset.get("name").and_then(Value::as_str).unwrap_or("");
        let url = asset
            .get("browser_download_url")
            .and_then(Value::as_str)
            .unwrap_or("");
        if url.is_empty() {
            continue;
        }
        if name.eq_ignore_ascii_case(EXE_ASSET_NAME) {
            download_url = Some(url.to_string());
            break;
        }
        if download_url.is_none() && name.to_ascii_lowercase().ends_with(".exe") {
            download_url = Some(url.to_string());
        }
    }
    let download_url = download_url?;

    let notes = extract_notes(body);
    Some(DesktopUpdateInfo {
        version,
        download_url,
        notes,
    })
}

fn extract_marker(body: &str, key: &str) -> Option<String> {
    for line in body.lines() {
        let trimmed = line.trim().trim_start_matches(['-', '*', ' ']);
        if let Some(rest) = trimmed.strip_prefix(key) {
            let val = rest.trim().trim_matches('`');
            if !val.is_empty() {
                return Some(val.to_string());
            }
        }
    }
    None
}

fn extract_notes(body: &str) -> String {
    let mut lines = Vec::new();
    for raw in body.lines() {
        let trimmed = raw.trim();
        if trimmed.is_empty() || trimmed == "---" || trimmed.starts_with('#') {
            continue;
        }
        let lower = trimmed.to_ascii_lowercase();
        if lower.starts_with("android-version:")
            || lower.starts_with("android-sha:")
            || lower.starts_with("desktop-version:")
            || lower.starts_with("desktop-sha:")
            || lower.starts_with("commit:")
        {
            continue;
        }
        lines.push(trimmed.to_string());
        if lines.len() >= 6 {
            break;
        }
    }
    if lines.is_empty() {
        "Bug fixes and performance improvements.".to_string()
    } else {
        lines.join("\n")
    }
}

pub fn open_url(url: &str) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let _ = Command::new("cmd")
            .args(["/C", "start", "", url])
            .creation_flags(CREATE_NO_WINDOW)
            .spawn();
    }
    #[cfg(not(windows))]
    {
        let _ = Command::new("xdg-open").arg(url).spawn();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ignores_update_when_only_android_sha_changed() {
        let json = r#"{
            "tag_name": "latest",
            "body": "Android updated.\n\n---\nAndroid-Version: v0.1.50\nAndroid-SHA: 1111111111111111111111111111111111111111\nDesktop-Version: v0.1.40\nDesktop-SHA: 2222222222222222222222222222222222222222",
            "assets": [
                {"name": "Synco-debug.apk", "browser_download_url": "https://example.com/a.apk"},
                {"name": "Synco-Desktop.exe", "browser_download_url": "https://example.com/d.exe"}
            ]
        }"#;
        assert!(parse_desktop_update(json, "2222222222222222222222222222222222222222").is_none());
    }

    #[test]
    fn detects_update_when_desktop_sha_changed() {
        let json = r#"{
            "tag_name": "latest",
            "body": "- Fixed stream jitter card spacing\n\n---\nAndroid-Version: v0.1.40\nAndroid-SHA: 1111111111111111111111111111111111111111\nDesktop-Version: v0.1.51\nDesktop-SHA: 3333333333333333333333333333333333333333",
            "assets": [
                {"name": "Synco-Desktop.exe", "browser_download_url": "https://example.com/d.exe"}
            ]
        }"#;
        let info = parse_desktop_update(json, "2222222222222222222222222222222222222222").unwrap();
        assert_eq!(info.version, "v0.1.51");
        assert_eq!(info.download_url, "https://example.com/d.exe");
        assert!(info.notes.contains("Fixed stream jitter card spacing"));
    }

    #[test]
    fn ignores_release_without_desktop_sha_marker() {
        let json = r#"{
            "tag_name": "latest",
            "body": "Commit: 9999999999999999999999999999999999999999",
            "assets": [
                {"name": "Synco-Desktop.exe", "browser_download_url": "https://example.com/d.exe"}
            ]
        }"#;
        assert!(parse_desktop_update(json, "2222222222222222222222222222222222222222").is_none());
    }
}
