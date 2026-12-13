package com.tapline.engine

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.tapline.R
import com.tapline.TaplineApp
import com.tapline.model.Condition
import com.tapline.model.Macro
import com.tapline.model.OnTimeout
import com.tapline.model.Pt
import com.tapline.model.Settings
import com.tapline.model.Step
import com.tapline.model.Target
import com.tapline.shell.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.random.Random

class MacroRunner(private val ctx: Context, private val scope: CoroutineScope) {

    sealed class Status {
        data object Idle : Status()
        data class Running(val label: String, val paused: Boolean) : Status()
        data class Ended(val message: String, val error: Boolean) : Status()
    }

    private class StopSignal(msg: String) : Exception(msg)
    private class BreakSignal : Exception()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    private val paused = MutableStateFlow(false)
    private var job: Job? = null
    @Volatile private var gen = 0
    private var lastLabel = ""
    private val vars = HashMap<String, Pt>()

    /** Called around screenshots so the floating button can hide itself if configured. */
    var captureHook: (suspend (hidden: Boolean) -> Unit)? = null

    val isActive get() = job?.isActive == true
    val isPaused get() = paused.value

    fun start(macro: Macro) {
        stop()
        vars.clear()
        paused.value = false
        val g = ++gen
        fun end(s: Status) { if (g == gen) _status.value = s }
        job = scope.launch(Dispatchers.Default) {
            try {
                val svc = Shell.require()
                val touch = TouchInjector(svc)
                runList(macro.steps, touch)
                end(Status.Ended("Finished", false))
            } catch (e: StopSignal) {
                end(Status.Ended(e.message ?: "Stopped", false))
            } catch (e: BreakSignal) {
                end(Status.Ended("Finished (break outside a repeat)", false))
            } catch (e: CancellationException) {
                end(Status.Ended("Stopped", false))
            } catch (e: Throwable) {
                end(Status.Ended("Error: ${e.message ?: e.javaClass.simpleName}", true))
            }
        }
    }

    fun togglePause() {
        if (!isActive) return
        paused.value = !paused.value
        _status.value = Status.Running(lastLabel, paused.value)
    }

    fun stop() {
        job?.cancel()
        job = null
        paused.value = false
    }

    private suspend fun checkpoint() {
        if (paused.value) paused.first { !it }
    }

    private suspend fun sleep(ms: Long) {
        var remaining = ms
        while (remaining > 0) {
            checkpoint()
            val chunk = minOf(remaining, 50L)
            delay(chunk)
            remaining -= chunk
        }
    }

    private fun setLabel(s: String) {
        lastLabel = s
        _status.value = Status.Running(s, paused.value)
    }

    private fun resolve(t: Target): Pt = when (t) {
        is Target.Point -> Pt(t.x, t.y)
        is Target.Var -> {
            val v = vars[t.name] ?: throw StopSignal("Variable \$${t.name} is not set")
            Pt(v.x + t.dx, v.y + t.dy)
        }
    }

    private suspend fun detect(c: Condition): MatchResult? {
        val hook = captureHook
        val shot = try {
            if (Settings.value.hideDuringCapture) hook?.invoke(true)
            ScreenGrabber.capture()
        } finally {
            if (Settings.value.hideDuringCapture) hook?.invoke(false)
        }
        return try {
            Detector.check(c, shot, Settings.value.matchScale)
        } finally {
            shot.recycle()
        }
    }

    /** Polls until found or timeout. timeoutMs = 0 with [once] means a single check. */
    private suspend fun waitFor(c: Condition, timeoutMs: Int, pollMs: Int, once: Boolean): MatchResult? {
        val start = SystemClock.uptimeMillis()
        while (true) {
            checkpoint()
            val r = detect(c)
            if (r != null) {
                if (c.saveVar.isNotBlank()) vars[c.saveVar] = r.point
                return r
            }
            if (once && timeoutMs <= 0) return null
            if (timeoutMs > 0 && SystemClock.uptimeMillis() - start >= timeoutMs) return null
            sleep(pollMs.toLong().coerceAtLeast(50))
        }
    }

    private suspend fun runList(steps: List<Step>, touch: TouchInjector, prefix: String = "") {
        steps.forEachIndexed { i, step ->
            checkpoint()
            val num = "$prefix${i + 1}"
            setLabel("$num ${step.title()}")
            exec(step, touch, num)
        }
    }

    private suspend fun exec(step: Step, touch: TouchInjector, num: String) {
        when (step) {
            is Step.Repeat -> {
                var i = 0
                while (step.count <= 0 || i < step.count) {
                    try {
                        runList(step.children, touch, "$num.")
                    } catch (_: BreakSignal) {
                        break
                    }
                    i++
                    if (step.children.isEmpty()) sleep(100)
                }
            }
            is Step.Tap -> {
                val p = resolve(step.target)
                touch.tap(p.x.toFloat(), p.y.toFloat(), step.holdMs.toLong())
            }
            is Step.LongPress -> {
                val p = resolve(step.target)
                touch.tap(p.x.toFloat(), p.y.toFloat(), step.durationMs.toLong())
            }
            is Step.Swipe -> {
                val a = resolve(step.from)
                val b = resolve(step.to)
                touch.swipe(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), step.durationMs.toLong())
            }
            is Step.Gesture -> {
                if (step.strokes.isEmpty()) throw StopSignal("Gesture step $num is not recorded")
                val base = step.origin?.let { resolve(it) } ?: step.recordedOrigin ?: Pt(0, 0)
                touch.playGesture(step.strokes, (base.x + step.offX).toFloat(), (base.y + step.offY).toFloat(), step.speed)
            }
            is Step.WaitTime -> {
                val ms = if (step.maxMs > step.ms) Random.nextInt(step.ms, step.maxMs + 1) else step.ms
                sleep(ms.toLong())
            }
            is Step.WaitFor -> {
                val r = waitFor(step.condition, step.timeoutMs, step.pollMs, once = false)
                if (r == null && step.onTimeout == OnTimeout.STOP) {
                    throw StopSignal("Timed out at step $num (${step.title()})")
                }
            }
            is Step.If -> {
                val r = waitFor(step.condition, step.waitMs, 400, once = true)
                if (r != null) runList(step.then, touch, "$num.") else runList(step.otherwise, touch, "$num.")
            }
            is Step.SetVar -> vars[step.name] = resolve(step.value)
            is Step.RandomPoint -> {
                val a = step.area ?: throw StopSignal("Random point step $num has no area")
                vars[step.name] = Pt(a.x + Random.nextInt(a.w.coerceAtLeast(1)), a.y + Random.nextInt(a.h.coerceAtLeast(1)))
            }
            is Step.LaunchApp -> {
                val intent = ctx.packageManager.getLaunchIntentForPackage(step.packageName)
                    ?: throw StopSignal("App ${step.packageName} not found")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    ctx.startActivity(intent)
                } catch (t: Throwable) {
                    Shell.require().exec("monkey -p ${step.packageName} -c android.intent.category.LAUNCHER 1")
                }
            }
            is Step.Key -> Shell.require().injectKey(step.key.code)
            is Step.Notify -> {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                val n = NotificationCompat.Builder(ctx, TaplineApp.CH_MACRO)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Tapline")
                    .setContentText(step.text)
                    .setAutoCancel(true)
                    .build()
                nm.notify(Random.nextInt(1000, 100000), n)
            }
            is Step.Vibrate -> vibrate(ctx, step.ms.toLong())
            is Step.Break -> throw BreakSignal()
            is Step.StopMacro -> throw StopSignal("Stopped by step $num")
        }
    }

    companion object {
        fun vibrate(ctx: Context, ms: Long) {
            val vm = ctx.getSystemService(VibratorManager::class.java) ?: return
            vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms.coerceAtLeast(1), VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
