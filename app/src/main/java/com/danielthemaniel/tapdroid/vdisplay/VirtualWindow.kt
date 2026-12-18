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
import com.danielthemaniel.tapdroid.overlay.DragTapHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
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
        job = scope.launch {
            combine(VirtualScreen.info, VirtualScreen.mode, VirtualScreen.recording, runUi) { i, m, r, u -> State(i, m, r, u) }
                .collect { st ->
                    val info = st.info
                    if (info == null) { remove(); shownMode = null; return@collect }
                    val hasPlay = st.run != null
                    if (st.mode != shownMode || st.recording != shownRecording || hasPlay != shownHasPlay || root == null) {
                        remove()
                        shownMode = st.mode; shownRecording = st.recording; shownHasPlay = hasPlay
                        when (st.mode) {
                            VirtualScreen.Mode.WINDOW -> showWindow(info, st.recording, hasPlay)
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
        root = null
        VirtualScreen.setPreview(null)
    }

    private fun overlayParams(x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    private data class State(val info: VirtualScreen.Info?, val mode: VirtualScreen.Mode, val recording: Boolean, val run: RunUi?)

    private fun updateRun(run: RunUi?) {
        playIcon?.kind = if (run?.running == true && !run.paused) HeaderIcon.Kind.PAUSE else HeaderIcon.Kind.PLAY
        statusText?.text = run?.status.orEmpty()
    }

    private fun icon(kind: HeaderIcon.Kind, onClick: () -> Unit) = HeaderIcon(ctx, kind).apply {
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        setOnClickListener { onClick() }
    }

    private fun showWindow(info: VirtualScreen.Info, recording: Boolean, hasPlay: Boolean) {
        val screenW = ctx.resources.displayMetrics.widthPixels
        val width = prefs.getInt("w", (screenW * 0.45f).toInt()).coerceIn(dp(140), screenW)
        val p = overlayParams(prefs.getInt("x", dp(12)), prefs.getInt("y", dp(120)))

        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 24, 30)); cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (recording) Color.rgb(239, 83, 80) else Color.rgb(79, 195, 247))
            }
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        // Header: macOS-style lights on the left, icons on the right. Drag anywhere on it to move the window.
        var sx = 0; var sy = 0
        val bar = DragHeader(
            ctx,
            onStart = { sx = p.x; sy = p.y },
            onMove = { dx, dy ->
                p.x = sx + dx; p.y = sy + dy
                try { wm.updateViewLayout(col, p) } catch (_: Throwable) {}
            },
            onEnd = { prefs.edit().putInt("x", p.x).putInt("y", p.y).apply() },
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(1), dp(4), dp(1))
        }
        val status = TextView(ctx).apply {
            setTextColor(if (recording) Color.rgb(255, 95, 87) else Color.argb(170, 255, 255, 255))
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            text = if (recording) "Recording" else ""
        }
        if (recording) {
            bar.addView(icon(HeaderIcon.Kind.CLOSE) { VirtualScreen.cancelRecording() })
            bar.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            bar.addView(icon(HeaderIcon.Kind.DONE) { VirtualScreen.finishRecording() })
            statusText = null; playIcon = null
        } else {
            // Like macOS: red closes the window (the app keeps running), yellow minimizes, green goes full screen.
            bar.addView(icon(HeaderIcon.Kind.CLOSE) { VirtualScreen.mode.value = VirtualScreen.Mode.HIDDEN })
            bar.addView(icon(HeaderIcon.Kind.MINIMIZE) { VirtualScreen.mode.value = VirtualScreen.Mode.BUBBLE })
            bar.addView(icon(HeaderIcon.Kind.EXPAND) { onOpenNormally() })
            bar.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            statusText = status
            bar.addView(icon(HeaderIcon.Kind.BACK) { VirtualScreen.pressKey(KeyEvent.KEYCODE_BACK) })
            playIcon = if (hasPlay) icon(HeaderIcon.Kind.PLAY) { onPlayPause() }.also { pi ->
                pi.setOnLongClickListener { onStopMacro(); true }
                bar.addView(pi)
            } else null
        }
        col.addView(bar, LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Live picture of the display; touches are forwarded to it.
        val frame = FrameLayout(ctx)
        val sv = SurfaceView(ctx)
        sv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = VirtualScreen.setPreview(h)
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = VirtualScreen.setPreview(h)
            override fun surfaceDestroyed(h: SurfaceHolder) = VirtualScreen.setPreview(null)
        })
        sv.setOnTouchListener { v, e -> VirtualScreen.onWindowTouch(e, v.width, v.height); true }
        fun previewHeight(w: Int) = (w.toLong() * info.height / info.width).toInt()
        frame.addView(sv, FrameLayout.LayoutParams(width, previewHeight(width)))

        // Resize handle (bottom-right corner).
        val handle = View(ctx).apply {
            background = GradientDrawable().apply { setColor(Color.argb(170, 79, 195, 247)); cornerRadius = dp(4).toFloat() }
        }
        frame.addView(handle, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM or Gravity.END))
        col.addView(frame)

        var startW = 0
        var downX = 0f
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startW = sv.layoutParams.width; downX = e.rawX }
                MotionEvent.ACTION_MOVE -> {
                    val w = (startW + (e.rawX - downX).toInt()).coerceIn(dp(140), screenW)
                    sv.layoutParams = FrameLayout.LayoutParams(w, previewHeight(w))
                    bar.layoutParams = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                MotionEvent.ACTION_UP -> prefs.edit().putInt("w", sv.layoutParams.width).apply()
            }
            true
        }

        wm.addView(col, p)
        root = col; params = p
    }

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
