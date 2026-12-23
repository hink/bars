//! Android: the app (an accessibility service, in Kotlin) reads the focused
//! field and inserts text. It hands Bars a [`Host`] at startup; until then,
//! nothing has focus and nothing can be inserted.

use std::sync::OnceLock;

use super::focus::Focus;

/// What the app does for Bars.
pub trait Host: Send + Sync + 'static {
    /// What has focus, with up to `field_chars` characters of the field on
    /// each side of the cursor (None: none of its text).
    fn focus(&self, field_chars: Option<usize>) -> Focus;
    /// Puts `text` into the focused field, replacing what's selected.
    /// Whether it went in.
    fn insert(&self, text: &str) -> bool;
    /// Copies `text` to the clipboard.
    fn copy(&self, text: &str) -> bool;
}

static HOST: OnceLock<Box<dyn Host>> = OnceLock::new();

/// Called once, by the app, before the controller starts.
pub fn set_host(host: Box<dyn Host>) {
    if HOST.set(host).is_err() {
        log::warn!("android: host already set");
    }
}

pub(crate) fn host() -> Option<&'static dyn Host> {
    HOST.get().map(|h| h.as_ref())
}
