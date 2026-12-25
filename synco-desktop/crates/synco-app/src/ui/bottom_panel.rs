use std::sync::Arc;

use eframe::egui::{
    self, pos2, vec2, Align, Align2, Layout, Rect, RichText, Rounding, Sense, Stroke, UiBuilder,
};
use synco_core::control_message::{MAX_EARBUD_OFFSET_MS, MIN_EARBUD_OFFSET_MS};

use crate::theme;

use super::widgets::{
    centered_neo_button, draw_figma_latency_graph, draw_mini_stat_pill, neo_slider,
};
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

        let listener_snap = self
            .listener
            .as_ref()
            .map(|e| e.subscribe().borrow().clone());
        let is_hosting = self.host.is_some();
        let is_synced = listener_snap.as_ref().map(|s| s.synced).unwrap_or(false);
        let is_active = is_hosting || listener_snap.as_ref().map(|s| s.connected).unwrap_or(false);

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

        // Waveform visualizer (centered cleanly between header and volume)
        let wave_y = (top_inner.top() + 44.0 + top_inner.bottom() - 26.0) * 0.5;
        let bars = 28usize;
        let bar_spacing = (top_inner.width() * 0.72 / bars as f32).clamp(6.0, 12.0);
        let wave_start = top_inner.left();
        let t = ui.input(|i| i.time) as f32;
        for i in 0..bars {
            let phase = i as f32 * 0.52;
            let amp = if is_active {
                0.35 + 0.65
                    * ((t * 5.2 + phase).sin().abs() * 0.7
                        + (t * 2.7 + phase * 1.4).cos().abs() * 0.3)
            } else {
                0.28 + 0.24 * (phase.sin().abs())
            };
            let h = 8.0 + amp * 26.0;
            let x = wave_start + i as f32 * bar_spacing;
            let br = Rect::from_center_size(pos2(x + 2.5, wave_y), vec2(4.5, h));
            u1.painter().rect_filled(
                br,
                Rounding::same(2.5),
                if is_active {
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
            "VOLUME",
            theme::display_font(10.0),
            theme::MUTED_INK,
        );
        let vol_val = if is_hosting {
            &mut self.global_gain_ui
        } else {
            &mut self.local_gain_ui
        };
        let vol_pct = format!("{}%", (*vol_val * 100.0).round() as i32);
        let s_rect = Rect::from_min_size(
            pos2(top_inner.left() + 62.0, vol_y - 10.0),
            vec2((top_inner.width() - 110.0).max(60.0), 20.0),
        );
        if neo_slider(&mut u1, s_rect, vol_val, 0.0..=1.5) {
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
        let history: Vec<f32> = listener_snap
            .as_ref()
            .map(|s| s.jitter_history.clone())
            .unwrap_or_default();
        let current_jitter = listener_snap.as_ref().map(|s| s.jitter_ms).unwrap_or(0.0);
        let (min_ms, avg_ms, max_ms) = if history.is_empty() {
            (0.0, 0.0, 0.0)
        } else {
            let min = history.iter().copied().fold(f32::INFINITY, f32::min);
            let max = history.iter().copied().fold(0.0f32, f32::max);
            let avg = history.iter().sum::<f32>() / history.len() as f32;
            (min, avg, max)
        };

        let graph_inner = right_card.shrink2(vec2(18.0, 14.0));
        let mut u2 = ui.new_child(UiBuilder::new().max_rect(graph_inner));
        // Generous clip expansion so Standby pill & graph outer 1.5px stroke NEVER clip!
        u2.set_clip_rect(right_card);
        u2.horizontal(|ui| {
            ui.label(
                RichText::new("LATENCY GRAPH")
                    .font(theme::display_font(11.0))
                    .color(theme::INK),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.spacing_mut().item_spacing = vec2(6.0, 0.0);
                let j_text = if history.is_empty() {
                    "Standby".to_string()
                } else {
                    format!("Jitter {current_jitter:.1}ms")
                };
                draw_mini_stat_pill(ui, &j_text);
                if !history.is_empty() {
                    draw_mini_stat_pill(ui, &format!("Max {max_ms:.0}ms"));
                    draw_mini_stat_pill(ui, &format!("Avg {avg_ms:.0}ms"));
                    draw_mini_stat_pill(ui, &format!("Min {min_ms:.0}ms"));
                }
            });
        });
        let plot_rect = Rect::from_min_max(
            pos2(graph_inner.left(), graph_inner.top() + 30.0),
            graph_inner.max,
        );
        draw_figma_latency_graph(u2.painter(), plot_rect, &history);
    }
}
