package com.danielthemaniel.tapdroid.vdisplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.overlay.DragTapHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Floating window (or bubble) showing the virtual display. Touches inside go to the app on it. */
@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class VirtualWindow(
    private val ctx: Context,
    private val wm: WindowManager,
    private val scope: CoroutineScope,
    private val onOpenNormally: () -> Unit,
) {
    /** Play/pause state for the floating button's macro when it runs here; null hides the control. */
    data class RunUi(val running: Boolean, val paused: Boolean, val status: String)

    val runUi = MutableStateFlow<RunUi?>(null)
    var onPlayPause: () -> Unit = {}
    var onStopMacro: () -> Unit = {}

    private var playIcon: HeaderIcon? = null
    private var statusText: TextView? = null
    private var shownHasPlay = false
    private val prefs = ctx.getSharedPreferences("vwindow", Context.MODE_PRIVATE)
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var shownMode: VirtualScreen.Mode? = null
    private var shownRecording = false
    private var job: Job? = null

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun attach() {
        if (job != null) return
        scope.launch {
            VirtualScreen.awaitingTap.collect { waiting -> tapHint?.visibility = if (waiting) View.VISIBLE else View.GONE }
        }
        // Live ghost-opacity changes from Settings.
        scope.launch {
            Settings.state.map { it.ghostOpacity }.distinctUntilChanged().collect { a ->
                val cp = contentParams ?: return@collect
                if (shownGhost && content != null) {
                    cp.alpha = a.coerceIn(0.05f, 0.8f)
                    try { content?.let { wm.updateViewLayout(it, cp) } } catch (_: Throwable) {}
                }
            }
        }
        job = scope.launch {
            combine(VirtualScreen.info, VirtualScreen.mode, VirtualScreen.recording, runUi, VirtualScreen.ghost) { i, m, r, u, g -> State(i, m, r, u, g) }
                .collect { st ->
                    val info = st.info
                    if (info == null) { remove(); shownMode = null; return@collect }
                    val hasPlay = st.run != null
                    if (st.mode != shownMode || st.recording != shownRecording || hasPlay != shownHasPlay || st.ghost != shownGhost || root == null) {
                        remove()
                        shownMode = st.mode; shownRecording = st.recording; shownHasPlay = hasPlay; shownGhost = st.ghost
                        when (st.mode) {
                            VirtualScreen.Mode.WINDOW -> showWindow(info, st.recording, hasPlay, st.ghost && !st.recording)
                            VirtualScreen.Mode.BUBBLE -> showBubble()
                            VirtualScreen.Mode.HIDDEN -> {}
                        }
                    }
                    updateRun(st.run)
                }
        }
    }

    fun detach() {
        job?.cancel(); job = null
        remove()
    }

    private fun remove() {
        root?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        root2?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        footer?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        root = null; root2 = null; header = null; content = null; footer = null; footerParams = null; stepText = null
        VirtualScreen.setPreview(null)
    }

    private fun overlayParams(x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    private data class State(val info: VirtualScreen.Info?, val mode: VirtualScreen.Mode, val recording: Boolean, val run: RunUi?, val ghost: Boolean)
    private var shownGhost = false

    private fun updateRun(run: RunUi?) {
        playIcon?.kind = if (run?.running == true && !run.paused) HeaderIcon.Kind.PAUSE else HeaderIcon.Kind.PLAY
        statusText?.text = run?.status.orEmpty()
        stepText?.text = run?.status.orEmpty().ifBlank { "Ready" }
        stepText?.alpha = if (run?.status.isNullOrBlank()) 0.5f else 1f
    }
    private var stepText: TextView? = null

    private fun icon(kind: HeaderIcon.Kind, onClick: () -> Unit) = HeaderIcon(ctx, kind).apply {
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        setOnClickListener { onClick() }
    }

    /** Header and picture are separate windows, so ghost mode can let taps through the picture while the header stays usable. */
    private fun showWindow(info: VirtualScreen.Info, recording: Boolean, hasPlay: Boolean, ghost: Boolean) {
        val screenW = ctx.resources.displayMetrics.widthPixels
        val minW = dp(60)
        var width = prefs.getInt("w", (screenW * 0.45f).toInt()).coerceIn(minW, screenW)
        fun iconSize(w: Int) = (w / 7).coerceIn(dp(11), dp(30))
        fun headerH(w: Int) = iconSize(w) + dp(2)
        fun previewHeight(w: Int) = (w.toLong() * info.height / info.width).toInt()

        val hp = overlayParams(prefs.getInt("x", dp(12)), prefs.getInt("y", dp(120)))
        hp.width = width; hp.height = headerH(width)
        val cp = overlayParams(hp.x, hp.y + hp.height)
        cp.width = width; cp.height = previewHeight(width)
        // Bottom bar with the running step; shown when the floating button's macro runs here.
        val showFooter = hasPlay && !recording && Settings.value.showLabel
        fun footerH(w: Int) = (iconSize(w) * 0.6f).toInt().coerceAtLeast(dp(12))
        val fp = overlayParams(hp.x, cp.y + cp.height)
        fp.width = width; fp.height = footerH(width)
        if (ghost) {
            cp.flags = cp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            // Android only lets touches pass through another app's overlay at <= 80% opacity.
            cp.alpha = Settings.value.ghostOpacity.coerceIn(0.05f, 0.8f)
            hp.alpha = 0.9f
            fp.alpha = 0.9f
        }

        val accent = if (recording) Color.rgb(239, 83, 80) else if (ghost) Color.argb(120, 79, 195, 247) else Color.rgb(79, 195, 247)
        val icons = ArrayList<View>()

        val bar = DragHeader(
            ctx,
            onStart = {},
            onMove = { dx, dy ->
                hp.x = startX + dx; hp.y = startY + dy
                cp.x = hp.x; cp.y = hp.y + hp.height
                fp.x = hp.x; fp.y = cp.y + cp.height
                relayout(hp, cp)
            },
            onEnd = { prefs.edit().putInt("x", hp.x).putInt("y", hp.y).apply() },
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 24, 30))
                val r = dp(8).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        bar.onStartHook = { startX = hp.x; startY = hp.y }

        fun add(kind: HeaderIcon.Kind, onClick: () -> Unit): HeaderIcon = icon(kind, onClick).also { icons += it; bar.addView(it) }
        val status = TextView(ctx).apply {
            setTextColor(if (recording) Color.rgb(255, 95, 87) else Color.argb(170, 255, 255, 255))
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            text = if (recording) "Recording" else ""
        }
        if (recording) {
            add(HeaderIcon.Kind.CLOSE) { VirtualScreen.cancelRecording() }
            bar.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            add(HeaderIcon.Kind.DONE) { VirtualScreen.finishRecording() }
            statusText = null; playIcon = null
        } else {
            // Yellow hides the window (to a bubble or completely, per Settings; the app keeps running), green goes full screen.
            add(HeaderIcon.Kind.MINIMIZE) {
                VirtualScreen.mode.value = if (Settings.value.hideToBubble) VirtualScreen.Mode.BUBBLE else VirtualScreen.Mode.HIDDEN
            }
            add(HeaderIcon.Kind.EXPAND) { onOpenNormally() }
            bar.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            statusText = null
            add(if (ghost) HeaderIcon.Kind.GHOST_ON else HeaderIcon.Kind.GHOST) { VirtualScreen.ghost.value = !VirtualScreen.ghost.value }
            add(HeaderIcon.Kind.BACK) { VirtualScreen.pressKey(KeyEvent.KEYCODE_BACK) }
            playIcon = if (hasPlay) add(HeaderIcon.Kind.PLAY) { onPlayPause() }.also { pi ->
                pi.setOnLongClickListener { onStopMacro(); true }
            } else null
        }

        // Live picture of the display; touches are forwarded to it (unless ghosted).
        val frame = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 24, 30))
                setStroke(dp(1), accent)
            }
        }
        val sv = SurfaceView(ctx)
        sv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = VirtualScreen.setPreview(h)
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = VirtualScreen.setPreview(h)
            override fun surfaceDestroyed(h: SurfaceHolder) = VirtualScreen.setPreview(null)
        })
        sv.setOnTouchListener { v, e -> VirtualScreen.onWindowTouch(e, v.width, v.height); true }
        frame.addView(sv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val handleSize = { w: Int -> (w / 8).coerceIn(dp(12), dp(22)) }
        val handle = View(ctx).apply {
            background = GradientDrawable().apply { setColor(Color.argb(170, 79, 195, 247)); cornerRadius = dp(4).toFloat() }
            visibility = if (ghost) View.GONE else View.VISIBLE
        }
        frame.addView(handle, FrameLayout.LayoutParams(handleSize(width), handleSize(width), Gravity.BOTTOM or Gravity.END))

        // Hint layer while a Capture tap step waits; not clickable, so the tap still reaches the picture below.
        val tapHint = TextView(ctx).apply {
            text = "Tap to capture"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(70, 79, 195, 247))
            isClickable = false
            visibility = if (VirtualScreen.awaitingTap.value) View.VISIBLE else View.GONE
        }
        frame.addView(tapHint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        this.tapHint = tapHint

        val footerBar = DragHeader(
            ctx,
            onStart = {},
            onMove = { dx, dy ->
                hp.x = startX + dx; hp.y = startY + dy
                cp.x = hp.x; cp.y = hp.y + hp.height
                fp.x = hp.x; fp.y = cp.y + cp.height
                relayout(hp, cp)
            },
            onEnd = { prefs.edit().putInt("x", hp.x).putInt("y", hp.y).apply() },
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 24, 30))
                val r = dp(8).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
        }
        footerBar.onStartHook = { startX = hp.x; startY = hp.y }
        val step = TextView(ctx).apply {
            setTextColor(Color.argb(200, 255, 255, 255))
            textSize = 10f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            includeFontPadding = false
        }
        footerBar.addView(step, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))

        fun applySize(w: Int) {
            width = w
            val isz = iconSize(w)
            icons.forEach { it.layoutParams = LinearLayout.LayoutParams(isz, isz) }
            status.visibility = if (w < dp(170)) View.GONE else View.VISIBLE
            fp.width = w; fp.height = footerH(w)
            step.textSize = (footerH(w) * 0.62f) / ctx.resources.displayMetrics.scaledDensity
            step.setPadding(isz / 4, 0, isz / 4, 0)
            bar.setPadding(isz / 6, 0, isz / 6, 0)
            hp.width = w; hp.height = headerH(w)
            cp.width = w; cp.height = previewHeight(w)
            cp.x = hp.x; cp.y = hp.y + hp.height
            fp.x = hp.x; fp.y = cp.y + cp.height
            handle.layoutParams = FrameLayout.LayoutParams(handleSize(w), handleSize(w), Gravity.BOTTOM or Gravity.END)
        }
        applySize(width)

        var startW = 0
        var downX = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startW = width; downX = e.rawX }
                MotionEvent.ACTION_MOVE -> {
                    applySize((startW + (e.rawX - downX).toInt()).coerceIn(minW, screenW))
                    relayout(hp, cp)
                }
                MotionEvent.ACTION_UP -> prefs.edit().putInt("w", width).apply()
            }
            true
        }

        header = bar; content = frame; contentParams = cp
        wm.addView(frame, cp)
        wm.addView(bar, hp)
        if (showFooter) {
            wm.addView(footerBar, fp)
            footer = footerBar; footerParams = fp; stepText = step
        }
        root = bar; root2 = frame; params = hp
    }

    private var contentParams: WindowManager.LayoutParams? = null
    private var tapHint: View? = null

    private fun relayout(hp: WindowManager.LayoutParams, cp: WindowManager.LayoutParams) {
        try {
            header?.let { wm.updateViewLayout(it, hp) }
            content?.let { wm.updateViewLayout(it, cp) }
            footer?.let { f -> footerParams?.let { wm.updateViewLayout(f, it) } }
        } catch (_: Throwable) {}
    }

    private var header: View? = null
    private var content: View? = null
    private var root2: View? = null
    private var footer: View? = null
    private var footerParams: WindowManager.LayoutParams? = null
    private var startX = 0
    private var startY = 0

    private fun showBubble() {
        val v = TextView(ctx).apply {
            text = "VD"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 24, 30)); cornerRadius = dp(12).toFloat()
                setStroke(dp(2), Color.rgb(79, 195, 247))
            }
        }
        val p = overlayParams(prefs.getInt("bx", ctx.resources.displayMetrics.widthPixels - dp(64)), prefs.getInt("by", dp(240)))
        p.width = dp(48); p.height = dp(48)
        v.setOnTouchListener(
            DragTapHandler(
                wm, v, p,
                hasDoubleTap = { false },
                onTap = { VirtualScreen.mode.value = VirtualScreen.Mode.WINDOW },
                onDoubleTap = {},
                onLongPress = { VirtualScreen.mode.value = VirtualScreen.Mode.HIDDEN },
                onMoved = { x, y -> prefs.edit().putInt("bx", x).putInt("by", y).apply() },
            )
        )
        wm.addView(v, p)
        root = v; params = p
    }
}
