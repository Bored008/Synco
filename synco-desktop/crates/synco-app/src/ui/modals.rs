use eframe::egui::{
    self, vec2, Align, Align2, Color32, Frame, Layout, Margin, RichText, Rounding, Sense, Stroke,
};

use crate::theme;

use super::widgets::centered_pill_button;
use super::SyncoDesktopApp;

impl SyncoDesktopApp {
    pub(super) fn draw_profile_modal(&mut self, ctx: &egui::Context) {
        egui::Window::new("Local Profile")
            .collapsible(false)
            .resizable(false)
            .anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0))
            .frame(
                Frame::none()
                    .fill(theme::SURFACE)
                    .stroke(Stroke::new(2.0_f32, theme::INK))
                    .rounding(Rounding::same(18.0))
                    .inner_margin(Margin::same(18.0)),
            )
            .show(ctx, |ui| {
                ui.set_min_width(320.0);
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new("Display Name")
                            .font(theme::display_font(12.5))
                            .color(theme::INK),
                    );
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if centered_pill_button(
                            ui,
                            "Done",
                            theme::JOIN_MINT,
                            theme::INK,
                            vec2(56.0, 24.0),
                        )
                        .clicked()
                        {
                            self.show_profile = false;
                        }
                    });
                });
                if ui
                    .add(
                        egui::TextEdit::singleline(&mut self.config.display_name)
                            .desired_width(ui.available_width()),
                    )
                    .changed()
                {
                    self.config.save();
                }
                ui.add_space(10.0);
                ui.label(
                    RichText::new("Avatar Color")
                        .font(theme::display_font(12.5))
                        .color(theme::INK),
                );
                ui.horizontal(|ui| {
                    for (idx, color) in theme::AVATAR_COLORS.iter().enumerate() {
                        let sel =
                            (self.config.avatar_id as usize % theme::AVATAR_COLORS.len()) == idx;
                        let (r, resp) = ui.allocate_exact_size(vec2(32.0, 32.0), Sense::click());
                        ui.painter().circle_filled(r.center(), 13.0, *color);
                        ui.painter().circle_stroke(
                            r.center(),
                            13.0,
                            Stroke::new(if sel { 2.5_f32 } else { 1.2_f32 }, theme::INK),
                        );
                        let ch = self
                            .config
                            .display_name
                            .chars()
                            .next()
                            .unwrap_or('S')
                            .to_ascii_uppercase();
                        ui.painter().text(
                            r.center(),
                            Align2::CENTER_CENTER,
                            ch,
                            theme::display_font(13.0),
                            theme::INK,
                        );
                        if resp.clicked() {
                            self.config.avatar_id = idx as u32;
                            self.config.save();
                        }
                    }
                });
            });
    }

    pub(super) fn draw_paste_link_modal(&mut self, ctx: &egui::Context) {
        egui::Window::new("Join by IP or synco:// Link")
            .collapsible(false)
            .resizable(false)
            .anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0))
            .frame(
                Frame::none()
                    .fill(theme::SURFACE)
                    .stroke(Stroke::new(2.0_f32, theme::INK))
                    .rounding(Rounding::same(18.0))
                    .inner_margin(Margin::same(18.0)),
            )
            .show(ctx, |ui| {
                ui.set_min_width(380.0);
                ui.label(
                    RichText::new("Enter a room link, IP, or IP:port")
                        .font(theme::body_font(12.5))
                        .color(theme::MUTED_INK),
                );
                ui.add_space(4.0);
                let resp = ui.add(
                    egui::TextEdit::singleline(&mut self.join_input)
                        .hint_text("192.168.1.42:49152 or synco://...")
                        .desired_width(ui.available_width()),
                );
                ui.add_space(10.0);
                ui.horizontal(|ui| {
                    let connect = ui
                        .add(theme::neo_button(
                            "CONNECT",
                            theme::HOST_COBALT,
                            Color32::WHITE,
                            vec2(120.0, 34.0),
                            999.0,
                        ))
                        .clicked();
                    if ui
                        .add(theme::neo_button(
                            "Cancel",
                            theme::PURE_WHITE,
                            theme::INK,
                            vec2(90.0, 34.0),
                            999.0,
                        ))
                        .clicked()
                    {
                        self.show_paste_modal = false;
                    }
                    if connect
                        || (resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)))
                    {
                        let target = self.join_input.clone();
                        self.connect_listener(&target);
                    }
                });
            });
    }

    pub(super) fn draw_update_modal(&mut self, ctx: &egui::Context) {
        let Some(info) = self.available_update.clone() else {
            return;
        };
        let mut dismiss = false;
        egui::Window::new("Desktop Update Available")
            .collapsible(false)
            .resizable(false)
            .anchor(Align2::CENTER_CENTER, vec2(0.0, 0.0))
            .frame(
                Frame::none()
                    .fill(theme::SURFACE)
                    .stroke(Stroke::new(2.0_f32, theme::INK))
                    .rounding(Rounding::same(18.0))
                    .inner_margin(Margin::same(18.0)),
            )
            .show(ctx, |ui| {
                ui.set_min_width(360.0);
                ui.horizontal(|ui| {
                    theme::draw_pill(ui, &info.version, theme::JOIN_MINT, theme::INK);
                    ui.label(
                        RichText::new("New Synco Desktop update")
                            .font(theme::display_font(13.5))
                            .color(theme::INK),
                    );
                });
                ui.add_space(8.0);
                ui.label(
                    RichText::new(&info.notes)
                        .font(theme::body_font(12.0))
                        .color(theme::MUTED_INK),
                );
                if self.update_downloading {
                    ui.add_space(8.0);
                    ui.label(
                        RichText::new("Downloading update… app will restart automatically.")
                            .font(theme::body_font(11.5))
                            .color(theme::HOST_COBALT),
                    );
                }
                if let Some(err) = &self.update_error {
                    ui.add_space(8.0);
                    ui.label(
                        RichText::new(err)
                            .font(theme::body_font(11.5))
                            .color(theme::DANGER_RED),
                    );
                }
                ui.add_space(12.0);
                ui.horizontal(|ui| {
                    if !self.update_downloading
                        && ui
                            .add(theme::neo_button(
                                "Update & Restart",
                                theme::HOST_CORAL,
                                theme::INK,
                                vec2(154.0, 34.0),
                                999.0,
                            ))
                            .clicked()
                    {
                        self.update_error = None;
                        self.update_downloading = true;
                        self.update_download_rx =
                            Some(crate::updater::spawn_self_update(info.download_url.clone()));
                    }
                    if self.update_error.is_some()
                        && ui
                            .add(theme::neo_button(
                                "Open Browser",
                                theme::PURE_WHITE,
                                theme::INK,
                                vec2(116.0, 34.0),
                                999.0,
                            ))
                            .clicked()
                    {
                        crate::updater::open_url(&info.download_url);
                        dismiss = true;
                    }
                    if !self.update_downloading
                        && ui
                            .add(theme::neo_button(
                                "Later",
                                theme::PURE_WHITE,
                                theme::INK,
                                vec2(86.0, 34.0),
                                999.0,
                            ))
                            .clicked()
                    {
                        dismiss = true;
                    }
                });
            });
        if dismiss {
            self.available_update = None;
            self.update_error = None;
        }
    }
}
