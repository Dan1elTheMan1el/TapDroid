package com.tapline.ui

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tapline.capture.CaptureBus
import com.tapline.engine.Detector
import com.tapline.model.*
import com.tapline.model.Target
import com.tapline.expr.*
import androidx.compose.material.icons.filled.List
import com.tapline.overlay.OverlayService
import com.tapline.shell.Shell
import kotlinx.coroutines.flow.MutableStateFlow

object EditorUi {
    val editingId = MutableStateFlow<String?>(null)
}

fun editMacro(macroId: String, f: (List<Step>) -> List<Step>) {
    val m = MacroStore.get(macroId) ?: return
    MacroStore.save(m.copy(steps = f(m.steps)))
}

private sealed class ListRow {
    data class StepRow(val step: Step, val depth: Int, val number: String) : ListRow()
    data class Label(val text: String, val depth: Int, val key: String) : ListRow()
    data class Add(val listKey: String, val depth: Int) : ListRow()
}

private fun flatten(list: List<Step>, key: String, depth: Int, prefix: String, out: MutableList<ListRow>) {
    list.forEachIndexed { i, s ->
        val num = "$prefix${i + 1}"
        out += ListRow.StepRow(s, depth, num)
        when (s) {
            is Step.Repeat -> {
                flatten(s.children, "${s.id}/children", depth + 1, "$num.", out)
                out += ListRow.Add("${s.id}/children", depth + 1)
            }
            is Step.If -> {
                out += ListRow.Label("Then", depth + 1, "${s.id}/thenlabel")
                flatten(s.then, "${s.id}/then", depth + 1, "$num.", out)
                out += ListRow.Add("${s.id}/then", depth + 1)
                out += ListRow.Label("Else", depth + 1, "${s.id}/elselabel")
                flatten(s.otherwise, "${s.id}/else", depth + 1, "$num.", out)
                out += ListRow.Add("${s.id}/else", depth + 1)
            }
            else -> {}
        }
    }
}

/** Local variable names a macro uses (declared, saved to, or set by steps). */
fun localNames(m: Macro): List<String> {
    val out = LinkedHashSet<String>()
    m.vars.forEach { out += it.name }
    fun add(ref: String) { VarRef.parse(ref)?.let { if (!it.global) out += it.name } }
    for (s in m.steps.walk()) when (s) {
        is Step.VarOp -> add(s.target)
        is Step.SetVar -> add(s.name)
        is Step.RandomPoint -> add(s.name)
        is Step.WaitFor -> { add(s.condition.saveVar); (s.condition as? Condition.Text)?.let { add(it.saveTextVar) } }
        is Step.If -> { add(s.condition.saveVar); (s.condition as? Condition.Text)?.let { add(it.saveTextVar) } }
        else -> {}
    }
    LastRun.locals.value[m.id]?.keys?.let { out += it }
    return out.filter { it.isNotBlank() }
}

fun globalNamesUsed(m: Macro): List<String> {
    val out = LinkedHashSet<String>(GlobalVars.values.value.keys)
    fun add(ref: String) { VarRef.parse(ref)?.let { if (it.global) out += it.name } }
    for (s in m.steps.walk()) when (s) {
        is Step.VarOp -> add(s.target)
        is Step.RandomPoint -> add(s.name)
        is Step.WaitFor -> { add(s.condition.saveVar); (s.condition as? Condition.Text)?.let { add(it.saveTextVar) } }
        is Step.If -> { add(s.condition.saveVar); (s.condition as? Condition.Text)?.let { add(it.saveTextVar) } }
        else -> {}
    }
    return out.toList()
}

/** Values for formula previews: last run's locals, else declared starting values; live globals. */
class PreviewResolver(m: Macro?) : Resolver {
    private val last = m?.let { LastRun.locals.value[it.id] } ?: emptyMap()
    private val decl = LinkedHashMap<String, Value>()
    init {
        m?.vars?.forEach { d ->
            runCatching { Expr.eval(d.init, this) }.getOrNull()?.let { decl[d.name] = it }
        }
    }
    override fun get(name: String, global: Boolean): Value? =
        if (global) GlobalVars.get(name) else last[name] ?: decl[name]
}

fun formulaContext(m: Macro) = FormulaContext(localNames(m), globalNamesUsed(m), PreviewResolver(m))

/** Starts an on-screen pick. Returns false if prerequisites are missing. */
fun startPick(ctx: Context, req: CaptureBus.Request): Boolean {
    if (Shell.state.value != Shell.State.READY) {
        Toast.makeText(ctx, "Connect Shizuku first", Toast.LENGTH_LONG).show()
        return false
    }
    if (req.kind == CaptureBus.Kind.GESTURE) {
        if (!OverlayService.canDraw(ctx)) {
            Toast.makeText(ctx, "Allow \"Display over other apps\" first", Toast.LENGTH_LONG).show()
            return false
        }
        CaptureBus.pending.value = req
        OverlayService.record(ctx)
        Toast.makeText(ctx, "Open the target app and tap the red button to record", Toast.LENGTH_LONG).show()
    } else {
        CaptureBus.requestScreenPick(ctx, req)
        Toast.makeText(ctx, "Go to the screen you want, then tap the Tapline notification", Toast.LENGTH_LONG).show()
    }
    (ctx as? Activity)?.moveTaskToBack(true)
    return true
}

private fun Condition.withArea(a: Area, file: String?): Condition = when (this) {
    is Condition.Image -> {
        imageFile?.let { Detector.forgetTemplate(it) }
        copy(area = a, imageFile = file ?: imageFile)
    }
    is Condition.Text -> copy(area = a, searchMode = if (searchMode == SearchMode.FULL) SearchMode.AREA else searchMode)
    is Condition.Expr -> this
}

private fun applyCapture(step: Step, field: String, r: CaptureBus.Result): Step = when (r) {
    is CaptureBus.Result.Point -> {
        val t = Target.Point(r.pt.x.toString(), r.pt.y.toString())
        when (step) {
            is Step.Tap -> step.copy(target = t)
            is Step.LongPress -> step.copy(target = t)
            is Step.Swipe -> if (field == "from") step.copy(from = t) else step.copy(to = t)
            is Step.Gesture -> step.copy(origin = t)
            is Step.SetVar -> step.copy(value = t)
            else -> step
        }
    }
    is CaptureBus.Result.AreaPick -> when (step) {
        is Step.WaitFor -> step.copy(condition = step.condition.withArea(r.area, r.imageFile))
        is Step.If -> step.copy(condition = step.condition.withArea(r.area, r.imageFile))
        is Step.RandomPoint -> step.copy(area = r.area)
        else -> step
    }
    is CaptureBus.Result.Gesture -> if (step is Step.Gesture) step.copy(strokes = r.strokes, recordedOrigin = r.origin) else step
    CaptureBus.Result.Cancelled -> step
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(macroId: String) {
    val ctx = LocalContext.current
    val macros by MacroStore.macros.collectAsState()
    val macro = macros.firstOrNull { it.id == macroId }
    val editingId by EditorUi.editingId.collectAsState()
    val pending by CaptureBus.pending.collectAsState()
    var addTo by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }

    LaunchedEffect(macroId) {
        CaptureBus.result.collect { pair ->
            if (pair != null && pair.first.macroId == macroId) {
                val (req, res) = pair
                editMacro(macroId) { it.updateStep(req.stepId) { s -> applyCapture(s, req.field, res) } }
                CaptureBus.result.value = null
                if (res is CaptureBus.Result.Cancelled) Toast.makeText(ctx, "Capture cancelled", Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (macro == null) {
        LaunchedEffect(Unit) { Nav.go(Screen.Home) }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { Nav.go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Text(macro.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { renaming = true })
                },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Rename") }
                    IconButton(onClick = { Nav.go(Screen.Variables(macroId)) }) { Icon(Icons.Default.List, "Variables") }
                    IconButton(onClick = { launchButton(ctx, macro) }) { Icon(Icons.Default.PlayArrow, "Show floating button") }
                },
            )
        },
    ) { pad ->
        val rows = remember(macro.steps) {
            mutableListOf<ListRow>().also { flatten(macro.steps, ROOT, 0, "", it); it += ListRow.Add(ROOT, 0) }
        }
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (pending != null && pending?.macroId == macroId) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (pending?.kind == CaptureBus.Kind.GESTURE) "Waiting for a recording (red floating button)"
                            else "Waiting for a capture: open the screen and tap the notification",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            CaptureBus.cancelNotification(ctx)
                            CaptureBus.deliver(CaptureBus.Result.Cancelled)
                        }) { Text("Cancel") }
                    }
                }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 48.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(rows, key = {
                    when (it) {
                        is ListRow.StepRow -> it.step.id
                        is ListRow.Add -> "add:" + it.listKey
                        is ListRow.Label -> it.key
                    }
                }) { row ->
                    when (row) {
                        is ListRow.StepRow -> StepCard(macroId, row.step, row.depth, row.number)
                        is ListRow.Label -> Text(
                            row.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(start = (row.depth * 16).dp + 4.dp, top = 2.dp),
                        )
                        is ListRow.Add -> TextButton(
                            onClick = { addTo = row.listKey },
                            modifier = Modifier.padding(start = (row.depth * 16).dp),
                        ) {
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (row.listKey == ROOT) "Add step" else "Add step here")
                        }
                    }
                }
            }
        }
    }

    addTo?.let { key ->
        AddStepSheet(onDismiss = { addTo = null }) { step ->
            addTo = null
            editMacro(macroId) { it.insertInto(key, step) }
            if (step !is Step.Break && step !is Step.StopMacro) EditorUi.editingId.value = step.id
            when {
                (step is Step.WaitFor && step.condition is Condition.Image) || (step is Step.If && step.condition is Condition.Image) ->
                    startPick(ctx, CaptureBus.Request(macroId, step.id, "cond", CaptureBus.Kind.AREA, saveImage = true))
                step is Step.Gesture ->
                    startPick(ctx, CaptureBus.Request(macroId, step.id, "gesture", CaptureBus.Kind.GESTURE))
            }
        }
    }

    editingId?.let { id ->
        val step = macro.steps.findStep(id)
        if (step == null) EditorUi.editingId.value = null
        else {
            val globals by GlobalVars.values.collectAsState()
            val fctx = remember(macro, globals) { formulaContext(macro) }
            StepEditorDialog(macroId, step, fctx, macro.steps.labels()) { EditorUi.editingId.value = null }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(macro.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename macro") },
            text = { TextField1("Name", name) { name = it } },
            confirmButton = { TextButton(onClick = { MacroStore.save(macro.copy(name = name.ifBlank { macro.name })); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

private fun stepColor(s: Step): Color = when (s) {
    is Step.Repeat, is Step.If, is Step.Break, is Step.StopMacro, is Step.GoTo -> Color(0xFFFFB74D)
    is Step.Label -> Color(0xFFFFFFFF)
    is Step.WaitTime, is Step.WaitFor -> Color(0xFFBA68C8)
    is Step.SetVar, is Step.RandomPoint, is Step.VarOp -> Color(0xFF9CCC65)
    is Step.LaunchApp, is Step.Key, is Step.Notify, is Step.Vibrate -> Color(0xFF90A4AE)
    else -> Color(0xFF4FC3F7)
}

@Composable
private fun StepCard(macroId: String, step: Step, depth: Int, number: String) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = (depth * 16).dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.weight(1f).clickable { EditorUi.editingId.value = step.id },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(stepColor(step)))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(step.title(), fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        step.summary(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { editMacro(macroId) { it.moveStep(step.id, -1) } }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, "Move up")
                }
                IconButton(onClick = { editMacro(macroId) { it.moveStep(step.id, 1) } }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, "Move down")
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; EditorUi.editingId.value = step.id })
                        DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; editMacro(macroId) { it.duplicateStep(step.id) } })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; editMacro(macroId) { it.removeStep(step.id) } })
                    }
                }
            }
        }
    }
}

private data class StepChoice(val label: String, val desc: String, val make: () -> Step)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddStepSheet(onDismiss: () -> Unit, onPick: (Step) -> Unit) {
    val groups = listOf(
        "Touch" to listOf(
            StepChoice("Tap", "Tap a point or variable") { Step.Tap() },
            StepChoice("Long press", "Hold a point") { Step.LongPress() },
            StepChoice("Swipe", "Straight swipe") { Step.Swipe() },
            StepChoice("Play gesture", "Record and replay taps/swipes") { Step.Gesture() },
        ),
        "Wait" to listOf(
            StepChoice("Wait time", "Fixed or random delay") { Step.WaitTime() },
            StepChoice("Wait for image", "Until an image appears") { Step.WaitFor(condition = Condition.Image()) },
            StepChoice("Wait for text", "Until text appears (OCR)") { Step.WaitFor(condition = Condition.Text()) },
            StepChoice("Wait until", "Until a formula is true") { Step.WaitFor(condition = Condition.Expr()) },
        ),
        "Logic" to listOf(
            StepChoice("Repeat", "Loop the steps inside") { Step.Repeat() },
            StepChoice("If image", "Branch on an image") { Step.If(condition = Condition.Image()) },
            StepChoice("If text", "Branch on text") { Step.If(condition = Condition.Text()) },
            StepChoice("If", "Branch on a formula") { Step.If(condition = Condition.Expr()) },
            StepChoice("Label", "A place to jump to") { Step.Label(name = "label" + (1..99).random()) },
            StepChoice("Go to label", "Jump to a label") { Step.GoTo() },
            StepChoice("Break loop", "Leave the current repeat") { Step.Break() },
            StepChoice("Stop macro", "End here") { Step.StopMacro() },
        ),
        "Variables" to listOf(
            StepChoice("Variable", "Set, add, list/dict items, clear") { Step.VarOp() },
            StepChoice("Random point", "Random point in an area") { Step.RandomPoint() },
        ),
        "System" to listOf(
            StepChoice("Launch app", "Open an app") { Step.LaunchApp() },
            StepChoice("Press key", "Back, Home, Recents") { Step.Key() },
            StepChoice("Notify", "Post a notification") { Step.Notify() },
            StepChoice("Vibrate", "Buzz the phone") { Step.Vibrate() },
        ),
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            groups.forEach { (g, choices) ->
                SectionLabel(g)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { c ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.widthIn(min = 150.dp).clickable { onPick(c.make()) },
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(c.label, fontWeight = FontWeight.SemiBold)
                                Text(c.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

