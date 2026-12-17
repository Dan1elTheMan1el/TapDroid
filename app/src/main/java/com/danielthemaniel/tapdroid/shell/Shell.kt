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
                _state.value = State.READY
            } else refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            binding = false
            refresh()
        }
    }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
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
            if (!binding) {
                binding = true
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
        return service ?: throw IllegalStateException(
            when (state.value) {
                State.NOT_RUNNING -> "Shizuku is not running"
                State.NO_PERMISSION -> "TapDroid has no Shizuku permission"
                else -> "Shizuku service did not connect"
            }
        )
    }
}
