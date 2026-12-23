package xyz.hink.bars

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class Phase { Idle, Recording, Transcribing }

data class Model(
    val id: String,
    val name: String,
    val tagline: String,
    val polish: Boolean,
    val languages: String,
    val size: Long,
    val installed: Boolean,
)

data class Progress(val done: Long, val total: Long) {
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

data class Entry(val id: Long, val text: String, val at: String, val words: Int)

data class Stats(val dictations: Int, val words: Int, val wpm: Double, val minutesSaved: Double, val streakDays: Int)

data class Notice(val kind: String, val text: String)

/** Everything the screens and the bubble show. */
data class BarsState(
    val phase: Phase = Phase.Idle,
    /** Hands-free: recording goes on until the bubble is tapped again. */
    val locked: Boolean = false,
    /** The speech model: missing, loading, ready, unloaded or failed. */
    val engine: String = "loading",
    val engineError: String? = null,
    /** Polish: off, missing, loading, ready, unloaded, failed. */
    val polish: String = "off",
    val models: List<Model> = emptyList(),
    val downloads: Map<String, Progress> = emptyMap(),
    val downloadErrors: Map<String, String> = emptyMap(),
    val config: String = "{}",
    val history: List<Entry> = emptyList(),
    val stats: Stats? = null,
    /** Dictations finished since the app started. */
    val transcripts: Int = 0,
    val serviceOn: Boolean = false,
) {
    val cfg: JSONObject get() = JSONObject(config)
    fun model(id: String): Model? = models.firstOrNull { it.id == id }
    val speechModelId: String get() = cfg.optJSONObject("model")?.optString("id").orEmpty().ifEmpty { "parakeet-ultra" }
    val polishModelId: String get() = cfg.optJSONObject("text")?.optString("polish_model").orEmpty()
}

fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key)

/** A section of the settings ("text", "audio", …), made if missing. */
fun JSONObject.section(name: String): JSONObject = optJSONObject(name) ?: JSONObject().also { put(name, it) }

class BarsApp : Application(), Host {
    companion object {
        lateinit var app: BarsApp
            private set
    }

    val state = MutableStateFlow(BarsState())
    /** Microphone level while recording, 0..1 (kept apart: it changes often). */
    val level = MutableStateFlow(0f)
    val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 16)

    /** The accessibility service, while Android has it running. */
    @Volatile
    var service: BarsService? = null
        set(value) {
            field = value
            state.update { it.copy(serviceOn = value != null) }
            Setup.refresh(this)
        }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var clipboard: ClipboardManager

    override fun onCreate() {
        super.onCreate()
        app = this
        clipboard = getSystemService(ClipboardManager::class.java)
        Native.start(this, filesDir.absolutePath, this)
        refreshModels()
        state.update { it.copy(config = Native.config()) }
    }

    fun send(command: String, arg: String? = null) = Native.send(command, arg)

    fun refreshModels() {
        val arr = JSONArray(Native.models())
        val list = (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            Model(
                id = m.getString("id"),
                name = m.getString("name"),
                tagline = m.optString("tagline"),
                polish = m.optBoolean("polish"),
                languages = m.optString("languages"),
                size = m.optLong("size"),
                installed = m.optBoolean("installed"),
            )
        }
        state.update { it.copy(models = list) }
    }

    /** Changes the settings; the core applies and saves them. */
    fun updateConfig(change: (JSONObject) -> Unit) {
        val cfg = state.value.cfg
        change(cfg)
        val json = cfg.toString()
        state.update { it.copy(config = json) }
        Native.send("setConfig", json)
    }

    /** Copies text; `sensitive` keeps it out of Android's clipboard preview. */
    fun copyText(text: String, sensitive: Boolean = false): Boolean = onMain {
        val clip = ClipData.newPlainText("Bars", text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }
        clipboard.setPrimaryClip(clip)
        true
    } ?: false

    /** Runs `f` on the main thread and waits for it (null after a timeout). */
    fun <T> onMain(timeoutMs: Long = 2000, f: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        val latch = CountDownLatch(1)
        var result: T? = null
        main.post {
            try {
                result = f()
            } finally {
                latch.countDown()
            }
        }
        return if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result else null
    }

    override fun focus(chars: Int): String? = service?.focusJson(chars)

    override fun insert(text: String): Boolean = service?.insert(text) ?: false

    override fun copy(text: String): Boolean = copyText(text)

    override fun onEvent(json: String) {
        val e = JSONObject(json)
        if (e.optString("t") == "level") {
            level.value = e.optDouble("v", 0.0).toFloat()
            return
        }
        main.post { handle(e) }
    }

    private fun handle(e: JSONObject) {
        when (e.optString("t")) {
            "phase" -> {
                val phase = when (e.optString("phase")) {
                    "recording" -> Phase.Recording
                    "transcribing" -> Phase.Transcribing
                    else -> Phase.Idle
                }
                if (phase != Phase.Recording) level.value = 0f
                state.update { it.copy(phase = phase, locked = e.optBoolean("locked")) }
            }
            "engine" -> state.update { it.copy(engine = e.optString("status"), engineError = e.str("error")) }
            "polish" -> state.update { it.copy(polish = e.optString("status")) }
            "download" -> {
                val id = e.getString("id")
                val p = Progress(e.optLong("done"), e.optLong("total"))
                state.update { it.copy(downloads = it.downloads + (id to p), downloadErrors = it.downloadErrors - id) }
            }
            "downloaded" -> {
                val id = e.getString("id")
                val error = e.str("error")
                state.update {
                    it.copy(
                        downloads = it.downloads - id,
                        downloadErrors = if (error != null && error != "cancelled") it.downloadErrors + (id to error) else it.downloadErrors - id,
                    )
                }
                refreshModels()
            }
            "transcript" -> state.update { it.copy(transcripts = it.transcripts + 1) }
            "dictated" -> e.optJSONObject("entry")?.let(::entry)?.let { en ->
                state.update { it.copy(history = listOf(en) + it.history.filter { h -> h.id != en.id }) }
            }
            "history" -> {
                val arr = e.optJSONArray("entries") ?: JSONArray()
                val list = (0 until arr.length()).map { entry(arr.getJSONObject(it)) }.sortedByDescending { it.id }
                val s = e.optJSONObject("stats")
                val stats = s?.let { Stats(it.optInt("dictations"), it.optInt("words"), it.optDouble("wpm"), it.optDouble("minutesSaved"), it.optInt("streakDays")) }
                state.update { it.copy(history = list, stats = stats) }
            }
            "notice" -> notices.tryEmit(Notice(e.optString("kind"), e.optString("text")))
            "pasteFailed" -> {
                val text = e.optString("text")
                if (text.isNotBlank() && copyText(text)) {
                    notices.tryEmit(Notice("info", "No text box had focus. Your words are copied: paste them where you want."))
                }
            }
            "learned" -> notices.tryEmit(Notice("info", "Bars learned \u201c${e.optString("to")}\u201d for \u201c${e.optString("from")}\u201d"))
            "config" -> state.update { it.copy(config = Native.config()) }
        }
    }

    private fun entry(o: JSONObject) = Entry(o.optLong("id"), o.optString("text"), o.optString("at"), o.optInt("words"))
}
