package xyz.hink.bars

import android.content.Context

/**
 * What Bars's core asks of the app. Called on the core's own threads, so
 * implementations must be thread-safe.
 */
interface Host {
    /**
     * What has focus, as JSON: `{"app": "com.whatsapp", "name": "WhatsApp",
     * "field": {"before": …, "selected": …, "after": …}}`, with up to
     * `chars` characters on each side of the cursor. No field for password
     * fields or when `chars` < 0; null when nothing has focus.
     */
    fun focus(chars: Int): String?

    /** Puts `text` into the focused field, replacing the selection. */
    fun insert(text: String): Boolean

    fun copy(text: String): Boolean

    /** A state change, as JSON with its kind in "t" (see crates/bars-android). */
    fun onEvent(json: String)
}

/** Bars's core: libbars_android.so, built from crates/bars-android. */
object Native {
    init {
        System.loadLibrary("bars_android")
    }

    /** Starts the core, once per process. */
    @JvmStatic external fun start(context: Context, filesDir: String, host: Host)

    /** A command: toggle, finish, cancel, download, setConfig, … */
    @JvmStatic external fun send(command: String, arg: String?)

    /** The settings, as JSON (the desktop app's config, field for field). */
    @JvmStatic external fun config(): String

    /** Every speech and polish model, as JSON. */
    @JvmStatic external fun models(): String
}
