package com.danielthemaniel.tapdroid.engine

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.view.KeyEvent
import com.danielthemaniel.tapdroid.model.PasteMode
import kotlinx.coroutines.withContext
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.danielthemaniel.tapdroid.R
import com.danielthemaniel.tapdroid.TapDroidApp
import com.danielthemaniel.tapdroid.expr.Evaluator
import com.danielthemaniel.tapdroid.expr.Expr
import com.danielthemaniel.tapdroid.expr.ExprException
import com.danielthemaniel.tapdroid.expr.LastRun
import com.danielthemaniel.tapdroid.expr.Scope
import com.danielthemaniel.tapdroid.expr.Value
import com.danielthemaniel.tapdroid.expr.VarRef
import com.danielthemaniel.tapdroid.model.Condition
import com.danielthemaniel.tapdroid.model.InputKind
import com.danielthemaniel.tapdroid.model.Macro
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.OnTimeout
import com.danielthemaniel.tapdroid.model.Pt
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.model.Step
import com.danielthemaniel.tapdroid.model.Target
import com.danielthemaniel.tapdroid.model.VarOpKind
import com.danielthemaniel.tapdroid.model.containsLabel
import com.danielthemaniel.tapdroid.model.varSource
import com.danielthemaniel.tapdroid.shell.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

class MacroRunner(private val ctx: Context, private val scope: CoroutineScope) {

    sealed class Status {
        data object Idle : Status()
        data class Running(val label: String, val paused: Boolean) : Status()
        data class Ended(val message: String, val error: Boolean) : Status()
    }

    private class StopSignal(msg: String) : Exception(msg)
    private class BreakSignal : Exception()
    private class GotoSignal(val label: String) : Exception()
    private class StepError(msg: String) : Exception(msg)
    private class ReturnSignal : Exception()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    private val paused = MutableStateFlow(false)
    private var job: Job? = null
    /** The most recent run, kept after stop() so the next one can wait for it to really end. */
    private var lastJob: Job? = null
    @Volatile private var gen = 0
    private var lastLabel = ""
    /** Variables in effect now: the macro's, or the running action block's own. */
    private var vars = Scope()
    /** The macro's own variables (what the variables screen shows). */
    private var rootVars = Scope()
    private var blockDepth = 0
    private var macroId = ""
    private var lastPublish = 0L

    /** Waits for the user's next tap (provided by the overlay service). */
    var tapHook: (suspend (block: Boolean) -> Pt)? = null
    /** Same, for taps in the virtual display window. */
    var tapHookVirtual: (suspend (block: Boolean) -> Pt)? = null

    /** 0 = main screen; otherwise the virtual display this run targets. */
    @Volatile private var displayId = 0
    private val onVirtual get() = displayId != 0

    /** Called around screenshots so the floating button can hide itself if configured. */
    var captureHook: (suspend (hidden: Boolean) -> Unit)? = null

    val isActive get() = job?.isActive == true
    val isPaused get() = paused.value

    fun start(macro: Macro) {
        stop()
        val previous = lastJob
        paused.value = false
        val g = ++gen
        fun end(s: Status) {
            // A replaced run still closes its own log (the new one only begins after it's done).
            if (s is Status.Ended) RunLog.end(s.message, s.error)
            if (g != gen) return
            _status.value = s
        }
        val runScope = Scope()
        job = scope.launch(Dispatchers.Default) {
            try {
                // Let a run that was just stopped finish what it was in the middle of, so two never overlap.
                withContext(NonCancellable) { previous?.join() }
                currentCoroutineContext().ensureActive()
                macroId = macro.id
                vars = runScope
                rootVars = runScope
                blockDepth = 0
                for (d in macro.vars) {
                    if (d.name.isBlank()) continue
                    runScope.locals[d.name] = try {
                        Expr.eval(d.init, runScope)
                    } catch (e: ExprException) {
                        throw StepError("Local \$${d.name}: ${e.message}")
                    }
                }
                publish(force = true)
                val svc = Shell.require()
                // While the virtual display exists (shown, minimized or hidden) the run goes there;
                // only once it's stopped does the main screen take over.
                displayId = com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.displayId ?: 0
                RunLog.begin(macro.name, if (displayId != 0) {
                    val vi = com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.info.value
                    "virtual display $displayId (${vi?.width}x${vi?.height}, ${vi?.appLabel ?: "no app"})"
                } else "main screen")
                var checkedAt = 0L
                val touch = TouchInjector(svc) {
                    val d = displayId
                    // Never aim at a virtual display that has since disappeared; taps there go nowhere.
                    // (The full check asks the system, so it runs at most every half second.)
                    val now = SystemClock.uptimeMillis()
                    val full = now - checkedAt > 500
                    if (full) checkedAt = now
                    if (d != 0 && (com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.displayId != d ||
                            (full && !com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.stillThere()))) {
                        throw StepError("The virtual display is gone, so the tap had nowhere to go. Start it again and rerun.")
                    }
                    d
                }
                try {
                    runList(macro.steps, touch)
                } catch (gs: GotoSignal) {
                    throw StepError("Label \"${gs.label}\" not found")
                }
                end(Status.Ended("Finished", false))
            } catch (e: StopSignal) {
                end(Status.Ended(e.message ?: "Stopped", false))
            } catch (e: BreakSignal) {
                end(Status.Ended("Finished (break outside a repeat)", false))
            } catch (e: ReturnSignal) {
                end(Status.Ended("Finished (return)", false))
            } catch (e: CancellationException) {
                end(Status.Ended("Stopped", false))
            } catch (e: Throwable) {
                end(Status.Ended("Error: ${e.message ?: e.javaClass.simpleName}", true))
            } finally {
                if (g == gen) LastRun.publish(macro.id, runScope.locals)
            }
        }
        lastJob = job
    }

    /**
     * The virtual display's app is being opened full screen: keep the run going on the main screen.
     * The run is held paused while [transition] moves the app, so no step lands mid-switch.
     */
    suspend fun moveToMainScreen(transition: suspend () -> Unit) {
        if (!isActive || displayId == 0) { transition(); return }
        val wasPaused = paused.value
        paused.value = true
        try {
            displayId = 0
            RunLog.add(RunLog.Kind.INFO, "App opened full screen; continuing on the main screen")
            transition()
            delay(600)
        } finally {
            if (!wasPaused) paused.value = false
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

    private fun publish(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (force || now - lastPublish > 300) {
            lastPublish = now
            LastRun.publish(macroId, rootVars.locals)
        }
    }

    private suspend fun checkpoint() {
        if (paused.value) paused.first { !it }
        // Without this a stopped run could still begin its next step when nothing in between suspends.
        currentCoroutineContext().ensureActive()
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

    /* ---------- expression helpers ---------- */

    private fun num(src: String): Double = Expr.evalNum(src, vars)
    private fun int(src: String): Int = Expr.evalInt(src, vars)
    private fun long(src: String): Long = num(src).let { if (it.isNaN()) 0L else it.toLong() }
    private fun text(src: String): String = Expr.template(src, vars)

    private fun ref(src: String, what: String = "variable"): VarRef =
        VarRef.parse(src) ?: throw StepError("\"$src\" is not a valid $what name")

    private fun box(a: com.danielthemaniel.tapdroid.model.Area?): com.danielthemaniel.tapdroid.model.Box? =
        a?.let { com.danielthemaniel.tapdroid.model.Box(int(it.x), int(it.y), int(it.w).coerceAtLeast(1), int(it.h).coerceAtLeast(1)) }

    private fun resolve(t: Target): Pt = when (t) {
        is Target.Point -> Pt(int(t.x), int(t.y))
        is Target.Var -> {
            val p = Expr.eval(varSource(t.name), vars).asPoint()
            Pt((p.x + num(t.dx)).roundToInt(), (p.y + num(t.dy)).roundToInt())
        }
    }

    private fun save(refSrc: String, v: Value) {
        if (refSrc.isBlank()) return
        vars.set(ref(refSrc), v)
        publish()
    }

    /* ---------- detection ---------- */

    private suspend fun detect(c: Condition): MatchResult? {
        if (c is Condition.Expr) {
            return if (Expr.eval(c.expr.ifBlank { "0" }, vars).truthy()) MatchResult(Pt(0, 0)) else null
        }
        val resolved = if (c is Condition.Text) c.copy(pattern = text(c.pattern)) else c
        val hook = captureHook
        val shot = try {
            if (onVirtual) grabVirtual() else {
                if (Settings.value.hideDuringCapture) hook?.invoke(true)
                ScreenGrabber.capture()
            }
        } finally {
            if (Settings.value.hideDuringCapture) hook?.invoke(false)
        }
        return try {
            Detector.check(resolved, box(c.area), shot, Settings.value.matchScale, if (c is Condition.Text) int(c.textGroup) else 0)
        } finally {
            shot.recycle()
        }
    }

    /** Polls until found or timeout. timeoutMs = 0 with [once] means a single check. */
    /**
     * Polls until found or timeout. timeoutMs = 0 with [once] means a single check.
     * [stableMs] > 0: an image/text match must keep matching (same spot) for that long before it counts,
     * so things that are still animating in are not acted on too early.
     */
    private suspend fun waitFor(c: Condition, timeoutMs: Long, pollMs: Long, once: Boolean, stableMs: Long = 0): MatchResult? {
        val start = SystemClock.uptimeMillis()
        val needStable = stableMs > 0 && c !is Condition.Expr
        var firstSeen = 0L
        var firstPt: Pt? = null
        while (true) {
            checkpoint()
            val t0 = SystemClock.uptimeMillis()
            Detector.lastDebug = ""
            val r = detect(c)
            val took = SystemClock.uptimeMillis() - t0
            val what = when (c) { is Condition.Image -> "Image"; is Condition.Text -> "Text"; is Condition.Expr -> "Formula" }
            RunLog.add(
                RunLog.Kind.CHECK,
                if (r != null) "$what found at (${r.point.x}, ${r.point.y})" +
                    (if (c is Condition.Image) " score %.3f".format(r.score) else "") +
                    (r.text?.let { " text \"${it.take(60)}\"" } ?: "") + " in ${took}ms"
                else "$what not found in ${took}ms" + Detector.lastDebug.let { if (it.isBlank()) "" else ": $it" },
            )
            if (r != null) {
                if (needStable) {
                    val now = SystemClock.uptimeMillis()
                    val fp = firstPt
                    if (fp == null || abs(fp.x - r.point.x) > 12 || abs(fp.y - r.point.y) > 12) {
                        firstSeen = now; firstPt = r.point
                    }
                    if (now - firstSeen < stableMs) {
                        sleep(minOf(pollMs, 100L).coerceAtLeast(30))
                        continue
                    }
                    RunLog.add(RunLog.Kind.CHECK, "$what stayed put for ${now - firstSeen}ms (needed $stableMs)")
                }
                if (c !is Condition.Expr) save(c.saveVar, Value.Point(r.point.x.toDouble(), r.point.y.toDouble()))
                if (c is Condition.Text && r.text != null) save(c.saveTextVar, Value.Str(r.text))
                // The virtual display is checked ~10x faster than a main-screen screenshot; pausing a little
                // keeps macros from acting on buttons that are still animating in.
                val settle = Settings.value.virtualSettleMs.toLong()
                if (onVirtual && c !is Condition.Expr && settle > 0) {
                    sleep(settle)
                    RunLog.add(RunLog.Kind.WAIT, "Virtual display settle ${settle}ms")
                }
                return r
            }
            if (firstPt != null) {
                RunLog.add(RunLog.Kind.CHECK, "$what disappeared before it was stable; waiting again")
                firstPt = null
            }
            if (once && timeoutMs <= 0) return null
            if (timeoutMs > 0 && SystemClock.uptimeMillis() - start >= timeoutMs) return null
            sleep(pollMs.coerceAtLeast(if (c is Condition.Expr) 20 else 50))
        }
    }

    /* ---------- execution ---------- */

    /**
     * Runs a list. When [enter] is a label inside this list (at any depth), execution starts there.
     * A Go to whose label is somewhere in this list is handled here; otherwise it goes up a level.
     */
    private suspend fun runList(steps: List<Step>, touch: TouchInjector, prefix: String = "", enter: String? = null) {
        var i = 0
        var entering = enter
        if (entering != null) i = steps.indexOfFirst { it.containsLabel(entering!!) }.coerceAtLeast(0)
        while (i < steps.size) {
            val step = steps[i]
            val num = "$prefix${i + 1}"
            try {
                checkpoint()
                val e = entering
                entering = null
                val jumpIn = e != null && step !is Step.Label
                if (!jumpIn) {
                    setLabel("$num ${step.title()}")
                    RunLog.add(RunLog.Kind.STEP, "$num ${step.title()}: ${step.summary()}")
                } else RunLog.add(RunLog.Kind.INFO, "Entering $num ${step.title()} to reach label \"$e\"")
                try {
                    exec(step, touch, num, if (jumpIn) e else null)
                } catch (x: ExprException) {
                    throw StepError("Step $num (${step.title()}): ${x.message}")
                }
                i++
            } catch (g: GotoSignal) {
                val idx = steps.indexOfFirst { it.containsLabel(g.label) }
                if (idx < 0) throw g
                i = idx
                entering = g.label
                RunLog.add(RunLog.Kind.INFO, "Go to \"${g.label}\" (step $prefix${idx + 1})")
                yield()
            }
        }
    }

    /**
     * Runs an action block with its own local variables. Inputs are worked out here (in the caller's
     * variables) and become the block's locals; afterwards its outputs are copied to the caller's variables.
     * Globals ($$) are shared. Labels inside a block are only reachable from inside it.
     */
    private suspend fun callBlock(step: Step.CallBlock, touch: TouchInjector, num: String) {
        val block = MacroStore.get(step.blockId)?.takeIf { it.isBlock }
            ?: throw StepError("Step $num: the action block it runs was deleted")
        val spec = block.block!!
        if (blockDepth >= 32) throw StepError("Step $num: blocks nested more than 32 deep (a block running itself forever?)")

        val inner = Scope()
        for (inp in spec.inputs) {
            if (inp.name.isBlank()) continue
            val given = step.args[inp.name].orEmpty()
            val (src, from) = if (given.isNotBlank()) given to vars else inp.default to inner
            inner.locals[inp.name] = try {
                when {
                    src.isBlank() -> if (inp.kind == InputKind.TEXT) Value.Str("") else Value.Num(0.0)
                    inp.kind == InputKind.TEXT -> Value.Str(Expr.template(src, from))
                    else -> Expr.eval(src, from)
                }
            } catch (e: ExprException) {
                throw StepError("Step $num (${block.name}), input ${inp.name}: ${e.message}")
            }
        }
        for (d in block.vars) {
            if (d.name.isBlank() || d.name in inner.locals) continue
            inner.locals[d.name] = try { Expr.eval(d.init, inner) } catch (e: ExprException) {
                throw StepError("${block.name}, local \$${d.name}: ${e.message}")
            }
        }
        RunLog.add(RunLog.Kind.INFO, "Block \"${block.name}\" in: " +
            spec.inputs.joinToString { "${it.name} = ${inner.locals[it.name]?.literal()?.take(60)}" }.ifBlank { "(none)" })

        val outer = vars
        vars = inner
        blockDepth++
        try {
            runList(block.steps, touch, "$num>")
        } catch (_: ReturnSignal) {
        } catch (_: BreakSignal) {
            // A Break outside any repeat in the block just leaves the block.
        } catch (g: GotoSignal) {
            throw StepError("${block.name}: label \"${g.label}\" not found in the block")
        } finally {
            blockDepth--
            vars = outer
            LastRun.publish(block.id, inner.locals)
        }
        val outLog = ArrayList<String>()
        for (o in spec.outputs) {
            val target = step.outs[o.name].orEmpty()
            if (o.name.isBlank() || target.isBlank()) continue
            val v = inner.locals[o.name] ?: Value.Str("")
            save(target, v)
            outLog += "${varSource(target)} = ${v.literal().take(60)}"
        }
        RunLog.add(RunLog.Kind.INFO, "Block \"${block.name}\" done" + if (outLog.isEmpty()) "" else ": " + outLog.joinToString())
    }

    /** Does what the step says to do when it times out. Returns only for Continue. */
    private fun onTimedOut(action: OnTimeout, label: String, num: String, stop: () -> Exception) {
        when (action) {
            OnTimeout.STOP -> throw stop()
            OnTimeout.CONTINUE -> RunLog.add(RunLog.Kind.WAIT, "Step $num timed out; continuing")
            OnTimeout.GOTO -> {
                val l = text(label).trim()
                if (l.isEmpty()) throw StepError("Step $num timed out, but no label is set to go to")
                RunLog.add(RunLog.Kind.WAIT, "Step $num timed out; going to \"$l\"")
                throw GotoSignal(l)
            }
        }
    }

    private suspend fun exec(step: Step, touch: TouchInjector, num: String, enter: String?) {
        when (step) {
            is Step.Group -> runList(step.children, touch, "$num.", enter)
            is Step.PasteText -> pasteText(step, num)
            is Step.Repeat -> {
                val total = int(step.count)
                var i = 0
                var e = enter
                while (total <= 0 || i < total) {
                    try {
                        runList(step.children, touch, "$num.", e)
                    } catch (_: BreakSignal) {
                        break
                    }
                    e = null
                    i++
                    if (step.children.isEmpty()) sleep(100)
                }
            }
            is Step.If -> {
                if (enter != null) {
                    // jumped in: run the branch holding the label, no condition check
                    if (step.then.any { it.containsLabel(enter) }) runList(step.then, touch, "$num.", enter)
                    else runList(step.otherwise, touch, "$num.", enter)
                } else {
                    val r = waitFor(step.condition, long(step.waitMs), 400, once = true, stableMs = long(step.stableMs))
                    if (r != null) runList(step.then, touch, "$num.") else runList(step.otherwise, touch, "$num.")
                }
            }
            is Step.Tap -> {
                val p = resolve(step.target)
                touch.tap(p.x.toFloat(), p.y.toFloat(), long(step.holdMs))
            }
            is Step.LongPress -> {
                val p = resolve(step.target)
                touch.tap(p.x.toFloat(), p.y.toFloat(), long(step.durationMs))
            }
            is Step.Swipe -> {
                val a = resolve(step.from)
                val b = resolve(step.to)
                touch.swipe(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), long(step.durationMs))
            }
            is Step.Gesture -> {
                if (step.strokes.isEmpty()) throw StopSignal("Gesture step $num is not recorded")
                val base = step.origin?.let { resolve(it) } ?: step.recordedOrigin ?: Pt(0, 0)
                touch.playGesture(step.strokes, (base.x + num(step.offX)).toFloat(), (base.y + num(step.offY)).toFloat(), step.speed)
            }
            is Step.WaitTime -> {
                val lo = long(step.ms)
                val hi = long(step.maxMs)
                val ms = if (hi > lo) Random.nextLong(lo, hi + 1) else lo
                val t0 = SystemClock.uptimeMillis()
                sleep(ms)
                RunLog.add(RunLog.Kind.WAIT, "Waited ${SystemClock.uptimeMillis() - t0}ms (asked $ms)")
            }
            is Step.WaitFor -> {
                val r = waitFor(step.condition, long(step.timeoutMs), long(step.pollMs), once = false, stableMs = long(step.stableMs))
                if (r == null) onTimedOut(step.onTimeout, step.timeoutLabel, num) { StopSignal("Timed out at step $num (${step.title()})") }
            }
            is Step.VarOp -> {
                varOp(step)
                RunLog.add(RunLog.Kind.INFO, "${step.target} = ${runCatching { vars.read(ref(step.target)) }.getOrNull()?.literal()?.take(120) ?: "(deleted)"}")
            }
            is Step.SetVar -> save(step.name, resolve(step.value).let { Value.Point(it.x.toDouble(), it.y.toDouble()) })
            is Step.RandomPoint -> {
                val a = box(step.area) ?: throw StopSignal("Random point step $num has no area")
                save(step.name, Value.Point((a.x + Random.nextInt(a.w.coerceAtLeast(1))).toDouble(), (a.y + Random.nextInt(a.h.coerceAtLeast(1))).toDouble()))
            }
            is Step.ReadText -> readText(step)
            is Step.CaptureTap -> {
                val hook = (if (onVirtual) tapHookVirtual else tapHook) ?: throw StepError("Capture tap needs the floating button service")
                val t = long(step.timeoutMs)
                setLabel("$num Waiting for your tap")
                val p = if (t > 0) kotlinx.coroutines.withTimeoutOrNull(t) { hook(step.block) } else hook(step.block)
                if (p == null) {
                    onTimedOut(step.onTimeout, step.timeoutLabel, num) { StopSignal("No tap within ${t} ms (step $num)") }
                } else {
                    RunLog.add(RunLog.Kind.CHECK, "Captured tap at (${p.x}, ${p.y})")
                    save(step.saveVar, Value.Point(p.x.toDouble(), p.y.toDouble()))
                }
            }
            is Step.CompareText -> {
                val x = com.danielthemaniel.tapdroid.expr.TextSim.normalize(text(step.a), step.ignoreCase, step.ignoreSpaces)
                val y = com.danielthemaniel.tapdroid.expr.TextSim.normalize(text(step.b), step.ignoreCase, step.ignoreSpaces)
                val score = when (step.method) {
                    com.danielthemaniel.tapdroid.model.SimMethod.EDIT -> com.danielthemaniel.tapdroid.expr.TextSim.levenshtein(x, y)
                    com.danielthemaniel.tapdroid.model.SimMethod.JARO -> com.danielthemaniel.tapdroid.expr.TextSim.jaroWinkler(x, y)
                    com.danielthemaniel.tapdroid.model.SimMethod.WORDS -> com.danielthemaniel.tapdroid.expr.TextSim.words(x, y)
                }
                save(step.saveVar, Value.Num(score))
            }
            is Step.Label -> {}
            is Step.GoTo -> throw GotoSignal(text(step.label).trim())
            is Step.LaunchApp -> {
                val pkg = text(step.packageName).trim()
                if (onVirtual) {
                    try { com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.launch(ctx, pkg, false) }
                    catch (e: IllegalStateException) { throw StepError(e.message ?: "Couldn't launch $pkg") }
                    return
                }
                val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                    ?: throw StopSignal("App $pkg not found")
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    ctx.startActivity(intent)
                } catch (t: Throwable) {
                    Shell.require().exec("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
                }
            }
            is Step.Key -> {
                val ok = Shell.require().injectKeyOn(displayId, step.key.code, 0)
                RunLog.add(RunLog.Kind.TOUCH, "Key ${step.key.label}" + if (ok) "" else " REFUSED")
            }
            is Step.Notify -> {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                val n = NotificationCompat.Builder(ctx, TapDroidApp.CH_MACRO)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("TapDroid")
                    .setContentText(text(step.text))
                    .setAutoCancel(true)
                    .build()
                nm.notify(Random.nextInt(1000, 100000), n)
            }
            is Step.Vibrate -> vibrate(ctx, long(step.ms))
            is Step.Break -> throw BreakSignal()
            is Step.StopMacro -> throw StopSignal("Stopped by step $num")
            is Step.Return -> throw ReturnSignal()
            is Step.CallBlock -> callBlock(step, touch, num)
        }
    }

    private suspend fun readText(s: Step.ReadText) {
        val hook = captureHook
        val shot = try {
            if (onVirtual) grabVirtual() else {
                if (Settings.value.hideDuringCapture) hook?.invoke(true)
                ScreenGrabber.capture()
            }
        } finally {
            if (Settings.value.hideDuringCapture) hook?.invoke(false)
        }
        val (all, lines) = try { Detector.readText(shot, box(s.area)) } finally { shot.recycle() }
        val pat = text(s.pattern)
        val grp = int(s.group)
        if (pat.isBlank()) {
            save(s.saveVar, if (s.asLines) Value.ListV(lines.map { Value.Str(it.first) }) else Value.Str(all))
            if (s.posVar.isNotBlank() && lines.isNotEmpty()) {
                val u = android.graphics.Rect(lines[0].second); lines.forEach { u.union(it.second) }
                save(s.posVar, Value.Point(u.centerX().toDouble(), u.centerY().toDouble()))
            }
        } else {
            val rx = try { Regex(pat) } catch (e: Exception) { throw StepError("Bad regex: ${e.message}") }
            var found: String? = null
            var box: android.graphics.Rect? = null
            for ((t, b) in lines) {
                val m = rx.find(t) ?: continue
                found = m.groupValues.getOrNull(grp) ?: m.value; box = b; break
            }
            if (found == null) rx.find(all)?.let { m -> found = m.groupValues.getOrNull(grp) ?: m.value }
            save(s.saveVar, Value.Str(found ?: ""))
            if (s.posVar.isNotBlank() && box != null) save(s.posVar, Value.Point(box.centerX().toDouble(), box.centerY().toDouble()))
        }
    }

    /** Current frame of the virtual display (fails clearly if it was stopped mid-run). */
    private suspend fun grabVirtual(): android.graphics.Bitmap {
        // The run moved to the main screen between the check and this call (app opened full screen).
        if (displayId == 0) return ScreenGrabber.capture()
        if (com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.displayId != displayId) throw StepError("The virtual display was stopped")
        return com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.capture()
    }

    private suspend fun setClipboard(t: String) = withContext(Dispatchers.Main) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("TapDroid", t))
    }

    private suspend fun pasteKey(ctrlV: Boolean) {
        val svc = Shell.require()
        delay(80)
        if (ctrlV) svc.injectKeyOn(displayId, KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        else svc.injectKeyOn(displayId, KeyEvent.KEYCODE_PASTE, 0)
    }

    /** One try at Set field text. Null = done, otherwise why not. */
    private suspend fun trySetField(t: String, append: Boolean): String? {
        val a11y = com.danielthemaniel.tapdroid.overlay.TextAccessibilityService.instance
            ?: return "The \"TapDroid text fill\" accessibility service isn't running"
        return withContext(Dispatchers.Main) { a11y.setText(t, append, displayId) }
    }

    private suspend fun setFieldText(s: Step.PasteText, t: String, num: String) {
        // Retrying can't help when it was never turned on.
        if (!com.danielthemaniel.tapdroid.overlay.TextAccessibilityService.isEnabled(ctx)) {
            throw StepError("Turn on \"TapDroid text fill\" in Accessibility settings for Set field text")
        }
        val every = if (s.retry) long(s.retryMs).coerceAtLeast(50) else 0L
        val limit = if (s.retry) long(s.timeoutMs) else 0L
        val start = SystemClock.uptimeMillis()
        var tries = 0
        var lastErr = ""
        while (true) {
            checkpoint()
            tries++
            val err = trySetField(t, s.append)
            val took = SystemClock.uptimeMillis() - start
            if (err == null) {
                RunLog.add(RunLog.Kind.INFO, "Text set" + if (tries > 1) " on try $tries, after ${took}ms" else "")
                return
            }
            if (!s.retry) throw StepError("Step $num: $err")
            if (err != lastErr) RunLog.add(RunLog.Kind.WAIT, "Try $tries failed: $err Retrying every ${every}ms" + if (limit > 0) " for up to ${limit}ms" else "")
            lastErr = err
            if (limit > 0 && took >= limit) {
                onTimedOut(s.onTimeout, s.timeoutLabel, num) { StepError("Step $num: gave up after $tries tries in ${took}ms. $err") }
                return
            }
            sleep(if (limit > 0) minOf(every, (limit - took).coerceAtLeast(1)) else every)
        }
    }

    private suspend fun pasteText(s: Step.PasteText, num: String) {
        val t = text(s.text)
        when (s.mode) {
            PasteMode.COPY -> setClipboard(t)
            PasteMode.SET_TEXT -> setFieldText(s, t, num)
            PasteMode.PASTE -> { setClipboard(t); pasteKey(s.ctrlV) }
            PasteMode.TYPE -> {
                // `input text` only handles plain ASCII; anything else goes through the clipboard.
                if (t.any { it.code > 126 || (it.code < 32 && it != '\n') }) {
                    setClipboard(t); pasteKey(s.ctrlV); return
                }
                val svc = Shell.require()
                t.split('\n').forEachIndexed { i, line ->
                    if (i > 0) svc.injectKeyOn(displayId, KeyEvent.KEYCODE_ENTER, 0)
                    if (line.isNotEmpty()) {
                        val arg = line.replace(" ", "%s").replace("'", "'\\''")
                        svc.exec(if (onVirtual) "input -d $displayId text '$arg'" else "input text '$arg'")
                    }
                }
            }
        }
    }

    private fun varOp(s: Step.VarOp) {
        val r = ref(s.target)
        val ev = Evaluator(vars)
        fun value() = Expr.eval(s.value, vars)
        fun key() = Expr.eval(s.key, vars)
        val cur = vars.read(r)
        when (s.op) {
            VarOpKind.SET -> vars.set(r, value())
            VarOpKind.ADD -> vars.set(r, ev.plus(cur ?: Value.Num(0.0), value()))
            VarOpKind.APPEND -> {
                val l = when (cur) {
                    null -> emptyList()
                    is Value.ListV -> cur.items
                    else -> throw StepError("$r is a ${cur.typeName}, not a list")
                }
                vars.set(r, Value.ListV(l + value()))
            }
            VarOpKind.PUT -> {
                val k = key()
                val v = value()
                vars.set(r, when (cur) {
                    is Value.ListV -> {
                        var i = k.asNum().toInt()
                        if (i < 0) i += cur.items.size
                        when (i) {
                            in cur.items.indices -> Value.ListV(cur.items.toMutableList().apply { set(i, v) })
                            cur.items.size -> Value.ListV(cur.items + v)
                            else -> throw StepError("Index $i is out of range for $r (size ${cur.items.size})")
                        }
                    }
                    is Value.MapV -> Value.MapV(LinkedHashMap(cur.entries).apply { put(k.keyString(), v) })
                    null -> Value.MapV(linkedMapOf(k.keyString() to v))
                    else -> throw StepError("$r is a ${cur.typeName}; items can only be set on lists and dicts")
                })
            }
            VarOpKind.REMOVE -> {
                val k = key()
                vars.set(r, when (cur) {
                    is Value.ListV -> {
                        var i = k.asNum().toInt()
                        if (i < 0) i += cur.items.size
                        if (i !in cur.items.indices) throw StepError("Index $i is out of range for $r")
                        Value.ListV(cur.items.toMutableList().apply { removeAt(i) })
                    }
                    is Value.MapV -> Value.MapV(LinkedHashMap(cur.entries).apply { remove(k.keyString()) })
                    null -> throw StepError("$r is not set")
                    else -> throw StepError("$r is a ${cur.typeName}; items can only be removed from lists and dicts")
                })
            }
            VarOpKind.CLEAR -> vars.set(r, when (cur) {
                is Value.ListV, null -> Value.ListV(emptyList())
                is Value.MapV -> Value.MapV(emptyMap())
                is Value.Str -> Value.Str("")
                is Value.Num -> Value.Num(0.0)
                is Value.Point -> Value.Point(0.0, 0.0)
            })
            VarOpKind.DELETE -> vars.remove(r)
        }
        publish()
    }

    companion object {
        fun vibrate(ctx: Context, ms: Long) {
            val vm = ctx.getSystemService(VibratorManager::class.java) ?: return
            vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms.coerceAtLeast(1), VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
