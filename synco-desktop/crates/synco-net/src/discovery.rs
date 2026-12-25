//! mDNS advertisement/browsing (`_synco._tcp.local.`, no TXT records) & QR matrix generation.

use std::collections::HashMap;
use std::net::IpAddr;
use std::sync::{Arc, Mutex};

use mdns_sd::{ServiceDaemon, ServiceEvent, ServiceInfo};
use qrcode::{Color, QrCode};
use tracing::{debug, info};

use crate::NetError;

pub const SYNCO_SERVICE_TYPE: &str = "_synco._tcp.local.";

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DiscoveredHost {
    pub fullname: String,
    pub display_name: String,
    pub host: String,
    pub port: u16,
}

pub struct MdnsHostAdvertiser {
    daemon: ServiceDaemon,
    fullname: String,
}

impl MdnsHostAdvertiser {
    pub fn start(service_name: &str, local_ip: IpAddr, port: u16) -> Result<Self, NetError> {
        let daemon = ServiceDaemon::new().map_err(|e| NetError::Mdns(e.to_string()))?;
        let host_label = format!(
            "{}.local.",
            service_name
                .chars()
                .filter(|c| c.is_ascii_alphanumeric() || *c == '-')
                .collect::<String>()
                .trim_matches('-')
        );
        let safe_host = if host_label == ".local." {
            "synco-desktop.local.".to_string()
        } else {
            host_label
        };

        // Android registers zero TXT records.
        let empty_props: HashMap<String, String> = HashMap::new();
        let info = ServiceInfo::new(
            SYNCO_SERVICE_TYPE,
            service_name,
            &safe_host,
            local_ip,
            port,
            empty_props,
        )
        .map_err(|e| NetError::Mdns(e.to_string()))?;
        let fullname = info.get_fullname().to_string();
        daemon
            .register(info)
            .map_err(|e| NetError::Mdns(e.to_string()))?;
        info!("mDNS advertising '{fullname}' at {local_ip}:{port}");
        Ok(Self { daemon, fullname })
    }

    pub fn stop(self) {
        let _ = self.daemon.unregister(&self.fullname);
        let _ = self.daemon.shutdown();
    }
}

pub struct MdnsBrowser {
    daemon: ServiceDaemon,
    hosts: Arc<Mutex<Vec<DiscoveredHost>>>,
}

impl MdnsBrowser {
    pub fn start() -> Result<Self, NetError> {
        let daemon = ServiceDaemon::new().map_err(|e| NetError::Mdns(e.to_string()))?;
        let receiver = daemon
            .browse(SYNCO_SERVICE_TYPE)
            .map_err(|e| NetError::Mdns(e.to_string()))?;
        let hosts: Arc<Mutex<Vec<DiscoveredHost>>> = Arc::new(Mutex::new(Vec::new()));
        let hosts_bg = Arc::clone(&hosts);

        std::thread::Builder::new()
            .name("synco-mdns-browser".into())
            .spawn(move || {
                while let Ok(event) = receiver.recv() {
                    match event {
                        ServiceEvent::ServiceResolved(info) => {
                            let Some(ip) = info.get_addresses_v4().into_iter().next() else {
                                continue;
                            };
                            let display_name = info
                                .get_fullname()
                                .split('.')
                                .next()
                                .unwrap_or("Synco Host")
                                .to_string();
                            let entry = DiscoveredHost {
                                fullname: info.get_fullname().to_string(),
                                display_name,
                                host: ip.to_string(),
                                port: info.get_port(),
                            };
                            debug!(
                                "mDNS resolved: {} ({}:{})",
                                entry.display_name, entry.host, entry.port
                            );
                            if let Ok(mut list) = hosts_bg.lock() {
                                if let Some(existing) =
                                    list.iter_mut().find(|h| h.fullname == entry.fullname)
                                {
                                    *existing = entry;
                                } else {
                                    list.push(entry);
                                }
                            }
                        }
                        ServiceEvent::ServiceRemoved(_, fullname) => {
                            if let Ok(mut list) = hosts_bg.lock() {
                                list.retain(|h| h.fullname != fullname);
                            }
                        }
                        _ => {}
                    }
                }
            })
            .map_err(NetError::Io)?;

        Ok(Self { daemon, hosts })
    }

    pub fn snapshot(&self) -> Vec<DiscoveredHost> {
        self.hosts.lock().map(|l| l.clone()).unwrap_or_default()
    }

    pub fn stop(self) {
        let _ = self.daemon.stop_browse(SYNCO_SERVICE_TYPE);
        let _ = self.daemon.shutdown();
    }
}

/// Square QR code bitmap (`true` = dark module) for rendering in `egui`.
#[derive(Debug, Clone)]
pub struct QrMatrix {
    pub width: usize,
    pub modules: Vec<bool>,
}

pub fn generate_qr_matrix(uri: &str) -> Result<QrMatrix, NetError> {
    let code = QrCode::new(uri.as_bytes()).map_err(|e| NetError::Qr(e.to_string()))?;
    let width = code.width();
    let modules = code
        .to_colors()
        .into_iter()
        .map(|c| c == Color::Dark)
        .collect();
    Ok(QrMatrix { width, modules })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn qr_matrix_generates_for_synco_uri() {
        let mat = generate_qr_matrix("synco://192.168.1.42:49152?name=PC").unwrap();
        assert!(mat.width >= 21);
        assert_eq!(mat.modules.len(), mat.width * mat.width);
    }
}
