package com.danielthemaniel.tapdroid.vdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.Display
import android.view.MotionEvent
import android.view.SurfaceHolder
import com.danielthemaniel.tapdroid.capture.CaptureBus
import com.danielthemaniel.tapdroid.model.GP
import com.danielthemaniel.tapdroid.model.Pt
import com.danielthemaniel.tapdroid.model.Stroke
import com.danielthemaniel.tapdroid.shell.Shell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The background "container": a virtual display created by the Shizuku shell process. Apps launched
 * onto it keep running while you use the phone normally. Frames arrive in an ImageReader, which feeds
 * both the floating preview window (zero-copy) and image/text detection.
 */
object VirtualScreen {
    data class Info(val displayId: Int, val width: Int, val height: Int, val dpi: Int, val packageName: String?, val appLabel: String?)

    enum class Mode { WINDOW, BUBBLE, HIDDEN }

    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info
    val mode = MutableStateFlow(Mode.WINDOW)
    /** True while a gesture for a macro step is being recorded from the window. */
    val recording = MutableStateFlow(false)

    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val lock = Any()
    private var latest: Image? = null
    @Volatile private var preview: SurfaceHolder? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val inputExec = Executors.newSingleThreadExecutor()

    val isRunning get() = _info.value != null
    val displayId get() = _info.value?.displayId

    suspend fun start(ctx: Context, packageName: String?, restart: Boolean) {
        if (isRunning) { if (packageName != null) launch(ctx, packageName, restart); return }
        val svc = Shell.require()
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        // Always portrait, phone-sized, so coordinates match the main screen held upright.
        val w = minOf(metrics.widthPixels, metrics.heightPixels)
        val h = maxOf(metrics.widthPixels, metrics.heightPixels)
        val dpi = metrics.densityDpi

        val t = HandlerThread("virtual-screen").apply { start() }
        val hd = Handler(t.looper)
        val r = ImageReader.newInstance(
            w, h, PixelFormat.RGBA_8888, 3,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_CPU_READ_OFTEN,
        )
        r.setOnImageAvailableListener({ onFrame(it) }, hd)
        val id = try {
            withContext(Dispatchers.IO) { svc.createVirtualDisplay("TapDroid", w, h, dpi, r.surface) }
        } catch (e: Exception) {
            r.close(); t.quitSafely()
            throw IllegalStateException("Couldn't create the virtual display: ${e.message}")
        }
        reader = r; thread = t; handler = hd
        _info.value = Info(id, w, h, dpi, null, null)
        mode.value = Mode.WINDOW
        if (packageName != null) launch(ctx, packageName, restart)
    }

    /** Starts (or brings back) an app on the virtual display. */
    suspend fun launch(ctx: Context, packageName: String, restart: Boolean) {
        val i = _info.value ?: throw IllegalStateException("The virtual display isn't running")
        val pm = ctx.packageManager
        val comp = pm.getLaunchIntentForPackage(packageName)?.component
            ?: throw IllegalStateException("$packageName has no launcher activity")
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() }.getOrDefault(packageName)
        val svc = Shell.require()
        val out = withContext(Dispatchers.IO) {
            if (restart) svc.exec("am force-stop $packageName")
            svc.exec(
                "am start --display ${i.displayId} -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                    "-f 0x10200000 -n ${comp.flattenToShortString()}"
            )
        }
        if (out.contains("Error", ignoreCase = false) || out.contains("Exception")) {
            throw IllegalStateException(out.lineSequence().firstOrNull { it.contains("Error") || it.contains("Exception") }?.trim() ?: out.trim())
        }
        _info.value = i.copy(packageName = packageName, appLabel = label)
    }

    suspend fun stop() {
        if (!isRunning) return
        try { withContext(Dispatchers.IO) { Shell.service?.releaseVirtualDisplay() } } catch (_: Exception) {}
        cleanup()
    }

    /** Local cleanup, also used when the shell service dies (which removes the display). */
    fun cleanup() {
        preview = null
        synchronized(lock) { latest?.close(); latest = null }
        reader?.close(); reader = null
        thread?.quitSafely(); thread = null; handler = null
        _info.value = null
        recording.value = false
        tapWaiter?.cancel(); tapWaiter = null
    }

    /* ---------------- frames ---------------- */

    private fun onFrame(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return
        synchronized(lock) { latest?.close(); latest = img }
        draw(img)
    }

    private fun draw(img: Image) {
        val holder = preview ?: return
        val hb = try { img.hardwareBuffer } catch (_: Exception) { null } ?: return
        try {
            val bmp = Bitmap.wrapHardwareBuffer(hb, ColorSpace.get(ColorSpace.Named.SRGB)) ?: return
            val c = holder.lockHardwareCanvas() ?: return
            try {
                c.drawBitmap(bmp, null, Rect(0, 0, c.width, c.height), paint)
            } finally {
                holder.unlockCanvasAndPost(c)
            }
        } catch (_: Exception) {
        } finally {
            hb.close()
        }
    }

    /** The window's SurfaceView surface (null when not shown). */
    fun setPreview(holder: SurfaceHolder?) {
        preview = holder
        if (holder != null) handler?.post { synchronized(lock) { latest }?.let { if (preview === holder) draw(it) } }
    }

    /** Current frame of the virtual display as a software bitmap. */
    fun capture(): Bitmap = synchronized(lock) {
        val img = latest ?: throw IllegalStateException(
            if (isRunning) "No picture from the virtual display yet" else "The virtual display isn't running"
        )
        val plane = img.planes[0]
        val buf = plane.buffer.apply { rewind() }
        val rowPixels = plane.rowStride / plane.pixelStride
        val full = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(buf)
        if (rowPixels == img.width) full
        else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
    }

    /* ---------------- input from the floating window ---------------- */

    private var tapWaiter: CompletableDeferred<Pt>? = null
    private var tapBlock = false
    private var blockingGesture = false

    private var recStart = 0L
    private val recActive = HashMap<Int, MutableList<GP>>()
    private val recDone = ArrayList<List<GP>>()

    /** Forwards a touch on the preview (view size [vw]x[vh]) to the virtual display. */
    fun onWindowTouch(e: MotionEvent, vw: Int, vh: Int) {
        val i = _info.value ?: return
        val sx = i.width.toFloat() / vw.coerceAtLeast(1)
        val sy = i.height.toFloat() / vh.coerceAtLeast(1)
        val n = e.pointerCount
        val ids = IntArray(n) { e.getPointerId(it) }
        val xs = FloatArray(n) { (e.getX(it) * sx).coerceIn(0f, i.width - 1f) }
        val ys = FloatArray(n) { (e.getY(it) * sy).coerceIn(0f, i.height - 1f) }

        if (recording.value) record(e, xs, ys)

        val waiter = tapWaiter
        if (e.actionMasked == MotionEvent.ACTION_DOWN) blockingGesture = waiter != null && tapBlock
        if (waiter != null && e.actionMasked == MotionEvent.ACTION_UP) {
            tapWaiter = null
            waiter.complete(Pt(xs[0].roundToInt(), ys[0].roundToInt()))
        }
        if (blockingGesture) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) blockingGesture = false
            return
        }
        val action = e.action
        val down = e.downTime
        val time = e.eventTime
        inputExec.execute {
            try { Shell.service?.injectTouchOn(i.displayId, action, down, time, ids, xs, ys) } catch (_: Exception) {}
        }
    }

    fun pressKey(code: Int) {
        val id = displayId ?: return
        inputExec.execute { try { Shell.service?.injectKeyOn(id, code, 0) } catch (_: Exception) {} }
    }

    /** Waits for the next tap in the window (shows the window if needed). */
    suspend fun awaitTap(block: Boolean): Pt {
        if (!isRunning) throw IllegalStateException("The virtual display isn't running")
        mode.value = Mode.WINDOW
        val d = CompletableDeferred<Pt>()
        tapBlock = block
        tapWaiter = d
        try {
            return d.await()
        } finally {
            if (tapWaiter === d) tapWaiter = null
        }
    }

    fun startRecording() {
        synchronized(recDone) { recActive.clear(); recDone.clear() }
        recStart = 0L
        mode.value = Mode.WINDOW
        recording.value = true
    }

    private fun record(e: MotionEvent, xs: FloatArray, ys: FloatArray) = synchronized(recDone) {
        if (recStart == 0L) recStart = e.eventTime
        val t = e.eventTime - recStart
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                recActive[e.getPointerId(idx)] = mutableListOf(GP(t, xs[idx], ys[idx]))
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) recActive[e.getPointerId(p)]?.add(GP(t, xs[p], ys[p]))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                recActive.remove(e.getPointerId(idx))?.let { it.add(GP(t, xs[idx], ys[idx])); recDone += it }
            }
            MotionEvent.ACTION_CANCEL -> { recDone += recActive.values; recActive.clear() }
        }
    }

    /** Ends recording and hands the gesture (relative to its first touch) to the editor. */
    fun finishRecording() {
        recording.value = false
        val strokes = synchronized(recDone) { (recDone + recActive.values).filter { it.isNotEmpty() }.sortedBy { it.first().t } }
        if (strokes.isEmpty()) {
            CaptureBus.deliver(CaptureBus.Result.Cancelled); return
        }
        val first = strokes.first().first()
        CaptureBus.deliver(
            CaptureBus.Result.Gesture(
                strokes.map { s -> Stroke(s.map { GP(it.t - first.t, it.x - first.x, it.y - first.y) }) },
                Pt(first.x.roundToInt(), first.y.roundToInt()),
            )
        )
    }

    fun cancelRecording() {
        if (!recording.value) return
        recording.value = false
        CaptureBus.deliver(CaptureBus.Result.Cancelled)
    }

}
