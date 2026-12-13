package com.tapline.capture

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tapline.R
import com.tapline.TaplineApp
import com.tapline.model.Area
import com.tapline.model.Pt
import com.tapline.model.Stroke
import kotlinx.coroutines.flow.MutableStateFlow

/** Hands results of on-screen picking back to the editor. */
object CaptureBus {
    enum class Kind { POINT, AREA, GESTURE }

    /** field: which part of the step the result is for (e.g. "target", "from", "to", "origin", "cond", "area"). */
    data class Request(val macroId: String, val stepId: String, val field: String, val kind: Kind, val saveImage: Boolean = false)

    sealed class Result {
        data class Point(val pt: Pt) : Result()
        data class AreaPick(val area: Area, val imageFile: String?) : Result()
        data class Gesture(val strokes: List<Stroke>, val origin: Pt) : Result()
        data object Cancelled : Result()
    }

    val pending = MutableStateFlow<Request?>(null)
    val result = MutableStateFlow<Pair<Request, Result>?>(null)

    fun deliver(r: Result) {
        val req = pending.value ?: return
        pending.value = null
        result.value = req to r
    }

    const val NOTIF_ID = 4242

    /** Posts the "tap to capture" notification. */
    fun requestScreenPick(ctx: Context, req: Request) {
        pending.value = req
        val intent = Intent(ctx, CaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val what = when (req.kind) {
            Kind.POINT -> "pick a point"
            Kind.AREA -> if (req.saveImage) "select the image" else "select an area"
            Kind.GESTURE -> "record"
        }
        val n = NotificationCompat.Builder(ctx, TaplineApp.CH_CAPTURE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tap to capture the screen")
            .setContentText("Open the screen you want, then tap here to $what")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOngoing(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
    }

    fun cancelNotification(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }
}
