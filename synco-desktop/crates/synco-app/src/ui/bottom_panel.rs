use std::sync::Arc;

use eframe::egui::{
    self, pos2, vec2, Align, Align2, Layout, Rect, RichText, Rounding, Sense, Stroke, UiBuilder,
};
use synco_core::control_message::{is_host_source_id, MAX_EARBUD_OFFSET_MS, MIN_EARBUD_OFFSET_MS};
use synco_core::LatencyTelemetry;

use crate::theme;

use super::widgets::{centered_neo_button, draw_figma_latency_graph, neo_slider};
use super::{SyncoDesktopApp, CARD_GAP};

impl SyncoDesktopApp {
    pub(super) fn draw_bottom_strip(&mut self, ui: &mut egui::Ui, rect: Rect) {
        // Second vertical half:
        // Left 50%: single card stacking NOW SYNCING (top) + EARBUD LATENCY TRIM (bottom)
        // Right 50%: full-height LATENCY GRAPH card
        let col_w = ((rect.width() - CARD_GAP) * 0.5).floor();
        let left_card = Rect::from_min_size(rect.min, vec2(col_w, rect.height()));
        let right_card = Rect::from_min_size(
            pos2(rect.left() + col_w + CARD_GAP, rect.top()),
            vec2(rect.width() - col_w - CARD_GAP, rect.height()),
        );

        let p = ui.painter();
        let rounding = Rounding::same(20.0);

        // Draw both crisp Neo-brutalist card shells with hard 3px shadows
        for r in [left_card, right_card] {
            p.rect_filled(r.translate(vec2(3.0, 3.0)), rounding, theme::INK);
            p.rect_filled(r, rounding, theme::SURFACE);
            p.rect_stroke(r, rounding, Stroke::new(1.5_f32, theme::INK));
        }

        let host_snap = self.host.as_ref().map(|e| e.subscribe().borrow().clone());
        let listener_snap = self
            .listener
            .as_ref()
            .map(|e| e.subscribe().borrow().clone());
        let is_hosting = host_snap.is_some();
        let is_remote_dj = host_snap
            .as_ref()
            .map(|s| !is_host_source_id(&s.active_source_id))
            .unwrap_or(false);
        let is_synced = listener_snap.as_ref().map(|s| s.synced).unwrap_or(false);
        let is_active = is_hosting || listener_snap.as_ref().map(|s| s.connected).unwrap_or(false);
        let audio_level = if is_hosting {
            host_snap.as_ref().map(|s| s.audio_level).unwrap_or(0.0)
        } else {
            listener_snap.as_ref().map(|s| s.audio_level).unwrap_or(0.0)
        };

        // ── LEFT CARD: Stacked NOW SYNCING (top half) + EARBUD LATENCY TRIM (bottom half) ──
        let mid_y = (left_card.top() + left_card.height() * 0.52).round();
        p.line_segment(
            [
                pos2(left_card.left(), mid_y),
                pos2(left_card.right(), mid_y),
            ],
            Stroke::new(1.5_f32, theme::INK),
        );

        let top_inner = Rect::from_min_max(
            pos2(left_card.left() + 18.0, left_card.top() + 14.0),
            pos2(left_card.right() - 18.0, mid_y - 12.0),
        );
        let mut u1 = ui.new_child(UiBuilder::new().max_rect(top_inner));
        u1.set_clip_rect(top_inner.expand(4.0));
        u1.horizontal(|ui| {
            ui.vertical(|ui| {
                ui.spacing_mut().item_spacing = vec2(0.0, 2.0);
                ui.label(
                    RichText::new(if is_hosting {
                        "BROADCASTING"
                    } else {
                        "NOW SYNCING"
                    })
                    .font(theme::display_font(10.0))
                    .color(theme::HOST_COBALT),
                );
                ui.label(
                    RichText::new("48 kHz · Opus 128k")
                        .font(theme::display_font(16.0))
                        .color(theme::INK),
                );
            });
            ui.with_layout(Layout::right_to_left(Align::TOP), |ui| {
                let (lbl, bg) = if is_synced || is_hosting {
                    ("Locked", theme::JOIN_MINT)
                } else if is_active {
                    ("Syncing", theme::JOIN_LAVENDER)
                } else {
                    ("Standby", theme::SUBTLE)
                };
                theme::draw_pill(ui, lbl, bg, theme::INK);
            });
        });

        // Waveform visualizer driven by real RMS audio level (subtle idle state when silent)
        let wave_y = (top_inner.top() + 44.0 + top_inner.bottom() - 26.0) * 0.5;
        let bars = 28usize;
        let bar_spacing = (top_inner.width() * 0.72 / bars as f32).clamp(6.0, 12.0);
        let wave_start = top_inner.left();
        let t = ui.input(|i| i.time) as f32;
        let scaled_level = (audio_level * 4.0).clamp(0.0, 1.0);
        let has_signal = is_active && scaled_level > 0.02;
        for i in 0..bars {
            let phase = i as f32 * 0.52;
            let amp = if has_signal {
                let shape = 0.45
                    + 0.55
                        * ((t * 5.2 + phase).sin().abs() * 0.7
                            + (t * 2.7 + phase * 1.4).cos().abs() * 0.3);
                (scaled_level * shape).clamp(0.12, 1.0)
            } else {
                0.10 + 0.08 * (phase.sin().abs())
            };
            let h = 6.0 + amp * 28.0;
            let x = wave_start + i as f32 * bar_spacing;
            let br = Rect::from_center_size(pos2(x + 2.5, wave_y), vec2(4.5, h));
            u1.painter().rect_filled(
                br,
                Rounding::same(2.5),
                if has_signal {
                    theme::HOST_COBALT
                } else {
                    theme::HAIRLINE
                },
            );
        }

        // Volume slider row
        let vol_y = top_inner.bottom() - 12.0;
        u1.painter().text(
            pos2(top_inner.left(), vol_y),
            Align2::LEFT_CENTER,
            if is_hosting { "LOCAL VOL" } else { "VOLUME" },
            theme::display_font(10.0),
            theme::MUTED_INK,
        );
        let vol_range = if is_hosting { 0.0..=1.0 } else { 0.0..=1.5 };
        let vol_val = if is_hosting {
            &mut self.global_gain_ui
        } else {
            &mut self.local_gain_ui
        };
        let s_rect = Rect::from_min_size(
            pos2(top_inner.left() + 62.0, vol_y - 10.0),
            vec2((top_inner.width() - 110.0).max(60.0), 20.0),
        );
        if neo_slider(&mut u1, s_rect, vol_val, vol_range) {
            let v = *vol_val;
            if is_hosting {
                if let Some(engine) = &self.host {
                    let rt = Arc::clone(&self.rt);
                    rt.block_on(engine.set_global_gain(v as f64));
                }
            } else if let Some(engine) = &self.listener {
                engine.set_local_gain(v);
            }
        }
        let vol_pct = format!("{}%", (*vol_val * 100.0).round() as i32);
        u1.painter().text(
            pos2(top_inner.right(), vol_y),
            Align2::RIGHT_CENTER,
            vol_pct,
            theme::mono_font(11.5),
            theme::INK,
        );

        // Bottom half of left card: EARBUD LATENCY TRIM
        let bot_inner = Rect::from_min_max(
            pos2(left_card.left() + 18.0, mid_y + 14.0),
            pos2(left_card.right() - 18.0, left_card.bottom() - 14.0),
        );
        let mut u3 = ui.new_child(UiBuilder::new().max_rect(bot_inner));
        u3.set_clip_rect(bot_inner.expand(4.0));
        u3.horizontal(|ui| {
            ui.label(
                RichText::new("EARBUD LATENCY TRIM")
                    .font(theme::display_font(10.5))
                    .color(theme::INK),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                theme::draw_pill(
                    ui,
                    &format!("{} ms", self.offset_ms_ui),
                    theme::STICKER_YELLOW,
                    theme::INK,
                );
            });
        });

        let trim_y = bot_inner.center().y + 4.0;
        u3.painter().text(
            pos2(bot_inner.left(), trim_y),
            Align2::LEFT_CENTER,
            "-500",
            theme::mono_font(11.0),
            theme::MUTED_INK,
        );
        u3.painter().text(
            pos2(bot_inner.right(), trim_y),
            Align2::RIGHT_CENTER,
            "+500",
            theme::mono_font(11.0),
            theme::MUTED_INK,
        );
        let mut offset_f32 = self.offset_ms_ui as f32;
        let ts_rect = Rect::from_min_size(
            pos2(bot_inner.left() + 44.0, trim_y - 10.0),
            vec2((bot_inner.width() - 88.0).max(60.0), 20.0),
        );
        if neo_slider(
            &mut u3,
            ts_rect,
            &mut offset_f32,
            MIN_EARBUD_OFFSET_MS as f32..=MAX_EARBUD_OFFSET_MS as f32,
        ) {
            self.set_offset_ms(offset_f32.round() as i32);
        }

        let btn_y = bot_inner.bottom() - 28.0;
        let minus_r = Rect::from_min_size(pos2(bot_inner.left(), btn_y), vec2(78.0, 28.0));
        let reset_r =
            Rect::from_center_size(pos2(bot_inner.center().x, btn_y + 14.0), vec2(60.0, 26.0));
        let plus_r = Rect::from_min_size(pos2(bot_inner.right() - 78.0, btn_y), vec2(78.0, 28.0));
        if centered_neo_button(
            &mut u3,
            minus_r,
            "-50 ms",
            theme::PURE_WHITE,
            theme::INK,
            false,
        )
        .clicked()
        {
            self.set_offset_ms(self.offset_ms_ui - 50);
        }
        let reset_resp = u3.interact(reset_r, u3.id().with("trim_reset"), Sense::click());
        u3.painter().text(
            reset_r.center(),
            Align2::CENTER_CENTER,
            "Reset",
            theme::display_font(12.0),
            if reset_resp.hovered() {
                theme::INK
            } else {
                theme::MUTED_INK
            },
        );
        if reset_resp.clicked() {
            self.set_offset_ms(0);
        }
        if centered_neo_button(
            &mut u3,
            plus_r,
            "+50 ms",
            theme::PURE_WHITE,
            theme::INK,
            false,
        )
        .clicked()
        {
            self.set_offset_ms(self.offset_ms_ui + 50);
        }

        // ── RIGHT CARD: FULL-HEIGHT LATENCY GRAPH ──
        let telemetry: LatencyTelemetry = if is_hosting {
            host_snap
                .as_ref()
                .map(|s| s.latency.clone())
                .unwrap_or_default()
        } else {
            listener_snap
                .as_ref()
                .map(|s| s.latency.clone())
                .unwrap_or_default()
        };
        let has_samples = !telemetry.samples_ms.is_empty();
        let quality = telemetry.quality_label();
        let quality_bg = match quality {
            "Smooth" => theme::JOIN_MINT,
            "Good" => theme::STICKER_YELLOW,
            "Unstable" => theme::HOST_CORAL,
            _ => theme::SUBTLE,
        };
        let title = if is_hosting {
            if is_remote_dj {
                "DJ PACKET JITTER"
            } else {
                "STREAM JITTER"
            }
        } else {
            "LATENCY GRAPH"
        };
        let caption = if is_hosting {
            if is_remote_dj {
                "Arrival variation of the DJ's audio packets. Lower and flatter is better."
            } else {
                "Host audio frame timing jitter across your loopback capture stream."
            }
        } else {
            "Network round-trip delay between host and this PC (lower is better)."
        };
        let current_text = if has_samples {
            format!("{:.1} ms", telemetry.current_ms)
        } else {
            "--".to_string()
        };
        let min_text = if has_samples {
            format!("{:.1} ms", telemetry.min_ms())
        } else {
            "--".to_string()
        };
        let avg_text = if has_samples {
            format!("{:.1} ms", telemetry.avg_ms())
        } else {
            "--".to_string()
        };
        let max_text = if has_samples {
            format!("{:.1} ms", telemetry.max_ms())
        } else {
            "--".to_string()
        };
        let jitter_text = if telemetry.samples_ms.len() >= 2 {
            format!("±{:.1} ms", telemetry.jitter_ms())
        } else {
            "--".to_string()
        };

        let graph_inner = right_card.shrink2(vec2(18.0, 16.0));
        let mut u2 = ui.new_child(UiBuilder::new().max_rect(graph_inner));
        u2.set_clip_rect(right_card);
        u2.horizontal(|ui| {
            ui.spacing_mut().item_spacing = vec2(8.0, 0.0);
            ui.label(
                RichText::new(title)
                    .font(theme::display_font(12.0))
                    .color(theme::INK),
            );
            theme::draw_pill(ui, quality, quality_bg, theme::INK);
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                theme::draw_pill(ui, &current_text, theme::HOST_COBALT_SOFT, theme::INK);
            });
        });
        let cap_y = graph_inner.top() + 33.0;
        u2.painter().text(
            pos2(graph_inner.left(), cap_y),
            Align2::LEFT_CENTER,
            caption,
            theme::body_font(10.5),
            theme::MUTED_INK,
        );

        let show_drift = telemetry.is_locked && !is_hosting;
        let div_gap = 12.0;
        let stats_h = if show_drift { 54.0 } else { 32.0 };
        let plot_top = cap_y + 15.0;
        let plot_bottom = (graph_inner.bottom() - stats_h - div_gap).max(plot_top + 60.0);
        let plot_rect = Rect::from_min_max(
            pos2(graph_inner.left(), plot_top),
            pos2(graph_inner.right(), plot_bottom),
        );
        draw_figma_latency_graph(u2.painter(), plot_rect, &telemetry.samples_ms);

        // Bottom Min / Avg / Max / Jitter summary row
        let div_y = plot_bottom + div_gap;
        u2.painter().line_segment(
            [
                pos2(graph_inner.left(), div_y),
                pos2(graph_inner.right(), div_y),
            ],
            Stroke::new(1.0_f32, theme::HAIRLINE),
        );
        let stats_bottom = if show_drift {
            div_y + 34.0
        } else {
            graph_inner.bottom()
        };
        let row_y = (div_y + stats_bottom) * 0.5 + 2.0;
        let col_count = 4.0_f32;
        let stat_w = graph_inner.width() / col_count;
        for (i, (lbl, val)) in [
            ("Min", min_text),
            ("Avg", avg_text),
            ("Max", max_text),
            ("Jitter", jitter_text),
        ]
        .into_iter()
        .enumerate()
        {
            let x = graph_inner.left() + i as f32 * stat_w;
            if i > 0 {
                u2.painter().line_segment(
                    [pos2(x, row_y - 11.0), pos2(x, row_y + 11.0)],
                    Stroke::new(1.0_f32, theme::HAIRLINE),
                );
            }
            let tx = x + if i == 0 { 0.0 } else { 10.0 };
            u2.painter().text(
                pos2(tx, row_y - 6.0),
                Align2::LEFT_CENTER,
                lbl,
                theme::display_font(9.5),
                theme::MUTED_INK,
            );
            u2.painter().text(
                pos2(tx, row_y + 8.0),
                Align2::LEFT_CENTER,
                val,
                theme::mono_font(11.5),
                theme::INK,
            );
        }
        if show_drift {
            let drift_y = graph_inner.bottom() - 7.0;
            u2.painter().text(
                pos2(graph_inner.left(), drift_y),
                Align2::LEFT_CENTER,
                "Sync drift",
                theme::display_font(9.5),
                theme::MUTED_INK,
            );
            u2.painter().text(
                pos2(graph_inner.right(), drift_y),
                Align2::RIGHT_CENTER,
                format!("{:+.1} ppm", telemetry.drift_us_per_sec),
                theme::mono_font(10.5),
                theme::INK,
            );
        }
    }
}
