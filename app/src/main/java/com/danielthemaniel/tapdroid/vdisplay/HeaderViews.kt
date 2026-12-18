package com.danielthemaniel.tapdroid.vdisplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.min

/** Small drawn icons for the window header (traffic lights and plain glyphs). No emoji or fonts. */
class HeaderIcon(ctx: Context, kind: Kind) : View(ctx) {
    enum class Kind { CLOSE, MINIMIZE, EXPAND, BACK, PLAY, PAUSE, DONE, GHOST, GHOST_ON }

    var kind: Kind = kind
        set(v) { field = v; contentDescription = v.name.lowercase(); invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init { contentDescription = kind.name.lowercase(); isClickable = true }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val s = min(width, height).toFloat()
        when (kind) {
            Kind.CLOSE, Kind.MINIMIZE, Kind.EXPAND, Kind.DONE -> {
                // macOS-style dot: 13/28 of the touch target, darker glyph inside
                val r = s * 0.24f
                fill.color = when (kind) {
                    Kind.CLOSE -> Color.rgb(255, 95, 87)
                    Kind.MINIMIZE -> Color.rgb(254, 188, 46)
                    else -> Color.rgb(40, 200, 64)
                }
                c.drawCircle(cx, cy, r, fill)
                stroke.color = if (kind == Kind.CLOSE) Color.argb(150, 77, 0, 0) else Color.argb(150, 90, 55, 0)
                stroke.strokeWidth = r * 0.22f
                val g = r * 0.48f
                when (kind) {
                    Kind.CLOSE -> {
                        c.drawLine(cx - g, cy - g, cx + g, cy + g, stroke)
                        c.drawLine(cx - g, cy + g, cx + g, cy - g, stroke)
                    }
                    Kind.MINIMIZE -> c.drawLine(cx - g, cy, cx + g, cy, stroke)
                    Kind.EXPAND -> {
                        // macOS full-screen glyph: two triangles in opposite corners pointing out
                        fill.color = Color.argb(150, 0, 50, 0)
                        path.reset()
                        path.moveTo(cx - g, cy - g); path.lineTo(cx + g * 0.35f, cy - g); path.lineTo(cx - g, cy + g * 0.35f); path.close()
                        path.moveTo(cx + g, cy + g); path.lineTo(cx - g * 0.35f, cy + g); path.lineTo(cx + g, cy - g * 0.35f); path.close()
                        c.drawPath(path, fill)
                    }
                    else -> {
                        stroke.color = Color.argb(170, 0, 50, 0)
                        path.reset()
                        path.moveTo(cx - g, cy); path.lineTo(cx - g * 0.25f, cy + g * 0.7f); path.lineTo(cx + g, cy - g * 0.6f)
                        c.drawPath(path, stroke)
                    }
                }
            }
            Kind.BACK -> {
                stroke.color = Color.argb(220, 255, 255, 255)
                stroke.strokeWidth = s * 0.075f
                val g = s * 0.16f
                path.reset()
                path.moveTo(cx + g * 0.5f, cy - g); path.lineTo(cx - g * 0.5f, cy); path.lineTo(cx + g * 0.5f, cy + g)
                c.drawPath(path, stroke)
            }
            Kind.GHOST, Kind.GHOST_ON -> {
                // little ghost: round head, wavy hem, two eyes; filled blue while ghost mode is on
                val on = kind == Kind.GHOST_ON
                val g = s * 0.19f
                path.reset()
                path.moveTo(cx - g, cy + g)
                path.lineTo(cx - g, cy - g * 0.1f)
                path.arcTo(cx - g, cy - g * 1.1f, cx + g, cy + g * 0.9f, 180f, 180f, false)
                path.lineTo(cx + g, cy + g)
                path.lineTo(cx + g * 0.5f, cy + g * 0.65f)
                path.lineTo(cx, cy + g)
                path.lineTo(cx - g * 0.5f, cy + g * 0.65f)
                path.close()
                if (on) {
                    fill.color = Color.rgb(79, 195, 247); c.drawPath(path, fill)
                } else {
                    stroke.color = Color.argb(220, 255, 255, 255); stroke.strokeWidth = s * 0.06f; c.drawPath(path, stroke)
                }
                fill.color = if (on) Color.rgb(20, 24, 30) else Color.argb(220, 255, 255, 255)
                c.drawCircle(cx - g * 0.38f, cy - g * 0.15f, g * 0.16f, fill)
                c.drawCircle(cx + g * 0.38f, cy - g * 0.15f, g * 0.16f, fill)
            }
            Kind.PLAY -> {
                fill.color = Color.rgb(102, 187, 106)
                val g = s * 0.17f
                path.reset()
                path.moveTo(cx - g * 0.75f, cy - g); path.lineTo(cx + g, cy); path.lineTo(cx - g * 0.75f, cy + g); path.close()
                c.drawPath(path, fill)
            }
            Kind.PAUSE -> {
                fill.color = Color.rgb(255, 183, 77)
                val g = s * 0.16f
                val bw = g * 0.55f
                c.drawRoundRect(cx - g * 0.8f, cy - g, cx - g * 0.8f + bw, cy + g, bw / 3, bw / 3, fill)
                c.drawRoundRect(cx + g * 0.8f - bw, cy - g, cx + g * 0.8f, cy + g, bw / 3, bw / 3, fill)
            }
        }
    }
}

/**
 * Header row that moves its window when dragged anywhere, including over its buttons.
 * Taps still reach the buttons; once a drag passes the touch slop, the header takes over.
 */
@SuppressLint("ClickableViewAccessibility")
class DragHeader(
    ctx: Context,
    onStart: () -> Unit,
    private val onMove: (dx: Int, dy: Int) -> Unit,
    private val onEnd: () -> Unit,
) : LinearLayout(ctx) {
    /** Called when a touch starts (before any drag). */
    var onStartHook: () -> Unit = onStart
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    private fun beginIfFar(e: MotionEvent): Boolean {
        if (!dragging && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) dragging = true
        return dragging
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false; onStartHook() }
            MotionEvent.ACTION_MOVE -> return beginIfFar(e)
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false; onStartHook() }
            MotionEvent.ACTION_MOVE -> if (beginIfFar(e)) onMove((e.rawX - downX).toInt(), (e.rawY - downY).toInt())
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (dragging) onEnd(); dragging = false }
        }
        return true
    }
}
