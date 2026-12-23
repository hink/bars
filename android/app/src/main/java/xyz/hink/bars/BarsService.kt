package xyz.hink.bars

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.annotation.TargetApi
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Bars's accessibility service: shows the bubble while a text field has
 * focus and a keyboard is up, reads the text around the cursor, and puts
 * dictations into the field.
 *
 * On Android 13 and later it types like a keyboard does (an input
 * connection of its own, next to the keyboard in use), so text goes in at
 * the cursor with the field's formatting and undo intact. Before that, it
 * sets the field's text, or pastes where that doesn't work.
 */
class BarsService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var bubble: Bubble? = null
    private val evaluateSoon = Runnable { evaluate() }
    private val labels = HashMap<String, String?>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        val app = BarsApp.app
        val b = Bubble(this)
        bubble = b
        app.service = this
        val s = MainScope()
        scope = s
        s.launch { app.state.collect { b.update(it) } }
        s.launch { app.level.collect { b.level(it) } }
        s.launch {
            app.notices.collect { n ->
                Toast.makeText(this@BarsService, n.text, if (n.text.length > 60) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
        }
        evaluate()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        main.removeCallbacks(evaluateSoon)
        main.postDelayed(evaluateSoon, 60)
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        if (BarsApp.app.service === this) BarsApp.app.service = null
        main.removeCallbacks(evaluateSoon)
        scope?.cancel()
        scope = null
        bubble?.remove()
        bubble = null
    }

    @TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            main.removeCallbacks(evaluateSoon)
            main.postDelayed(evaluateSoon, 60)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            main.removeCallbacks(evaluateSoon)
            main.postDelayed(evaluateSoon, 60)
        }
    }

    /** The field Bars types into like a keyboard (Android 13+), if any. */
    private fun editor(): InputMethod? =
        if (Build.VERSION.SDK_INT >= 33) inputMethod?.takeIf { it.currentInputStarted } else null

    /** The last field [focusedField] found inside a focused view. */
    @Volatile
    private var lastField: AccessibilityNodeInfo? = null

    private fun focusedField(): AccessibilityNodeInfo? =
        try {
            val focus = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            when {
                focus == null -> null
                focus.isEditable -> focus
                // Compose apps report their whole view as focused; the field is a node inside it.
                else -> lastField?.takeIf { it.refresh() && it.isFocused && it.isEditable }
                    ?: focusedEditable(focus, IntArray(1)).also { lastField = it }
            }
        } catch (_: Exception) {
            null
        }

    /** The focused text field under [node], looking at no more than 500 nodes. */
    private fun focusedEditable(node: AccessibilityNodeInfo, seen: IntArray): AccessibilityNodeInfo? {
        if (node.isFocused && node.isEditable) return node
        for (i in 0 until node.childCount) {
            if (++seen[0] > 500) return null
            val child = node.getChild(i) ?: continue
            focusedEditable(child, seen)?.let { return it }
        }
        return null
    }

    /** Shows the bubble while a text field has focus and a keyboard is up. */
    fun evaluate() {
        val b = bubble ?: return
        val ime = try {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        } catch (_: Exception) {
            null
        }
        if (ime == null) {
            // No keyboard, no bubble: don't search the app for a field.
            b.place(field = false, imeTop = null, anchor = null)
            return
        }
        val imeTop = Rect().also(ime::getBoundsInScreen).top
        val node = focusedField()
        val info = editor()?.currentInputEditorInfo
        val editing = node != null || info != null
        val password = node?.isPassword == true || (info != null && isPassword(info.inputType))
        b.place(field = editing && !password, imeTop = imeTop, anchor = anchor(node, imeTop))
    }

    /**
     * The line the bubble sits above: the top of the focused field when it's
     * a short one sitting on the keyboard (a chat or search box, with its
     * send button beside it), otherwise the keyboard's top edge. The field
     * grows as it fills, so text changes move the bubble too.
     */
    private fun anchor(node: AccessibilityNodeInfo?, imeTop: Int): Int {
        node ?: return imeTop
        val r = Rect().also(node::getBoundsInScreen)
        val dp = resources.displayMetrics.density
        val docked = !r.isEmpty && r.top < imeTop && r.bottom > imeTop - 120 * dp && r.height() < 180 * dp
        return if (docked) r.top else imeTop
    }

    // Called on the core's threads.

    fun focusJson(chars: Int): String? {
        val im = editor()
        val info = im?.currentInputEditorInfo
        val node = focusedField()
        val pkg = info?.packageName ?: node?.packageName?.toString() ?: return null
        val o = JSONObject().put("app", pkg)
        label(pkg)?.let { o.put("name", it) }
        val password = node?.isPassword == true || (info != null && isPassword(info.inputType))
        if (chars >= 0 && !password) {
            surroundings(im, node, chars)?.let { o.put("field", it) }
        }
        return o.toString()
    }

    private fun surroundings(im: InputMethod?, node: AccessibilityNodeInfo?, chars: Int): JSONObject? {
        if (im != null && Build.VERSION.SDK_INT >= 33) {
            val st = try {
                im.currentInputConnection?.getSurroundingText(chars, chars, 0)
            } catch (_: Exception) {
                null
            }
            if (st != null) {
                val t = st.text.toString()
                val s = st.selectionStart.coerceIn(0, t.length)
                val e = st.selectionEnd.coerceIn(s, t.length)
                return field(t.substring(0, s), t.substring(s, e), t.substring(e))
            }
        }
        node ?: return null
        node.refresh()
        val text = nodeText(node)
        val (s, e) = selection(node, text)
        return field(text.substring(max(0, s - chars), s), text.substring(s, e), text.substring(e, min(text.length, e + chars)))
    }

    private fun field(before: String, selected: String, after: String) =
        JSONObject().put("before", before).put("selected", selected).put("after", after)

    fun insert(text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            val ic = editor()?.currentInputConnection
            if (ic != null) {
                ic.commitText(text, 1, null)
                return true
            }
        }
        val node = focusedField() ?: return false
        return setText(node, text) || paste(node, text)
    }

    /** Replaces the field's whole text with the dictation spliced in. */
    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.refresh()
        val old = nodeText(node)
        val (s, e) = selection(node, old)
        val new = old.substring(0, s) + text + old.substring(e)
        if (node.maxTextLength in 0 until new.length) return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, new) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val at = s + text.length
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, at)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, at)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return true
    }

    /** Pastes the dictation (which leaves it on the clipboard). */
    private fun paste(node: AccessibilityNodeInfo, text: String): Boolean =
        BarsApp.app.copyText(text, sensitive = true) && node.performAction(AccessibilityNodeInfo.ACTION_PASTE)

    private fun nodeText(node: AccessibilityNodeInfo): String =
        if (node.isShowingHintText) "" else node.text?.toString().orEmpty()

    private fun selection(node: AccessibilityNodeInfo, text: String): Pair<Int, Int> {
        var s = node.textSelectionStart
        var e = node.textSelectionEnd
        if (s < 0 || e < 0) {
            s = text.length
            e = text.length
        }
        s = s.coerceIn(0, text.length)
        e = e.coerceIn(0, text.length)
        return if (s <= e) s to e else e to s
    }

    private fun label(pkg: String): String? = synchronized(labels) {
        labels.getOrPut(pkg) {
            try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun isPassword(type: Int): Boolean {
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) || (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }
}
