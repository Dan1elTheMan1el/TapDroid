package com.danielthemaniel.tapdroid

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.shell.Shell

class TapDroidApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        MacroStore.init(this)
        com.danielthemaniel.tapdroid.expr.GlobalVars.init(this)
        com.danielthemaniel.tapdroid.model.StepClipboard.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_OVERLAY, "Floating button", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_CAPTURE, "Screen capture prompts", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_MACRO, "Macro messages", NotificationManager.IMPORTANCE_DEFAULT))
        Shell.init()
    }

    companion object {
        const val CH_OVERLAY = "overlay"
        const val CH_CAPTURE = "capture"
        const val CH_MACRO = "macro"
    }
}
