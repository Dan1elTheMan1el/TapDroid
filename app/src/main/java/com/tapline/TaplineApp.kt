package com.tapline

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.tapline.model.MacroStore
import com.tapline.model.Settings
import com.tapline.shell.Shell

class TaplineApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        MacroStore.init(this)
        com.tapline.expr.GlobalVars.init(this)
        com.tapline.model.StepClipboard.init(this)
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
