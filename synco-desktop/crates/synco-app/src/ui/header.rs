use eframe::egui::{
    self, pos2, vec2, Align, Align2, Layout, Rect, RichText, Rounding, Sense, Stroke, UiBuilder,
};
use synco_audio::list_output_devices;

use crate::assets;
use crate::theme;

use super::widgets::{draw_avatar_at, draw_refresh_icon};
use super::SyncoDesktopApp;

impl SyncoDesktopApp {
    pub(super) fn draw_header(&mut self, ui: &mut egui::Ui, rect: Rect) {
        let mut child = ui.new_child(UiBuilder::new().max_rect(rect));
        child.horizontal_centered(|ui| {
            // Logo + Brand Block
            assets::draw_synco_logo(ui, 36.0);
            ui.add_space(6.0);
            ui.vertical(|ui| {
                ui.spacing_mut().item_spacing = vec2(6.0, 0.0);
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new("SYNCO")
                            .font(theme::display_font(25.0))
                            .color(theme::INK),
                    );
                    ui.add_space(2.0);
                    theme::draw_tilted_sticker(ui, "DESKTOP", theme::INK, -3.0);
                    let (badge, bg) = if self.host.is_some() {
                        ("LIVE", theme::HOST_CORAL)
                    } else if let Some(l) = &self.listener {
                        let s = l.subscribe().borrow().clone();
                        if s.is_dj {
                            ("DJ LIVE", theme::STICKER_YELLOW)
                        } else if s.connected {
                            ("SYNCED", theme::JOIN_MINT)
                        } else {
                            ("SYNCING", theme::JOIN_LAVENDER)
                        }
                    } else {
                        ("LOCAL", theme::JOIN_MINT)
                    };
                    theme::draw_tilted_sticker(ui, badge, bg, 3.0);
                });
                ui.label(
                    RichText::new("Unified Split Studio · PC & Android LAN Audio Sync")
                        .font(theme::body_font(12.0))
                        .color(theme::MUTED_INK),
                );
            });

            // Right Controls: Circular Refresh button + Profile Pill
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.spacing_mut().item_spacing = vec2(10.0, 0.0);

                // Profile Pill
                let display_name = if self.config.display_name.chars().count() > 16 {
                    format!(
                        "{}…",
                        self.config
                            .display_name
                            .chars()
                            .take(15)
                            .collect::<String>()
                    )
                } else {
                    self.config.display_name.clone()
                };
                let prof_galley = ui.painter().layout_no_wrap(
                    display_name.clone(),
                    theme::display_font(12.5),
                    theme::INK,
                );
                let pill_w = 28.0 + 8.0 + prof_galley.size().x + 22.0;
                let (pill_rect, pill_resp) =
                    ui.allocate_exact_size(vec2(pill_w.max(96.0), 38.0), Sense::click());
                let pill_bg = if pill_resp.hovered() {
                    theme::SUBTLE
                } else {
                    theme::SURFACE
                };
                ui.painter()
                    .rect_filled(pill_rect, Rounding::same(999.0), pill_bg);
                ui.painter().rect_stroke(
                    pill_rect,
                    Rounding::same(999.0),
                    Stroke::new(1.5_f32, theme::INK),
                );
                let av_center = pos2(pill_rect.left() + 19.0, pill_rect.center().y);
                draw_avatar_at(
                    ui.painter(),
                    av_center,
                    12.5,
                    &self.config.display_name,
                    self.config.avatar_id,
                );
                ui.painter().text(
                    pos2(pill_rect.left() + 38.0, pill_rect.center().y),
                    Align2::LEFT_CENTER,
                    display_name,
                    theme::display_font(12.5),
                    theme::INK,
                );
                if pill_resp.clicked() {
                    self.show_profile = !self.show_profile;
                }

                // Circular Refresh Devices button
                let (ref_rect, ref_resp) = ui.allocate_exact_size(vec2(38.0, 38.0), Sense::click());
                let ref_bg = if ref_resp.hovered() {
                    theme::SUBTLE
                } else {
                    theme::SURFACE
                };
                ui.painter().circle_filled(ref_rect.center(), 18.0, ref_bg);
                ui.painter().circle_stroke(
                    ref_rect.center(),
                    18.0,
                    Stroke::new(1.5_f32, theme::INK),
                );
                draw_refresh_icon(ui.painter(), ref_rect.center(), 8.0, theme::INK);
                if ref_resp.on_hover_text("Refresh audio devices").clicked() {
                    self.devices = list_output_devices();
                }
            });
        });
    }
}
