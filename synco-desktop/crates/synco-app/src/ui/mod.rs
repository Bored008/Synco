mod bottom_panel;
mod header;
mod host_card;
mod join_card;
mod modals;
mod widgets;

use std::net::IpAddr;
use std::sync::Arc;
use std::time::{Duration, Instant};

use eframe::egui::{
    self, pos2, vec2, Align, Frame, Layout, Rect, RichText, Rounding, Stroke, UiBuilder,
};
use synco_audio::{list_output_devices, AudioDeviceInfo};
use synco_core::control_message::{MAX_EARBUD_OFFSET_MS, MIN_EARBUD_OFFSET_MS};
use synco_core::wire_protocol::CONTROL_PORT;
use synco_core::RoomLink;
use synco_net::{
    generate_qr_matrix, HostConfig, HostEngine, ListenerConfig, ListenerEngine, MdnsBrowser,
    QrMatrix,
};

use crate::config::AppConfig;
use crate::theme;
use crate::updater::{spawn_update_check, DesktopUpdateInfo};

use widgets::centered_pill_button;

pub(super) const OUTER_PAD: f32 = 20.0;
pub(super) const CARD_GAP: f32 = 16.0;
pub(super) const HEADER_H: f32 = 60.0;
pub(super) const CARD_HEADER_H: f32 = 54.0;
pub(super) const CARD_RADIUS: f32 = 18.0;

pub struct SyncoDesktopApp {
    rt: Arc<tokio::runtime::Runtime>,
    config: AppConfig,
    devices: Vec<AudioDeviceInfo>,
    browser: Option<MdnsBrowser>,
    host: Option<Arc<HostEngine>>,
    host_qr: Option<QrMatrix>,
    qr_hidden: bool,
    listener: Option<Arc<ListenerEngine>>,
    join_input: String,
    show_paste_modal: bool,
    status_error: Option<String>,
    copied_until: Option<Instant>,
    show_profile: bool,
    update_rx: Option<std::sync::mpsc::Receiver<Option<DesktopUpdateInfo>>>,
    update_download_rx: Option<std::sync::mpsc::Receiver<Result<std::path::PathBuf, String>>>,
    update_downloading: bool,
    update_error: Option<String>,
    available_update: Option<DesktopUpdateInfo>,
    global_gain_ui: f32,
    local_gain_ui: f32,
    offset_ms_ui: i32,
}

impl SyncoDesktopApp {
    pub fn new(cc: &eframe::CreationContext<'_>, rt: Arc<tokio::runtime::Runtime>) -> Self {
        theme::install(&cc.egui_ctx);

        let config = AppConfig::load();
        let join_input = config.last_host_addr.clone();
        let offset_ms_ui = config.earbud_offset_ms;
        let browser = MdnsBrowser::start().ok();
        let devices = list_output_devices();

        Self {
            rt,
            config,
            devices,
            browser,
            host: None,
            host_qr: None,
            qr_hidden: false,
            listener: None,
            join_input,
            show_paste_modal: false,
            status_error: None,
            copied_until: None,
            show_profile: false,
            update_rx: Some(spawn_update_check()),
            update_download_rx: None,
            update_downloading: false,
            update_error: None,
            available_update: None,
            global_gain_ui: 1.0,
            local_gain_ui: 1.0,
            offset_ms_ui,
        }
    }

    fn start_host(&mut self) {
        self.stop_listener();
        self.status_error = None;
        let cfg = HostConfig {
            host_name: self.config.display_name.clone(),
            host_avatar_id: self.config.avatar_id,
            loopback_device: non_empty(&self.config.preferred_loopback),
            monitor_device: non_empty(&self.config.preferred_output),
            ..Default::default()
        };
        let rt = Arc::clone(&self.rt);
        match rt.block_on(HostEngine::start(cfg)) {
            Ok(engine) => {
                self.host_qr = generate_qr_matrix(engine.room_uri()).ok();
                self.qr_hidden = false;
                self.global_gain_ui = engine.subscribe().borrow().global_gain as f32;
                self.host = Some(engine);
            }
            Err(e) => {
                self.status_error = Some(format!("Could not start host: {e}"));
            }
        }
    }

    fn stop_host(&mut self) {
        if let Some(engine) = self.host.take() {
            let rt = Arc::clone(&self.rt);
            rt.block_on(engine.stop());
        }
        self.host_qr = None;
        self.qr_hidden = false;
    }

    fn connect_listener(&mut self, raw: &str) {
        self.stop_host();
        self.status_error = None;
        let Some((ip, port)) = parse_host_target(raw) else {
            self.status_error = Some("Enter a valid IP, IP:port, or synco:// link".into());
            return;
        };
        let mut cfg = ListenerConfig::new(ip, self.config.display_name.clone());
        cfg.control_port = port;
        cfg.avatar_id = self.config.avatar_id;
        cfg.earbud_offset_ms = self.offset_ms_ui;
        cfg.output_device = non_empty(&self.config.preferred_output);
        cfg.dj_loopback_device = non_empty(&self.config.preferred_loopback);

        let rt = Arc::clone(&self.rt);
        match rt.block_on(ListenerEngine::start(cfg)) {
            Ok(engine) => {
                self.config.last_host_addr = format!("{ip}:{port}");
                self.config.save();
                self.join_input = self.config.last_host_addr.clone();
                self.local_gain_ui = 1.0;
                self.show_paste_modal = false;
                self.listener = Some(engine);
            }
            Err(e) => {
                self.status_error = Some(format!("Could not connect: {e}"));
            }
        }
    }

    fn stop_listener(&mut self) {
        if let Some(engine) = self.listener.take() {
            let rt = Arc::clone(&self.rt);
            rt.block_on(engine.stop());
        }
    }

    fn set_offset_ms(&mut self, val: i32) {
        let clamped = val.clamp(MIN_EARBUD_OFFSET_MS, MAX_EARBUD_OFFSET_MS);
        self.offset_ms_ui = clamped;
        self.config.earbud_offset_ms = clamped;
        self.config.save();
        if let Some(engine) = &self.listener {
            let rt = Arc::clone(&self.rt);
            rt.block_on(engine.set_earbud_offset_ms(clamped));
        }
    }
}

impl eframe::App for SyncoDesktopApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        if let Some(rx) = &self.update_rx {
            if let Ok(result) = rx.try_recv() {
                self.available_update = result;
                self.update_rx = None;
            }
        }
        if let Some(rx) = &self.update_download_rx {
            if let Ok(result) = rx.try_recv() {
                self.update_download_rx = None;
                self.update_downloading = false;
                match result {
                    Ok(staged) => match crate::updater::apply_update_and_relaunch(&staged) {
                        Ok(()) => {
                            self.stop_host();
                            self.stop_listener();
                            ctx.send_viewport_cmd(egui::ViewportCommand::Close);
                        }
                        Err(e) => {
                            self.update_error = Some(e);
                        }
                    },
                    Err(e) => {
                        self.update_error = Some(e);
                    }
                }
            }
        }
        let has_live = self.host.is_some() || self.listener.is_some();
        ctx.request_repaint_after(Duration::from_millis(if has_live { 120 } else { 400 }));

        egui::CentralPanel::default()
            .frame(Frame::none().fill(theme::CANVAS))
            .show(ctx, |ui| {
                let full = ui.max_rect();

                // Ambient soft corner blobs matching Figma 19:645
                let bg_painter = ui.painter();
                bg_painter.circle_filled(
                    pos2(full.right() - 70.0, full.top() + 18.0),
                    118.0,
                    theme::HOST_CORAL_SOFT,
                );
                bg_painter.circle_filled(
                    pos2(full.left() + 42.0, full.bottom() - 28.0),
                    126.0,
                    theme::JOIN_MINT_SOFT,
                );

                // Compute exact deterministic layout regions (fills 100% of window height!)
                let inner = Rect::from_min_max(
                    pos2(full.left() + OUTER_PAD, full.top() + 14.0),
                    pos2(full.right() - OUTER_PAD, full.bottom() - 16.0),
                );
                let header_rect = Rect::from_min_size(inner.min, vec2(inner.width(), HEADER_H));
                let error_offset = if self.status_error.is_some() {
                    44.0
                } else {
                    0.0
                };
                let body_top = header_rect.bottom() + 12.0 + error_offset;
                let body_h = (inner.bottom() - body_top).max(460.0);
                let split_h = ((body_h - CARD_GAP) * 0.56).floor().max(260.0);
                let strip_top = body_top + split_h + CARD_GAP;
                let strip_rect = Rect::from_min_max(
                    pos2(inner.left(), strip_top),
                    pos2(inner.right(), inner.bottom()),
                );
                let col_w = ((inner.width() - CARD_GAP) * 0.5).floor();
                let host_rect =
                    Rect::from_min_size(pos2(inner.left(), body_top), vec2(col_w, split_h));
                let join_rect = Rect::from_min_size(
                    pos2(inner.left() + col_w + CARD_GAP, body_top),
                    vec2(inner.width() - col_w - CARD_GAP, split_h),
                );

                // Top header bar
                self.draw_header(ui, header_rect);

                // Optional inline error bar
                if let Some(err) = self.status_error.clone() {
                    let err_rect = Rect::from_min_size(
                        pos2(inner.left(), header_rect.bottom() + 6.0),
                        vec2(inner.width(), 32.0),
                    );
                    ui.painter().rect_filled(
                        err_rect,
                        Rounding::same(10.0),
                        theme::HOST_CORAL_SOFT,
                    );
                    ui.painter().rect_stroke(
                        err_rect,
                        Rounding::same(10.0),
                        Stroke::new(1.5_f32, theme::DANGER_RED),
                    );
                    let mut child =
                        ui.new_child(UiBuilder::new().max_rect(err_rect.shrink2(vec2(12.0, 0.0))));
                    child.horizontal_centered(|ui| {
                        ui.label(
                            RichText::new(err)
                                .font(theme::body_font(12.0))
                                .color(theme::INK)
                                .strong(),
                        );
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            if centered_pill_button(
                                ui,
                                "Dismiss",
                                theme::PURE_WHITE,
                                theme::INK,
                                vec2(68.0, 22.0),
                            )
                            .clicked()
                            {
                                self.status_error = None;
                            }
                        });
                    });
                }

                // Equal-height Split Cards (strictly clipped to their rects)
                self.draw_host_card(ui, host_rect);
                self.draw_join_card(ui, join_rect);

                // Bottom full-width anchor strip (strictly clipped to strip_rect)
                self.draw_bottom_strip(ui, strip_rect);

                // Optional modal overlays
                if self.show_profile {
                    self.draw_profile_modal(ctx);
                }
                if self.show_paste_modal {
                    self.draw_paste_link_modal(ctx);
                }
                if self.available_update.is_some() {
                    self.draw_update_modal(ctx);
                }
            });
    }

    fn on_exit(&mut self, _gl: Option<&eframe::glow::Context>) {
        self.stop_host();
        self.stop_listener();
        if let Some(b) = self.browser.take() {
            b.stop();
        }
        self.config.save();
    }
}

fn non_empty(s: &str) -> Option<String> {
    if s.trim().is_empty() {
        None
    } else {
        Some(s.to_string())
    }
}

fn parse_host_target(raw: &str) -> Option<(IpAddr, u16)> {
    let trimmed = raw.trim();
    if trimmed.starts_with("synco://") {
        let link = RoomLink::parse(trimmed).ok()?;
        let ip: IpAddr = link.host.parse().ok()?;
        return Some((ip, link.port));
    }
    if let Ok(addr) = trimmed.parse::<std::net::SocketAddr>() {
        return Some((addr.ip(), addr.port()));
    }
    let ip: IpAddr = trimmed.parse().ok()?;
    Some((ip, CONTROL_PORT))
}
