package com.danielthemaniel.tapdroid.engine

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.ParcelFileDescriptor
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import com.danielthemaniel.tapdroid.model.GP
import com.danielthemaniel.tapdroid.model.Pt
import com.danielthemaniel.tapdroid.model.Stroke
import com.danielthemaniel.tapdroid.shell.IShellService
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Records real touches from the touchscreen's /dev/input node (via the shell service),
 * while the touches still reach whatever app is on screen.
 */
class GestureRecorder(private val ctx: Context, private val svc: IShellService) {

    data class Device(val path: String, val maxX: Int, val maxY: Int)
    data class Result(val strokes: List<Stroke>, val origin: Pt)

    private class RawPoint(val t: Long, val x: Int, val y: Int)
    private class Slot {
        var x = 0; var y = 0
        var started = false; var ended = false; var dirty = false
        var points: MutableList<RawPoint>? = null
    }

    private var device: Device? = null
    private var pfd: ParcelFileDescriptor? = null
    @Volatile private var stopped = false
    private val finished = ArrayList<List<RawPoint>>()
    private val slots = HashMap<Int, Slot>()

    fun findDevice(): Device {
        device?.let { return it }
        val out = svc.exec("getevent -pl")
        var path: String? = null
        var mx = -1; var my = -1
        var best: Device? = null
        val rxX = Regex("ABS_MT_POSITION_X\\s*:.*?max (\\d+)")
        val rxY = Regex("ABS_MT_POSITION_Y\\s*:.*?max (\\d+)")
        for (line in out.lines()) {
            if (line.startsWith("add device")) {
                if (path != null && mx > 0 && my > 0 && best == null) best = Device(path, mx, my)
                path = line.substringAfter(": ").trim(); mx = -1; my = -1
            }
            rxX.find(line)?.let { mx = it.groupValues[1].toInt() }
            rxY.find(line)?.let { my = it.groupValues[1].toInt() }
        }
        if (best == null && path != null && mx > 0 && my > 0) best = Device(path, mx, my)
        return (best ?: throw IllegalStateException("No touchscreen found in getevent output")).also { device = it }
    }

    fun start() {
        val dev = findDevice()
        stopped = false
        synchronized(this) { finished.clear(); slots.clear() }
        val p = svc.streamInput(dev.path)
        pfd = p
        thread(isDaemon = true, name = "gesture-rec") {
            val input = DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(p))
            val buf = ByteArray(24)
            val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
            var cur = 0
            try {
                while (!stopped) {
                    input.readFully(buf)
                    val sec = bb.getLong(0)
                    val usec = bb.getLong(8)
                    val type = bb.getShort(16).toInt() and 0xffff
                    val code = bb.getShort(18).toInt() and 0xffff
                    val value = bb.getInt(20)
                    val t = sec * 1000 + usec / 1000
                    synchronized(this) {
                        if (type == 3) { // EV_ABS
                            when (code) {
                                0x2f -> cur = value
                                0x39 -> {
                                    val s = slots.getOrPut(cur) { Slot() }
                                    if (value == -1) s.ended = true else s.started = true
                                }
                                0x35 -> slots.getOrPut(cur) { Slot() }.apply { x = value; dirty = true }
                                0x36 -> slots.getOrPut(cur) { Slot() }.apply { y = value; dirty = true }
                            }
                        } else if (type == 0 && code == 0) { // SYN_REPORT
                            for (s in slots.values) {
                                if (s.started) {
                                    s.points = mutableListOf(RawPoint(t, s.x, s.y))
                                    s.started = false; s.dirty = false
                                } else if (s.dirty) {
                                    s.points?.add(RawPoint(t, s.x, s.y)); s.dirty = false
                                }
                                if (s.ended) {
                                    s.points?.let { if (it.isNotEmpty()) finished += it.toList() }
                                    s.points = null; s.ended = false
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { input.close() } catch (_: Throwable) {}
            }
        }
    }

    fun finishedCount(): Int = synchronized(this) { finished.size }

    /** Stops recording and converts to screen coordinates. Strokes starting inside [ignore] are dropped. */
    fun stop(ignore: Rect?): Result? {
        stopped = true
        try { svc.stopStreams() } catch (_: Throwable) {}
        val raw: List<List<RawPoint>> = synchronized(this) {
            finished.toList() + slots.values.mapNotNull { it.points?.toList() }.filter { it.isNotEmpty() }
        }
        val dev = device ?: return null

        val dm = ctx.getSystemService(DisplayManager::class.java)
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") display.getRealMetrics(metrics)
        val rot = display.rotation
        val sideways = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
        val natW = if (sideways) metrics.heightPixels else metrics.widthPixels
        val natH = if (sideways) metrics.widthPixels else metrics.heightPixels

        fun map(p: RawPoint): Pair<Float, Float> {
            val nx = p.x.toFloat() * natW / (dev.maxX + 1)
            val ny = p.y.toFloat() * natH / (dev.maxY + 1)
            return when (rot) {
                Surface.ROTATION_90 -> ny to (natW - nx)
                Surface.ROTATION_180 -> (natW - nx) to (natH - ny)
                Surface.ROTATION_270 -> (natH - ny) to nx
                else -> nx to ny
            }
        }

        val mapped = raw.map { pts -> pts.map { Triple(it.t, map(it).first, map(it).second) } }
            .filter { pts ->
                val f = pts.first()
                ignore == null || !ignore.contains(f.second.roundToInt(), f.third.roundToInt())
            }
            .sortedBy { it.first().first }
        if (mapped.isEmpty()) return null
        val t0 = mapped.first().first().first
        val ox = mapped.first().first().second
        val oy = mapped.first().first().third
        val strokes = mapped.map { pts -> Stroke(pts.map { GP(it.first - t0, it.second - ox, it.third - oy) }) }
        return Result(strokes, Pt(ox.roundToInt(), oy.roundToInt()))
    }
}
