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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Floating window (or bubble) showing the virtual display. Touches inside go to the app on it. */
@SuppressLint("ClickableViewAccessibility", "SetTextI18n")
class VirtualWindow(
    private val ctx: Context,
    private val wm: WindowManager,
    private val scope: CoroutineScope,
    private val onStop: () -> Unit,
) {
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
            combine(VirtualScreen.info, VirtualScreen.mode, VirtualScreen.recording) { i, m, r -> Triple(i, m, r) }
                .collect { (info, mode, rec) ->
                    if (info == null) { remove(); shownMode = null; return@collect }
                    if (mode != shownMode || rec != shownRecording || root == null) {
                        remove()
                        shownMode = mode; shownRecording = rec
                        when (mode) {
                            VirtualScreen.Mode.WINDOW -> showWindow(info, rec)
                            VirtualScreen.Mode.BUBBLE -> showBubble()
                            VirtualScreen.Mode.HIDDEN -> {}
                        }
                    } else updateTitle(info)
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

    private var title: TextView? = null

    private fun label(info: VirtualScreen.Info) = info.appLabel ?: "Virtual display"

    private fun updateTitle(info: VirtualScreen.Info) {
        if (!shownRecording) title?.text = label(info)
    }

    private fun button(text: String, color: Int = Color.WHITE, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        setTextColor(color)
        textSize = 12f
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setOnClickListener { onClick() }
    }

    private fun showWindow(info: VirtualScreen.Info, recording: Boolean) {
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

        // Title bar: drag to move.
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val t = TextView(ctx).apply {
            text = if (recording) "Recording gesture" else label(info)
            setTextColor(if (recording) Color.rgb(239, 83, 80) else Color.WHITE)
            textSize = 12f
            maxLines = 1
            setPadding(dp(8), dp(6), dp(4), dp(6))
        }
        title = t
        bar.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (recording) {
            bar.addView(button("Cancel") { VirtualScreen.cancelRecording() })
            bar.addView(button("Done", Color.rgb(102, 187, 106)) { VirtualScreen.finishRecording() })
        } else {
            bar.addView(button("Back") { VirtualScreen.pressKey(KeyEvent.KEYCODE_BACK) })
            bar.addView(button("Min") { VirtualScreen.mode.value = VirtualScreen.Mode.BUBBLE })
            bar.addView(button("Hide") { VirtualScreen.mode.value = VirtualScreen.Mode.HIDDEN })
            bar.addView(button("Stop", Color.rgb(239, 83, 80)) { onStop() })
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

        var sx = 0; var sy = 0; var rx = 0f; var ry = 0f
        t.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = p.x; sy = p.y; rx = e.rawX; ry = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    p.x = sx + (e.rawX - rx).toInt(); p.y = sy + (e.rawY - ry).toInt()
                    try { wm.updateViewLayout(col, p) } catch (_: Throwable) {}
                }
                MotionEvent.ACTION_UP -> {
                    prefs.edit().putInt("x", p.x).putInt("y", p.y).apply()
                }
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
