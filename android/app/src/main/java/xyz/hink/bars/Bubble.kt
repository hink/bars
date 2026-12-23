package xyz.hink.bars

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Bubble settings, shared with the settings screen. */
object BubblePrefs {
    const val FILE = "bubble"
    const val RIGHT = "right"
    const val LIFT = "lift"
    const val SIZE = "size"
    val sizesDp = listOf(44f, 52f, 60f)
    val sizeNames = listOf("Small", "Medium", "Large")
    const val DEFAULT_SIZE = 1

    fun get(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * The microphone bubble: an accessibility overlay that sits above the
 * keyboard (or above a chat or search box sitting on it, to keep clear of
 * its send button), at the side it was last dragged to.
 *
 * Hold it to talk and let go to insert; tap it to talk hands-free and tap
 * again to insert (the cross cancels). Drag it to move it.
 */
class Bubble(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val prefs = BubblePrefs.get(context)
    private val view = BubbleView(context, this)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Bars"
    }
    private var attached = false
    /** Where the window was last put: gravity, x and y. */
    private var placed = Triple(0, 0, 0)
    private var field = false
    private var imeTop: Int? = null
    /** The line the bubble sits above: the keyboard's top edge, or the top of a field sitting on it. */
    private var anchor: Int? = null
    private var dragging = false
    var state = BarsState()
        private set
    private val busy get() = state.phase != Phase.Idle
    private val prefsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        view.resize()
        layout()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsChanged)
    }

    fun update(s: BarsState) {
        state = s
        view.render(s)
        layout()
    }

    fun level(v: Float) = view.level(v)

    /**
     * A text field has focus (`field`), the keyboard's top edge, and the
     * line the bubble sits above (see [BarsService.anchor]).
     */
    fun place(field: Boolean, imeTop: Int?, anchor: Int?) {
        this.field = field && imeTop != null
        if (imeTop != null) {
            this.imeTop = imeTop
            this.anchor = anchor
        }
        layout()
    }

    private fun layout() {
        // Stay up while a dictation runs, even if the keyboard went away.
        val visible = field || (busy && attached)
        if (!visible) {
            if (attached && !dragging) {
                wm.removeView(view)
                attached = false
            }
            return
        }
        if (!dragging) position()
        if (!attached) {
            wm.addView(view, params)
            attached = true
            placed = spot()
        } else {
            move()
        }
    }

    private fun spot() = Triple(params.gravity, params.x, params.y)

    /** Moves the window to where `params` says, unless it's there already (its size follows the view by itself). */
    private fun move() {
        if (placed == spot()) return
        placed = spot()
        wm.updateViewLayout(view, params)
    }

    private fun position() {
        val kb = imeTop ?: return
        val anchor = min(anchor ?: kb, kb)
        val right = prefs.getBoolean(BubblePrefs.RIGHT, true)
        // Dragged down beside the field (a lift below zero), it still stays above the keyboard.
        val lift = prefs.getInt(BubblePrefs.LIFT, defaultLift).coerceAtLeast(anchor - kb)
        params.gravity = Gravity.TOP or if (right) Gravity.END else Gravity.START
        params.x = dp(6)
        params.y = max(dp(24), anchor - view.fullHeight - lift)
        view.mirrored = !right
    }

    fun dragStart() {
        dragging = true
        // Switch to coordinates from the left edge.
        val loc = IntArray(2).also(view::getLocationOnScreen)
        params.gravity = Gravity.TOP or Gravity.START
        params.x = loc[0]
        params.y = loc[1]
        move()
    }

    fun dragBy(dx: Float, dy: Float, startX: Int, startY: Int) {
        params.x = (startX + dx).roundToInt()
        params.y = (startY + dy).roundToInt()
        move()
    }

    fun origin(): Pair<Int, Int> = params.x to params.y

    fun dragEnd() {
        dragging = false
        val width = context.resources.displayMetrics.widthPixels
        val right = params.x + view.width / 2 > width / 2
        val kb = imeTop
        val lift = if (kb != null) {
            val anchor = min(anchor ?: kb, kb)
            (anchor - (params.y + view.height)).coerceIn(anchor - kb, max(0, anchor - dp(80)))
        } else {
            defaultLift
        }
        prefs.edit().putBoolean(BubblePrefs.RIGHT, right).putInt(BubblePrefs.LIFT, lift).apply()
        layout()
    }

    fun tap() {
        when (state.phase) {
            Phase.Idle -> if (ready()) BarsApp.app.send("toggle")
            Phase.Recording -> BarsApp.app.send("toggle")
            Phase.Transcribing -> {}
        }
    }

    /** Starts push-to-talk; false if it can't start. */
    fun holdStart(): Boolean {
        if (state.phase != Phase.Idle || !ready()) return false
        BarsApp.app.send("toggle")
        return true
    }

    fun holdEnd() = BarsApp.app.send("finish")

    fun cancel() = BarsApp.app.send("cancel")

    /** Whether a dictation can start; if not, says why. */
    private fun ready(): Boolean {
        val problem = when {
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                "Bars needs the microphone. Allow it in Bars."
            state.engine == "missing" && state.downloads.isNotEmpty() -> "The speech model is still downloading."
            state.engine == "missing" -> "Bars needs its speech model. Download it in Bars."
            state.engine == "failed" -> "The speech model didn't load: ${state.engineError ?: "unknown error"}"
            else -> null
        } ?: return true
        Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
        if (state.downloads.isEmpty()) {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return false
    }

    fun remove() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsChanged)
        if (attached) {
            wm.removeViewImmediate(view)
            attached = false
        }
    }

    private val defaultLift get() = dp(4)

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).roundToInt()
}

@SuppressLint("ViewConstructor")
private class BubbleView(context: Context, private val bubble: Bubble) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var size = 0f
    /** Room around the bubble for its level ring and shadow. */
    private val pad = dp(10f)
    private val cancelSize get() = size * 0.74f
    private val gap = dp(8f)
    var mirrored = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private var phase = Phase.Idle
    private var locked = false
    private var ready = true
    private var holding = false
    private var level = 0f
    private var shownLevel = 0f
    private var spin = 0f
    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spin = it.animatedValue as Float
            invalidate()
        }
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WHITE }
    /** The logo's microphone, white, with its sunglasses cut out. */
    private val logo: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.bubble_glyph)
    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val logoRect = RectF()
    /** The logo's bars, as a ring round the bubble. */
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var edgeAt = Float.NaN
    private val cancelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xF0202026.toInt()
        setShadowLayer(dp(4f), 0f, dp(1.5f), 0x55000000)
    }

    init {
        resize()
    }

    fun resize() {
        val i = BubblePrefs.get(context).getInt(BubblePrefs.SIZE, BubblePrefs.DEFAULT_SIZE)
        size = dp(BubblePrefs.sizesDp.getOrElse(i) { BubblePrefs.sizesDp[BubblePrefs.DEFAULT_SIZE] })
        requestLayout()
        invalidate()
    }

    val fullHeight: Int get() = (size + 2 * pad).roundToInt()

    private val showCancel get() = phase == Phase.Recording && locked && !holding

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = size + 2 * pad + if (showCancel) cancelSize + gap else 0f
        setMeasuredDimension(w.roundToInt(), fullHeight)
    }

    // The cancel button goes on the side away from the screen edge.
    private fun mainCx() = if (showCancel && !mirrored) width - pad - size / 2 else pad + size / 2
    private fun cancelCx() = if (!mirrored) pad + cancelSize / 2 else pad + size + gap + cancelSize / 2
    private val cy get() = height / 2f

    fun render(s: BarsState) {
        val hadCancel = showCancel
        phase = s.phase
        locked = s.locked
        ready = s.engine != "missing" && s.engine != "failed"
        if (phase != Phase.Recording) holding = false
        if (phase == Phase.Transcribing) {
            if (!spinner.isStarted) spinner.start()
        } else {
            spinner.cancel()
        }
        if (hadCancel != showCancel) requestLayout()
        invalidate()
    }

    fun level(v: Float) {
        level = v
        if (phase == Phase.Recording) invalidate()
    }

    override fun onDraw(c: Canvas) {
        val cx = mainCx()
        val r = size / 2
        if (phase == Phase.Recording) {
            shownLevel += (min(1f, level * 4f) - shownLevel) * 0.3f
            ring.color = RECORDING and 0x00FFFFFF or 0x50000000
            c.drawCircle(cx, cy, r + pad * shownLevel, ring)
            if (shownLevel > 0.01f) postInvalidateOnAnimation()
        }
        fill.color = if (phase == Phase.Recording) RECORDING else LOGO_BG
        fill.setShadowLayer(dp(4f), 0f, dp(1.5f), 0x66000000)
        c.drawCircle(cx, cy, r, fill)
        if (phase != Phase.Recording) {
            edge.strokeWidth = max(dp(1.5f), r * 0.08f)
            if (!ready) {
                edge.shader = null
                edge.color = DISABLED
                edgeAt = Float.NaN
            } else if (edgeAt != cx + r * 4096f) {
                edge.shader = LinearGradient(cx, cy - r, cx, cy + r, BAR_TOP, BAR_BOTTOM, Shader.TileMode.CLAMP)
                edgeAt = cx + r * 4096f
            }
            c.drawCircle(cx, cy, r - edge.strokeWidth / 2, edge)
        }
        when {
            phase == Phase.Transcribing -> {
                glyph.strokeWidth = r * 0.14f
                val a = r * 0.42f
                c.drawArc(cx - a, cy - a, cx + a, cy + a, spin, 270f, false, glyph)
            }
            showCancel -> {
                val a = r * 0.3f
                c.drawRoundRect(cx - a, cy - a, cx + a, cy + a, r * 0.1f, r * 0.1f, glyphFill)
            }
            else -> logo(c, cx, cy, r)
        }
        if (showCancel) {
            val cc = cancelCx()
            val cr = cancelSize / 2
            c.drawCircle(cc, cy, cr, cancelFill)
            glyph.strokeWidth = cr * 0.16f
            val d = cr * 0.34f
            c.drawLine(cc - d, cy - d, cc + d, cy + d, glyph)
            c.drawLine(cc - d, cy + d, cc + d, cy - d, glyph)
        }
    }

    private fun logo(c: Canvas, cx: Float, cy: Float, r: Float) {
        // The glyph fills its square's height; it stands 1.16 radii tall.
        val h = r * 0.58f
        logoRect.set(cx - h, cy - h, cx + h, cy + h)
        logoPaint.alpha = if (ready || phase != Phase.Idle) 255 else 110
        c.drawBitmap(logo, null, logoRect, logoPaint)
    }

    private enum class Mode { None, Pending, Hold, Drag, Cancel }

    private var mode = Mode.None
    private var downX = 0f
    private var downY = 0f
    private var origin = 0 to 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val startHold = Runnable {
        if (mode == Mode.Pending && bubble.holdStart()) {
            mode = Mode.Hold
            holding = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }

    private fun inCancel(x: Float, y: Float) = showCancel && hypot(x - cancelCx(), y - cy) <= cancelSize / 2 + dp(6f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                mode = if (inCancel(e.x, e.y)) Mode.Cancel else Mode.Pending
                if (mode == Mode.Pending && phase == Phase.Idle) postDelayed(startHold, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.Pending && phase == Phase.Idle && hypot(e.rawX - downX, e.rawY - downY) > slop) {
                    removeCallbacks(startHold)
                    mode = Mode.Drag
                    bubble.dragStart()
                    origin = bubble.origin()
                }
                if (mode == Mode.Drag) bubble.dragBy(e.rawX - downX, e.rawY - downY, origin.first, origin.second)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(startHold)
                when (mode) {
                    Mode.Pending -> {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        bubble.tap()
                    }
                    Mode.Hold -> {
                        holding = false
                        bubble.holdEnd()
                        invalidate()
                    }
                    Mode.Drag -> bubble.dragEnd()
                    Mode.Cancel -> if (inCancel(e.x, e.y)) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        bubble.cancel()
                    }
                    Mode.None -> {}
                }
                mode = Mode.None
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(startHold)
                if (mode == Mode.Hold) {
                    holding = false
                    bubble.holdEnd()
                }
                if (mode == Mode.Drag) bubble.dragEnd()
                mode = Mode.None
            }
        }
        return true
    }

    companion object {
        /** Holding this long starts push-to-talk; shorter is a tap. */
        const val HOLD_MS = 250L
        const val WHITE = 0xFFFFFFFF.toInt()
        /** From the logo: its tile, and the top and bottom of its bars. */
        const val LOGO_BG = 0xFF0B0D14.toInt()
        const val BAR_TOP = 0xFFB33AFD.toInt()
        const val BAR_BOTTOM = 0xFF2369FE.toInt()
        const val RECORDING = 0xFFFF5A4E.toInt()
        const val DISABLED = 0xFF6B6B76.toInt()
    }
}
