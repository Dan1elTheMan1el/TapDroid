package com.danielthemaniel.tapdroid.model

import com.danielthemaniel.tapdroid.expr.VarRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

/*
 * Fields typed String hold expressions (numeric fields, e.g. "40" or "$i * 2")
 * or templates (text fields, e.g. "Found {$n}"). Older macros stored ints there;
 * the lenient JSON reader turns those into strings.
 */

@Serializable
data class Macro(
    val id: String = newId(),
    val name: String = "New macro",
    val steps: List<Step> = emptyList(),
    val updated: Long = System.currentTimeMillis(),
    /** Local variables and their starting values (expression source). Reset at the start of every run. */
    val vars: List<VarDecl> = emptyList(),
    /** Set for an action block: a reusable set of steps that macros run with a "Run block" step. */
    val block: BlockSpec? = null,
) {
    val isBlock get() = block != null
}

/** An action block's interface. Inputs arrive as local variables; outputs are read from its locals when it ends. */
@Serializable
data class BlockSpec(
    val description: String = "",
    val inputs: List<BlockInput> = emptyList(),
    val outputs: List<BlockOutput> = emptyList(),
)

enum class InputKind(val label: String) { VALUE("Value / formula"), TEXT("Text") }

@Serializable
data class BlockInput(
    val name: String = "input",
    val kind: InputKind = InputKind.VALUE,
    /** Used when a Run block step leaves the input empty. Formula (VALUE) or template (TEXT). */
    val default: String = "",
    val description: String = "",
)

@Serializable
data class BlockOutput(val name: String = "result", val description: String = "")

@Serializable
data class VarDecl(val name: String, val init: String = "0")

@Serializable
data class Pt(val x: Int, val y: Int)

@Serializable
data class Area(val x: String = "0", val y: String = "0", val w: String = "100", val h: String = "100") {
    override fun toString() = "($x, $y) ${w} x $h"

    companion object {
        fun of(b: Box) = Area(b.x.toString(), b.y.toString(), b.w.toString(), b.h.toString())
    }
}

/** An area with its formulas worked out, in screen pixels. */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int)

/** A bare identifier means a local variable, for macros saved before $ / $$ prefixes. */
fun varSource(ref: String): String = ref.trim().let { if (VarRef.isIdent(it)) "\$" + it else it }

private fun offs(dx: String, dy: String): String {
    fun z(s: String) = s.isBlank() || s.trim() == "0"
    return if (z(dx) && z(dy)) "" else " + ($dx, $dy)"
}

@Serializable
sealed class Target {
    @Serializable @SerialName("point")
    data class Point(val x: String = "0", val y: String = "0") : Target()

    /** [name] is an expression that gives a point, normally "$var" or "$$var". */
    @Serializable @SerialName("var")
    data class Var(val name: String = "\$p", val dx: String = "0", val dy: String = "0") : Target()

    fun label(): String = when (this) {
        is Point -> "($x, $y)"
        is Var -> varSource(name.ifBlank { "?" }) + offs(dx, dy)
    }
}

enum class SearchMode(val label: String) {
    AREA("Only that area"), EXPANDED("Area enlarged"), FULL("Entire screen")
}

enum class OnTimeout(val label: String) { STOP("Stop macro"), CONTINUE("Continue"), GOTO("Go to label") }

enum class SysKey(val label: String, val code: Int) {
    BACK("Back", 4), HOME("Home", 3), RECENTS("Recents", 187)
}

@Serializable
sealed class Condition {
    abstract val area: Area?
    abstract val searchMode: SearchMode
    abstract val expandPct: Int
    /** Variable (e.g. "$pos" or "$$pos") that receives the match center. */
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
        /** Template: may contain {expressions}. */
        val pattern: String = "",
        val regex: Boolean = false,
        val ignoreCase: Boolean = true,
        override val area: Area? = null,
        override val searchMode: SearchMode = SearchMode.FULL,
        override val expandPct: Int = 50,
        override val saveVar: String = "",
        /** Variable that receives the recognized text. */
        val saveTextVar: String = "",
        /** 0 = whole match, n = regex group n. */
        val textGroup: String = "0",
        /** Save all text in the area instead of just the match. */
        val saveAllText: Boolean = false,
    ) : Condition()

    @Serializable @SerialName("expr")
    data class Expr(
        val expr: String = "",
        override val area: Area? = null,
        override val searchMode: SearchMode = SearchMode.FULL,
        override val expandPct: Int = 0,
        override val saveVar: String = "",
    ) : Condition()

    fun label(): String = when (this) {
        is Image -> if (imageFile == null) "image (not captured)" else "image"
        is Text -> if (regex) "text /$pattern/" else "text \"$pattern\""
        is Expr -> expr.ifBlank { "(no condition)" }
    }

    fun whereLabel(): String = when {
        this is Expr -> ""
        area == null || searchMode == SearchMode.FULL -> " in entire screen"
        searchMode == SearchMode.AREA -> " in area"
        else -> " in area +$expandPct%"
    }
}

@Serializable
data class GP(val t: Long, val x: Float, val y: Float)

@Serializable
data class Stroke(val points: List<GP>)

enum class PasteMode(val label: String) {
    PASTE("Paste"), SET_TEXT("Set field text"), TYPE("Type it"), COPY("Copy only"),
}

enum class SimMethod(val label: String) {
    EDIT("Characters"), JARO("Jaro-Winkler"), WORDS("Words"),
}

enum class VarOpKind(val label: String) {
    SET("Set"), ADD("Add to"), APPEND("Append to list"), PUT("Set item"), REMOVE("Remove item"), CLEAR("Clear"), DELETE("Delete"),
}

@Serializable
sealed class Step {
    abstract val id: String

    /** Named, collapsible set of steps. Runs its children in order. */
    @Serializable @SerialName("group")
    data class Group(
        override val id: String = newId(),
        val name: String = "Group",
        val collapsed: Boolean = false,
        val children: List<Step> = emptyList(),
    ) : Step()

    /** Puts text on the clipboard and pastes it into the focused field (or types it). Text is a template. */
    @Serializable @SerialName("paste")
    data class PasteText(
        override val id: String = newId(),
        val text: String = "",
        val mode: PasteMode = PasteMode.PASTE,
        /** Send Ctrl+V instead of the Paste key. */
        val ctrlV: Boolean = false,
        /** Set field text mode: add to the end of what's already in the field. */
        val append: Boolean = false,
        /** Set field text mode: when no field takes the text yet, try again every [retryMs] until [timeoutMs] (0 = no limit). */
        val retry: Boolean = false,
        val retryMs: String = "250",
        val timeoutMs: String = "5000",
        val onTimeout: OnTimeout = OnTimeout.STOP,
        /** Where to go for [OnTimeout.GOTO] (template, like Go to label). */
        val timeoutLabel: String = "",
    ) : Step()

    @Serializable @SerialName("repeat")
    data class Repeat(
        override val id: String = newId(),
        val count: String = "2",
        val children: List<Step> = emptyList(),
        val collapsed: Boolean = false,
    ) : Step()

    @Serializable @SerialName("tap")
    data class Tap(override val id: String = newId(), val target: Target = Target.Point(), val holdMs: String = "40") : Step()

    @Serializable @SerialName("longpress")
    data class LongPress(override val id: String = newId(), val target: Target = Target.Point(), val durationMs: String = "700") : Step()

    @Serializable @SerialName("swipe")
    data class Swipe(
        override val id: String = newId(),
        val from: Target = Target.Point(),
        val to: Target = Target.Point(),
        val durationMs: String = "300",
    ) : Step()

    @Serializable @SerialName("gesture")
    data class Gesture(
        override val id: String = newId(),
        val strokes: List<Stroke> = emptyList(),
        val recordedOrigin: Pt? = null,
        /** null = play at the recorded position */
        val origin: Target? = null,
        val offX: String = "0",
        val offY: String = "0",
        val speed: Float = 1f,
    ) : Step()

    @Serializable @SerialName("wait")
    data class WaitTime(override val id: String = newId(), val ms: String = "1000", val maxMs: String = "0") : Step()

    @Serializable @SerialName("waitfor")
    data class WaitFor(
        override val id: String = newId(),
        val condition: Condition = Condition.Image(),
        val timeoutMs: String = "0",
        val onTimeout: OnTimeout = OnTimeout.STOP,
        /** Where to go for [OnTimeout.GOTO] (template, like Go to label). */
        val timeoutLabel: String = "",
        val pollMs: String = "400",
        /** Image/text must keep matching this long before it counts (0 = off). */
        val stableMs: String = "0",
    ) : Step()

    @Serializable @SerialName("if")
    data class If(
        override val id: String = newId(),
        val condition: Condition = Condition.Image(),
        /** 0 = check once; otherwise keep checking up to this long */
        val waitMs: String = "0",
        val then: List<Step> = emptyList(),
        val otherwise: List<Step> = emptyList(),
        /** Image/text must keep matching this long before it counts (0 = off). */
        val stableMs: String = "0",
        val collapsed: Boolean = false,
    ) : Step()

    /** Variable action: set, add, list/dict item edits, clear, delete. */
    @Serializable @SerialName("var")
    data class VarOp(
        override val id: String = newId(),
        val target: String = "\$x",
        val op: VarOpKind = VarOpKind.SET,
        val key: String = "",
        val value: String = "0",
    ) : Step()

    /** Legacy (v0.1) point-only set; still runs, no longer offered in the add menu. */
    @Serializable @SerialName("setvar")
    data class SetVar(override val id: String = newId(), val name: String = "p", val value: Target = Target.Point()) : Step()

    @Serializable @SerialName("randpoint")
    data class RandomPoint(override val id: String = newId(), val name: String = "\$p", val area: Area? = null) : Step()

    /** OCR an area (or the whole screen) once and save the text. */
    @Serializable @SerialName("readtext")
    data class ReadText(
        override val id: String = newId(),
        val area: Area? = null,
        val saveVar: String = "\$text",
        /** Save a list with one item per line instead of one text. */
        val asLines: Boolean = false,
        /** Optional regex (template); when set, only the match (or group) is saved, "" if none. */
        val pattern: String = "",
        val group: String = "0",
        /** Where the extracted text's center goes (optional). */
        val posVar: String = "",
    ) : Step()

    /** Scores how alike two texts are (0..1) and saves it. Inputs are templates. */
    @Serializable @SerialName("comparetext")
    data class CompareText(
        override val id: String = newId(),
        val a: String = "",
        val b: String = "",
        val method: SimMethod = SimMethod.EDIT,
        val ignoreCase: Boolean = true,
        val ignoreSpaces: Boolean = false,
        val saveVar: String = "\$score",
    ) : Step()

    /** Waits for the user's next tap and saves where it landed. */
    @Serializable @SerialName("capturetap")
    data class CaptureTap(
        override val id: String = newId(),
        val saveVar: String = "\$tap",
        /** true: a see-through overlay catches the tap so the app underneath doesn't get it. */
        val block: Boolean = false,
        val timeoutMs: String = "0",
        val onTimeout: OnTimeout = OnTimeout.STOP,
        /** Where to go for [OnTimeout.GOTO] (template, like Go to label). */
        val timeoutLabel: String = "",
    ) : Step()

    @Serializable @SerialName("label")
    data class Label(override val id: String = newId(), val name: String = "start") : Step()

    @Serializable @SerialName("goto")
    data class GoTo(override val id: String = newId(), val label: String = "start") : Step()

    @Serializable @SerialName("launch")
    data class LaunchApp(override val id: String = newId(), val packageName: String = "", val label: String = "") : Step()

    @Serializable @SerialName("key")
    data class Key(override val id: String = newId(), val key: SysKey = SysKey.BACK) : Step()

    @Serializable @SerialName("notify")
    data class Notify(override val id: String = newId(), val text: String = "Macro reached this step") : Step()

    @Serializable @SerialName("vibrate")
    data class Vibrate(override val id: String = newId(), val ms: String = "200") : Step()

    @Serializable @SerialName("break")
    data class Break(override val id: String = newId()) : Step()

    @Serializable @SerialName("stop")
    data class StopMacro(override val id: String = newId()) : Step()

    /**
     * Runs an action block. [args]: input name to formula/template (empty = the input's default).
     * [outs]: output name to the variable here that receives it (empty = not saved).
     */
    @Serializable @SerialName("callblock")
    data class CallBlock(
        override val id: String = newId(),
        val blockId: String = "",
        val args: Map<String, String> = emptyMap(),
        val outs: Map<String, String> = emptyMap(),
    ) : Step()

    /** Leaves the action block it's in (outputs are taken from its variables). In a macro, ends the macro. */
    @Serializable @SerialName("return")
    data class Return(override val id: String = newId()) : Step()

    fun title(): String = when (this) {
        is Group -> name.ifBlank { "Group" }
        is PasteText -> when (mode) { PasteMode.PASTE -> "Paste text"; PasteMode.SET_TEXT -> "Set field text"; PasteMode.TYPE -> "Type text"; PasteMode.COPY -> "Copy text" }
        is Repeat -> if (count.trim() == "0") "Repeat forever" else if (count.trim().toIntOrNull() != null) "Repeat $count times" else "Repeat"
        is Tap -> "Tap"
        is LongPress -> "Long press"
        is Swipe -> "Swipe"
        is Gesture -> "Play gesture"
        is WaitTime -> "Wait"
        is WaitFor -> when (condition) { is Condition.Image -> "Wait for image"; is Condition.Text -> "Wait for text"; is Condition.Expr -> "Wait until" }
        is If -> when (condition) { is Condition.Image -> "If image"; is Condition.Text -> "If text"; is Condition.Expr -> "If" }
        is VarOp -> "Variable"
        is SetVar -> "Set variable"
        is RandomPoint -> "Random point"
        is ReadText -> "Read text"
        is CaptureTap -> "Capture tap"
        is CompareText -> "Compare text"
        is Label -> "Label"
        is GoTo -> "Go to label"
        is LaunchApp -> "Launch app"
        is Key -> "Press key"
        is Notify -> "Notify"
        is Vibrate -> "Vibrate"
        is Break -> "Break loop"
        is StopMacro -> "Stop macro"
        is CallBlock -> MacroStore.get(blockId)?.takeIf { it.isBlock }?.name ?: "Action block (missing)"
        is Return -> "Return"
    }

    fun summary(): String = when (this) {
        is Group -> "Group, ${children.countAll()} steps" + if (collapsed) " (collapsed)" else ""
        is PasteText -> text.replace('\n', ' ').ifBlank { "(empty)" } +
            (if (mode == PasteMode.SET_TEXT && retry && timeoutMs.trim() != "0") gotoLabel(onTimeout, timeoutLabel) else "")
        is Repeat -> (if (count.trim().toIntOrNull() == null) "$count times, " else "") + "${children.size} steps inside"
        is Tap -> target.label()
        is LongPress -> "${target.label()} for ${durationMs}ms"
        is Swipe -> "${from.label()} to ${to.label()}, ${durationMs}ms"
        is Gesture -> if (strokes.isEmpty()) "Not recorded" else {
            val where = origin?.label() ?: "recorded position"
            "${strokes.size} strokes at $where${offs(offX, offY)}" + if (speed != 1f) ", ${speed}x" else ""
        }
        is WaitTime -> if (maxMs.trim() != "0" && maxMs.isNotBlank()) "$ms to $maxMs ms" else "$ms ms"
        is WaitFor -> buildString {
            append(condition.label()); append(condition.whereLabel())
            append(if (timeoutMs.trim() != "0") ", timeout $timeoutMs ms" + gotoLabel(onTimeout, timeoutLabel) else ", no timeout")
            if (stableMs.trim() != "0" && stableMs.isNotBlank()) append(", stable $stableMs ms")
            appendSaves(condition)
        }
        is If -> buildString {
            append(condition.label()); append(condition.whereLabel())
            if (waitMs.trim() != "0") append(", up to $waitMs ms")
            if (stableMs.trim() != "0" && stableMs.isNotBlank()) append(", stable $stableMs ms")
            appendSaves(condition)
        }
        is VarOp -> {
            val t = varSource(target)
            when (op) {
                VarOpKind.SET -> "$t = $value"
                VarOpKind.ADD -> "$t += $value"
                VarOpKind.APPEND -> "append $value to $t"
                VarOpKind.PUT -> "$t[$key] = $value"
                VarOpKind.REMOVE -> "remove $t[$key]"
                VarOpKind.CLEAR -> "clear $t"
                VarOpKind.DELETE -> "delete $t"
            }
        }
        is SetVar -> "${varSource(name)} = ${value.label()}"
        is RandomPoint -> "${varSource(name)} in ${area ?: "(no area)"}"
        is CompareText -> "\"$a\" vs \"$b\" -> ${varSource(saveVar)}"
        is CaptureTap -> "next tap -> ${varSource(saveVar)}" + (if (block) ", blocked" else "") +
            (if (timeoutMs.trim() != "0") ", timeout $timeoutMs ms" + gotoLabel(onTimeout, timeoutLabel) else "")
        is ReadText -> buildString {
            append(area?.let { "area $it" } ?: "entire screen")
            if (pattern.isNotBlank()) append(", /$pattern/")
            append(" -> ${varSource(saveVar)}")
            if (asLines && pattern.isBlank()) append(" (lines)")
        }
        is Label -> name
        is GoTo -> label
        is LaunchApp -> label.ifBlank { packageName.ifBlank { "(none)" } }
        is Key -> key.label
        is Notify -> text
        is Vibrate -> "$ms ms"
        is Break -> "Exit the innermost repeat"
        is StopMacro -> "End the macro here"
        is CallBlock -> {
            val b = MacroStore.get(blockId)?.block
            if (b == null) "Pick a block" else {
                val ins = b.inputs.map { i -> "${i.name} = " + (args[i.name]?.takeIf { it.isNotBlank() }?.let { if (i.kind == InputKind.TEXT) "\"$it\"" else it } ?: "default") }
                val outsL = b.outputs.mapNotNull { o -> outs[o.name]?.takeIf { it.isNotBlank() }?.let { "${o.name} -> ${varSource(it)}" } }
                (ins + outsL).joinToString(", ").ifBlank { "No inputs or outputs" }
            }
        }
        is Return -> "Leave the block here"
    }

    /** Deep copy with fresh ids. */
    fun cloneFresh(): Step = when (this) {
        is Group -> copy(id = newId(), children = children.map { it.cloneFresh() })
        is PasteText -> copy(id = newId())
        is Repeat -> copy(id = newId(), children = children.map { it.cloneFresh() })
        is If -> copy(id = newId(), then = then.map { it.cloneFresh() }, otherwise = otherwise.map { it.cloneFresh() })
        is Tap -> copy(id = newId())
        is LongPress -> copy(id = newId())
        is Swipe -> copy(id = newId())
        is Gesture -> copy(id = newId())
        is WaitTime -> copy(id = newId())
        is WaitFor -> copy(id = newId())
        is VarOp -> copy(id = newId())
        is SetVar -> copy(id = newId())
        is RandomPoint -> copy(id = newId())
        is ReadText -> copy(id = newId())
        is CaptureTap -> copy(id = newId())
        is CompareText -> copy(id = newId())
        is Label -> copy(id = newId())
        is GoTo -> copy(id = newId())
        is LaunchApp -> copy(id = newId())
        is Key -> copy(id = newId())
        is Notify -> copy(id = newId())
        is Vibrate -> copy(id = newId())
        is Break -> copy(id = newId())
        is StopMacro -> copy(id = newId())
        is CallBlock -> copy(id = newId())
        is Return -> copy(id = newId())
    }
}

private fun StringBuilder.appendSaves(c: Condition) {
    if (c.saveVar.isNotBlank()) append(", pos -> ${varSource(c.saveVar)}")
    if (c is Condition.Text && c.saveTextVar.isNotBlank()) append(", text -> ${varSource(c.saveTextVar)}")
}

/* ---------- Tree helpers. A list is addressed by a key: "root", "<id>/children", "<id>/then", "<id>/else" ---------- */

const val ROOT = "root"

private fun rebuild(list: List<Step>, key: String, f: (String, List<Step>) -> List<Step>): List<Step> =
    f(key, list).map { s ->
        when (s) {
            is Step.Repeat -> s.copy(children = rebuild(s.children, "${s.id}/children", f))
            is Step.Group -> s.copy(children = rebuild(s.children, "${s.id}/children", f))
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

fun Step.childLists(): List<List<Step>> = when (this) {
    is Step.Repeat -> listOf(children)
    is Step.Group -> listOf(children)
    is Step.If -> listOf(then, otherwise)
    else -> emptyList()
}

/** The list addressed by [key] ("root", "<id>/children", "<id>/then", "<id>/else"). */
fun List<Step>.listByKey(key: String): List<Step>? {
    if (key == ROOT) return this
    val id = key.substringBefore('/')
    return when (val s = findStep(id)) {
        is Step.Repeat -> s.children
        is Step.Group -> s.children
        is Step.If -> if (key.endsWith("/then")) s.then else s.otherwise
        else -> null
    }
}

/** Wraps the steps [ids] (siblings in [listKey]) into a new group placed where the first one was. */
fun List<Step>.groupSteps(listKey: String, ids: Set<String>, name: String): Pair<List<Step>, String?> {
    var groupId: String? = null
    val out = rebuild(this, ROOT) { k, l ->
        if (k != listKey) l else {
            val first = l.indexOfFirst { it.id in ids }
            if (first < 0) l else {
                val g = Step.Group(name = name, children = l.filter { it.id in ids })
                groupId = g.id
                l.filter { it.id !in ids }.toMutableList().apply { add(first.coerceAtMost(size), g) }
            }
        }
    }
    return out to groupId
}

val Step.isContainer get() = this is Step.Group || this is Step.Repeat || this is Step.If

val Step.isCollapsed get() = when (this) {
    is Step.Group -> collapsed; is Step.Repeat -> collapsed; is Step.If -> collapsed; else -> false
}

fun Step.withCollapsed(c: Boolean): Step = when (this) {
    is Step.Group -> copy(collapsed = c); is Step.Repeat -> copy(collapsed = c); is Step.If -> copy(collapsed = c); else -> this
}

/** Inserts copies of [new] (fresh ids) right after step [id], in whatever list holds it. */
fun List<Step>.insertAfter(id: String, new: List<Step>): List<Step> = rebuild(this, ROOT) { _, l ->
    val i = l.indexOfFirst { it.id == id }
    if (i < 0) l else l.toMutableList().apply { addAll(i + 1, new.map { it.cloneFresh() }) }
}

/** Appends copies of [new] (fresh ids) to the list [listKey]. */
fun List<Step>.insertAllInto(listKey: String, new: List<Step>): List<Step> = rebuild(this, ROOT) { k, l ->
    if (k != listKey) l else l + new.map { it.cloneFresh() }
}

/** Replaces a group with its steps. */
fun List<Step>.ungroup(id: String): List<Step> = rebuild(this, ROOT) { _, l ->
    l.flatMap { if (it.id == id && it is Step.Group) it.children else listOf(it) }
}

fun List<Step>.findStep(id: String): Step? {
    for (s in this) {
        if (s.id == id) return s
        for (l in s.childLists()) l.findStep(id)?.let { return it }
    }
    return null
}

fun List<Step>.countAll(): Int = sumOf { 1 + it.childLists().sumOf { l -> l.countAll() } }

fun List<Step>.walk(): Sequence<Step> = sequence {
    for (s in this@walk) {
        yield(s)
        for (l in s.childLists()) yieldAll(l.walk())
    }
}

fun Step.containsLabel(name: String): Boolean =
    (this is Step.Label && this.name == name) || childLists().any { l -> l.any { it.containsLabel(name) } }

private fun gotoLabel(o: OnTimeout, label: String) =
    if (o == OnTimeout.GOTO) ", then go to ${label.ifBlank { "(no label)" }}" else ""

/** Ids of the action blocks these steps run directly. */
fun List<Step>.blockIds(): Set<String> = walk().filterIsInstance<Step.CallBlock>().map { it.blockId }.filter { it.isNotBlank() }.toSet()

fun List<Step>.labels(): List<String> = walk().filterIsInstance<Step.Label>().map { it.name }.toList()

fun List<Step>.allImageFiles(): List<String> = walk().mapNotNull {
    when (it) {
        is Step.If -> (it.condition as? Condition.Image)?.imageFile
        is Step.WaitFor -> (it.condition as? Condition.Image)?.imageFile
        else -> null
    }
}.toList()
