use eframe::egui::{
    self, pos2, vec2, Align, Align2, Color32, Layout, Pos2, Rect, RichText, Rounding, Sense, Shape,
    Stroke, UiBuilder, Vec2,
};
use synco_net::QrMatrix;

use crate::theme;

use super::CARD_RADIUS;

pub(super) enum HeaderIcon {
    Broadcast,
    Headphones,
}

pub(super) fn draw_studio_card_shell(
    painter: &egui::Painter,
    rect: Rect,
    header_bg: Color32,
    body_bg: Color32,
    header_h: f32,
) -> (Rect, Rect) {
    let card_round = Rounding::same(CARD_RADIUS);
    let hdr_round = Rounding {
        nw: CARD_RADIUS,
        ne: CARD_RADIUS,
        sw: 0.0,
        se: 0.0,
    };
    let hdr_rect = Rect::from_min_size(rect.min, vec2(rect.width(), header_h));
    let body_rect = Rect::from_min_max(pos2(rect.left(), hdr_rect.bottom()), rect.max);

    painter.rect_filled(rect.translate(vec2(3.0, 3.0)), card_round, theme::INK);
    painter.rect_filled(rect, card_round, body_bg);
    painter.rect_filled(hdr_rect, hdr_round, header_bg);
    painter.line_segment(
        [
            pos2(rect.left(), hdr_rect.bottom()),
            pos2(rect.right(), hdr_rect.bottom()),
        ],
        Stroke::new(1.5_f32, theme::INK),
    );
    painter.rect_stroke(rect, card_round, Stroke::new(1.5_f32, theme::INK));

    (hdr_rect, body_rect)
}

pub(super) fn draw_header_icon_badge(ui: &mut egui::Ui, icon: HeaderIcon) {
    let (r, _) = ui.allocate_exact_size(vec2(34.0, 34.0), Sense::hover());
    let p = ui.painter();
    p.rect_filled(r, Rounding::same(10.0), theme::PURE_WHITE);
    p.rect_stroke(r, Rounding::same(10.0), Stroke::new(1.5_f32, theme::INK));
    let c = r.center();
    match icon {
        HeaderIcon::Broadcast => {
            p.circle_filled(c, 2.5, theme::INK);
            for rad in [5.5_f32, 9.0_f32] {
                for sign in [-1.0_f32, 1.0_f32] {
                    let pts: Vec<Pos2> = (-2..=2)
                        .map(|k| {
                            let a = k as f32 * 0.35;
                            pos2(c.x + sign * a.cos() * rad, c.y + a.sin() * rad)
                        })
                        .collect();
                    p.add(Shape::line(pts, Stroke::new(1.5_f32, theme::INK)));
                }
            }
        }
        HeaderIcon::Headphones => {
            let arc: Vec<Pos2> = (0..=10)
                .map(|k| {
                    let a = std::f32::consts::PI + (k as f32 / 10.0) * std::f32::consts::PI;
                    pos2(c.x + a.cos() * 7.5, c.y + a.sin() * 7.5 + 1.0)
                })
                .collect();
            p.add(Shape::line(arc, Stroke::new(1.8_f32, theme::INK)));
            p.rect_filled(
                Rect::from_center_size(pos2(c.x - 7.5, c.y + 4.0), vec2(4.0, 7.5)),
                Rounding::same(2.0),
                theme::INK,
            );
            p.rect_filled(
                Rect::from_center_size(pos2(c.x + 7.5, c.y + 4.0), vec2(4.0, 7.5)),
                Rounding::same(2.0),
                theme::INK,
            );
        }
    }
}

pub(super) fn draw_refresh_icon(
    painter: &egui::Painter,
    center: Pos2,
    radius: f32,
    color: Color32,
) {
    let start_angle = -0.35_f32;
    let sweep = std::f32::consts::TAU * 0.78;
    let steps = 20usize;
    let pts: Vec<Pos2> = (0..=steps)
        .map(|i| {
            let a = start_angle + (i as f32 / steps as f32) * sweep;
            pos2(center.x + a.cos() * radius, center.y + a.sin() * radius)
        })
        .collect();
    painter.add(Shape::line(pts, Stroke::new(1.8_f32, color)));

    // Arrowhead aligned to clockwise tangent at start_angle
    let tip = pos2(
        center.x + start_angle.cos() * radius,
        center.y + start_angle.sin() * radius,
    );
    let tx = -start_angle.sin();
    let ty = start_angle.cos();
    let nx = start_angle.cos();
    let ny = start_angle.sin();
    let head = vec![
        pos2(tip.x + tx * 2.2, tip.y + ty * 2.2),
        pos2(tip.x - tx * 3.6 + nx * 3.2, tip.y - ty * 3.6 + ny * 3.2),
        pos2(tip.x - tx * 3.6 - nx * 3.2, tip.y - ty * 3.6 - ny * 3.2),
    ];
    painter.add(Shape::convex_polygon(head, color, Stroke::NONE));
}

pub(super) fn draw_compact_pill(ui: &mut egui::Ui, label: &str, bg: Color32, text_color: Color32) {
    let galley =
        ui.painter()
            .layout_no_wrap(label.to_string(), theme::display_font(10.5), text_color);
    let size = vec2(galley.size().x + 18.0, 22.0);
    let (rect, _) = ui.allocate_exact_size(size, Sense::hover());
    let rounding = Rounding::same(999.0);
    let p = ui.painter();
    p.rect_filled(rect, rounding, bg);
    p.rect_stroke(rect, rounding, Stroke::new(1.2_f32, theme::INK));
    p.text(
        rect.center(),
        Align2::CENTER_CENTER,
        label,
        theme::display_font(10.5),
        text_color,
    );
}

pub(super) fn draw_styled_combo(
    ui: &mut egui::Ui,
    id_salt: &str,
    width: f32,
    selected: &str,
    contents: impl FnOnce(&mut egui::Ui),
) {
    ui.scope(|ui| {
        ui.visuals_mut().widgets.inactive.bg_fill = theme::PURE_WHITE;
        ui.visuals_mut().widgets.inactive.rounding = Rounding::same(12.0);
        ui.visuals_mut().widgets.hovered.rounding = Rounding::same(12.0);
        ui.visuals_mut().widgets.active.rounding = Rounding::same(12.0);
        ui.spacing_mut().button_padding = vec2(12.0, 8.0);
        egui::ComboBox::from_id_salt(id_salt)
            .selected_text(
                RichText::new(selected)
                    .font(theme::body_font(13.0))
                    .color(theme::INK),
            )
            .width(width)
            .show_ui(ui, contents);
    });
}

pub(super) fn centered_neo_button(
    ui: &mut egui::Ui,
    rect: Rect,
    label: &str,
    fill: Color32,
    text_color: Color32,
    shadow: bool,
) -> egui::Response {
    let id = ui
        .id()
        .with(("neo_btn", label, rect.min.x as i32, rect.min.y as i32));
    let resp = ui.interact(rect, id, Sense::click());
    let rounding = Rounding::same(999.0);
    let draw_rect = if resp.is_pointer_button_down_on() {
        rect.translate(vec2(1.0, 1.0))
    } else {
        rect
    };
    let bg = if resp.hovered() && fill == theme::PURE_WHITE {
        theme::SUBTLE
    } else {
        fill
    };
    let p = ui.painter();
    if shadow && !resp.is_pointer_button_down_on() {
        p.rect_filled(draw_rect.translate(vec2(2.0, 2.0)), rounding, theme::INK);
    }
    p.rect_filled(draw_rect, rounding, bg);
    p.rect_stroke(draw_rect, rounding, Stroke::new(1.5_f32, theme::INK));
    p.text(
        draw_rect.center(),
        Align2::CENTER_CENTER,
        label,
        theme::display_font(if rect.height() >= 36.0 { 13.0 } else { 11.0 }),
        text_color,
    );
    resp
}

pub(super) fn centered_pill_button(
    ui: &mut egui::Ui,
    label: &str,
    fill: Color32,
    text_color: Color32,
    size: Vec2,
) -> egui::Response {
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let rounding = Rounding::same(999.0);
    let p = ui.painter();
    p.rect_filled(rect, rounding, fill);
    p.rect_stroke(rect, rounding, Stroke::new(1.2_f32, theme::INK));
    p.text(
        rect.center(),
        Align2::CENTER_CENTER,
        label,
        theme::display_font(10.5),
        text_color,
    );
    resp
}

/// Custom rounded Cobalt-filled slider with crisp white knob & zero overlap.
pub(super) fn neo_slider(
    ui: &mut egui::Ui,
    rect: Rect,
    value: &mut f32,
    range: std::ops::RangeInclusive<f32>,
) -> bool {
    let id = ui
        .id()
        .with(("neo_slider", rect.min.x as i32, rect.min.y as i32));
    let resp = ui.interact(rect, id, Sense::click_and_drag());
    let min = *range.start();
    let max = *range.end();
    let mut changed = false;
    if (resp.clicked() || resp.dragged()) && rect.width() > 0.0 {
        if let Some(pos) = resp.interact_pointer_pos() {
            let t = ((pos.x - rect.left()) / rect.width()).clamp(0.0, 1.0);
            let new_val = min + t * (max - min);
            if (new_val - *value).abs() > f32::EPSILON {
                *value = new_val;
                changed = true;
            }
        }
    }

    let t = ((*value - min) / (max - min)).clamp(0.0, 1.0);
    let track_h = 8.0;
    let track = Rect::from_center_size(rect.center(), vec2(rect.width(), track_h));
    let p = ui.painter();
    p.rect_filled(track, Rounding::same(4.0), theme::SUBTLE);
    p.rect_stroke(track, Rounding::same(4.0), Stroke::new(1.2_f32, theme::INK));

    let fill_w = (track.width() * t).max(0.0);
    if fill_w > 2.0 {
        let fill = Rect::from_min_size(track.min, vec2(fill_w, track_h));
        p.rect_filled(fill, Rounding::same(4.0), theme::HOST_COBALT);
    }

    let knob_x = track.left() + track.width() * t;
    let knob_c = pos2(knob_x, track.center().y);
    p.circle_filled(knob_c, 7.5, theme::PURE_WHITE);
    p.circle_stroke(knob_c, 7.5, Stroke::new(1.6_f32, theme::INK));
    changed
}

pub(super) fn draw_avatar_at(
    painter: &egui::Painter,
    center: Pos2,
    radius: f32,
    name: &str,
    avatar_id: u32,
) {
    let color = theme::AVATAR_COLORS[avatar_id as usize % theme::AVATAR_COLORS.len()];
    painter.circle_filled(center, radius, color);
    painter.circle_stroke(center, radius, Stroke::new(1.3_f32, theme::INK));
    let initials: String = name
        .chars()
        .filter(|c| c.is_alphanumeric())
        .take(2)
        .collect::<String>()
        .to_uppercase();
    let txt = if initials.is_empty() {
        "S".into()
    } else {
        initials
    };
    painter.text(
        center,
        Align2::CENTER_CENTER,
        txt,
        theme::display_font(radius * 0.85),
        theme::INK,
    );
}

pub(super) fn draw_member_row_frame(
    ui: &mut egui::Ui,
    row_w: f32,
    name: &str,
    avatar_id: u32,
    right_actions: impl FnOnce(&mut egui::Ui),
) {
    let (rrect, _) = ui.allocate_exact_size(vec2(row_w, 38.0), Sense::hover());
    ui.painter()
        .rect_filled(rrect, Rounding::same(12.0), theme::PURE_WHITE);
    ui.painter().rect_stroke(
        rrect,
        Rounding::same(12.0),
        Stroke::new(1.2_f32, theme::INK),
    );
    let av_c = pos2(rrect.left() + 20.0, rrect.center().y);
    draw_avatar_at(ui.painter(), av_c, 11.5, name, avatar_id);
    ui.painter().text(
        pos2(rrect.left() + 38.0, rrect.center().y),
        Align2::LEFT_CENTER,
        name,
        theme::display_font(12.0),
        theme::INK,
    );
    let mut act_ui = ui.new_child(UiBuilder::new().max_rect(rrect.shrink2(vec2(10.0, 0.0))));
    act_ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
        ui.spacing_mut().item_spacing = vec2(6.0, 0.0);
        right_actions(ui);
    });
}

pub(super) fn draw_qr_in_rect(painter: &egui::Painter, qr: &QrMatrix, rect: Rect) {
    let quiet = 1usize;
    let total = qr.width + quiet * 2;
    let cell = (rect.width().min(rect.height()) / total as f32).max(1.0);
    let side = cell * total as f32;
    let origin = pos2(rect.center().x - side * 0.5, rect.center().y - side * 0.5);
    for y in 0..qr.width {
        for x in 0..qr.width {
            if qr.modules[y * qr.width + x] {
                let min = pos2(
                    origin.x + (x + quiet) as f32 * cell,
                    origin.y + (y + quiet) as f32 * cell,
                );
                painter.rect_filled(
                    Rect::from_min_size(min, vec2(cell + 0.25, cell + 0.25)),
                    Rounding::ZERO,
                    theme::INK,
                );
            }
        }
    }
}

/// Renders a blurred, unscannable preview of the QR code behind a frosted veil.
pub(super) fn draw_blurred_qr_in_rect(painter: &egui::Painter, qr: &QrMatrix, rect: Rect) {
    let quiet = 1usize;
    let total = qr.width + quiet * 2;
    let cell = (rect.width().min(rect.height()) / total as f32).max(1.0);
    let side = cell * total as f32;
    let origin = pos2(rect.center().x - side * 0.5, rect.center().y - side * 0.5);
    let soft = Color32::from_rgba_unmultiplied(0x1B, 0x1F, 0x27, 46);
    for y in 0..qr.width {
        for x in 0..qr.width {
            if qr.modules[y * qr.width + x] {
                let c = pos2(
                    origin.x + (x + quiet) as f32 * cell + cell * 0.5,
                    origin.y + (y + quiet) as f32 * cell + cell * 0.5,
                );
                painter.circle_filled(c, cell * 1.15, soft);
            }
        }
    }
    painter.rect_filled(
        rect,
        Rounding::same(8.0),
        Color32::from_rgba_unmultiplied(0xFF, 0xFF, 0xFF, 155),
    );
}

/// Vector eye icon. When `slashed` is true, renders a diagonal line across the eye (eye-off).
pub(super) fn draw_eye_icon(
    painter: &egui::Painter,
    center: Pos2,
    radius: f32,
    slashed: bool,
    color: Color32,
) {
    let w = radius * 1.25;
    let h = radius * 0.72;
    let steps = 10usize;
    let mut upper = Vec::with_capacity(steps + 1);
    let mut lower = Vec::with_capacity(steps + 1);
    for i in 0..=steps {
        let t = i as f32 / steps as f32;
        let x = center.x - w + t * (2.0 * w);
        let arc = (t * std::f32::consts::PI).sin();
        upper.push(pos2(x, center.y - arc * h));
        lower.push(pos2(x, center.y + arc * h));
    }
    painter.add(Shape::line(upper, Stroke::new(1.5_f32, color)));
    painter.add(Shape::line(lower, Stroke::new(1.5_f32, color)));
    painter.circle_filled(center, radius * 0.34, color);

    if slashed {
        let p1 = pos2(center.x - w * 0.85, center.y + h * 0.95);
        let p2 = pos2(center.x + w * 0.85, center.y - h * 0.95);
        painter.line_segment([p1, p2], Stroke::new(3.2_f32, theme::PURE_WHITE));
        painter.line_segment([p1, p2], Stroke::new(1.6_f32, color));
    }
}

pub(super) fn draw_figma_latency_graph(painter: &egui::Painter, rect: Rect, history: &[f32]) {
    painter.rect_filled(rect, Rounding::same(14.0), theme::PURE_WHITE);
    painter.rect_stroke(rect, Rounding::same(14.0), Stroke::new(1.5_f32, theme::INK));

    let y_axis_w = 34.0;
    let pad_right = 14.0;
    let pad_top = 14.0;
    let pad_bottom = 26.0;
    let plot = Rect::from_min_max(
        pos2(rect.left() + y_axis_w + 6.0, rect.top() + pad_top),
        pos2(rect.right() - pad_right, rect.bottom() - pad_bottom),
    );
    if plot.width() < 16.0 || plot.height() < 16.0 {
        return;
    }

    let raw_max = history.iter().copied().fold(0.0f32, f32::max);
    let y_max_int = if history.is_empty() {
        40
    } else {
        (((raw_max * 1.25).max(26.0).ceil() as i32) + 1) / 2 * 2
    };
    let y_max = y_max_int as f32;
    let y_mid_int = y_max_int / 2;

    // Horizontal dashed gridlines & Y-axis numeric labels
    let grid_color = Color32::from_rgba_unmultiplied(0x1B, 0x1F, 0x27, 36);
    for (frac, label) in [
        (0.0_f32, format!("{y_max_int}")),
        (0.5_f32, format!("{y_mid_int}")),
        (1.0_f32, "0 ms".to_string()),
    ] {
        let gy = plot.top() + frac * plot.height();
        let mut x = plot.left();
        while x < plot.right() {
            let x2 = (x + 5.0).min(plot.right());
            painter.line_segment([pos2(x, gy), pos2(x2, gy)], Stroke::new(1.0_f32, grid_color));
            x += 10.0;
        }
        painter.text(
            pos2(plot.left() - 6.0, gy),
            Align2::RIGHT_CENTER,
            label,
            theme::mono_font(9.0),
            theme::MUTED_INK,
        );
    }

    // Dashed green ideal target reference line (20 ms)
    let ideal_ms = 20.0_f32;
    if ideal_ms <= y_max {
        let target_y = plot.bottom() - (ideal_ms / y_max).clamp(0.0, 1.0) * plot.height();
        let mut x = plot.left();
        while x < plot.right() {
            let x2 = (x + 6.0).min(plot.right());
            painter.line_segment(
                [pos2(x, target_y), pos2(x2, target_y)],
                Stroke::new(1.3_f32, theme::SUCCESS_GREEN),
            );
            x += 10.0;
        }
        painter.text(
            pos2(plot.right(), (target_y - 8.0).max(plot.top() + 5.0)),
            Align2::RIGHT_CENTER,
            "20 ms Ideal",
            theme::display_font(8.5),
            theme::SUCCESS_GREEN,
        );
    }

    // Waveform curve with soft fill + live point marker
    if history.is_empty() {
        let y = plot.center().y;
        painter.line_segment(
            [pos2(plot.left(), y), pos2(plot.right(), y)],
            Stroke::new(
                1.8_f32,
                Color32::from_rgba_unmultiplied(0x2D, 0x55, 0xD6, 85),
            ),
        );
    } else {
        let pts: Vec<Pos2> = if history.len() == 1 {
            let y = plot.bottom() - (history[0] / y_max).clamp(0.0, 1.0) * plot.height();
            vec![pos2(plot.left(), y), pos2(plot.right(), y)]
        } else {
            history
                .iter()
                .enumerate()
                .map(|(i, &ms)| {
                    let t = i as f32 / (history.len() - 1) as f32;
                    pos2(
                        plot.left() + t * plot.width(),
                        plot.bottom() - (ms / y_max).clamp(0.0, 1.0) * plot.height(),
                    )
                })
                .collect()
        };

        // Per-segment area fill hugs the curve cleanly (avoids convex_polygon artifacts)
        let fill_color = Color32::from_rgba_unmultiplied(0x2D, 0x55, 0xD6, 30);
        for w in pts.windows(2) {
            painter.add(Shape::convex_polygon(
                vec![
                    w[0],
                    w[1],
                    pos2(w[1].x, plot.bottom()),
                    pos2(w[0].x, plot.bottom()),
                ],
                fill_color,
                Stroke::NONE,
            ));
        }

        painter.add(Shape::line(
            pts.clone(),
            Stroke::new(2.2_f32, theme::HOST_COBALT),
        ));

        if let Some(&last) = pts.last() {
            painter.circle_filled(
                last,
                6.5,
                Color32::from_rgba_unmultiplied(0x2D, 0x55, 0xD6, 52),
            );
            painter.circle_filled(last, 4.2, theme::PURE_WHITE);
            painter.circle_filled(last, 2.8, theme::HOST_COBALT);
        }
    }

    // X-axis footer labels
    painter.text(
        pos2(plot.left(), rect.bottom() - 10.0),
        Align2::LEFT_CENTER,
        "Older",
        theme::mono_font(9.0),
        theme::MUTED_INK,
    );
    painter.text(
        pos2(plot.center().x, rect.bottom() - 10.0),
        Align2::CENTER_CENTER,
        format!("{} samples", history.len()),
        theme::mono_font(9.0),
        theme::MUTED_INK,
    );
    painter.text(
        pos2(plot.right(), rect.bottom() - 10.0),
        Align2::RIGHT_CENTER,
        "Now",
        theme::mono_font(9.0),
        theme::MUTED_INK,
    );
}

pub(super) fn truncate_text_to_width(
    painter: &egui::Painter,
    text: &str,
    font: egui::FontId,
    color: Color32,
    max_w: f32,
) -> String {
    if painter
        .layout_no_wrap(text.to_string(), font.clone(), color)
        .size()
        .x
        <= max_w
    {
        return text.to_string();
    }
    let mut s = text.to_string();
    while s.len() > 4 {
        s.pop();
        let candidate = format!("{s}…");
        if painter
            .layout_no_wrap(candidate.clone(), font.clone(), color)
            .size()
            .x
            <= max_w
        {
            return candidate;
        }
    }
    s
}
