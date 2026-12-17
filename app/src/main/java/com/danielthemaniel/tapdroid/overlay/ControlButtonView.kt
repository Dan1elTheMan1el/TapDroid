package com.danielthemaniel.tapdroid.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.min

/** Round floating button drawn with plain shapes. */
class ControlButtonView(ctx: Context) : View(ctx) {
    enum class Mode { IDLE, RUNNING, PAUSED, RECORD_READY, RECORDING }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 20, 24, 30) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        ring.strokeWidth = r * 0.12f
        ring.color = when (mode) {
            Mode.IDLE -> Color.rgb(79, 195, 247)
            Mode.RUNNING -> Color.rgb(102, 187, 106)
            Mode.PAUSED -> Color.rgb(255, 183, 77)
            Mode.RECORD_READY, Mode.RECORDING -> Color.rgb(239, 83, 80)
        }
        c.drawCircle(cx, cy, r - ring.strokeWidth / 2, fill)
        c.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
        val g = r * 0.38f
        when (mode) {
            Mode.IDLE, Mode.PAUSED -> {
                path.reset()
                path.moveTo(cx - g * 0.7f, cy - g)
                path.lineTo(cx + g, cy)
                path.lineTo(cx - g * 0.7f, cy + g)
                path.close()
                c.drawPath(path, glyph)
            }
            Mode.RUNNING -> {
                val bw = g * 0.45f
                c.drawRect(cx - g * 0.75f, cy - g, cx - g * 0.75f + bw, cy + g, glyph)
                c.drawRect(cx + g * 0.75f - bw, cy - g, cx + g * 0.75f, cy + g, glyph)
            }
            Mode.RECORD_READY -> {
                glyph.color = Color.rgb(239, 83, 80)
                c.drawCircle(cx, cy, g * 0.9f, glyph)
                glyph.color = Color.WHITE
            }
            Mode.RECORDING -> {
                c.drawRect(cx - g * 0.75f, cy - g * 0.75f, cx + g * 0.75f, cy + g * 0.75f, glyph)
            }
        }
    }
}

/** Drag to move; tap, double tap and long press callbacks. */
class DragTapHandler(
    private val wm: WindowManager,
    private val root: View,
    private val params: WindowManager.LayoutParams,
    private val hasDoubleTap: () -> Boolean,
    private val onTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onMoved: (Int, Int) -> Unit,
) : View.OnTouchListener {
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(root.context).scaledTouchSlop
    private var downX = 0f; private var downY = 0f
    private var startX = 0; private var startY = 0
    private var dragging = false
    private var longFired = false
    private var pendingSingle: Runnable? = null
    private val longRunnable = Runnable { longFired = true; onLongPress() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY
                startX = params.x; startY = params.y
                dragging = false; longFired = false
                handler.postDelayed(longRunnable, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    handler.removeCallbacks(longRunnable)
                }
                if (dragging) {
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    try { wm.updateViewLayout(root, params) } catch (_: Throwable) {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longRunnable)
                if (dragging) {
                    onMoved(params.x, params.y)
                } else if (!longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                    val p = pendingSingle
                    if (p != null) {
                        handler.removeCallbacks(p); pendingSingle = null
                        onDoubleTap()
                    } else if (!hasDoubleTap()) {
                        onTap()
                    } else {
                        val r = Runnable { pendingSingle = null; onTap() }
                        pendingSingle = r
                        handler.postDelayed(r, ViewConfiguration.getDoubleTapTimeout().toLong())
                    }
                }
            }
        }
        return true
    }
}
