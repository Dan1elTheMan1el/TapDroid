package com.danielthemaniel.tapdroid.shell

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Looper
import android.os.Process
import android.view.Surface

/**
 * Creates a virtual display from the shell process (same approach as scrcpy's --new-display):
 * a DisplayManager bound to a context that identifies as com.android.shell, which holds
 * ADD_TRUSTED_DISPLAY, so other apps can be launched onto the display and receive injected input.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object VirtualDisplays {
    private const val FLAG_PUBLIC = 1 shl 0
    private const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    private const val FLAG_TRUSTED = 1 shl 10
    private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    private const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    private const val FLAG_OWN_FOCUS = 1 shl 14
    private const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15
    /** Touching/injecting into this display doesn't take focus (and the keyboard) away from the main screen. */
    private const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    private const val SHELL = "com.android.shell"

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL
        override fun getOpPackageName() = SHELL
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()
    }

    private fun systemContext(): Context {
        val at = Class.forName("android.app.ActivityThread")
        var thread = at.getMethod("currentActivityThread").invoke(null)
        if (thread == null) {
            if (Looper.getMainLooper() == null) {
                @Suppress("DEPRECATION") Looper.prepareMainLooper()
            }
            thread = at.getMethod("systemMain").invoke(null)
        }
        return at.getMethod("getSystemContext").invoke(thread) as Context
    }

    fun create(name: String, width: Int, height: Int, dpi: Int, surface: Surface): VirtualDisplay {
        // No DESTROY_CONTENT_ON_REMOVAL: when the display goes away, its app moves to the main screen.
        var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH
        if (Build.VERSION.SDK_INT >= 33) {
            flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED or FLAG_TOUCH_FEEDBACK_DISABLED
        }
        if (Build.VERSION.SDK_INT >= 34) flags = flags or FLAG_OWN_FOCUS or FLAG_DEVICE_DISPLAY_GROUP or FLAG_STEAL_TOP_FOCUS_DISABLED

        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        val dm = ctor.newInstance(ShellContext(systemContext()))
        // Try the full set first, then drop the newest flags, then fall back to basics.
        val attempts = listOf(
            flags,
            flags and FLAG_STEAL_TOP_FOCUS_DISABLED.inv(),
            FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH,
        ).distinct()
        var last: Exception? = null
        for (f in attempts) {
            try {
                dm.createVirtualDisplay(name, width, height, dpi, surface, f)?.let { return it }
            } catch (e: SecurityException) { last = e } catch (e: IllegalArgumentException) { last = e }
        }
        throw IllegalStateException("The system refused to create the virtual display: ${last?.message}")
    }
}
