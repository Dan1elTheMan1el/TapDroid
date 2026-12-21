package com.danielthemaniel.tapdroid.shell

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.danielthemaniel.tapdroid.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** App-side handle to the Shizuku shell service. */
object Shell {
    enum class State { NOT_RUNNING, NO_PERMISSION, CONNECTING, READY }

    private val _state = MutableStateFlow(State.NOT_RUNNING)
    val state: StateFlow<State> = _state

    @Volatile
    var service: IShellService? = null
        private set

    private var binding = false
    private var bindStarted = 0L

    /**
     * Goes up whenever the helper process connects or goes away. Things that live in the helper
     * (the virtual display) are gone once this changes.
     */
    val connection = MutableStateFlow(0)

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) {
                service = IShellService.Stub.asInterface(binder)
                connection.value++
                try { binder.linkToDeath({ lost() }, 0) } catch (_: Throwable) { lost() }
                _state.value = State.READY
            } else refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            lost()
        }
    }

    /** The helper process died (killed by the system, or Shizuku restarted it). */
    @Synchronized
    private fun lost() {
        if (service == null && !binding) return
        service = null
        binding = false
        connection.value++
        refresh()
    }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            if (service != null) connection.value++
            service = null; binding = false; refresh()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
    }

    fun refresh() {
        try {
            if (!Shizuku.pingBinder()) {
                service = null
                _state.value = State.NOT_RUNNING; return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                _state.value = State.NO_PERMISSION; return
            }
            val s = service
            if (s != null && s.asBinder().pingBinder()) {
                _state.value = State.READY; return
            }
            service = null
            _state.value = State.CONNECTING
            // A bind whose answer never came (e.g. the app was frozen meanwhile) would otherwise block
            // reconnecting forever: start over after a few seconds.
            if (binding && android.os.SystemClock.uptimeMillis() - bindStarted > 5000) {
                try { Shizuku.unbindUserService(args, conn, false) } catch (_: Throwable) {}
                binding = false
            }
            if (!binding) {
                binding = true
                bindStarted = android.os.SystemClock.uptimeMillis()
                Shizuku.bindUserService(args, conn)
            }
        } catch (t: Throwable) {
            _state.value = State.NOT_RUNNING
        }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(7)
        } catch (_: Throwable) {}
    }

    /** Waits for the service; throws if it is not available. */
    suspend fun require(timeoutMs: Long = 4000): IShellService {
        service?.let { if (it.asBinder().pingBinder()) return it }
        refresh()
        withTimeoutOrNull(timeoutMs) { state.first { it == State.READY } }
        if (service == null) {
            // One more try with a fresh bind.
            binding = false
            refresh()
            withTimeoutOrNull(timeoutMs) { state.first { it == State.READY } }
        }
        return service ?: throw IllegalStateException(
            when (state.value) {
                State.NOT_RUNNING -> "Shizuku is not running"
                State.NO_PERMISSION -> "TapDroid has no Shizuku permission"
                else -> "Shizuku service did not connect"
            }
        )
    }
}
