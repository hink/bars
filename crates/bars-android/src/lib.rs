//! The Android app's way into Bars: the JNI functions behind
//! `xyz.hink.bars.Native`, and the [`Host`] that lets the controller read
//! the focused field and insert text through the app's accessibility
//! service.
//!
//! Everything crosses as JSON strings, so the Kotlin side needs no JNI code
//! of its own: commands go in through `Native.send`, events come back
//! through `Host.onEvent`.

#![cfg(target_os = "android")]

use std::ffi::c_void;
use std::path::PathBuf;
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::jstring;
use jni::{JNIEnv, JavaVM};
use parking_lot::Mutex;
use serde_json::{Value, json};

use bars_core::config::Config;
use bars_core::controller::{self, Command, ControllerHandle, Event, NoticeKind, Phase};
use bars_core::engine::EngineStatus;
use bars_core::platform::android::Host;
use bars_core::platform::focus::Focus;
use bars_core::polish::PolishStatus;
use bars_core::text::Surroundings;
use bars_core::{models, paths};

struct Java {
    vm: JavaVM,
    /// The Kotlin `Host`.
    host: GlobalRef,
    /// The application context, which cpal reaches through ndk-context.
    _context: GlobalRef,
}

static JAVA: OnceLock<Java> = OnceLock::new();
static CONTROLLER: OnceLock<ControllerHandle> = OnceLock::new();
/// The controller's settings as last reported (it owns them).
static CONFIG: Mutex<Option<Config>> = Mutex::new(None);

impl Java {
    /// Runs `f` on this thread, attached to the VM, in its own frame of
    /// local references (threads stay attached, so they'd pile up). A Java
    /// exception is logged and cleared.
    fn call<T>(&self, f: impl FnOnce(&mut JNIEnv) -> jni::errors::Result<T>) -> Option<T> {
        let mut env = self.vm.attach_current_thread_permanently().ok()?;
        let result = env.with_local_frame(16, |env| f(env));
        match result {
            Ok(v) => Some(v),
            Err(e) => {
                if env.exception_check().unwrap_or(false) {
                    let _ = env.exception_describe();
                    let _ = env.exception_clear();
                }
                log::warn!("jni: {e}");
                None
            }
        }
    }

    /// Calls a host method that takes a string and returns a boolean.
    fn call_bool(&self, method: &str, arg: &str) -> bool {
        self.call(|env| {
            let s = env.new_string(arg)?;
            env.call_method(&self.host, method, "(Ljava/lang/String;)Z", &[JValue::Object(&s)])?.z()
        })
        .unwrap_or(false)
    }

    fn event(&self, json: &str) {
        self.call(|env| {
            let s = env.new_string(json)?;
            env.call_method(&self.host, "onEvent", "(Ljava/lang/String;)V", &[JValue::Object(&s)])?;
            Ok(())
        });
    }
}

struct JavaHost;

impl Host for JavaHost {
    fn focus(&self, field_chars: Option<usize>) -> Focus {
        let Some(java) = JAVA.get() else { return Focus::default() };
        let chars = field_chars.map_or(-1, |n| n.min(i32::MAX as usize) as i32);
        let json = java
            .call(|env| {
                let r = env.call_method(&java.host, "focus", "(I)Ljava/lang/String;", &[JValue::Int(chars)])?.l()?;
                if r.is_null() {
                    return Ok(None);
                }
                let s: String = env.get_string(&JString::from(r))?.into();
                Ok(Some(s))
            })
            .flatten();
        json.and_then(|j| serde_json::from_str::<Value>(&j).ok()).map(|v| focus_from_json(&v)).unwrap_or_default()
    }

    fn insert(&self, text: &str) -> bool {
        JAVA.get().is_some_and(|java| java.call_bool("insert", text))
    }

    fn copy(&self, text: &str) -> bool {
        JAVA.get().is_some_and(|java| java.call_bool("copy", text))
    }
}

/// `{"app": "com.whatsapp", "name": "WhatsApp", "field": {"before": …,
/// "selected": …, "after": …}}`; no field for password fields, or when
/// the app doesn't expose its text.
fn focus_from_json(v: &Value) -> Focus {
    let s = |v: &Value, k: &str| v.get(k).and_then(Value::as_str).map(str::to_string);
    let field = v.get("field").filter(|f| f.is_object()).map(|f| Surroundings {
        before: s(f, "before").unwrap_or_default(),
        selected: s(f, "selected").unwrap_or_default(),
        after: s(f, "after").unwrap_or_default(),
    });
    Focus { app: s(v, "app"), name: s(v, "name"), pid: None, window_title: None, field, agent: None }
}

fn engine_json(s: &EngineStatus) -> Value {
    match s {
        EngineStatus::Missing(id) => json!({"t": "engine", "status": "missing", "id": id}),
        EngineStatus::Loading(id) => json!({"t": "engine", "status": "loading", "id": id}),
        EngineStatus::Ready { id, load_ms } => json!({"t": "engine", "status": "ready", "id": id, "loadMs": load_ms}),
        EngineStatus::Unloaded(id) => json!({"t": "engine", "status": "unloaded", "id": id}),
        EngineStatus::Failed { id, error } => json!({"t": "engine", "status": "failed", "id": id, "error": error}),
    }
}

fn polish_json(s: &PolishStatus) -> Value {
    let (status, error) = match s {
        PolishStatus::Off => ("off", None),
        PolishStatus::Missing => ("missing", None),
        PolishStatus::Loading => ("loading", None),
        PolishStatus::Ready => ("ready", None),
        PolishStatus::Unloaded => ("unloaded", None),
        PolishStatus::Failed(e) => ("failed", Some(e.as_str())),
        PolishStatus::Unsupported => ("unsupported", None),
    };
    json!({"t": "polish", "status": status, "error": error})
}

/// The events the app shows; the rest are desktop matters (shortcuts,
/// permissions, the tray).
fn event_json(ev: &Event) -> Option<Value> {
    Some(match ev {
        Event::Phase(Phase::Idle) => json!({"t": "phase", "phase": "idle"}),
        Event::Phase(Phase::Recording { locked }) => json!({"t": "phase", "phase": "recording", "locked": locked}),
        Event::Phase(Phase::Transcribing) => json!({"t": "phase", "phase": "transcribing"}),
        Event::Level(v) => json!({"t": "level", "v": v}),
        Event::Engine(s) => engine_json(s),
        Event::Polish(s) => polish_json(s),
        Event::Download { id, done, total } => json!({"t": "download", "id": id, "done": done, "total": total}),
        Event::DownloadFinished { id, error } => json!({"t": "downloaded", "id": id, "error": error}),
        Event::Transcript(text) => json!({"t": "transcript", "text": text}),
        Event::Dictated(entry) => json!({"t": "dictated", "entry": entry}),
        Event::History { entries, stats } => json!({
            "t": "history",
            "entries": entries,
            "stats": {
                "dictations": stats.dictations,
                "words": stats.words,
                "wpm": stats.wpm,
                "minutesSaved": stats.minutes_saved,
                "streakDays": stats.streak_days,
            },
        }),
        Event::Notice { kind, text } => json!({
            "t": "notice",
            "kind": match kind {
                NoticeKind::Info => "info",
                NoticeKind::Warning => "warning",
                NoticeKind::Error => "error",
            },
            "text": text,
        }),
        Event::PasteFailed(text) => json!({"t": "pasteFailed", "text": text}),
        Event::Learned { from, to } => json!({"t": "learned", "from": from, "to": to}),
        Event::LearningAvailable(on) => json!({"t": "learning", "available": on}),
        Event::Config(_) => json!({"t": "config"}),
        _ => return None,
    })
}

/// Settings that differ on a phone, for a first start.
fn phone_defaults(cfg: &mut Config) {
    // Polish takes most of a second on a phone: people turn it on.
    cfg.text.polish = false;
    // An open microphone shows the privacy dot all the time.
    cfg.audio.keep_warm = false;
    // Muting other audio isn't done on Android.
    cfg.audio.mute_others = false;
    // Updates come with the app.
    cfg.ui.check_updates = false;
}

fn string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(Into::into)
}

fn to_jstring(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// `Native.start(context, filesDir, host)`: starts Bars once per process.
#[unsafe(no_mangle)]
pub extern "system" fn Java_xyz_hink_bars_Native_start<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    context: JObject<'l>,
    files_dir: JString<'l>,
    host: JObject<'l>,
) {
    if CONTROLLER.get().is_some() {
        return;
    }
    android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info).with_tag("bars"));
    let Some(dir) = string(&mut env, &files_dir) else { return };
    let java = (|| -> jni::errors::Result<Java> {
        Ok(Java { vm: env.get_java_vm()?, host: env.new_global_ref(&host)?, _context: env.new_global_ref(&context)? })
    })();
    let java = match java {
        Ok(j) => j,
        Err(e) => {
            log::error!("start: {e}");
            return;
        }
    };
    // SAFETY: both pointers stay valid for the life of the process (the
    // context is a global reference held in JAVA).
    unsafe {
        ndk_context::initialize_android_context(
            java.vm.get_java_vm_pointer() as *mut c_void,
            java._context.as_obj().as_raw() as *mut c_void,
        );
    }
    if JAVA.set(java).is_err() {
        return;
    }
    paths::set_base_dir(PathBuf::from(dir));
    bars_core::platform::android::set_host(Box::new(JavaHost));

    let path = paths::config_file();
    let first = !path.exists();
    let mut cfg = Config::load_or_default(&path);
    if first {
        phone_defaults(&mut cfg);
        if let Err(e) = cfg.save(&path) {
            log::warn!("saving settings: {e:#}");
        }
    }
    *CONFIG.lock() = Some(cfg.clone());

    let (tx, rx) = async_channel::unbounded();
    let handle = controller::spawn(cfg, tx);
    let _ = CONTROLLER.set(handle);
    std::thread::Builder::new()
        .name("bars-events".into())
        .spawn(move || {
            while let Ok(ev) = rx.recv_blocking() {
                if let Event::Config(cfg) = &ev {
                    *CONFIG.lock() = Some((**cfg).clone());
                }
                if let (Some(json), Some(java)) = (event_json(&ev), JAVA.get()) {
                    java.event(&json.to_string());
                }
            }
        })
        .expect("spawn event thread");
    log::info!("started");
}

/// `Native.send(command, arg)`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_xyz_hink_bars_Native_send<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    command: JString<'l>,
    arg: JString<'l>,
) {
    let Some(controller) = CONTROLLER.get() else { return };
    let Some(command) = string(&mut env, &command) else { return };
    let arg = string(&mut env, &arg).unwrap_or_default();
    let cmd = match command.as_str() {
        "toggle" => Command::Toggle,
        "finish" => Command::Finish,
        "cancel" => Command::Cancel,
        "download" => Command::DownloadModel(arg),
        "cancelDownload" => Command::CancelDownload(arg),
        "deleteModel" => Command::DeleteModel(arg),
        "micTest" => Command::MicTest(arg == "1"),
        "pasteLast" => Command::PasteLast,
        "copy" => Command::CopyText(arg),
        "deleteEntry" => match arg.parse() {
            Ok(id) => Command::DeleteEntry(id),
            Err(_) => return,
        },
        "clearHistory" => Command::ClearHistory,
        "undoLearned" => match arg.split_once('\n') {
            Some((from, to)) => Command::UndoLearned { from: from.into(), to: to.into() },
            None => return,
        },
        "setConfig" => match serde_json::from_str::<Config>(&arg) {
            Ok(cfg) => {
                *CONFIG.lock() = Some(cfg.clone());
                Command::SetConfig(Box::new(cfg))
            }
            Err(e) => {
                log::warn!("setConfig: {e}");
                return;
            }
        },
        other => {
            log::warn!("unknown command {other:?}");
            return;
        }
    };
    controller.send(cmd);
}

/// `Native.config()`: the settings, as JSON.
#[unsafe(no_mangle)]
pub extern "system" fn Java_xyz_hink_bars_Native_config<'l>(mut env: JNIEnv<'l>, _class: JClass<'l>) -> jstring {
    let json = CONFIG.lock().as_ref().and_then(|c| serde_json::to_string(c).ok()).unwrap_or_else(|| "{}".into());
    to_jstring(&mut env, &json)
}

/// `Native.models()`: every model, speech and polish, as JSON.
#[unsafe(no_mangle)]
pub extern "system" fn Java_xyz_hink_bars_Native_models<'l>(mut env: JNIEnv<'l>, _class: JClass<'l>) -> jstring {
    let list: Vec<Value> = models::all()
        .map(|m| {
            json!({
                "id": m.id,
                "name": m.name,
                "tagline": m.tagline,
                "polish": m.family == models::Family::Polish,
                "languages": m.languages,
                "size": m.size_bytes(),
                "installed": m.is_installed(),
            })
        })
        .collect();
    to_jstring(&mut env, &Value::Array(list).to_string())
}
