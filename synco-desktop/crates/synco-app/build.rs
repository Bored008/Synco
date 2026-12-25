use std::process::Command;

fn main() {
    println!("cargo:rerun-if-env-changed=SYNCO_GIT_SHA");
    let sha = std::env::var("SYNCO_GIT_SHA")
        .ok()
        .filter(|s| !s.trim().is_empty())
        .or_else(|| {
            Command::new("git")
                .args(["rev-parse", "HEAD"])
                .output()
                .ok()
                .filter(|o| o.status.success())
                .and_then(|o| String::from_utf8(o.stdout).ok())
                .map(|s| s.trim().to_string())
        })
        .unwrap_or_default();
    println!("cargo:rustc-env=SYNCO_GIT_SHA={sha}");
}
