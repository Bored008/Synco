use std::sync::Arc;

use eframe::egui::{
    self, pos2, vec2, Align, Align2, Color32, Layout, Rect, RichText, Rounding, Sense, Shape,
    Stroke, UiBuilder,
};

use crate::theme;

use super::widgets::{
    centered_neo_button, centered_pill_button, draw_header_icon_badge, draw_studio_card_shell,
    draw_styled_combo, HeaderIcon,
};
use super::{SyncoDesktopApp, CARD_HEADER_H};

impl SyncoDesktopApp {
    pub(super) fn draw_join_card(&mut self, ui: &mut egui::Ui, rect: Rect) {
        let listener_snap = self
            .listener
            .as_ref()
            .map(|e| e.subscribe().borrow().clone());
        let is_connected = listener_snap.is_some();

        let (hdr_rect, body_rect) = draw_studio_card_shell(
            ui.painter(),
            rect,
            theme::JOIN_MINT,
            theme::SURFACE,
            CARD_HEADER_H,
        );

        // Header Band
        let mut hdr = ui.new_child(UiBuilder::new().max_rect(hdr_rect.shrink2(vec2(16.0, 0.0))));
        hdr.set_clip_rect(hdr_rect);
        hdr.horizontal_centered(|ui| {
            draw_header_icon_badge(ui, HeaderIcon::Headphones);
            ui.add_space(4.0);
            let tx = ui.cursor().left();
            let cy = hdr_rect.center().y;
            ui.painter().text(
                pos2(tx, cy - 10.0),
                Align2::LEFT_CENTER,
                "LISTEN IN SYNC",
                theme::display_font(9.5),
                Color32::from_rgb(0x10, 0x45, 0x3A),
            );
            ui.painter().text(
                pos2(tx, cy + 5.5),
                Align2::LEFT_CENTER,
                "JOIN A ROOM",
                theme::display_font(17.5),
                theme::INK,
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                theme::draw_tilted_sticker(
                    ui,
                    if is_connected { "SYNC" } else { "NEW" },
                    theme::JOIN_LAVENDER,
                    -3.0,
                );
            });
        });

        // Body
        let content_rect = body_rect.shrink2(vec2(16.0, 14.0));
        let mut body = ui.new_child(UiBuilder::new().max_rect(content_rect));
        body.set_clip_rect(body_rect);
        body.spacing_mut().item_spacing = vec2(8.0, 10.0);

        // Connected status bar (when listening/connecting)
        if let Some(snap) = &listener_snap {
            let (st_rect, _) =
                body.allocate_exact_size(vec2(content_rect.width(), 38.0), Sense::hover());
            body.painter()
                .rect_filled(st_rect, Rounding::same(12.0), theme::SUBTLE);
            body.painter().rect_stroke(
                st_rect,
                Rounding::same(12.0),
                Stroke::new(1.0_f32, theme::HAIRLINE),
            );
            let mut st_ui =
                body.new_child(UiBuilder::new().max_rect(st_rect.shrink2(vec2(10.0, 0.0))));
            st_ui.horizontal_centered(|ui| {
                theme::draw_pill(
                    ui,
                    if snap.connected {
                        "Connected"
                    } else {
                        "Connecting"
                    },
                    if snap.connected {
                        theme::JOIN_MINT
                    } else {
                        theme::JOIN_LAVENDER
                    },
                    theme::INK,
                );
                theme::draw_pill(
                    ui,
                    if snap.synced {
                        "Clock Synced"
                    } else {
                        "Locking Clock"
                    },
                    theme::PURE_WHITE,
                    theme::INK,
                );
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    if snap.is_dj {
                        if centered_pill_button(
                            ui,
                            "Release DJ",
                            theme::STICKER_YELLOW,
                            theme::INK,
                            vec2(78.0, 24.0),
                        )
                        .clicked()
                        {
                            if let Some(engine) = &self.listener {
                                let rt = Arc::clone(&self.rt);
                                rt.block_on(engine.release_dj_role());
                            }
                        }
                    } else if centered_pill_button(
                        ui,
                        "Disconnect",
                        theme::HOST_CORAL_SOFT,
                        theme::INK,
                        vec2(82.0, 24.0),
                    )
                    .clicked()
                    {
                        self.stop_listener();
                    }
                });
            });
        }

        // Output Device dropdown
        body.label(
            RichText::new("OUTPUT DEVICE")
                .font(theme::display_font(10.0))
                .color(theme::MUTED_INK),
        );
        let selected_out = if self.config.preferred_output.is_empty() {
            "Default Speakers / Headphones (WASAPI)".to_string()
        } else {
            self.config.preferred_output.clone()
        };
        draw_styled_combo(
            &mut body,
            "listener_out_combo",
            content_rect.width(),
            &selected_out,
            |ui| {
                if ui
                    .selectable_value(
                        &mut self.config.preferred_output,
                        String::new(),
                        "Default Speakers / Headphones (WASAPI)",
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
                            &mut self.config.preferred_output,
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

        // Nearby Rooms (mDNS)
        body.label(
            RichText::new("NEARBY ROOMS (_SYNCO._TCP. MDNS)")
                .font(theme::display_font(10.0))
                .color(theme::MUTED_INK),
        );
        let btn_h = 44.0;
        let list_h = (content_rect.bottom() - body.cursor().top() - btn_h - 14.0).max(80.0);
        let (list_rect, _) =
            body.allocate_exact_size(vec2(content_rect.width(), list_h), Sense::hover());

        // Matched subtle beige container (same feel as MEMBERS in Host card)
        body.painter()
            .rect_filled(list_rect, Rounding::same(14.0), theme::SUBTLE);
        body.painter().rect_stroke(
            list_rect,
            Rounding::same(14.0),
            Stroke::new(1.0_f32, theme::HAIRLINE),
        );

        let list_inner = list_rect.shrink(10.0);
        let mut list_ui = body.new_child(UiBuilder::new().max_rect(list_inner));
        // Slight outward clip margin so 1.5px room card borders never clip!
        list_ui.set_clip_rect(list_inner.expand(3.0));

        let discovered_all = self
            .browser
            .as_ref()
            .map(|b| b.snapshot())
            .unwrap_or_default();
        let host_snap = self.host.as_ref().map(|e| e.subscribe().borrow().clone());
        let discovered: Vec<_> = discovered_all
            .into_iter()
            .filter(|h| !is_own_host(host_snap.as_ref(), &h.host, h.port, &h.display_name))
            .collect();
        let last_addr_is_self = if self.config.last_host_addr.is_empty() {
            false
        } else if let Some((lip, lport)) = super::parse_host_target(&self.config.last_host_addr) {
            is_own_host(host_snap.as_ref(), &lip.to_string(), lport, "")
        } else {
            false
        };
        if discovered.is_empty() {
            let mut y_off = 0.0;
            if !self.config.last_host_addr.is_empty()
                && !is_connected
                && host_snap.is_none()
                && !last_addr_is_self
            {
                let last_addr = self.config.last_host_addr.clone();
                let rrect = Rect::from_min_size(list_inner.min, vec2(list_inner.width(), 58.0));
                list_ui
                    .painter()
                    .rect_filled(rrect, Rounding::same(14.0), theme::PURE_WHITE);
                list_ui.painter().rect_stroke(
                    rrect,
                    Rounding::same(14.0),
                    Stroke::new(1.5_f32, theme::INK),
                );
                let c = pos2(rrect.left() + 28.0, rrect.center().y);
                list_ui
                    .painter()
                    .circle_filled(c, 16.0, theme::JOIN_LAVENDER);
                list_ui
                    .painter()
                    .circle_stroke(c, 16.0, Stroke::new(1.2_f32, theme::INK));
                list_ui.painter().add(Shape::convex_polygon(
                    vec![
                        pos2(c.x - 3.5, c.y - 5.5),
                        pos2(c.x + 5.5, c.y),
                        pos2(c.x - 3.5, c.y + 5.5),
                    ],
                    theme::INK,
                    Stroke::NONE,
                ));
                list_ui.painter().text(
                    pos2(rrect.left() + 54.0, rrect.center().y - 8.0),
                    Align2::LEFT_CENTER,
                    "Last Connected Room",
                    theme::display_font(13.5),
                    theme::INK,
                );
                list_ui.painter().text(
                    pos2(rrect.left() + 54.0, rrect.center().y + 10.0),
                    Align2::LEFT_CENTER,
                    &last_addr,
                    theme::mono_font(10.5),
                    theme::MUTED_INK,
                );
                let join_r = Rect::from_min_size(
                    pos2(rrect.right() - 74.0, rrect.center().y - 13.0),
                    vec2(62.0, 26.0),
                );
                if centered_neo_button(
                    &mut list_ui,
                    join_r,
                    "Join",
                    theme::PURE_WHITE,
                    theme::INK,
                    false,
                )
                .clicked()
                {
                    self.connect_listener(&last_addr);
                }
                y_off = 68.0;
            }
            let rem_h = (list_inner.height() - y_off).max(48.0);
            let empty_rect = Rect::from_min_size(
                pos2(list_inner.left(), list_inner.top() + y_off),
                vec2(list_inner.width(), rem_h),
            );
            let (empty_title, empty_sub) = if host_snap.is_some() {
                (
                    "You're hosting on this device.",
                    "Other phones and PCs hosting on this Wi-Fi will appear here.",
                )
            } else {
                (
                    "Listening for _synco._tcp rooms on your LAN…",
                    "Start hosting on a phone or PC on this Wi-Fi to appear here automatically.",
                )
            };
            list_ui.painter().text(
                pos2(empty_rect.center().x, empty_rect.center().y - 8.0),
                Align2::CENTER_CENTER,
                empty_title,
                theme::body_font(12.5),
                theme::INK,
            );
            list_ui.painter().text(
                pos2(empty_rect.center().x, empty_rect.center().y + 12.0),
                Align2::CENTER_CENTER,
                empty_sub,
                theme::body_font(11.5),
                theme::MUTED_INK,
            );
        } else {
            egui::ScrollArea::vertical()
                .id_salt("mdns_rooms_scroll")
                .auto_shrink([false, false])
                .show(&mut list_ui, |ui| {
                    let row_w = ui.available_width();
                    for host in discovered {
                        let target = format!("{}:{}", host.host, host.port);
                        let is_active = self.config.last_host_addr == target && is_connected;
                        let (alloc_rect, _) =
                            ui.allocate_exact_size(vec2(row_w, 60.0), Sense::hover());
                        let rrect = alloc_rect.shrink2(vec2(2.0, 2.0));
                        ui.painter()
                            .rect_filled(rrect, Rounding::same(14.0), theme::PURE_WHITE);
                        ui.painter().rect_stroke(
                            rrect,
                            Rounding::same(14.0),
                            Stroke::new(1.5_f32, theme::INK),
                        );
                        // Lavender play badge
                        let c = pos2(rrect.left() + 28.0, rrect.center().y);
                        ui.painter().circle_filled(c, 16.0, theme::JOIN_LAVENDER);
                        ui.painter()
                            .circle_stroke(c, 16.0, Stroke::new(1.2_f32, theme::INK));
                        ui.painter().add(Shape::convex_polygon(
                            vec![
                                pos2(c.x - 3.5, c.y - 5.5),
                                pos2(c.x + 5.5, c.y),
                                pos2(c.x - 3.5, c.y + 5.5),
                            ],
                            theme::INK,
                            Stroke::NONE,
                        ));
                        // Text
                        ui.painter().text(
                            pos2(rrect.left() + 54.0, rrect.center().y - 8.0),
                            Align2::LEFT_CENTER,
                            &host.display_name,
                            theme::display_font(13.5),
                            theme::INK,
                        );
                        ui.painter().text(
                            pos2(rrect.left() + 54.0, rrect.center().y + 10.0),
                            Align2::LEFT_CENTER,
                            format!("{}:{}", host.host, host.port),
                            theme::mono_font(10.5),
                            theme::MUTED_INK,
                        );
                        let btn_rect = Rect::from_min_size(
                            pos2(rrect.right() - 74.0, rrect.center().y - 13.0),
                            vec2(62.0, 26.0),
                        );
                        if is_active {
                            ui.painter().rect_filled(
                                btn_rect,
                                Rounding::same(999.0),
                                theme::JOIN_MINT,
                            );
                            ui.painter().rect_stroke(
                                btn_rect,
                                Rounding::same(999.0),
                                Stroke::new(1.2_f32, theme::INK),
                            );
                            ui.painter().text(
                                btn_rect.center(),
                                Align2::CENTER_CENTER,
                                "Active",
                                theme::display_font(11.0),
                                theme::INK,
                            );
                        } else if centered_neo_button(
                            ui,
                            btn_rect,
                            "Join",
                            theme::PURE_WHITE,
                            theme::INK,
                            false,
                        )
                        .clicked()
                        {
                            self.connect_listener(&target);
                        }
                        ui.add_space(8.0);
                    }
                });
        }

        // Bottom-anchored 2-button action row matching Figma 19:645
        let half_w = ((content_rect.width() - 10.0) * 0.5).floor();
        let left_btn = Rect::from_min_size(
            pos2(content_rect.left(), content_rect.bottom() - btn_h),
            vec2(half_w, btn_h),
        );
        let right_btn = Rect::from_min_size(
            pos2(left_btn.right() + 10.0, content_rect.bottom() - btn_h),
            vec2(content_rect.width() - half_w - 10.0, btn_h),
        );
        let primary_label = if is_connected {
            "DISCONNECT"
        } else if !self.config.last_host_addr.is_empty() {
            "REJOIN"
        } else {
            "CONNECT"
        };
        let primary_fill = if is_connected {
            theme::INK
        } else {
            theme::HOST_COBALT
        };
        if centered_neo_button(
            &mut body,
            left_btn,
            primary_label,
            primary_fill,
            Color32::WHITE,
            true,
        )
        .clicked()
        {
            if is_connected {
                self.stop_listener();
            } else {
                let target = if !self.config.last_host_addr.is_empty() {
                    self.config.last_host_addr.clone()
                } else {
                    self.join_input.clone()
                };
                if target.trim().is_empty() {
                    self.show_paste_modal = true;
                } else {
                    self.connect_listener(&target);
                }
            }
        }
        if centered_neo_button(
            &mut body,
            right_btn,
            "Paste synco:// link",
            theme::PURE_WHITE,
            theme::INK,
            false,
        )
        .clicked()
        {
            self.show_paste_modal = true;
        }
    }
}

fn is_own_host(
    host_snap: Option<&synco_net::HostSnapshot>,
    candidate_host: &str,
    candidate_port: u16,
    candidate_name: &str,
) -> bool {
    let Some(snap) = host_snap else {
        return false;
    };
    if !snap.running {
        return false;
    }
    let same_port = candidate_port == snap.control_port;
    if same_port && (candidate_host == snap.local_ip || candidate_host == "127.0.0.1") {
        return true;
    }
    if same_port
        && !candidate_name.is_empty()
        && candidate_name.eq_ignore_ascii_case(&snap.host_name)
    {
        return true;
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;
    use synco_net::HostSnapshot;

    #[test]
    fn filters_own_host_by_ip_port_or_name() {
        let snap = HostSnapshot {
            running: true,
            local_ip: "10.150.221.66".into(),
            control_port: 49152,
            host_name: "DESKTOP-1FFK105".into(),
            ..Default::default()
        };
        assert!(is_own_host(
            Some(&snap),
            "10.150.221.66",
            49152,
            "DESKTOP-1FFK105"
        ));
        assert!(is_own_host(Some(&snap), "127.0.0.1", 49152, "Other"));
        assert!(is_own_host(
            Some(&snap),
            "192.168.1.9",
            49152,
            "desktop-1ffk105"
        ));
        assert!(!is_own_host(
            Some(&snap),
            "10.150.221.245",
            49152,
            "Pixel-8"
        ));
        assert!(!is_own_host(None, "10.150.221.66", 49152, "DESKTOP-1FFK105"));
    }
}
