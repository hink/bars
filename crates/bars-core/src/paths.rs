//! Filesystem locations. Inside Flatpak these resolve to `~/.var/app/<id>/...`
//! automatically because the sandbox rewrites the XDG variables.

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

pub const APP_ID: &str = "xyz.hink.Bars";
pub const APP_DIR: &str = "bars";

/// Where settings and data go when the platform has no XDG-style folders
/// (Android: the app's files folder). Set once, before anything is read.
static BASE: OnceLock<PathBuf> = OnceLock::new();

pub fn set_base_dir(dir: PathBuf) {
    if BASE.set(dir).is_err() {
        log::warn!("paths: base folder already set");
    }
}

fn ensure(dir: PathBuf) -> PathBuf {
    let _ = std::fs::create_dir_all(&dir);
    dir
}

pub fn config_dir() -> PathBuf {
    if let Some(base) = BASE.get() {
        return ensure(base.join("config"));
    }
    ensure(
        dirs::config_dir()
            .unwrap_or_else(|| PathBuf::from("."))
            .join(APP_DIR),
    )
}

pub fn data_dir() -> PathBuf {
    if let Some(base) = BASE.get() {
        return ensure(base.join("data"));
    }
    ensure(
        dirs::data_dir()
            .unwrap_or_else(|| PathBuf::from("."))
            .join(APP_DIR),
    )
}

pub fn models_dir() -> PathBuf {
    ensure(data_dir().join("models"))
}

pub fn config_file() -> PathBuf {
    config_dir().join("config.toml")
}

pub fn history_file() -> PathBuf {
    data_dir().join("history.jsonl")
}

pub fn is_flatpak() -> bool {
    Path::new("/.flatpak-info").exists()
}

/// This program's path, as it was when first asked; `main` asks at startup.
/// Once an update has replaced the binary, Linux names the running one
/// "… (deleted)", so asking then would give the wrong path.
pub fn exe() -> Option<&'static Path> {
    static EXE: OnceLock<Option<PathBuf>> = OnceLock::new();
    EXE.get_or_init(|| std::env::current_exe().ok()).as_deref()
}
