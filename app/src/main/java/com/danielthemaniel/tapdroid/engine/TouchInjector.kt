package com.danielthemaniel.tapdroid.engine

import android.os.SystemClock
import android.view.MotionEvent
import com.danielthemaniel.tapdroid.model.Stroke
import com.danielthemaniel.tapdroid.shell.IShellService
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.math.max
import kotlin.math.roundToLong

/** [display] is read for every event, so a run can move from the virtual display to the main screen mid-way. */
class TouchInjector(private val svc: IShellService, private val display: () -> Int = { 0 }) {

    private fun now() = SystemClock.uptimeMillis()

    /** Injection calls Android refused during the current tap/swipe/gesture. */
    private var failed = 0
    private var sent = 0
    private var slowest = 0L

    private var lastDisplay = 0
    private var refusedWhy = ""

    private fun send(action: Int, down: Long, ids: IntArray, xs: FloatArray, ys: FloatArray) {
        val t0 = now()
        val displayId = display()
        lastDisplay = displayId
        val ok = try {
            if (displayId == 0) svc.injectTouch(action, down, t0, ids, xs, ys)
            else svc.injectTouchOn(displayId, action, down, t0, ids, xs, ys)
        } catch (e: android.os.RemoteException) {
            com.danielthemaniel.tapdroid.shell.Shell.refresh()
            throw IllegalStateException("The Shizuku helper stopped mid-run (Android may have killed it). Run the macro again.")
        }
        val took = now() - t0
        sent++
        if (!ok) {
            failed++
            if (refusedWhy.isBlank()) refusedWhy = runCatching { svc.lastInjectError() }.getOrDefault("")
        }
        if (took > slowest) slowest = took
    }

    private fun resetStats() { failed = 0; sent = 0; slowest = 0; refusedWhy = "" }

    private fun stats(): String =
        (if (lastDisplay == 0) "main screen" else "virtual display $lastDisplay") + ", $sent events" +
            (if (failed > 0) ", $failed REFUSED" + (if (refusedWhy.isNotBlank()) " ($refusedWhy)" else "") else "") +
            (if (slowest >= 20) ", slowest injection ${slowest}ms" else "")

    private fun p(x: Float, y: Float) = "(${x.toInt()}, ${y.toInt()})"

    /**
     * If [block] is cut short (macro stopped, error) while a finger is down, cancels the touch so the
     * finger isn't left pressed on the screen.
     */
    private inline fun lifting(down: Long, block: () -> Unit) {
        var done = false
        try { block(); done = true } finally {
            if (!done) try {
                val t = now()
                val ids = intArrayOf(0)
                val zero = floatArrayOf(0f)
                if (lastDisplay == 0) svc.injectTouch(MotionEvent.ACTION_CANCEL, down, t, ids, zero, zero)
                else svc.injectTouchOn(lastDisplay, MotionEvent.ACTION_CANCEL, down, t, ids, zero, zero)
            } catch (_: Exception) {}
        }
    }

    suspend fun tap(x: Float, y: Float, holdMs: Long) {
        resetStats()
        val down = now()
        val ids = intArrayOf(0)
        // Never put a finger down for a run that has already been stopped.
        currentCoroutineContext().ensureActive()
        lifting(down) {
            send(MotionEvent.ACTION_DOWN, down, ids, floatArrayOf(x), floatArrayOf(y))
            delay(max(holdMs, 10))
            send(MotionEvent.ACTION_UP, down, ids, floatArrayOf(x), floatArrayOf(y))
        }
        RunLog.add(RunLog.Kind.TOUCH, "Tap ${p(x, y)} held ${now() - down}ms (asked $holdMs) | ${stats()}")
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        resetStats()
        val down = now()
        val ids = intArrayOf(0)
        currentCoroutineContext().ensureActive()
        lifting(down) {
        send(MotionEvent.ACTION_DOWN, down, ids, floatArrayOf(x1), floatArrayOf(y1))
        val steps = max(2, (durationMs / 8).toInt())
        val start = now()
        for (i in 1..steps) {
            val f = i.toFloat() / steps
            val due = start + (durationMs * f).roundToLong()
            val wait = due - now()
            if (wait > 0) delay(wait)
            send(MotionEvent.ACTION_MOVE, down, ids, floatArrayOf(x1 + (x2 - x1) * f), floatArrayOf(y1 + (y2 - y1) * f))
        }
        send(MotionEvent.ACTION_UP, down, ids, floatArrayOf(x2), floatArrayOf(y2))
        }
        RunLog.add(RunLog.Kind.TOUCH, "Swipe ${p(x1, y1)} to ${p(x2, y2)} took ${now() - down}ms (asked $durationMs) | ${stats()}")
    }

    private enum class Kind { DOWN, MOVE, UP }
    private data class Ev(val t: Double, val stroke: Int, val kind: Kind, val x: Float, val y: Float)
    private class Ptr(val id: Int, var x: Float, var y: Float)

    /** Plays recorded strokes (coordinates relative to origin, times relative to gesture start). */
    suspend fun playGesture(strokes: List<Stroke>, ox: Float, oy: Float, speed: Float) {
        resetStats()
        val sp = if (speed <= 0f) 1f else speed
        val events = ArrayList<Ev>()
        strokes.forEachIndexed { si, s ->
            if (s.points.isEmpty()) return@forEachIndexed
            val p0 = s.points.first()
            events += Ev(p0.t / sp.toDouble(), si, Kind.DOWN, p0.x + ox, p0.y + oy)
            for (j in 1 until s.points.size) {
                val p = s.points[j]
                events += Ev(p.t / sp.toDouble(), si, Kind.MOVE, p.x + ox, p.y + oy)
            }
            val last = s.points.last()
            val upT = if (s.points.size == 1) p0.t + 40.0 else last.t.toDouble()
            events += Ev(upT / sp + 0.001, si, Kind.UP, last.x + ox, last.y + oy)
        }
        events.sortWith(compareBy<Ev> { it.t }.thenBy { it.kind.ordinal })

        val active = LinkedHashMap<Int, Ptr>()
        var downTime = 0L
        val start = now()
        fun arrays(): Triple<IntArray, FloatArray, FloatArray> {
            val v = active.values.toList()
            return Triple(IntArray(v.size) { v[it].id }, FloatArray(v.size) { v[it].x }, FloatArray(v.size) { v[it].y })
        }
        currentCoroutineContext().ensureActive()
        try {
        for (e in events) {
            val due = start + e.t.roundToLong()
            val wait = due - now()
            if (wait > 0) delay(wait)
            when (e.kind) {
                Kind.DOWN -> {
                    val used = active.values.map { it.id }.toSet()
                    val id = (0..9).first { it !in used }
                    active[e.stroke] = Ptr(id, e.x, e.y)
                    val (ids, xs, ys) = arrays()
                    if (active.size == 1) {
                        downTime = now()
                        send(MotionEvent.ACTION_DOWN, downTime, ids, xs, ys)
                    } else {
                        val idx = active.size - 1
                        send(MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), downTime, ids, xs, ys)
                    }
                }
                Kind.MOVE -> {
                    val p = active[e.stroke] ?: continue
                    p.x = e.x; p.y = e.y
                    val (ids, xs, ys) = arrays()
                    send(MotionEvent.ACTION_MOVE, downTime, ids, xs, ys)
                }
                Kind.UP -> {
                    val p = active[e.stroke] ?: continue
                    p.x = e.x; p.y = e.y
                    val idx = active.keys.indexOf(e.stroke)
                    val (ids, xs, ys) = arrays()
                    if (active.size == 1) send(MotionEvent.ACTION_UP, downTime, ids, xs, ys)
                    else send(MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), downTime, ids, xs, ys)
                    active.remove(e.stroke)
                }
            }
        }
        } finally {
            // Cut short with fingers down: cancel the whole touch.
            if (active.isNotEmpty()) try {
                val (ids, xs, ys) = arrays()
                if (lastDisplay == 0) svc.injectTouch(MotionEvent.ACTION_CANCEL, downTime, now(), ids, xs, ys)
                else svc.injectTouchOn(lastDisplay, MotionEvent.ACTION_CANCEL, downTime, now(), ids, xs, ys)
            } catch (_: Exception) {}
        }
        val first = strokes.firstOrNull()?.points?.firstOrNull()
        RunLog.add(
            RunLog.Kind.TOUCH,
            "Gesture ${strokes.size} strokes from ${p((first?.x ?: 0f) + ox, (first?.y ?: 0f) + oy)} took ${now() - start}ms " +
                "(expected ${((events.lastOrNull()?.t ?: 0.0)).roundToLong()}ms at ${sp}x) | ${stats()}"
        )
    }
}
