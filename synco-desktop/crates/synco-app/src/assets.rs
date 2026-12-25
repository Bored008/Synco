use eframe::egui::{self, ColorImage, IconData, Sense, TextureHandle, TextureOptions, Ui, Vec2};

pub const WINDOW_ICON_SIZE: u32 = 64;
pub const LOGO_MARK_SIZE: usize = 128;

static ICON_64_RGBA: &[u8] = include_bytes!("../assets/synco-icon-64.rgba");
static LOGO_128_RGBA: &[u8] = include_bytes!("../assets/synco-logo-128.rgba");

/// Returns the raw 64×64 RGBA bytes for the Synco Coral+Ink badge icon.
#[allow(dead_code)]
pub fn logo_icon_rgba() -> &'static [u8] {
    ICON_64_RGBA
}

/// Returns the eframe window icon (`64×64` RGBA, Coral badge with Ink 8-petal Synco mark).
pub fn window_icon() -> IconData {
    debug_assert_eq!(
        ICON_64_RGBA.len(),
        (WINDOW_ICON_SIZE * WINDOW_ICON_SIZE * 4) as usize
    );
    IconData {
        rgba: ICON_64_RGBA.to_vec(),
        width: WINDOW_ICON_SIZE,
        height: WINDOW_ICON_SIZE,
    }
}

/// Draws the authentic transparent 8-petal Synco logo mark scaled cleanly to `size × size`.
pub fn draw_synco_logo(ui: &mut Ui, size: f32) {
    let (rect, _response) = ui.allocate_exact_size(Vec2::splat(size), Sense::hover());
    if !ui.is_rect_visible(rect) {
        return;
    }

    let tex_id = egui::Id::new("synco_logo_mark_tex_128");
    let texture = ui
        .ctx()
        .data_mut(|d| d.get_temp::<TextureHandle>(tex_id))
        .unwrap_or_else(|| {
            debug_assert_eq!(LOGO_128_RGBA.len(), LOGO_MARK_SIZE * LOGO_MARK_SIZE * 4);
            let image =
                ColorImage::from_rgba_unmultiplied([LOGO_MARK_SIZE, LOGO_MARK_SIZE], LOGO_128_RGBA);
            let handle =
                ui.ctx()
                    .load_texture("synco_logo_mark_128", image, TextureOptions::LINEAR);
            ui.ctx().data_mut(|d| d.insert_temp(tex_id, handle.clone()));
            handle
        });

    let uv = egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0));
    ui.painter()
        .image(texture.id(), rect, uv, egui::Color32::WHITE);
}
