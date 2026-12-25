use std::f32::consts::FRAC_PI_2;

use eframe::egui::{
    self,
    epaint::{self, TextShape},
    pos2, vec2, Color32, Context, FontData, FontDefinitions, FontFamily, FontId, Frame, Margin,
    Pos2, Rect, RichText, Rounding, Sense, Shape, Stroke, Ui, Vec2, Visuals,
};

// ── Core Neutrals & Surfaces (DESIGN.md & Option B HTML) ──────────────────────
pub const CANVAS: Color32 = Color32::from_rgb(0xF6, 0xF3, 0xEA); // #F6F3EA warm paper
pub const SURFACE: Color32 = Color32::from_rgb(0xFC, 0xFB, 0xF7); // #FCFBF7 card surface
pub const PURE_WHITE: Color32 = Color32::from_rgb(0xFF, 0xFF, 0xFF); // #FFFFFF pure white
pub const SUBTLE: Color32 = Color32::from_rgb(0xEF, 0xEC, 0xE2); // #EFECE2 muted fill
pub const INK: Color32 = Color32::from_rgb(0x1B, 0x1F, 0x27); // #1B1F27 primary ink/border
pub const MUTED_INK: Color32 = Color32::from_rgb(0x52, 0x58, 0x66); // #525866 secondary ink
pub const HAIRLINE: Color32 = Color32::from_rgb(0xD7, 0xD3, 0xC7); // #D7D3C7 subtle divider

// ── Host / Join & Sticker Accents ─────────────────────────────────────────────
pub const HOST_CORAL: Color32 = Color32::from_rgb(0xFF, 0x71, 0x5B); // #FF715B
pub const HOST_CORAL_SOFT: Color32 = Color32::from_rgb(0xFF, 0xE0, 0xDA); // #FFE0DA
pub const HOST_COBALT: Color32 = Color32::from_rgb(0x2D, 0x55, 0xD6); // #2D55D6
pub const HOST_COBALT_SOFT: Color32 = Color32::from_rgb(0xDC, 0xE4, 0xFB); // #DCE4FB
pub const JOIN_MINT: Color32 = Color32::from_rgb(0xA6, 0xEA, 0xD9); // #A6EAD9
#[allow(dead_code)]
pub const JOIN_MINT_SOFT: Color32 = Color32::from_rgb(0xDC, 0xF6, 0xEE); // #DCF6EE
pub const JOIN_LAVENDER: Color32 = Color32::from_rgb(0xBD, 0xB4, 0xF8); // #BDB4F8
pub const STICKER_YELLOW: Color32 = Color32::from_rgb(0xFA, 0xF0, 0x3E); // #FAF03E
pub const DANGER_RED: Color32 = Color32::from_rgb(0xDC, 0x3A, 0x2E); // #DC3A2E
pub const SUCCESS_GREEN: Color32 = Color32::from_rgb(0x0D, 0x73, 0x5F); // #0D735F

pub const AVATAR_COLORS: [Color32; 6] = [
    HOST_CORAL,
    JOIN_LAVENDER,
    JOIN_MINT,
    STICKER_YELLOW,
    HOST_COBALT_SOFT,
    HOST_CORAL_SOFT,
];

const DISPLAY_FAMILY: &str = "display";

// ── Typography Helpers ────────────────────────────────────────────────────────
pub fn display_font(size: f32) -> FontId {
    FontId::new(size, FontFamily::Name(DISPLAY_FAMILY.into()))
}

pub fn body_font(size: f32) -> FontId {
    FontId::new(size, FontFamily::Proportional)
}

pub fn mono_font(size: f32) -> FontId {
    FontId::new(size, FontFamily::Monospace)
}

/// Installs the Synco warm neo-brutalist light theme and registers bundled TTF fonts.
pub fn install(ctx: &Context) {
    let mut fonts = FontDefinitions::default();

    // Bundled static TTF fonts downloaded into assets/fonts/
    fonts.font_data.insert(
        "space_grotesk_bold".to_owned(),
        FontData::from_static(include_bytes!("../assets/fonts/SpaceGrotesk-Bold.ttf")),
    );
    fonts.font_data.insert(
        "dm_sans_regular".to_owned(),
        FontData::from_static(include_bytes!("../assets/fonts/DMSans-Regular.ttf")),
    );
    fonts.font_data.insert(
        "dm_sans_medium".to_owned(),
        FontData::from_static(include_bytes!("../assets/fonts/DMSans-Medium.ttf")),
    );
    fonts.font_data.insert(
        "dm_sans_bold".to_owned(),
        FontData::from_static(include_bytes!("../assets/fonts/DMSans-Bold.ttf")),
    );
    fonts.font_data.insert(
        "jetbrains_mono_medium".to_owned(),
        FontData::from_static(include_bytes!("../assets/fonts/JetBrainsMono-Medium.ttf")),
    );

    // Space Grotesk Bold -> display font family
    fonts.families.insert(
        FontFamily::Name(DISPLAY_FAMILY.into()),
        vec!["space_grotesk_bold".to_owned(), "dm_sans_bold".to_owned()],
    );

    // DM Sans Medium -> primary proportional body font family
    if let Some(prop) = fonts.families.get_mut(&FontFamily::Proportional) {
        prop.insert(0, "dm_sans_regular".to_owned());
        prop.insert(0, "dm_sans_medium".to_owned());
    }

    // JetBrains Mono Medium -> monospace family
    if let Some(mono) = fonts.families.get_mut(&FontFamily::Monospace) {
        mono.insert(0, "jetbrains_mono_medium".to_owned());
    }

    ctx.set_fonts(fonts);

    let mut visuals = Visuals::light();
    visuals.panel_fill = CANVAS;
    visuals.window_fill = SURFACE;
    visuals.extreme_bg_color = PURE_WHITE;
    visuals.faint_bg_color = SUBTLE;
    visuals.override_text_color = Some(INK);
    visuals.window_rounding = Rounding::same(20.0);
    visuals.window_stroke = Stroke::new(1.5_f32, INK);
    visuals.window_shadow = epaint::Shadow::NONE;
    visuals.popup_shadow = epaint::Shadow {
        offset: vec2(3.0, 3.0),
        blur: 0.0,
        spread: 0.0,
        color: INK,
    };

    visuals.widgets.noninteractive.bg_fill = SURFACE;
    visuals.widgets.noninteractive.weak_bg_fill = SUBTLE;
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.5_f32, INK);
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, INK);
    visuals.widgets.noninteractive.rounding = Rounding::same(12.0);

    visuals.widgets.inactive.bg_fill = PURE_WHITE;
    visuals.widgets.inactive.weak_bg_fill = PURE_WHITE;
    visuals.widgets.inactive.bg_stroke = Stroke::new(1.5_f32, INK);
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.2_f32, INK);
    visuals.widgets.inactive.rounding = Rounding::same(999.0);

    visuals.widgets.hovered.bg_fill = SUBTLE;
    visuals.widgets.hovered.weak_bg_fill = SUBTLE;
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.5_f32, INK);
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.4_f32, INK);
    visuals.widgets.hovered.rounding = Rounding::same(999.0);

    visuals.widgets.active.bg_fill = HOST_COBALT_SOFT;
    visuals.widgets.active.weak_bg_fill = HOST_COBALT_SOFT;
    visuals.widgets.active.bg_stroke = Stroke::new(1.5_f32, INK);
    visuals.widgets.active.fg_stroke = Stroke::new(1.5_f32, INK);
    visuals.widgets.active.rounding = Rounding::same(999.0);

    visuals.selection.bg_fill = HOST_COBALT_SOFT;
    visuals.selection.stroke = Stroke::new(1.5_f32, HOST_COBALT);

    ctx.set_visuals(visuals);

    let mut style = (*ctx.style()).clone();
    style.spacing.item_spacing = vec2(8.0, 8.0);
    style.spacing.button_padding = vec2(12.0, 6.0);
    style
        .text_styles
        .insert(egui::TextStyle::Heading, display_font(20.0));
    style
        .text_styles
        .insert(egui::TextStyle::Body, body_font(13.5));
    style
        .text_styles
        .insert(egui::TextStyle::Button, display_font(12.5));
    style
        .text_styles
        .insert(egui::TextStyle::Small, body_font(11.5));
    style
        .text_styles
        .insert(egui::TextStyle::Monospace, mono_font(12.0));
    ctx.set_style(style);
}

// ── Neo-Brutalist Primitives ──────────────────────────────────────────────────

/// Draws a crisp, unblurred hard offset shadow rectangle behind a card or control.
#[allow(dead_code)]
pub fn draw_hard_shadow_rect(
    painter: &egui::Painter,
    rect: Rect,
    rounding: Rounding,
    offset: Vec2,
    color: Color32,
) {
    painter.rect_filled(rect.translate(offset), rounding, color);
}

/// Renders a flat rounded pill badge with a `1.5px` INK border.
pub fn draw_pill(ui: &mut Ui, label: &str, bg: Color32, text_color: Color32) {
    Frame::none()
        .fill(bg)
        .stroke(Stroke::new(1.5_f32, INK))
        .rounding(Rounding::same(999.0))
        .inner_margin(Margin::symmetric(9.0, 3.0))
        .show(ui, |ui| {
            ui.label(
                RichText::new(label)
                    .font(body_font(11.0))
                    .color(text_color)
                    .strong(),
            );
        });
}

/// Renders a rotated flat-sticker pill badge with a `1.5px` INK border and `2px` hard offset shadow.
pub fn draw_tilted_sticker(ui: &mut Ui, label: &str, bg: Color32, angle_deg: f32) {
    let text_color = if bg == INK { SURFACE } else { INK };
    let font_id = display_font(10.5);
    let galley = ui
        .painter()
        .layout_no_wrap(label.to_uppercase(), font_id, text_color);

    let pad = vec2(9.0, 4.0);
    let badge_size = galley.size() + pad * 2.0;
    let angle = angle_deg.to_radians();
    let (sin_a, cos_a) = angle.sin_cos();

    // Reserve enough space so rotated corners + 2px hard shadow don't clip.
    let alloc_w = badge_size.x * cos_a.abs() + badge_size.y * sin_a.abs() + 4.0;
    let alloc_h = badge_size.x * sin_a.abs() + badge_size.y * cos_a.abs() + 4.0;
    let (rect, _resp) = ui.allocate_exact_size(vec2(alloc_w, alloc_h), Sense::hover());
    if !ui.is_rect_visible(rect) {
        return;
    }

    let center = rect.center() - vec2(1.0, 1.0);
    let r = 8.0_f32.min(badge_size.y * 0.5);
    let local_pts = rounded_rect_points(badge_size, r, 4);

    let rotate_pts = |offset: Vec2| -> Vec<Pos2> {
        local_pts
            .iter()
            .map(|p| {
                pos2(
                    center.x + p.x * cos_a - p.y * sin_a + offset.x,
                    center.y + p.x * sin_a + p.y * cos_a + offset.y,
                )
            })
            .collect()
    };

    let painter = ui.painter();
    // 2px hard offset INK shadow (unrotated screen-space offset for crisp neo-brutalist feel)
    painter.add(Shape::convex_polygon(
        rotate_pts(vec2(2.0, 2.0)),
        INK,
        Stroke::NONE,
    ));
    // Sticker body + 1.5px INK outline
    painter.add(Shape::convex_polygon(
        rotate_pts(Vec2::ZERO),
        bg,
        Stroke::new(1.5_f32, INK),
    ));

    // Centered rotated text
    let text_half = galley.size() * 0.5;
    let text_pos = pos2(
        center.x - text_half.x * cos_a + text_half.y * sin_a,
        center.y - text_half.x * sin_a - text_half.y * cos_a,
    );
    painter.add(Shape::Text(
        TextShape::new(text_pos, galley, text_color).with_angle(angle),
    ));
}

/// Builds a crisp neo-brutalist button with `1.5px` INK border and configurable fill/rounding.
pub fn neo_button(
    label: &str,
    fill: Color32,
    text_color: Color32,
    min_size: Vec2,
    rounding: f32,
) -> egui::Button<'static> {
    egui::Button::new(
        RichText::new(label)
            .font(display_font(12.5))
            .color(text_color),
    )
    .fill(fill)
    .stroke(Stroke::new(1.5_f32, INK))
    .rounding(Rounding::same(rounding))
    .min_size(min_size)
}

/// Renders a major Synco card with a `20px` radius, `1.5px` INK border, hard `3px × 3px` INK offset
/// shadow, colored header band separated by a `1.5px` INK horizontal rule, and clean body padding.
#[allow(dead_code)]
pub fn draw_header_band_card(
    ui: &mut Ui,
    header_bg: Color32,
    body_bg: Color32,
    min_height: f32,
    header: impl FnOnce(&mut Ui),
    body: impl FnOnce(&mut Ui),
) {
    let card_rounding = Rounding::same(20.0);
    let header_rounding = Rounding {
        nw: 20.0,
        ne: 20.0,
        sw: 0.0,
        se: 0.0,
    };
    let body_rounding = Rounding {
        nw: 0.0,
        ne: 0.0,
        sw: 20.0,
        se: 20.0,
    };

    // Reserve a shadow slot on the painter before rendering the card so the shadow sits behind it.
    let shadow_idx = ui.painter().add(Shape::Noop);

    let card_resp = Frame::none()
        .fill(body_bg)
        .rounding(card_rounding)
        .show(ui, |ui| {
            ui.set_min_width(ui.available_width());
            if min_height > 0.0 {
                ui.set_min_height(min_height);
            }

            ui.spacing_mut().item_spacing = vec2(0.0, 0.0);

            // Colored header band
            let hdr_resp = Frame::none()
                .fill(header_bg)
                .rounding(header_rounding)
                .inner_margin(Margin::symmetric(16.0, 12.0))
                .show(ui, |ui| {
                    ui.set_min_width(ui.available_width());
                    ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing = vec2(10.0, 0.0);
                        header(ui);
                    });
                });

            // 1.5px INK horizontal divider between header band and body
            let y = hdr_resp.response.rect.bottom();
            ui.painter().line_segment(
                [
                    pos2(hdr_resp.response.rect.left(), y),
                    pos2(hdr_resp.response.rect.right(), y),
                ],
                Stroke::new(1.5_f32, INK),
            );

            // Body section
            Frame::none()
                .fill(body_bg)
                .rounding(body_rounding)
                .inner_margin(Margin::symmetric(16.0, 14.0))
                .show(ui, |ui| {
                    ui.set_min_width(ui.available_width());
                    ui.spacing_mut().item_spacing = vec2(8.0, 10.0);
                    body(ui);
                });
        });

    let card_rect = card_resp.response.rect;
    let painter = ui.painter();
    painter.set(
        shadow_idx,
        Shape::rect_filled(card_rect.translate(vec2(3.0, 3.0)), card_rounding, INK),
    );
    // Crisp 1.5px INK outer border drawn last so header_bg never overpaints top corners
    painter.rect_stroke(card_rect, card_rounding, Stroke::new(1.5_f32, INK));
}

fn rounded_rect_points(size: Vec2, radius: f32, arc_steps: usize) -> Vec<Pos2> {
    let hw = size.x * 0.5;
    let hh = size.y * 0.5;
    let r = radius.clamp(0.0, hw.min(hh));
    let corners = [
        (pos2(hw - r, hh - r), 0.0),
        (pos2(-hw + r, hh - r), FRAC_PI_2),
        (pos2(-hw + r, -hh + r), std::f32::consts::PI),
        (pos2(hw - r, -hh + r), 3.0 * FRAC_PI_2),
    ];

    let mut pts = Vec::with_capacity(4 * (arc_steps + 1));
    for (center, start_angle) in corners {
        for i in 0..=arc_steps {
            let a = start_angle + (i as f32 / arc_steps as f32) * FRAC_PI_2;
            pts.push(pos2(center.x + r * a.cos(), center.y + r * a.sin()));
        }
    }
    pts
}
