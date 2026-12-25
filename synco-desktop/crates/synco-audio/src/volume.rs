//! Cross-platform system output endpoint volume controller.
//!
//! On Windows, uses Core Audio `IAudioEndpointVolume` so the host's `LOCAL VOL`
//! slider actually controls the laptop's speaker volume and mute state while
//! process loopback keeps streaming pre-volume audio to connected listeners.

/// Saved snapshot of the output endpoint's master volume and mute state.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SavedVolumeState {
    pub scalar: f32,
    pub muted: bool,
}

#[cfg(windows)]
mod imp {
    use std::ptr;

    use tracing::{debug, warn};
    use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_FriendlyName;
    use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
    use windows::Win32::Media::Audio::{
        eConsole, eRender, IMMDevice, IMMDeviceEnumerator, MMDeviceEnumerator, DEVICE_STATE_ACTIVE,
    };
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CoUninitialize, CLSCTX_ALL, COINIT_MULTITHREADED,
        STGM_READ,
    };

    use super::SavedVolumeState;
    use crate::AudioError;

    struct ComScope(bool);
    impl ComScope {
        fn enter() -> Self {
            unsafe {
                let hr = CoInitializeEx(None, COINIT_MULTITHREADED);
                Self(hr.is_ok())
            }
        }
    }
    impl Drop for ComScope {
        fn drop(&mut self) {
            if self.0 {
                unsafe {
                    CoUninitialize();
                }
            }
        }
    }

    pub struct SystemVolumeController {
        device_name: Option<String>,
        saved: Option<SavedVolumeState>,
        dirty: bool,
    }

    unsafe impl Send for SystemVolumeController {}
    unsafe impl Sync for SystemVolumeController {}

    impl SystemVolumeController {
        pub fn open(device_name: Option<&str>) -> Option<Self> {
            let name = device_name
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string);
            let saved = read_endpoint_volume(name.as_deref()).ok();
            if let Some(s) = saved {
                debug!(
                    "opened system volume controller for {:?} (initial scalar={:.2}, muted={})",
                    name, s.scalar, s.muted
                );
            }
            Some(Self {
                device_name: name,
                saved,
                dirty: false,
            })
        }

        /// Returns effective volume in `0.0..=1.0` (`0.0` when muted).
        pub fn get_effective_volume(&self) -> Option<f32> {
            let st = read_endpoint_volume(self.device_name.as_deref()).ok()?;
            Some(if st.muted { 0.0 } else { st.scalar.clamp(0.0, 1.0) })
        }

        pub fn set_volume(&mut self, scalar: f32) -> Result<(), AudioError> {
            let v = if scalar.is_finite() {
                scalar.clamp(0.0, 1.0)
            } else {
                return Ok(());
            };
            if self.saved.is_none() {
                self.saved = read_endpoint_volume(self.device_name.as_deref()).ok();
            }
            write_endpoint_volume(self.device_name.as_deref(), v)?;
            self.dirty = true;
            Ok(())
        }

        pub fn restore(&mut self) {
            if !self.dirty {
                return;
            }
            if let Some(saved) = self.saved {
                if let Err(e) = restore_endpoint_volume(self.device_name.as_deref(), saved) {
                    warn!("failed to restore system output volume: {e}");
                } else {
                    debug!(
                        "restored system output volume (scalar={:.2}, muted={})",
                        saved.scalar, saved.muted
                    );
                }
            }
            self.dirty = false;
        }
    }

    impl Drop for SystemVolumeController {
        fn drop(&mut self) {
            self.restore();
        }
    }

    fn get_device(preferred_name: Option<&str>) -> Result<IMMDevice, AudioError> {
        let enumerator: IMMDeviceEnumerator =
            unsafe { CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL) }
                .map_err(|e| AudioError::Device(format!("MMDeviceEnumerator failed: {e}")))?;

        if let Some(target) = preferred_name.filter(|s| !s.is_empty()) {
            let collection = unsafe { enumerator.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE) }
                .map_err(|e| AudioError::Device(format!("EnumAudioEndpoints failed: {e}")))?;
            let count = unsafe { collection.GetCount() }.unwrap_or(0);
            for i in 0..count {
                if let Ok(dev) = unsafe { collection.Item(i) } {
                    if let Some(name) = device_friendly_name(&dev) {
                        if name == target {
                            return Ok(dev);
                        }
                    }
                }
            }
            warn!("preferred volume endpoint '{target}' not found; falling back to default");
        }

        unsafe { enumerator.GetDefaultAudioEndpoint(eRender, eConsole) }
            .map_err(|e| AudioError::Device(format!("GetDefaultAudioEndpoint failed: {e}")))
    }

    fn device_friendly_name(dev: &IMMDevice) -> Option<String> {
        unsafe {
            let store = dev.OpenPropertyStore(STGM_READ).ok()?;
            let prop = store.GetValue(&PKEY_Device_FriendlyName).ok()?;
            let s = prop.to_string();
            if s.is_empty() {
                None
            } else {
                Some(s)
            }
        }
    }

    fn get_endpoint_volume(preferred_name: Option<&str>) -> Result<IAudioEndpointVolume, AudioError> {
        let dev = get_device(preferred_name)?;
        unsafe { dev.Activate::<IAudioEndpointVolume>(CLSCTX_ALL, None) }
            .map_err(|e| AudioError::Device(format!("Activate IAudioEndpointVolume failed: {e}")))
    }

    fn read_endpoint_volume(preferred_name: Option<&str>) -> Result<SavedVolumeState, AudioError> {
        let _com = ComScope::enter();
        let vol = get_endpoint_volume(preferred_name)?;
        let scalar = unsafe { vol.GetMasterVolumeLevelScalar() }
            .map_err(|e| AudioError::Device(format!("GetMasterVolumeLevelScalar failed: {e}")))?;
        let muted = unsafe { vol.GetMute() }
            .map_err(|e| AudioError::Device(format!("GetMute failed: {e}")))?
            .as_bool();
        Ok(SavedVolumeState { scalar, muted })
    }

    fn write_endpoint_volume(preferred_name: Option<&str>, scalar: f32) -> Result<(), AudioError> {
        let _com = ComScope::enter();
        let vol = get_endpoint_volume(preferred_name)?;
        let event_ctx = ptr::null();
        if scalar <= 0.001 {
            unsafe {
                vol.SetMasterVolumeLevelScalar(0.0, event_ctx)
                    .map_err(|e| AudioError::Device(format!("SetMasterVolumeLevelScalar failed: {e}")))?;
                vol.SetMute(true, event_ctx)
                    .map_err(|e| AudioError::Device(format!("SetMute failed: {e}")))?;
            }
        } else {
            unsafe {
                vol.SetMute(false, event_ctx)
                    .map_err(|e| AudioError::Device(format!("SetMute failed: {e}")))?;
                vol.SetMasterVolumeLevelScalar(scalar, event_ctx)
                    .map_err(|e| AudioError::Device(format!("SetMasterVolumeLevelScalar failed: {e}")))?;
            }
        }
        Ok(())
    }

    fn restore_endpoint_volume(
        preferred_name: Option<&str>,
        saved: SavedVolumeState,
    ) -> Result<(), AudioError> {
        let _com = ComScope::enter();
        let vol = get_endpoint_volume(preferred_name)?;
        let event_ctx = ptr::null();
        unsafe {
            vol.SetMasterVolumeLevelScalar(saved.scalar.clamp(0.0, 1.0), event_ctx)
                .map_err(|e| AudioError::Device(format!("restore scalar failed: {e}")))?;
            vol.SetMute(saved.muted, event_ctx)
                .map_err(|e| AudioError::Device(format!("restore mute failed: {e}")))?;
        }
        Ok(())
    }
}

#[cfg(not(windows))]
mod imp {
    use crate::AudioError;

    pub struct SystemVolumeController;

    impl SystemVolumeController {
        pub fn open(_device_name: Option<&str>) -> Option<Self> {
            None
        }

        pub fn get_effective_volume(&self) -> Option<f32> {
            None
        }

        pub fn set_volume(&mut self, _scalar: f32) -> Result<(), AudioError> {
            Ok(())
        }

        pub fn restore(&mut self) {}
    }
}

pub use imp::SystemVolumeController;

pub fn clamp_endpoint_scalar(value: f32) -> f32 {
    if value.is_finite() {
        value.clamp(0.0, 1.0)
    } else {
        0.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clamp_endpoint_scalar_handles_bounds_and_nan() {
        assert_eq!(clamp_endpoint_scalar(-0.5), 0.0);
        assert_eq!(clamp_endpoint_scalar(0.0), 0.0);
        assert_eq!(clamp_endpoint_scalar(0.42), 0.42);
        assert_eq!(clamp_endpoint_scalar(1.5), 1.0);
        assert_eq!(clamp_endpoint_scalar(f32::NAN), 0.0);
    }

    #[cfg(windows)]
    #[test]
    #[ignore = "exercises live Windows Core Audio endpoint volume"]
    fn windows_volume_controller_reads_effective_volume() {
        let ctrl = SystemVolumeController::open(None).expect("open controller");
        let vol = ctrl.get_effective_volume().expect("read effective volume");
        println!("live Windows effective output volume: {vol:.3}");
        assert!((0.0..=1.0).contains(&vol));
    }

    #[cfg(windows)]
    #[test]
    #[ignore = "momentarily mutes Windows output endpoint and verifies restore"]
    fn windows_volume_controller_mutes_and_restores() {
        let mut ctrl = SystemVolumeController::open(None).expect("open controller");
        let initial = ctrl.get_effective_volume().expect("read initial volume");
        ctrl.set_volume(0.0).expect("mute endpoint");
        let muted = ctrl.get_effective_volume().expect("read muted volume");
        assert!(muted < 0.01, "expected muted ~0.0, got {muted}");
        ctrl.restore();
        let restored = ctrl.get_effective_volume().expect("read restored volume");
        assert!(
            (restored - initial).abs() < 0.02,
            "expected restored ~{initial:.3}, got {restored:.3}"
        );
    }
}
