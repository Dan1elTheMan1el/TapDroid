package com.danielthemaniel.tapdroid.overlay

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings as AndroidSettings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.danielthemaniel.tapdroid.R
import com.danielthemaniel.tapdroid.TapDroidApp
import com.danielthemaniel.tapdroid.capture.CaptureBus
import com.danielthemaniel.tapdroid.engine.GestureRecorder
import com.danielthemaniel.tapdroid.engine.MacroRunner
import com.danielthemaniel.tapdroid.model.ButtonAction
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.shell.Shell
import com.danielthemaniel.tapdroid.ui.MainActivity
import com.danielthemaniel.tapdroid.vdisplay.VirtualScreen
import kotlinx.coroutines.flow.combine
import com.danielthemaniel.tapdroid.vdisplay.VirtualWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OverlayService : Service() {

    companion object {
        const val ACTION_SHOW = "show"
        const val ACTION_RECORD = "record"
        const val ACTION_STOP_MACRO = "stop_macro"
        const val ACTION_CLOSE = "close"
        const val ACTION_QUIT = "quit"
        const val ACTION_VD_START = "vd_start"
        const val ACTION_VD_STOP = "vd_stop"
        const val ACTION_VD_SHOW = "vd_show"
        const val ACTION_VD_RECORD = "vd_record"
        const val ACTION_RUN = "run"
        const val ACTION_PLAY_PAUSE = "play_pause"
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_RESTART = "restart"
        const val EXTRA_MACRO = "macro"
        private const val NOTIF_ID = 77

        /** Macro the floating button is attached to, or null when the button is not shown. */
        val activeMacro = MutableStateFlow<String?>(null)
        /** The service's run state, for the app's Running page. */
        val runState = MutableStateFlow<MacroRunner.Status>(MacroRunner.Status.Idle)

        /** Attaches the floating button to [macroId] and starts it right away. */
        fun run(ctx: Context, macroId: String) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_RUN).putExtra(EXTRA_MACRO, macroId))
        }

        fun playPause(ctx: Context) {
            ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_PLAY_PAUSE))
        }

        fun stopMacro(ctx: Context) {
            ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_STOP_MACRO))
        }

        fun show(ctx: Context, macroId: String) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_SHOW).putExtra(EXTRA_MACRO, macroId))
        }

        fun record(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_RECORD))
        }

        /** Starts the virtual display (if needed) and launches [packageName] on it. */
        fun startVirtual(ctx: Context, packageName: String?, restart: Boolean) {
            ctx.startForegroundService(
                Intent(ctx, OverlayService::class.java).setAction(ACTION_VD_START)
                    .putExtra(EXTRA_PACKAGE, packageName).putExtra(EXTRA_RESTART, restart)
            )
        }

        fun startVirtualShow(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_VD_SHOW))
        }

        fun stopVirtual(ctx: Context) {
            ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_VD_STOP))
        }

        fun recordVirtual(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_VD_RECORD))
        }

        fun close(ctx: Context) {
            ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_CLOSE))
        }

        fun canDraw(ctx: Context) = AndroidSettings.canDrawOverlays(ctx)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private lateinit var runner: MacroRunner
    private var macroId: String? = null

    private var buttonRoot: LinearLayout? = null
    private var buttonView: ControlButtonView? = null
    private var label: TextView? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var labelJob: Job? = null

    private var recRoot: LinearLayout? = null
    private var recButton: ControlButtonView? = null
    private var recLabel: TextView? = null
    private var recorder: GestureRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        runner = MacroRunner(applicationContext, scope)
        runner.tapHook = { block -> if (block) catchTapOverlay() else catchTapPassthrough() }
        runner.captureHook = { hidden ->
            withContext(Dispatchers.Main) {
                if (hidden) buttonRoot?.visibility = View.INVISIBLE else refreshHeader()
            }
            if (hidden) delay(80)
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        scope.launch {
            runner.status.collect { onStatus(it) }
        }
        runner.tapHookVirtual = { block -> VirtualScreen.awaitTap(block) }
        vwindow = VirtualWindow(this, wm, scope) {
            scope.launch {
                // A running macro follows the app to the main screen instead of stopping.
                runner.moveToMainScreen {
                    try { VirtualScreen.openNormally(applicationContext) } catch (e: Exception) {
                        Toast.makeText(this@OverlayService, "Couldn't open the app: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                refreshNotification(); refreshHeader(); stopIfIdle()
            }
        }
        vwindow.onPlayPause = { perform(ButtonAction.PLAY_PAUSE) }
        vwindow.onStopMacro = { runner.stop() }
        // Move play/pause into the window header while it shows and the macro runs there.
        scope.launch {
            combine(VirtualScreen.info, VirtualScreen.mode, MacroStore.macros) { _, _, _ -> }.collect { refreshHeader() }
        }
        // The display lives in the Shizuku process; if that goes away, so does the display.
        // This includes the helper process alone restarting (Shizuku itself stays up), which used to leave the
        // app sending taps to a display that no longer existed.
        scope.launch {
            combine(Shell.state, Shell.connection) { st, conn -> st to conn }.collect { (st, conn) ->
                if (!VirtualScreen.isRunning) return@collect
                val why = when {
                    st == Shell.State.NOT_RUNNING || st == Shell.State.NO_PERMISSION -> "Shizuku disconnected"
                    conn != VirtualScreen.madeOnConnection -> "the Shizuku helper was restarted (Android may have killed it)"
                    else -> null
                }
                if (why != null) VirtualScreen.lost.value = why
            }
        }
        scope.launch {
            VirtualScreen.lost.collect { why ->
                if (why == null || !VirtualScreen.isRunning) return@collect
                VirtualScreen.lost.value = null
                com.danielthemaniel.tapdroid.engine.RunLog.add(com.danielthemaniel.tapdroid.engine.RunLog.Kind.ERROR, "Virtual display lost: $why")
                VirtualScreen.cleanup()
                Toast.makeText(this@OverlayService, "Virtual display closed: $why. Start it again from TapDroid.", Toast.LENGTH_LONG).show()
                refreshNotification(); refreshHeader(); stopIfIdle()
            }
        }
        scope.launch {
            VirtualScreen.info.collect { refreshNotification() }
        }
    }

    private lateinit var vwindow: VirtualWindow

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canDraw(this)) {
            Toast.makeText(this, "Allow TapDroid to display over other apps first", Toast.LENGTH_LONG).show()
            stopSelf(); return START_NOT_STICKY
        }
        // A new command revives a service that was about to stop, and every startForegroundService needs this call.
        stopping = false
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        when (intent?.action) {
            ACTION_RUN -> {
                val id = intent.getStringExtra(EXTRA_MACRO)
                if (id != macroId) runner.stop()
                macroId = id
                activeMacro.value = id
                showButton()
                refreshHeader()
                if (!runner.isActive) startMacro()
            }
            ACTION_PLAY_PAUSE -> if (macroId != null) perform(ButtonAction.PLAY_PAUSE)
            ACTION_SHOW -> {
                val id = intent.getStringExtra(EXTRA_MACRO)
                if (id != macroId) runner.stop()
                macroId = id
                activeMacro.value = id
                showButton()
                setLabel(MacroStore.get(id ?: "")?.name ?: "No macro", 3000)
                refreshHeader()
            }
            ACTION_RECORD -> showRecorder()
            ACTION_STOP_MACRO -> runner.stop()
            ACTION_CLOSE -> { closeButton(); stopIfIdle() }
            ACTION_QUIT -> {
                closeButton()
                removeRecorder(deliverCancel = true)
                scope.launch { VirtualScreen.stop(); stopIfIdle() }
            }
            ACTION_VD_START -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE)
                val restart = intent.getBooleanExtra(EXTRA_RESTART, false)
                vwindow.attach()
                scope.launch {
                    try {
                        VirtualScreen.start(applicationContext, pkg, restart)
                        VirtualScreen.mode.value = VirtualScreen.Mode.WINDOW
                    } catch (e: Exception) {
                        Toast.makeText(this@OverlayService, e.message ?: "Couldn't start the virtual display", Toast.LENGTH_LONG).show()
                    }
                    refreshNotification(); stopIfIdle()
                }
            }
            ACTION_VD_STOP -> scope.launch { VirtualScreen.stop(); refreshNotification(); stopIfIdle() }
            ACTION_VD_SHOW -> { vwindow.attach(); VirtualScreen.mode.value = VirtualScreen.Mode.WINDOW }
            ACTION_VD_RECORD -> {
                vwindow.attach()
                if (VirtualScreen.isRunning) VirtualScreen.startRecording()
                else { CaptureBus.deliver(CaptureBus.Result.Cancelled); stopIfIdle() }
            }
        }
        refreshNotification()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopping = true
        if (::vwindow.isInitialized) vwindow.detach()
        if (VirtualScreen.isRunning) {
            try { Shell.service?.releaseVirtualDisplay() } catch (_: Throwable) {}
            VirtualScreen.cleanup()
        }
        runner.stop()
        removeButton()
        removeRecorder(deliverCancel = true)
        activeMacro.value = null
        runState.value = MacroRunner.Status.Idle
        scope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        getSystemService(android.app.NotificationManager::class.java).cancel(NOTIF_ID)
        super.onDestroy()
    }

    /* ---------------- notification ---------------- */

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP_MACRO), PendingIntent.FLAG_IMMUTABLE)
        val close = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_QUIT), PendingIntent.FLAG_IMMUTABLE)
        val showVd = PendingIntent.getService(this, 3, Intent(this, OverlayService::class.java).setAction(ACTION_VD_SHOW), PendingIntent.FLAG_IMMUTABLE)
        val playPause = PendingIntent.getService(this, 4, Intent(this, OverlayService::class.java).setAction(ACTION_PLAY_PAUSE), PendingIntent.FLAG_IMMUTABLE)
        val name = macroId?.let { MacroStore.get(it)?.name }
        val vd = VirtualScreen.info.value
        val st = runState.value
        val running = st is MacroRunner.Status.Running
        val text = listOfNotNull(
            when {
                st is MacroRunner.Status.Running && st.paused -> "Paused"
                running -> "Macro running"
                buttonRoot != null -> "Floating button ready"
                else -> null
            },
            vd?.let { "Virtual display: ${it.appLabel ?: "running"}" },
        ).joinToString(" | ").ifEmpty { "Running" }
        return NotificationCompat.Builder(this, TapDroidApp.CH_OVERLAY)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (name != null) "TapDroid: $name" else "TapDroid")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (running) {
                    addAction(0, if ((st as MacroRunner.Status.Running).paused) "Resume" else "Pause", playPause)
                    addAction(0, "Stop macro", stop)
                }
            }
            .apply { if (vd != null) addAction(0, "Show screen", showVd) }
            .addAction(0, "Close all", close)
            .build()
    }

    /** Set once the service is shutting down, so nothing re-posts its notification afterwards (it would stay stuck). */
    private var stopping = false

    private fun refreshNotification() {
        if (stopping) return
        getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    /* ---------------- floating button ---------------- */

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun overlayParams(x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x; this.y = y
    }

    private fun makeLabel(): TextView = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = GradientDrawable().apply { setColor(Color.argb(200, 20, 24, 30)); cornerRadius = dp(8).toFloat() }
        visibility = View.GONE
    }

    private fun showButton() {
        val s = Settings.value
        if (buttonRoot != null) {
            // apply size/opacity changes
            buttonView?.layoutParams = LinearLayout.LayoutParams(dp(s.buttonSizeDp), dp(s.buttonSizeDp))
            buttonRoot?.alpha = s.buttonOpacity
            return
        }
        val (x, y) = Settings.buttonPos()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            alpha = s.buttonOpacity
        }
        val btn = ControlButtonView(this)
        root.addView(btn, LinearLayout.LayoutParams(dp(s.buttonSizeDp), dp(s.buttonSizeDp)))
        val lbl = makeLabel()
        root.addView(lbl, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        val params = overlayParams(x, y)
        btn.setOnTouchListener(
            DragTapHandler(
                wm, root, params,
                hasDoubleTap = { Settings.value.doubleTapAction != ButtonAction.NONE },
                onTap = { perform(Settings.value.tapAction) },
                onDoubleTap = { perform(Settings.value.doubleTapAction) },
                onLongPress = { perform(Settings.value.longPressAction) },
                onMoved = { nx, ny -> Settings.saveButtonPos(nx, ny) },
            )
        )
        wm.addView(root, params)
        buttonRoot = root; buttonView = btn; label = lbl; buttonParams = params
        refreshHeader()
    }

    /** Full-screen see-through window that swallows one tap. */
    private suspend fun catchTapOverlay(): com.danielthemaniel.tapdroid.model.Pt = withContext(Dispatchers.Main) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val v = TextView(this@OverlayService).apply {
                setBackgroundColor(Color.argb(40, 79, 195, 247))
                text = "Tap anywhere to capture"
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                setPadding(0, dp(80), 0, 0)
            }
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
            fun remove() { try { wm.removeView(v) } catch (_: Throwable) {} }
            v.setOnTouchListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP && cont.isActive) {
                    remove()
                    cont.resumeWith(Result.success(com.danielthemaniel.tapdroid.model.Pt(e.rawX.toInt(), e.rawY.toInt())))
                }
                true
            }
            wm.addView(v, p)
            cont.invokeOnCancellation { scope.launch { remove() } }
        }
    }

    /** Reads the next real tap from the touchscreen; the tap still reaches the app. Taps on the floating button are ignored. */
    private suspend fun catchTapPassthrough(): com.danielthemaniel.tapdroid.model.Pt {
        val svc = Shell.require()
        val rec = GestureRecorder(applicationContext, svc)
        try {
            while (true) {
                withContext(Dispatchers.IO) { rec.start() }
                while (rec.finishedCount() == 0) delay(25)
                val ignore = withContext(Dispatchers.Main) {
                    buttonRoot?.let { b ->
                        val loc = IntArray(2); b.getLocationOnScreen(loc)
                        Rect(loc[0] - dp(8), loc[1] - dp(8), loc[0] + b.width + dp(8), loc[1] + b.height + dp(8))
                    }
                }
                val r = withContext(Dispatchers.IO) { rec.stop(ignore) }
                if (r != null) return r.origin
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { rec.stop(null) } }
        }
    }

    private fun removeButton() {
        buttonRoot?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        buttonRoot = null; buttonView = null; label = null
    }

    private fun setLabel(text: String, autoHideMs: Long = 0) {
        val l = label ?: return
        labelJob?.cancel()
        l.text = text
        l.visibility = View.VISIBLE
        if (autoHideMs > 0) labelJob = scope.launch {
            delay(autoHideMs)
            if (!Settings.value.showLabel || !runner.isActive) l.visibility = View.GONE
        }
    }

    private fun perform(a: ButtonAction) {
        when (a) {
            ButtonAction.NONE -> {}
            ButtonAction.PLAY_PAUSE -> if (runner.isActive) runner.togglePause() else startMacro()
            ButtonAction.STOP -> runner.stop()
            ButtonAction.RESTART -> startMacro()
            ButtonAction.OPEN_APP -> startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ButtonAction.CLOSE -> { closeButton(); stopIfIdle() }
        }
    }

    private fun startMacro() {
        val m = macroId?.let { MacroStore.get(it) }
        if (m == null) { setLabel("Macro not found", 3000); return }
        if (m.steps.isEmpty()) { setLabel("Macro has no steps", 3000); return }
        runner.start(m)
    }

    private var runStatus = VirtualWindow.RunUi(running = false, paused = false, status = "")
    private var statusClearJob: Job? = null

    /** Play/pause moves into the header while the window is open (the macro runs there either way). */
    private fun macroOnVirtual() = buttonRoot != null && VirtualScreen.isFloating

    /** Shows play/pause in the virtual window header (and hides the floating button) when they'd duplicate. */
    private fun refreshHeader() {
        if (!::vwindow.isInitialized) return
        val onVd = macroOnVirtual()
        vwindow.runUi.value = if (onVd) runStatus else null
        buttonRoot?.visibility = if (onVd) View.GONE else View.VISIBLE
    }

    private fun onStatus(s: MacroRunner.Status) {
        val before = runState.value
        runState.value = s
        // Only on state changes (start, pause, end), not every step, so the notification isn't spammed.
        val changed = before.javaClass != s.javaClass ||
            (before is MacroRunner.Status.Running && s is MacroRunner.Status.Running && before.paused != s.paused)
        if (changed) refreshNotification()
        statusClearJob?.cancel()
        runStatus = when (s) {
            is MacroRunner.Status.Idle -> VirtualWindow.RunUi(false, false, "")
            is MacroRunner.Status.Running -> VirtualWindow.RunUi(true, s.paused, if (Settings.value.showLabel) s.label else "")
            is MacroRunner.Status.Ended -> {
                statusClearJob = scope.launch {
                    delay(if (s.error) 8000 else 3000)
                    runStatus = runStatus.copy(status = ""); refreshHeader()
                }
                VirtualWindow.RunUi(false, false, s.message)
            }
        }
        refreshHeader()
        val btn = buttonView ?: return
        when (s) {
            is MacroRunner.Status.Idle -> btn.mode = ControlButtonView.Mode.IDLE
            is MacroRunner.Status.Running -> {
                btn.mode = if (s.paused) ControlButtonView.Mode.PAUSED else ControlButtonView.Mode.RUNNING
                if (Settings.value.showLabel) setLabel(if (s.paused) "Paused: ${s.label}" else s.label)
            }
            is MacroRunner.Status.Ended -> {
                btn.mode = ControlButtonView.Mode.IDLE
                setLabel(s.message, if (s.error) 8000 else 3000)
                if (Settings.value.vibrateOnStop) MacroRunner.vibrate(this, if (s.error) 400 else 120)
            }
        }
    }

    /* ---------------- gesture recording ---------------- */

    private fun showRecorder() {
        if (recRoot != null) return
        val dm = resources.displayMetrics
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val btn = ControlButtonView(this).apply { mode = ControlButtonView.Mode.RECORD_READY }
        root.addView(btn, LinearLayout.LayoutParams(dp(52), dp(52)))
        val lbl = makeLabel().apply { visibility = View.VISIBLE; text = "Open your app, then tap to start recording" }
        root.addView(lbl, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        val params = overlayParams(dp(12), dm.heightPixels / 6)
        btn.setOnTouchListener(
            DragTapHandler(
                wm, root, params,
                hasDoubleTap = { false },
                onTap = { toggleRecording() },
                onDoubleTap = {},
                onLongPress = { removeRecorder(deliverCancel = true); stopIfIdle() },
                onMoved = { _, _ -> },
            )
        )
        wm.addView(root, params)
        recRoot = root; recButton = btn; recLabel = lbl
    }

    private fun toggleRecording() {
        val btn = recButton ?: return
        if (btn.mode == ControlButtonView.Mode.RECORD_READY) {
            scope.launch {
                try {
                    val svc = Shell.require()
                    val rec = GestureRecorder(applicationContext, svc)
                    withContext(Dispatchers.IO) { rec.start() }
                    recorder = rec
                    btn.mode = ControlButtonView.Mode.RECORDING
                    recLabel?.text = "Recording. Tap here to stop"
                } catch (t: Throwable) {
                    recLabel?.text = "Can't record: ${t.message}"
                }
            }
        } else {
            val rec = recorder ?: return
            val loc = IntArray(2)
            btn.getLocationOnScreen(loc)
            val pad = dp(16)
            val ignore = Rect(loc[0] - pad, loc[1] - pad, loc[0] + btn.width + pad, loc[1] + btn.height + pad)
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { rec.stop(ignore) }.getOrNull() }
                recorder = null
                if (result == null || result.strokes.isEmpty()) {
                    Toast.makeText(this@OverlayService, "Nothing was recorded", Toast.LENGTH_SHORT).show()
                    CaptureBus.deliver(CaptureBus.Result.Cancelled)
                } else {
                    CaptureBus.deliver(CaptureBus.Result.Gesture(result.strokes, result.origin))
                }
                removeRecorder(deliverCancel = false)
                startActivity(Intent(this@OverlayService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                stopIfIdle()
            }
        }
    }

    private fun removeRecorder(deliverCancel: Boolean) {
        recorder?.let { r -> runCatching { r.stop(null) } }
        recorder = null
        recRoot?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        if (recRoot != null && deliverCancel && CaptureBus.pending.value?.kind == CaptureBus.Kind.GESTURE) {
            CaptureBus.deliver(CaptureBus.Result.Cancelled)
        }
        recRoot = null; recButton = null; recLabel = null
    }

    private fun closeButton() {
        runner.stop()
        removeButton()
        macroId = null
        activeMacro.value = null
        refreshHeader()
        refreshNotification()
    }

    private fun stopIfIdle() {
        if (buttonRoot == null && recRoot == null && !VirtualScreen.isRunning) {
            stopping = true
            runner.stop()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            getSystemService(android.app.NotificationManager::class.java).cancel(NOTIF_ID)
            stopSelf()
        }
    }
}
