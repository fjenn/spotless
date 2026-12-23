//! Android glue (android/core/README.md). Three things the iPhone gets from the OS or from Swift
//! reach the core here instead:
//!
//! - **The JavaVM.** mpv's `audiotrack` output and FFmpeg's MediaCodec decoders call Java through
//!   JNI and ask FFmpeg for the VM (`av_jni_get_java_vm`). Kotlin loads this library with
//!   `System.loadLibrary("encore_ffi")` before UniFFI (JNA) touches it, so [`JNI_OnLoad`] runs and
//!   hands the VM over. Without it mpv falls back to OpenSL ES and plays all the same.
//! - **The video surface.** mpv's `wid` on Android is a JNI global ref to an `android.view.Surface`,
//!   which no UniFFI type can carry, so `SpotlessNative`'s `external` functions bring it in.
//!   Unlike the iOS layer a surface comes and goes with its view: attach on `surfaceCreated`,
//!   detach on `surfaceDestroyed`.
//! - **The network status.** The core has no monitor of its own here (iOS: `NWPathMonitor`);
//!   Kotlin's `ConnectivityManager` callback reports through [`EncoreCore::network_changed`].

use std::ffi::{c_char, c_int, c_void};
use std::sync::{Arc, Mutex, OnceLock};

use encore_core::cipher::CipherDeobfuscator;
use encore_core::state::AppState;
use jni::objects::{GlobalRef, JClass, JObject};
use jni::sys::{jboolean, jint, JNI_FALSE, JNI_TRUE, JNI_VERSION_1_6};
use jni::JNIEnv;

use crate::{on_rt, CoreError, EncoreCore, R};

// libavcodec.so ships next to libmpv.so (mpv-android's build); mpv reads the VM back from it.
#[link(name = "avcodec")]
extern "C" {
    fn av_jni_set_java_vm(vm: *mut c_void, log_ctx: *mut c_void) -> c_int;
}

#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

/// Runs when Kotlin calls `System.loadLibrary("encore_ffi")`.
///
/// # Safety
/// Called by the Android runtime with its `JavaVM`.
#[no_mangle]
pub unsafe extern "system" fn JNI_OnLoad(vm: *mut jni::sys::JavaVM, _reserved: *mut c_void) -> jint {
    let rc = av_jni_set_java_vm(vm.cast(), std::ptr::null_mut());
    log(if rc == 0 { 4 } else { 6 }, &format!("JNI_OnLoad: av_jni_set_java_vm -> {rc}"));
    if let Ok(vm) = jni::JavaVM::from_raw(vm) {
        let _ = VM.set(vm);
    }
    // Before the runtime's first thread exists (it is built on first use, after this).
    encore_core::rt::on_thread_start(attach_thread);
    JNI_VERSION_1_6
}

static VM: OnceLock<jni::JavaVM> = OnceLock::new();

/// Attach the calling thread to the Java VM until it exits (a no-op once attached, and on Java's
/// own threads).
///
/// Two parties attach the core's threads on their own, and they trip over each other. mpv's
/// `audiotrack` output calls Java from whichever thread runs a player command (pause, seek, stop):
/// it attaches a detached thread once and keeps that `JNIEnv` for the thread's life. JNA attaches
/// a detached thread for a callback (an event to the listener, a finished future) and detaches it
/// again when the callback returns, and it goes on detaching a thread it first saw detached, also
/// after mpv attached it. mpv's `JNIEnv` is then a dangling pointer, and the next pause from that
/// thread crashes in `CallVoidMethod`. A thread that was already attached when JNA and mpv first
/// meet it is left alone by both, so every thread of the core is attached here before either
/// does: the runtime's threads as they start, and any other thread right before it calls out.
pub(crate) fn attach_thread() {
    if let Some(vm) = VM.get() {
        if let Err(e) = vm.attach_current_thread_permanently() {
            log(6, &format!("attach_thread: {e}"));
        }
    }
}

fn log(prio: c_int, text: &str) {
    let mut bytes: Vec<u8> = text.bytes().filter(|b| *b != 0).collect();
    bytes.push(0);
    unsafe { __android_log_write(prio, c"SpotlessCore".as_ptr(), bytes.as_ptr().cast()) };
}

/// `tracing`'s console writer on Android: one logcat line per event (tag `SpotlessCore`).
#[derive(Default)]
pub(crate) struct Logcat(Vec<u8>);

impl std::io::Write for Logcat {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        self.0.extend_from_slice(buf);
        Ok(buf.len())
    }
    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

impl Drop for Logcat {
    fn drop(&mut self) {
        let text = String::from_utf8_lossy(&self.0);
        let text = text.trim_end();
        if !text.is_empty() {
            log(4, text);
        }
    }
}

// ── the core, for the JNI functions (they get no `EncoreCore` handle) ─────────────────────────────

static STATE: OnceLock<Arc<AppState>> = OnceLock::new();
static CIPHER: OnceLock<Arc<CipherDeobfuscator>> = OnceLock::new();

pub(crate) fn core_started(state: &Arc<AppState>, cipher: &Arc<CipherDeobfuscator>) {
    let _ = STATE.set(state.clone());
    let _ = CIPHER.set(cipher.clone());
}

// ── diagnostics (the instrumented test in android/core, and bug reports) ──────────────────────────

#[uniffi::export]
impl EncoreCore {
    /// Android only. An mpv property of the deck being heard, as a string (`current-ao`,
    /// `audio-params/samplerate`, `mpv-version`, …). `None` when mpv has no value for it.
    pub fn debug_mpv_property(&self, name: String) -> Option<String> {
        self.state.player.raw_mpv().get_property::<String>(&name).ok()
    }

    /// Android only. Run YouTube's `n` (throttling) transform on `n` in the cipher's JS engine
    /// (QuickJS): fetches and analyses the current player.js on first use. `None` when the
    /// engine could not produce a different value, i.e. the cipher does not work.
    pub async fn debug_cipher_n(&self, n: String) -> R<Option<String>> {
        let cipher = CIPHER.get().cloned().ok_or_else(|| CoreError::Failed("core not started".into()))?;
        on_rt(async move {
            let url = format!("https://rr1---sn-x.googlevideo.com/videoplayback?id=1&n={}&x=1", urlencode(&n));
            let out = cipher.transform_n_param_in_url(&url).await;
            let new = encore_core::cipher::n_param_span(&out).map(|(a, b)| out[a..b].to_owned());
            Ok(new.filter(|_| out != url))
        })
        .await
    }

    /// Android only. Run YouTube's signature function on `s` (a `signatureCipher`'s scrambled
    /// signature) in the same engine: the step a WEB_REMIX stream URL is signed with. `None`
    /// when the cipher cannot sign.
    pub async fn debug_cipher_signature(&self, s: String) -> R<Option<String>> {
        let cipher = CIPHER.get().cloned().ok_or_else(|| CoreError::Failed("core not started".into()))?;
        on_rt(async move {
            let base = "https://rr1---sn-x.googlevideo.com/videoplayback?id=1";
            let sc = format!("s={}&sp=sig&url={}", urlencode(&s), urlencode(base));
            let out = cipher.deobfuscate_stream_url(&sc, "debug").await;
            Ok(out.and_then(|u| u.split_once("&sig=").map(|(_, sig)| sig.to_owned())))
        })
        .await
    }
}

/// Percent-encode everything but unreserved characters (an `n` value is `[A-Za-z0-9_-]` anyway).
fn urlencode(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

// ── network status ────────────────────────────────────────────────────────────────────────────────

type NetCb = Box<dyn Fn(bool, bool) + Send + Sync>;

#[derive(Default)]
struct Net {
    cb: Option<NetCb>,
    /// What Kotlin last reported, replayed to a monitor that starts later.
    last: Option<(bool, bool)>,
    /// Counts the networks reported: a watch on an earlier one stops.
    seq: u64,
    /// The network being watched is unvalidated, with this `metered`.
    unvalidated: Option<bool>,
}

impl Net {
    fn tell(&mut self, online: bool, metered: bool) {
        self.last = Some((online, metered));
        if let Some(cb) = &self.cb {
            cb(online, metered);
        }
    }
}

fn net() -> &'static Mutex<Net> {
    static NET: OnceLock<Mutex<Net>> = OnceLock::new();
    NET.get_or_init(Default::default)
}

/// `Host::start_network_monitor` on Android: keep the callback for [`EncoreCore::network_changed`].
pub(crate) fn start_network_monitor(cb: NetCb) -> bool {
    let mut n = net().lock().unwrap_or_else(|e| e.into_inner());
    if let Some((online, metered)) = n.last {
        cb(online, metered);
    }
    n.cb = Some(cb);
    true
}

#[uniffi::export]
impl EncoreCore {
    /// Android only. The network changed (`ConnectivityManager.NetworkCallback`): `online` = a
    /// validated network exists, `metered` = it is not `NET_CAPABILITY_NOT_METERED` (or Data Saver
    /// is on). Call once right after construction with the current status, then on every change.
    pub fn network_changed(&self, online: bool, metered: bool) {
        let mut n = net().lock().unwrap_or_else(|e| e.into_inner());
        n.seq += 1;
        n.unvalidated = None;
        n.tell(online, metered);
    }

    /// Android only. As `network_changed`, for a network that offers internet but that Android has
    /// not validated: online, until the internet itself turns out not to answer
    /// (`downloads::net::watch_unvalidated`).
    pub fn network_unvalidated(&self, metered: bool) {
        let mut n = net().lock().unwrap_or_else(|e| e.into_inner());
        if n.unvalidated == Some(metered) {
            return; // The same network again (its signal strength changed): the watch runs on.
        }
        n.seq += 1;
        n.unvalidated = Some(metered);
        n.tell(true, metered);
        let seq = n.seq;
        drop(n);
        let current = move || net().lock().unwrap_or_else(|e| e.into_inner()).seq == seq;
        let tell = move |online| {
            let mut n = net().lock().unwrap_or_else(|e| e.into_inner());
            if n.seq == seq {
                n.tell(online, metered);
            }
        };
        encore_core::rt::spawn(encore_core::downloads::net::watch_unvalidated(
            current,
            tell,
            encore_core::http::internet_reachable,
        ));
    }
}

// ── video surface ─────────────────────────────────────────────────────────────────────────────────

/// The attached surface's global ref: mpv holds the raw pointer as its `wid`.
static SURFACE: Mutex<Option<GlobalRef>> = Mutex::new(None);

fn detach(state: &AppState) {
    let mut slot = SURFACE.lock().unwrap_or_else(|e| e.into_inner());
    if slot.is_some() {
        state.player.clear_video_window();
        *slot = None; // the global ref is released only after mpv let go of it
    }
}

/// `SpotlessNative.attachSurface(surface)`: draw the picture into `surface` (mpv's `wid`). Call
/// from `SurfaceHolder.Callback.surfaceCreated`; a surface attached earlier is detached first.
/// False when the core is not running yet or mpv refused the surface.
#[no_mangle]
pub extern "system" fn Java_app_spotless_core_ffi_SpotlessNative_attachSurface(
    env: JNIEnv,
    _class: JClass,
    surface: JObject,
) -> jboolean {
    let Some(state) = STATE.get() else { return JNI_FALSE };
    detach(state);
    if surface.is_null() {
        return JNI_FALSE;
    }
    let global = match env.new_global_ref(&surface) {
        Ok(g) => g,
        Err(e) => {
            tracing::warn!(error = %e, "video: no global ref for the surface");
            return JNI_FALSE;
        }
    };
    let wid = global.as_obj().as_raw() as i64;
    let mut slot = SURFACE.lock().unwrap_or_else(|e| e.into_inner());
    match state.player.set_video_window(wid) {
        Ok(()) => {
            *slot = Some(global);
            state.player.refresh_video_window();
            JNI_TRUE
        }
        Err(e) => {
            tracing::warn!(error = %e, "video: mpv refused the surface");
            state.player.clear_video_window();
            JNI_FALSE
        }
    }
}

/// `SpotlessNative.detachSurface()`: close mpv's video output and let go of the surface. Call
/// from `surfaceDestroyed`, which may only return once nothing draws into the surface any more;
/// this returns when mpv has stopped. The sound plays on.
#[no_mangle]
pub extern "system" fn Java_app_spotless_core_ffi_SpotlessNative_detachSurface(_env: JNIEnv, _class: JClass) {
    if let Some(state) = STATE.get() {
        detach(state);
    }
}

/// `SpotlessNative.surfaceSize(width, height)`: from `surfaceChanged`.
#[no_mangle]
pub extern "system" fn Java_app_spotless_core_ffi_SpotlessNative_surfaceSize(
    _env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
) {
    if let Some(state) = STATE.get() {
        state.player.set_video_surface_size(width, height);
    }
}
