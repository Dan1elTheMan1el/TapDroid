package com.danielthemaniel.tapdroid.shell

import android.hardware.input.InputManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.Closeable
import java.io.FileInputStream
import java.lang.reflect.Method
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs inside a Shizuku user-service process (shell uid). Has INJECT_EVENTS,
 * can run screencap, and can read /dev/input.
 */
class ShellService : IShellService.Stub() {

    private val streams = CopyOnWriteArrayList<Closeable>()
    private var injectTarget: Any? = null
    private var injectMethod: Method? = null
    @Volatile private var injectError = ""

    override fun lastInjectError(): String = injectError.also { injectError = "" }

    override fun destroy() {
        stopStreams()
        releaseVirtualDisplay()
        exitProcess(0)
    }

    override fun exec(cmd: String): String {
        return try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out
        } catch (t: Throwable) {
            "ERROR: ${t.message}"
        }
    }

    override fun screencap(): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val write = pipe[1]
        thread(isDaemon = true, name = "screencap") {
            try {
                val p = ProcessBuilder("sh", "-c", "screencap 2>/dev/null").start()
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { os ->
                    p.inputStream.copyTo(os, 1 shl 16)
                }
                p.waitFor()
            } catch (t: Throwable) {
                try { write.close() } catch (_: Throwable) {}
            }
        }
        return pipe[0]
    }

    /** 0 = async, 2 = wait until the target app has finished handling the event. */
    @Synchronized
    private fun inject(ev: InputEvent, mode: Int = 0): Boolean {
        if (injectMethod == null) {
            val inst: Any = try {
                Class.forName("android.hardware.input.InputManagerGlobal")
                    .getMethod("getInstance").invoke(null)!!
            } catch (t: Throwable) {
                InputManager::class.java.getDeclaredMethod("getInstance").invoke(null)!!
            }
            injectMethod = inst.javaClass.getMethod(
                "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType
            )
            injectTarget = inst
        }
        // 0 = INJECT_INPUT_EVENT_MODE_ASYNC
        return try {
            val ok = injectMethod!!.invoke(injectTarget, ev, mode) as Boolean
            if (!ok) injectError = "Android refused the event (display ${(ev as? MotionEvent)?.let { displayOf(it) } ?: "?"})"
            ok
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            injectError = "${cause.javaClass.simpleName}: ${cause.message}"
            // Look the input manager up again next time in case the cached one went bad.
            injectMethod = null; injectTarget = null
            false
        }
    }

    private fun displayOf(ev: MotionEvent): Int =
        try { MotionEvent::class.java.getMethod("getDisplayId").invoke(ev) as Int } catch (_: Throwable) { -1 }

    override fun injectTouch(
        action: Int, downTime: Long, eventTime: Long,
        ids: IntArray, xs: FloatArray, ys: FloatArray
    ): Boolean = injectTouchOn(0, action, downTime, eventTime, ids, xs, ys)

    private val setDisplayId: Method? by lazy {
        try { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) } catch (_: Throwable) { null }
    }

    private fun onDisplay(ev: InputEvent, displayId: Int) {
        if (displayId != 0) setDisplayId?.invoke(ev, displayId)
    }

    override fun injectTouchOn(
        displayId: Int, action: Int, downTime: Long, eventTime: Long,
        ids: IntArray, xs: FloatArray, ys: FloatArray
    ): Boolean {
        val n = ids.size
        val props = Array(n) {
            MotionEvent.PointerProperties().apply {
                id = ids[it]; toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(n) {
            MotionEvent.PointerCoords().apply {
                x = xs[it]; y = ys[it]; pressure = 1f; size = 0.05f
            }
        }
        val ev = MotionEvent.obtain(
            downTime, eventTime, action, n, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        // On the virtual display, wait for downs/ups to be handled so a busy app can't receive a backlog
        // of taps at once (which made waits look skipped). Moves stay async so gestures keep their pace.
        val mode = if (displayId != 0 && (action and MotionEvent.ACTION_MASK) != MotionEvent.ACTION_MOVE) 2 else 0
        return try { onDisplay(ev, displayId); inject(ev, mode) } catch (t: Throwable) {
            injectError = "${t.javaClass.simpleName}: ${t.message}"; false
        } finally { ev.recycle() }
    }

    override fun injectKey(keyCode: Int): Boolean = injectKeyMeta(keyCode, 0)

    override fun injectKeyMeta(keyCode: Int, metaState: Int): Boolean = injectKeyOn(0, keyCode, metaState)

    override fun injectKeyOn(displayId: Int, keyCode: Int, metaState: Int): Boolean {
        return try {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            val up = KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            onDisplay(down, displayId); onDisplay(up, displayId)
            val mode = if (displayId != 0) 2 else 0
            inject(down, mode) && inject(up, mode)
        } catch (t: Throwable) { false }
    }

    /* ---------------- virtual display ---------------- */

    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null

    override fun createVirtualDisplay(name: String, width: Int, height: Int, dpi: Int, surface: android.view.Surface): Int {
        releaseVirtualDisplay()
        val vd = VirtualDisplays.create(name, width, height, dpi, surface)
        virtualDisplay = vd
        return vd.display.displayId
    }

    override fun releaseVirtualDisplay() {
        virtualDisplay?.let { try { it.release() } catch (_: Throwable) {} }
        virtualDisplay = null
    }

    override fun streamInput(devicePath: String): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val write = pipe[1]
        val fis = FileInputStream(devicePath)
        streams += fis
        thread(isDaemon = true, name = "input-stream") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { os ->
                    val buf = ByteArray(24 * 64)
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                        os.flush()
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { fis.close() } catch (_: Throwable) {}
                streams.remove(fis)
            }
        }
        return pipe[0]
    }

    override fun stopStreams() {
        for (s in streams) try { s.close() } catch (_: Throwable) {}
        streams.clear()
    }
}
