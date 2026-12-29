use std::sync::Arc;
use std::time::{Duration, Instant};

use eframe::egui::{
    self, pos2, vec2, Align, Align2, Color32, Layout, Rect, RichText, Rounding, Sense, Stroke,
    UiBuilder,
};
use synco_core::control_message::is_host_source_id;

use crate::theme;

use super::widgets::{
    centered_neo_button, centered_pill_button, draw_blurred_qr_in_rect, draw_compact_pill,
    draw_eye_icon, draw_header_icon_badge, draw_member_row_frame, draw_qr_in_rect,
    draw_studio_card_shell, draw_styled_combo, truncate_text_to_width, HeaderIcon,
};
use super::{SyncoDesktopApp, CARD_HEADER_H};

impl SyncoDesktopApp {
    pub(super) fn draw_host_card(&mut self, ui: &mut egui::Ui, rect: Rect) {
        let host_snap = self.host.as_ref().map(|e| e.subscribe().borrow().clone());
        let is_live = host_snap.is_some();

        let (hdr_rect, body_rect) = draw_studio_card_shell(
            ui.painter(),
            rect,
            theme::HOST_CORAL,
            theme::SURFACE,
            CARD_HEADER_H,
        );

        // Header Band
        let mut hdr = ui.new_child(UiBuilder::new().max_rect(hdr_rect.shrink2(vec2(16.0, 0.0))));
        hdr.set_clip_rect(hdr_rect);
        hdr.horizontal_centered(|ui| {
            draw_header_icon_badge(ui, HeaderIcon::Broadcast);
            ui.add_space(4.0);
            let tx = ui.cursor().left();
            let cy = hdr_rect.center().y;
            ui.painter().text(
                pos2(tx, cy - 10.0),
                Align2::LEFT_CENTER,
                "BROADCAST",
                theme::display_font(9.5),
                Color32::from_rgb(0x4A, 0x16, 0x10),
            );
            ui.painter().text(
                pos2(tx, cy + 5.5),
                Align2::LEFT_CENTER,
                "HOST A ROOM",
                theme::display_font(17.5),
                theme::INK,
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                theme::draw_tilted_sticker(
                    ui,
                    if is_live { "LIVE" } else { "READY" },
                    if is_live {
                        theme::STICKER_YELLOW
                    } else {
                        theme::PURE_WHITE
                    },
                    3.0,
                );
            });
        });

        // Body
        let content_rect = body_rect.shrink2(vec2(16.0, 14.0));
        let mut body = ui.new_child(UiBuilder::new().max_rect(content_rect));
        body.set_clip_rect(body_rect);
        body.spacing_mut().item_spacing = vec2(8.0, 10.0);

        let selected_label = if self.config.preferred_loopback.is_empty() {
            "System Loopback — Default Output (WASAPI)".to_string()
        } else {
            self.config.preferred_loopback.clone()
        };

        if !is_live {
            // Loopback Source dropdown (full width when idle)
            body.label(
                RichText::new("LOOPBACK SOURCE")
                    .font(theme::display_font(10.0))
                    .color(theme::MUTED_INK),
            );
            let combo_w = content_rect.width();
            draw_styled_combo(
                &mut body,
                "host_loopback_combo",
                combo_w,
                &selected_label,
                |ui| {
                    if ui
                        .selectable_value(
                            &mut self.config.preferred_loopback,
                            String::new(),
                            "System Loopback — Default Output (WASAPI)",
                        )
                        .changed()
                    {
                        self.config.save();
                    }
                    for dev in &self.devices {
                        let label = if dev.is_default {
                            format!("{} (Default)", dev.name)
                        } else {
                            dev.name.clone()
                        };
                        if ui
                            .selectable_value(
                                &mut self.config.preferred_loopback,
                                dev.name.clone(),
                                label,
                            )
                            .changed()
                        {
                            self.config.save();
                        }
                    }
                },
            );

            // Idle readiness box filling nicely so Host card is balanced with Join card
            let btn_h = 44.0;
            let remaining = (content_rect.bottom() - body.cursor().top() - btn_h - 16.0).max(96.0);
            let (preview_rect, _) =
                body.allocate_exact_size(vec2(content_rect.width(), remaining), Sense::hover());
            body.painter()
                .rect_filled(preview_rect, Rounding::same(14.0), theme::SUBTLE);
            body.painter().rect_stroke(
                preview_rect,
                Rounding::same(14.0),
                Stroke::new(1.0_f32, theme::HAIRLINE),
            );
            let mut prev_ui = body.new_child(UiBuilder::new().max_rect(preview_rect.shrink(16.0)));
            prev_ui.vertical(|ui| {
                ui.horizontal(|ui| {
                    theme::draw_pill(ui, "LAN Ready", theme::JOIN_MINT, theme::INK);
                    theme::draw_pill(ui, "48 kHz · Opus 128k", theme::PURE_WHITE, theme::INK);
                });
                ui.add_space(10.0);
                ui.label(
                    RichText::new("Share your PC audio in sync over Wi-Fi.")
                        .font(theme::display_font(15.0))
                        .color(theme::INK),
                );
                ui.add_space(4.0);
                ui.label(
                    RichText::new(
                        "Captures Spotify, YouTube, or any system sound. Starting a room creates a scannable QR pass and advertises automatically over _synco._tcp.",
                    )
                    .font(theme::body_font(12.5))
                    .color(theme::MUTED_INK),
                );
            });

            body.add_space(4.0);
            let btn_rect = Rect::from_min_size(
                pos2(content_rect.left(), content_rect.bottom() - btn_h),
                vec2(content_rect.width(), btn_h),
            );
            if centered_neo_button(
                &mut body,
                btn_rect,
                "START HOSTING",
                theme::HOST_CORAL,
                theme::INK,
                true,
            )
            .clicked()
            {
                self.start_host();
            }
            return;
        }

        // LIVE HOSTING STATE: QR (with eye toggle) | LOOPBACK SOURCE + URI/Copy + END ROOM, then MEMBERS
        let snap = host_snap.unwrap();
        let top_h = 138.0;
        let (row_rect, _) =
            body.allocate_exact_size(vec2(content_rect.width(), top_h), Sense::hover());
        let qr_side = top_h;
        let qr_box = Rect::from_min_size(row_rect.min, vec2(qr_side, qr_side));
        body.painter()
            .rect_filled(qr_box, Rounding::same(14.0), theme::PURE_WHITE);
        body.painter().rect_stroke(
            qr_box,
            Rounding::same(14.0),
            Stroke::new(1.5_f32, theme::INK),
        );
        if let Some(qr) = &self.host_qr {
            let qr_inner = qr_box.shrink(10.0);
            if self.qr_hidden {
                draw_blurred_qr_in_rect(body.painter(), qr, qr_inner);
            } else {
                draw_qr_in_rect(body.painter(), qr, qr_inner);
            }
        }

        // Small eye toggle icon at top-right corner of the QR box
        let eye_size = 24.0;
        let eye_rect = Rect::from_min_size(
            pos2(qr_box.right() - eye_size - 6.0, qr_box.top() + 6.0),
            vec2(eye_size, eye_size),
        );
        let eye_resp = body.interact(
            eye_rect,
            body.id().with("host_qr_eye_toggle"),
            Sense::click(),
        );
        body.painter().circle_filled(
            eye_rect.center(),
            eye_size * 0.5,
            if eye_resp.hovered() {
                theme::SUBTLE
            } else {
                theme::PURE_WHITE
            },
        );
        body.painter().circle_stroke(
            eye_rect.center(),
            eye_size * 0.5,
            Stroke::new(1.2_f32, theme::INK),
        );
        // Slashed eye when QR is clear/visible; open eye when QR is blurred
        draw_eye_icon(
            body.painter(),
            eye_rect.center(),
            6.5,
            !self.qr_hidden,
            theme::INK,
        );
        if eye_resp.clicked() {
            self.qr_hidden = !self.qr_hidden;
        }
        eye_resp.on_hover_text(if self.qr_hidden {
            "Show QR code"
        } else {
            "Blur QR code"
        });

        // Right column beside QR: LOOPBACK SOURCE + URI/Copy + END ROOM (no local volume)
        let rx = qr_box.right() + 14.0;
        let rw = (row_rect.right() - rx).max(120.0);
        let right_col = Rect::from_min_size(pos2(rx, row_rect.top()), vec2(rw, top_h));
        let mut right_ui = body.new_child(UiBuilder::new().max_rect(right_col));
        right_ui.spacing_mut().item_spacing = vec2(0.0, 6.0);
        right_ui.label(
            RichText::new("LOOPBACK SOURCE")
                .font(theme::display_font(9.5))
                .color(theme::MUTED_INK),
        );
        draw_styled_combo(
            &mut right_ui,
            "host_loopback_combo_live",
            rw,
            &selected_label,
            |ui| {
                if ui
                    .selectable_value(
                        &mut self.config.preferred_loopback,
                        String::new(),
                        "System Loopback — Default Output (WASAPI)",
                    )
                    .changed()
                {
                    self.config.save();
                }
                for dev in &self.devices {
                    let label = if dev.is_default {
                        format!("{} (Default)", dev.name)
                    } else {
                        dev.name.clone()
                    };
                    if ui
                        .selectable_value(
                            &mut self.config.preferred_loopback,
                            dev.name.clone(),
                            label,
                        )
                        .changed()
                    {
                        self.config.save();
                    }
                }
            },
        );

        // URI bar with embedded Copy pill
        let uri_rect = Rect::from_min_size(pos2(rx, right_col.top() + 56.0), vec2(rw, 34.0));
        body.painter()
            .rect_filled(uri_rect, Rounding::same(17.0), theme::SUBTLE);
        body.painter().rect_stroke(
            uri_rect,
            Rounding::same(17.0),
            Stroke::new(1.2_f32, theme::INK),
        );
        let copy_w = 56.0;
        let copied = self
            .copied_until
            .map(|t| Instant::now() < t)
            .unwrap_or(false);
        let text_max_w = (rw - copy_w - 22.0).max(40.0);
        let uri_clipped = truncate_text_to_width(
            body.painter(),
            &snap.room_uri,
            theme::mono_font(11.0),
            theme::INK,
            text_max_w,
        );
        body.painter().text(
            pos2(uri_rect.left() + 12.0, uri_rect.center().y),
            Align2::LEFT_CENTER,
            uri_clipped,
            theme::mono_font(11.0),
            theme::INK,
        );
        let copy_rect = Rect::from_min_size(
            pos2(uri_rect.right() - copy_w - 4.0, uri_rect.top() + 4.0),
            vec2(copy_w, uri_rect.height() - 8.0),
        );
        if centered_neo_button(
            &mut body,
            copy_rect,
            if copied { "Copied" } else { "Copy" },
            if copied {
                theme::JOIN_MINT
            } else {
                theme::PURE_WHITE
            },
            theme::INK,
            false,
        )
        .clicked()
        {
            ui.ctx().copy_text(snap.room_uri.clone());
            self.copied_until = Some(Instant::now() + Duration::from_secs(2));
        }

        // END ROOM button
        let end_rect = Rect::from_min_size(pos2(rx, uri_rect.bottom() + 8.0), vec2(rw, 38.0));
        if centered_neo_button(
            &mut body,
            end_rect,
            "END ROOM",
            theme::HOST_CORAL,
            theme::INK,
            true,
        )
        .clicked()
        {
            self.stop_host();
            return;
        }

        // MEMBERS container filling remaining height cleanly
        let mem_top = if let Some(err) = &snap.capture_error {
            let err_r = Rect::from_min_size(
                pos2(content_rect.left(), row_rect.bottom() + 8.0),
                vec2(content_rect.width(), 26.0),
            );
            body.painter()
                .rect_filled(err_r, Rounding::same(8.0), theme::HOST_CORAL_SOFT);
            body.painter().rect_stroke(
                err_r,
                Rounding::same(8.0),
                Stroke::new(1.2_f32, theme::DANGER_RED),
            );
            let clipped = truncate_text_to_width(
                body.painter(),
                err,
                theme::body_font(10.5),
                theme::INK,
                err_r.width() - 16.0,
            );
            body.painter().text(
                pos2(err_r.left() + 8.0, err_r.center().y),
                Align2::LEFT_CENTER,
                clipped,
                theme::body_font(10.5),
                theme::INK,
            );
            err_r.bottom() + 8.0
        } else {
            row_rect.bottom() + 12.0
        };
        let mem_h = (content_rect.bottom() - mem_top).max(70.0);
        let mem_rect = Rect::from_min_size(
            pos2(content_rect.left(), mem_top),
            vec2(content_rect.width(), mem_h),
        );
        body.painter()
            .rect_filled(mem_rect, Rounding::same(14.0), theme::SUBTLE);
        body.painter().rect_stroke(
            mem_rect,
            Rounding::same(14.0),
            Stroke::new(1.0_f32, theme::HAIRLINE),
        );

        let mut mem_ui = body.new_child(UiBuilder::new().max_rect(mem_rect.shrink(12.0)));
        mem_ui.set_clip_rect(mem_rect);
        mem_ui.horizontal(|ui| {
            ui.label(
                RichText::new("MEMBERS")
                    .font(theme::display_font(10.0))
                    .color(theme::INK),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                theme::draw_pill(
                    ui,
                    &format!("{} in room", snap.clients.len() + 1),
                    theme::PURE_WHITE,
                    theme::INK,
                );
            });
        });
        mem_ui.add_space(6.0);
        egui::ScrollArea::vertical()
            .id_salt("host_members_scroll")
            .auto_shrink([false, false])
            .show(&mut mem_ui, |ui| {
                let row_w = ui.available_width();
                // Host row
                draw_member_row_frame(ui, row_w, &snap.host_name, self.config.avatar_id, |ui| {
                    if is_host_source_id(&snap.active_source_id) {
                        draw_compact_pill(ui, "HOST", theme::STICKER_YELLOW, theme::INK);
                    } else if centered_pill_button(
                        ui,
                        "Take DJ",
                        theme::STICKER_YELLOW,
                        theme::INK,
                        vec2(60.0, 22.0),
                    )
                    .clicked()
                    {
                        if let Some(engine) = &self.host {
                            let rt = Arc::clone(&self.rt);
                            rt.block_on(engine.set_active_source(String::new()));
                        }
                    }
                });
                ui.add_space(6.0);
                for client in &snap.clients {
                    let is_dj = snap.active_source_id == client.client_id;
                    let cid = client.client_id.clone();
                    draw_member_row_frame(ui, row_w, &client.device_name, client.avatar_id, |ui| {
                        if centered_pill_button(
                            ui,
                            "Kick",
                            theme::HOST_CORAL_SOFT,
                            theme::INK,
                            vec2(46.0, 22.0),
                        )
                        .clicked()
                        {
                            if let Some(engine) = &self.host {
                                let rt = Arc::clone(&self.rt);
                                rt.block_on(engine.kick_client(&cid));
                            }
                        }
                        if is_dj {
                            draw_compact_pill(ui, "DJ", theme::STICKER_YELLOW, theme::INK);
                        } else if centered_pill_button(
                            ui,
                            "Make DJ",
                            theme::STICKER_YELLOW,
                            theme::INK,
                            vec2(62.0, 22.0),
                        )
                        .clicked()
                        {
                            if let Some(engine) = &self.host {
                                let rt = Arc::clone(&self.rt);
                                rt.block_on(engine.set_active_source(cid.clone()));
                            }
                        }
                    });
                    ui.add_space(6.0);
                }
            });
    }
}
