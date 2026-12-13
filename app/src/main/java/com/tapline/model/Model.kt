package com.tapline.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

@Serializable
data class Macro(
    val id: String = newId(),
    val name: String = "New macro",
    val steps: List<Step> = emptyList(),
    val updated: Long = System.currentTimeMillis(),
)

@Serializable
data class Pt(val x: Int, val y: Int)

@Serializable
data class Area(val x: Int, val y: Int, val w: Int, val h: Int) {
    override fun toString() = "($x, $y) ${w}x$h"
}

@Serializable
sealed class Target {
    @Serializable @SerialName("point")
    data class Point(val x: Int = 0, val y: Int = 0) : Target()

    @Serializable @SerialName("var")
    data class Var(val name: String = "", val dx: Int = 0, val dy: Int = 0) : Target()

    fun label(): String = when (this) {
        is Point -> "($x, $y)"
        is Var -> buildString {
            append("\$${name.ifBlank { "?" }}")
            if (dx != 0 || dy != 0) append(" ${signed(dx)}, ${signed(dy)}")
        }
    }
}

private fun signed(v: Int) = if (v >= 0) "+$v" else "$v"

enum class SearchMode(val label: String) {
    AREA("Only that area"), EXPANDED("Area enlarged"), FULL("Entire screen")
}

enum class OnTimeout(val label: String) { STOP("Stop macro"), CONTINUE("Continue") }

enum class SysKey(val label: String, val code: Int) {
    BACK("Back", 4), HOME("Home", 3), RECENTS("Recents", 187)
}

@Serializable
sealed class Condition {
    abstract val area: Area?
    abstract val searchMode: SearchMode
    abstract val expandPct: Int
    abstract val saveVar: String

    @Serializable @SerialName("image")
    data class Image(
        val imageFile: String? = null,
        override val area: Area? = null,
        override val searchMode: SearchMode = SearchMode.EXPANDED,
        override val expandPct: Int = 50,
        val threshold: Float = 0.85f,
        override val saveVar: String = "",
    ) : Condition()

    @Serializable @SerialName("text")
    data class Text(
        val pattern: String = "",
        val regex: Boolean = false,
        val ignoreCase: Boolean = true,
        override val area: Area? = null,
        override val searchMode: SearchMode = SearchMode.FULL,
        override val expandPct: Int = 50,
        override val saveVar: String = "",
    ) : Condition()

    fun label(): String = when (this) {
        is Image -> if (imageFile == null) "image (not captured)" else "image"
        is Text -> if (regex) "text /$pattern/" else "text \"$pattern\""
    }

    fun whereLabel(): String = when {
        area == null || searchMode == SearchMode.FULL -> "entire screen"
        searchMode == SearchMode.AREA -> "area"
        else -> "area +$expandPct%"
    }
}

@Serializable
data class GP(val t: Long, val x: Float, val y: Float)

@Serializable
data class Stroke(val points: List<GP>)

@Serializable
sealed class Step {
    abstract val id: String

    @Serializable @SerialName("repeat")
    data class Repeat(override val id: String = newId(), val count: Int = 2, val children: List<Step> = emptyList()) : Step()

    @Serializable @SerialName("tap")
    data class Tap(override val id: String = newId(), val target: Target = Target.Point(), val holdMs: Int = 40) : Step()

    @Serializable @SerialName("longpress")
    data class LongPress(override val id: String = newId(), val target: Target = Target.Point(), val durationMs: Int = 700) : Step()

    @Serializable @SerialName("swipe")
    data class Swipe(
        override val id: String = newId(),
        val from: Target = Target.Point(),
        val to: Target = Target.Point(),
        val durationMs: Int = 300,
    ) : Step()

    @Serializable @SerialName("gesture")
    data class Gesture(
        override val id: String = newId(),
        val strokes: List<Stroke> = emptyList(),
        val recordedOrigin: Pt? = null,
        /** null = play at the recorded position */
        val origin: Target? = null,
        val offX: Int = 0,
        val offY: Int = 0,
        val speed: Float = 1f,
    ) : Step()

    @Serializable @SerialName("wait")
    data class WaitTime(override val id: String = newId(), val ms: Int = 1000, val maxMs: Int = 0) : Step()

    @Serializable @SerialName("waitfor")
    data class WaitFor(
        override val id: String = newId(),
        val condition: Condition = Condition.Image(),
        val timeoutMs: Int = 0,
        val onTimeout: OnTimeout = OnTimeout.STOP,
        val pollMs: Int = 400,
    ) : Step()

    @Serializable @SerialName("if")
    data class If(
        override val id: String = newId(),
        val condition: Condition = Condition.Image(),
        /** 0 = check once; otherwise keep checking up to this long */
        val waitMs: Int = 0,
        val then: List<Step> = emptyList(),
        val otherwise: List<Step> = emptyList(),
    ) : Step()

    @Serializable @SerialName("setvar")
    data class SetVar(override val id: String = newId(), val name: String = "p", val value: Target = Target.Point()) : Step()

    @Serializable @SerialName("randpoint")
    data class RandomPoint(override val id: String = newId(), val name: String = "p", val area: Area? = null) : Step()

    @Serializable @SerialName("launch")
    data class LaunchApp(override val id: String = newId(), val packageName: String = "", val label: String = "") : Step()

    @Serializable @SerialName("key")
    data class Key(override val id: String = newId(), val key: SysKey = SysKey.BACK) : Step()

    @Serializable @SerialName("notify")
    data class Notify(override val id: String = newId(), val text: String = "Macro reached this step") : Step()

    @Serializable @SerialName("vibrate")
    data class Vibrate(override val id: String = newId(), val ms: Int = 200) : Step()

    @Serializable @SerialName("break")
    data class Break(override val id: String = newId()) : Step()

    @Serializable @SerialName("stop")
    data class StopMacro(override val id: String = newId()) : Step()

    fun title(): String = when (this) {
        is Repeat -> if (count <= 0) "Repeat forever" else "Repeat $count times"
        is Tap -> "Tap"
        is LongPress -> "Long press"
        is Swipe -> "Swipe"
        is Gesture -> "Play gesture"
        is WaitTime -> "Wait"
        is WaitFor -> if (condition is Condition.Image) "Wait for image" else "Wait for text"
        is If -> if (condition is Condition.Image) "If image" else "If text"
        is SetVar -> "Set variable"
        is RandomPoint -> "Random point"
        is LaunchApp -> "Launch app"
        is Key -> "Press key"
        is Notify -> "Notify"
        is Vibrate -> "Vibrate"
        is Break -> "Break loop"
        is StopMacro -> "Stop macro"
    }

    fun summary(): String = when (this) {
        is Repeat -> "${children.size} steps inside"
        is Tap -> target.label()
        is LongPress -> "${target.label()} for ${durationMs}ms"
        is Swipe -> "${from.label()} to ${to.label()}, ${durationMs}ms"
        is Gesture -> if (strokes.isEmpty()) "Not recorded" else {
            val where = origin?.label() ?: "recorded position"
            val off = if (offX != 0 || offY != 0) " offset ($offX, $offY)" else ""
            "${strokes.size} strokes at $where$off" + if (speed != 1f) ", ${speed}x" else ""
        }
        is WaitTime -> if (maxMs > ms) "$ms to $maxMs ms" else "$ms ms"
        is WaitFor -> buildString {
            append(condition.label()); append(" in "); append(condition.whereLabel())
            append(if (timeoutMs > 0) ", timeout ${timeoutMs / 1000.0}s" else ", no timeout")
            if (condition.saveVar.isNotBlank()) append(" -> \$${condition.saveVar}")
        }
        is If -> buildString {
            append(condition.label()); append(" in "); append(condition.whereLabel())
            if (waitMs > 0) append(", up to ${waitMs / 1000.0}s")
            if (condition.saveVar.isNotBlank()) append(" -> \$${condition.saveVar}")
        }
        is SetVar -> "\$$name = ${value.label()}"
        is RandomPoint -> "\$$name in ${area ?: "(no area)"}"
        is LaunchApp -> label.ifBlank { packageName.ifBlank { "(none)" } }
        is Key -> key.label
        is Notify -> text
        is Vibrate -> "$ms ms"
        is Break -> "Exit the innermost repeat"
        is StopMacro -> "End the macro here"
    }

    /** Deep copy with fresh ids. */
    fun cloneFresh(): Step = when (this) {
        is Repeat -> copy(id = newId(), children = children.map { it.cloneFresh() })
        is If -> copy(id = newId(), then = then.map { it.cloneFresh() }, otherwise = otherwise.map { it.cloneFresh() })
        is Tap -> copy(id = newId())
        is LongPress -> copy(id = newId())
        is Swipe -> copy(id = newId())
        is Gesture -> copy(id = newId())
        is WaitTime -> copy(id = newId())
        is WaitFor -> copy(id = newId())
        is SetVar -> copy(id = newId())
        is RandomPoint -> copy(id = newId())
        is LaunchApp -> copy(id = newId())
        is Key -> copy(id = newId())
        is Notify -> copy(id = newId())
        is Vibrate -> copy(id = newId())
        is Break -> copy(id = newId())
        is StopMacro -> copy(id = newId())
    }
}

/* ---------- Tree helpers. A list is addressed by a key: "root", "<id>/children", "<id>/then", "<id>/else" ---------- */

const val ROOT = "root"

private fun rebuild(list: List<Step>, key: String, f: (String, List<Step>) -> List<Step>): List<Step> =
    f(key, list).map { s ->
        when (s) {
            is Step.Repeat -> s.copy(children = rebuild(s.children, "${s.id}/children", f))
            is Step.If -> s.copy(
                then = rebuild(s.then, "${s.id}/then", f),
                otherwise = rebuild(s.otherwise, "${s.id}/else", f),
            )
            else -> s
        }
    }

fun List<Step>.insertInto(listKey: String, step: Step, index: Int = -1): List<Step> =
    rebuild(this, ROOT) { k, l ->
        if (k != listKey) l else l.toMutableList().apply { if (index in 0..size) add(index, step) else add(step) }
    }

fun List<Step>.removeStep(id: String): List<Step> = rebuild(this, ROOT) { _, l -> l.filter { it.id != id } }

fun List<Step>.moveStep(id: String, delta: Int): List<Step> = rebuild(this, ROOT) { _, l ->
    val i = l.indexOfFirst { it.id == id }
    if (i < 0) l else {
        val j = (i + delta).coerceIn(0, l.size - 1)
        l.toMutableList().apply { add(j, removeAt(i)) }
    }
}

fun List<Step>.duplicateStep(id: String): List<Step> = rebuild(this, ROOT) { _, l ->
    val i = l.indexOfFirst { it.id == id }
    if (i < 0) l else l.toMutableList().apply { add(i + 1, l[i].cloneFresh()) }
}

fun List<Step>.updateStep(id: String, f: (Step) -> Step): List<Step> =
    rebuild(this, ROOT) { _, l -> l.map { if (it.id == id) f(it) else it } }

fun List<Step>.findStep(id: String): Step? {
    for (s in this) {
        if (s.id == id) return s
        val inner = when (s) {
            is Step.Repeat -> s.children.findStep(id)
            is Step.If -> s.then.findStep(id) ?: s.otherwise.findStep(id)
            else -> null
        }
        if (inner != null) return inner
    }
    return null
}

fun List<Step>.countAll(): Int = sumOf {
    1 + when (it) {
        is Step.Repeat -> it.children.countAll()
        is Step.If -> it.then.countAll() + it.otherwise.countAll()
        else -> 0
    }
}

fun List<Step>.allImageFiles(): List<String> = flatMap {
    when (it) {
        is Step.Repeat -> it.children.allImageFiles()
        is Step.If -> listOfNotNull((it.condition as? Condition.Image)?.imageFile) + it.then.allImageFiles() + it.otherwise.allImageFiles()
        is Step.WaitFor -> listOfNotNull((it.condition as? Condition.Image)?.imageFile)
        else -> emptyList()
    }
}
