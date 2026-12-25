//! Windows WASAPI Process Loopback capture (Build 20348+ / Windows 11).
//!
//! Uses `ActivateAudioInterfaceAsync` with `VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK`
//! and `PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE` excluding Synco's own PID.
//! Unlike standard endpoint loopback (`cpal`), process loopback captures all other
//! applications' audio *before* the Windows endpoint master volume and mute are
//! applied — so turning the laptop speakers to 0% or muting them keeps streaming
//! full-level audio to connected devices.

use std::mem::size_of;
use std::ptr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::thread::JoinHandle;
use std::time::Duration;

use synco_core::wire_protocol::SAMPLE_RATE;
use tracing::{info, warn};
use windows::core::{implement, IUnknown, Interface, HRESULT};
use windows::Win32::Foundation::{CloseHandle, HANDLE, WAIT_OBJECT_0};
use windows::Win32::Media::Audio::{
    ActivateAudioInterfaceAsync, IActivateAudioInterfaceAsyncOperation,
    IActivateAudioInterfaceCompletionHandler, IActivateAudioInterfaceCompletionHandler_Impl,
    IAudioCaptureClient, IAudioClient, AUDIOCLIENT_ACTIVATION_PARAMS,
    AUDIOCLIENT_ACTIVATION_PARAMS_0, AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK,
    AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS, AUDCLNT_BUFFERFLAGS_SILENT, AUDCLNT_SHAREMODE_SHARED,
    AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM, AUDCLNT_STREAMFLAGS_LOOPBACK,
    AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY, PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE,
    VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK, WAVEFORMATEX,
};
use windows::Win32::System::Com::{CoInitializeEx, CoUninitialize, BLOB, COINIT_MULTITHREADED};
use windows::Win32::System::Threading::{CreateEventW, SetEvent, WaitForSingleObject};
use windows::Win32::System::Variant::VT_BLOB;
use windows_core::PROPVARIANT;

use crate::capture::{CaptureResampleState, CapturedFrame};
use crate::AudioError;

const WAVE_FORMAT_IEEE_FLOAT: u16 = 3;
const REFTIMES_PER_SEC: i64 = 10_000_000;
const CAPTURE_BUFFER_100NS: i64 = REFTIMES_PER_SEC / 10; // 100 ms ring
const ACTIVATION_TIMEOUT_MS: u32 = 3_000;

struct EventHandle(HANDLE);
unsafe impl Send for EventHandle {}
unsafe impl Sync for EventHandle {}
impl Drop for EventHandle {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseHandle(self.0);
        }
    }
}

#[derive(Default)]
struct ActivationResult {
    hr: HRESULT,
    client: Option<IAudioClient>,
}

#[implement(IActivateAudioInterfaceCompletionHandler)]
struct CompletionHandler {
    event: Arc<EventHandle>,
    result: Arc<Mutex<ActivationResult>>,
}

impl IActivateAudioInterfaceCompletionHandler_Impl for CompletionHandler_Impl {
    fn ActivateCompleted(
        &self,
        activateoperation: Option<&IActivateAudioInterfaceAsyncOperation>,
    ) -> windows::core::Result<()> {
        let mut out_hr = HRESULT(-1);
        let mut out_iface: Option<IUnknown> = None;
        if let Some(op) = activateoperation {
            unsafe {
                let _ = op.GetActivateResult(&mut out_hr, &mut out_iface);
            }
        }
        let client = if out_hr.is_ok() {
            out_iface.and_then(|unk| unk.cast::<IAudioClient>().ok())
        } else {
            None
        };
        if let Ok(mut slot) = self.result.lock() {
            slot.hr = out_hr;
            slot.client = client;
        }
        unsafe {
            let _ = SetEvent(self.event.0);
        }
        Ok(())
    }
}

pub struct ProcessLoopbackStream {
    stop: Arc<AtomicBool>,
    handle: Option<JoinHandle<()>>,
}

impl ProcessLoopbackStream {
    pub fn start() -> Result<(Self, mpsc::Receiver<CapturedFrame>), AudioError> {
        let stop = Arc::new(AtomicBool::new(false));
        let stop_bg = Arc::clone(&stop);
        let (tx, rx) = mpsc::sync_channel::<CapturedFrame>(32);
        let (ready_tx, ready_rx) = mpsc::sync_channel::<Result<(), AudioError>>(1);

        let handle = std::thread::Builder::new()
            .name("synco-win-proc-loopback".into())
            .spawn(move || {
                let com_ok = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).is_ok() };
                run_process_loopback_thread(stop_bg, tx, ready_tx);
                if com_ok {
                    unsafe { CoUninitialize() };
                }
            })
            .map_err(|e| AudioError::Device(format!("spawn process loopback thread: {e}")))?;

        match ready_rx.recv() {
            Ok(Ok(())) => Ok((
                Self {
                    stop,
                    handle: Some(handle),
                },
                rx,
            )),
            Ok(Err(e)) => {
                let _ = handle.join();
                Err(e)
            }
            Err(_) => {
                let _ = handle.join();
                Err(AudioError::Device(
                    "process loopback thread exited before reporting ready".into(),
                ))
            }
        }
    }

    pub fn stop(mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

impl Drop for ProcessLoopbackStream {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        if let Some(h) = self.handle.take() {
            let _ = h.join();
        }
    }
}

/// Runs the WASAPI process loopback loop in its own scope so all COM interfaces
/// (`IAudioClient`, `IAudioCaptureClient`) are dropped strictly before `CoUninitialize`.
fn run_process_loopback_thread(
    stop_bg: Arc<AtomicBool>,
    tx: mpsc::SyncSender<CapturedFrame>,
    ready_tx: mpsc::SyncSender<Result<(), AudioError>>,
) {
    let client = match activate_process_loopback_client() {
        Ok(c) => c,
        Err(e) => {
            let _ = ready_tx.send(Err(e));
            return;
        }
    };

    // Request 48 kHz stereo 32-bit float; WASAPI handles conversion via AUTOCONVERTPCM.
    let wfx = WAVEFORMATEX {
        wFormatTag: WAVE_FORMAT_IEEE_FLOAT,
        nChannels: 2,
        nSamplesPerSec: SAMPLE_RATE,
        nAvgBytesPerSec: SAMPLE_RATE * 2 * 4,
        nBlockAlign: 8,
        wBitsPerSample: 32,
        cbSize: 0,
    };

    let flags = AUDCLNT_STREAMFLAGS_LOOPBACK
        | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM
        | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY;

    if let Err(e) = unsafe {
        client.Initialize(
            AUDCLNT_SHAREMODE_SHARED,
            flags,
            CAPTURE_BUFFER_100NS,
            0,
            &wfx,
            None,
        )
    } {
        let _ = ready_tx.send(Err(AudioError::Device(format!(
            "process loopback Initialize failed: {e}"
        ))));
        return;
    }

    let capture_client: IAudioCaptureClient = match unsafe { client.GetService() } {
        Ok(c) => c,
        Err(e) => {
            let _ = ready_tx.send(Err(AudioError::Device(format!(
                "process loopback GetService failed: {e}"
            ))));
            return;
        }
    };

    if let Err(e) = unsafe { client.Start() } {
        let _ = ready_tx.send(Err(AudioError::Device(format!(
            "process loopback Start failed: {e}"
        ))));
        return;
    }

    info!(
        "started Windows process loopback capture (excluding PID {}, pre-master-volume 48 kHz stereo f32)",
        std::process::id()
    );
    let _ = ready_tx.send(Ok(()));

    let mut resampler = CaptureResampleState::new(SAMPLE_RATE, 2);
    let mut silence_scratch = Vec::<f32>::new();

    while !stop_bg.load(Ordering::Relaxed) {
        let mut packet_len = match unsafe { capture_client.GetNextPacketSize() } {
            Ok(n) => n,
            Err(e) => {
                warn!("process loopback GetNextPacketSize failed: {e}");
                break;
            }
        };

        if packet_len == 0 {
            std::thread::sleep(Duration::from_millis(2));
            continue;
        }

        while packet_len > 0 && !stop_bg.load(Ordering::Relaxed) {
            let mut data_ptr: *mut u8 = ptr::null_mut();
            let mut num_frames = 0u32;
            let mut buf_flags = 0u32;
            let hr = unsafe {
                capture_client.GetBuffer(
                    &mut data_ptr,
                    &mut num_frames,
                    &mut buf_flags,
                    None,
                    None,
                )
            };
            if hr.is_err() {
                break;
            }

            let float_count = (num_frames as usize) * 2;
            if (buf_flags & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32) != 0 || data_ptr.is_null() {
                silence_scratch.clear();
                silence_scratch.resize(float_count, 0.0);
                resampler.push_interleaved(&silence_scratch, &tx);
            } else if float_count > 0 {
                let samples =
                    unsafe { std::slice::from_raw_parts(data_ptr as *const f32, float_count) };
                resampler.push_interleaved(samples, &tx);
            }

            let _ = unsafe { capture_client.ReleaseBuffer(num_frames) };
            packet_len = unsafe { capture_client.GetNextPacketSize() }.unwrap_or(0);
        }
    }

    let _ = unsafe { client.Stop() };
}

/// ABI-exact stack layout of a Win32 `PROPVARIANT` holding a borrowed `VT_BLOB`.
/// Avoids `windows_core::PROPVARIANT::drop` calling `PropVariantClear` on stack memory.
#[repr(C)]
struct RawBlobPropVariant {
    vt: u16,
    reserved1: u16,
    reserved2: u16,
    reserved3: u16,
    blob: BLOB,
}

fn activate_process_loopback_client() -> Result<IAudioClient, AudioError> {
    let mut params = AUDIOCLIENT_ACTIVATION_PARAMS {
        ActivationType: AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK,
        Anonymous: AUDIOCLIENT_ACTIVATION_PARAMS_0 {
            ProcessLoopbackParams: AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS {
                TargetProcessId: std::process::id(),
                ProcessLoopbackMode: PROCESS_LOOPBACK_MODE_EXCLUDE_TARGET_PROCESS_TREE,
            },
        },
    };

    debug_assert_eq!(size_of::<RawBlobPropVariant>(), size_of::<PROPVARIANT>());
    let raw_prop = RawBlobPropVariant {
        vt: VT_BLOB.0,
        reserved1: 0,
        reserved2: 0,
        reserved3: 0,
        blob: BLOB {
            cbSize: size_of::<AUDIOCLIENT_ACTIVATION_PARAMS>() as u32,
            pBlobData: (&mut params as *mut AUDIOCLIENT_ACTIVATION_PARAMS) as *mut u8,
        },
    };
    let prop_ptr = (&raw_prop as *const RawBlobPropVariant) as *const PROPVARIANT;

    let event = Arc::new(EventHandle(
        unsafe { CreateEventW(None, false, false, None) }
            .map_err(|e| AudioError::Device(format!("CreateEventW failed: {e}")))?,
    ));
    let result = Arc::new(Mutex::new(ActivationResult::default()));
    let handler: IActivateAudioInterfaceCompletionHandler = CompletionHandler {
        event: Arc::clone(&event),
        result: Arc::clone(&result),
    }
    .into();

    let _op = unsafe {
        ActivateAudioInterfaceAsync(
            VIRTUAL_AUDIO_DEVICE_PROCESS_LOOPBACK,
            &IAudioClient::IID,
            Some(prop_ptr),
            &handler,
        )
    }
    .map_err(|e| AudioError::Device(format!("ActivateAudioInterfaceAsync failed: {e}")))?;

    let wait = unsafe { WaitForSingleObject(event.0, ACTIVATION_TIMEOUT_MS) };

    if wait != WAIT_OBJECT_0 {
        return Err(AudioError::Device(
            "process loopback activation timed out".into(),
        ));
    }

    let guard = result
        .lock()
        .map_err(|_| AudioError::Device("process loopback result lock poisoned".into()))?;
    if guard.hr.is_err() {
        return Err(AudioError::Device(format!(
            "process loopback ActivateCompleted hr={:#x}",
            guard.hr.0
        )));
    }
    guard
        .client
        .clone()
        .ok_or_else(|| AudioError::Device("process loopback returned null IAudioClient".into()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[ignore = "exercises live Windows 10/11 WASAPI process loopback activation"]
    fn windows_process_loopback_activates_and_captures() {
        let (stream, rx) = ProcessLoopbackStream::start().expect("activate process loopback");
        let frame = rx.recv_timeout(Duration::from_secs(2));
        stream.stop();
        assert!(frame.is_ok(), "expected at least one 10 ms frame from process loopback");
    }

    #[test]
    #[ignore = "requires an external (non-child) process playing audio while Windows speakers are muted"]
    fn windows_process_loopback_captures_nonzero_while_muted() {
        use std::time::Instant;

        use crate::volume::SystemVolumeController;

        let mut vol_ctrl = SystemVolumeController::open(None).expect("open volume controller");
        let initial_vol = vol_ctrl.get_effective_volume();
        println!("initial Windows effective volume: {initial_vol:?}");

        vol_ctrl.set_volume(0.0).expect("mute Windows output");
        let muted_vol = vol_ctrl.get_effective_volume().expect("read muted volume");
        println!("muted Windows effective volume: {muted_vol:.3}");
        assert!(
            muted_vol < 0.01,
            "expected muted effective volume ~0.0, got {muted_vol}"
        );

        let (stream, rx) = ProcessLoopbackStream::start().expect("start process loopback");

        let deadline = Instant::now() + Duration::from_secs(3);
        let mut frames_seen = 0u32;
        let mut max_rms = 0.0f32;
        let mut max_peak = 0.0f32;
        while Instant::now() < deadline {
            if let Ok(frame) = rx.recv_timeout(Duration::from_millis(100)) {
                frames_seen += 1;
                let sum_sq: f32 = frame.pcm.iter().map(|&s| s * s).sum();
                let rms = (sum_sq / frame.pcm.len() as f32).sqrt();
                let peak = frame.pcm.iter().fold(0.0f32, |acc, &s| acc.max(s.abs()));
                if rms > max_rms {
                    max_rms = rms;
                }
                if peak > max_peak {
                    max_peak = peak;
                }
                if max_rms > 0.1 {
                    break;
                }
            }
        }

        stream.stop();
        vol_ctrl.restore();
        let restored = vol_ctrl.get_effective_volume();
        println!(
            "frames_seen={frames_seen} max_rms={max_rms:.4} max_peak={max_peak:.4} restored_vol={restored:?}"
        );
        assert!(
            max_rms > 0.05,
            "expected pre-master-volume non-zero audio while Windows muted; got max_rms={max_rms:.4}, max_peak={max_peak:.4}, frames={frames_seen}"
        );
    }
}
