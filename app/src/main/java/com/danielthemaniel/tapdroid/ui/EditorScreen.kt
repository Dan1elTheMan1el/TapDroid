package com.danielthemaniel.tapdroid.ui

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
import com.danielthemaniel.tapdroid.capture.CaptureBus
import com.danielthemaniel.tapdroid.engine.Detector
import com.danielthemaniel.tapdroid.model.*
import com.danielthemaniel.tapdroid.model.Target
import com.danielthemaniel.tapdroid.vdisplay.VirtualScreen
import android.content.Intent
import com.danielthemaniel.tapdroid.expr.*
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import com.danielthemaniel.tapdroid.overlay.OverlayService
import com.danielthemaniel.tapdroid.shell.Shell
import kotlinx.coroutines.flow.MutableStateFlow

object EditorUi {
    val editingId = MutableStateFlow<String?>(null)
    /** Long-press selection of neighbouring steps in one list, for grouping. */
    val selection = MutableStateFlow<Selection?>(null)
}

data class Selection(val listKey: String, val anchorId: String, val ids: Set<String>)

fun editMacro(macroId: String, f: (List<Step>) -> List<Step>) {
    val m = MacroStore.get(macroId) ?: return
    MacroStore.save(m.copy(steps = f(m.steps)))
}

private sealed class ListRow {
    data class StepRow(val step: Step, val depth: Int, val number: String, val listKey: String, val index: Int) : ListRow()
    data class Label(val text: String, val depth: Int, val key: String) : ListRow()
    data class Add(val listKey: String, val depth: Int) : ListRow()
}

private fun flatten(list: List<Step>, key: String, depth: Int, prefix: String, out: MutableList<ListRow>) {
    list.forEachIndexed { i, s ->
        val num = "$prefix${i + 1}"
        out += ListRow.StepRow(s, depth, num, key, i)
        when (s) {
            is Step.Group -> if (!s.collapsed) {
                flatten(s.children, "${s.id}/children", depth + 1, "$num.", out)
                out += ListRow.Add("${s.id}/children", depth + 1)
            }
            is Step.Repeat -> if (!s.collapsed) {
                flatten(s.children, "${s.id}/children", depth + 1, "$num.", out)
                out += ListRow.Add("${s.id}/children", depth + 1)
            }
            is Step.If -> if (!s.collapsed) {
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
    m.block?.let { b -> b.inputs.forEach { out += it.name }; b.outputs.forEach { out += it.name } }
    fun add(ref: String) { VarRef.parse(ref)?.let { if (!it.global) out += it.name } }
    for (s in m.steps.walk()) when (s) {
        is Step.CallBlock -> s.outs.values.forEach { add(it) }
        is Step.VarOp -> add(s.target)
        is Step.SetVar -> add(s.name)
        is Step.RandomPoint -> add(s.name)
        is Step.ReadText -> { add(s.saveVar); add(s.posVar) }
        is Step.CompareText -> add(s.saveVar)
        is Step.CaptureTap -> add(s.saveVar)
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
        is Step.CallBlock -> s.outs.values.forEach { add(it) }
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
        m?.block?.inputs?.forEach { i ->
            runCatching {
                if (i.kind == com.danielthemaniel.tapdroid.model.InputKind.TEXT) Value.Str(Expr.template(i.default, this))
                else Expr.eval(i.default.ifBlank { "0" }, this)
            }.getOrNull()?.let { decl[i.name] = it }
        }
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
    // While the virtual display is running, picking and recording happen there.
    if (VirtualScreen.isRunning) {
        CaptureBus.pending.value = req.copy(virtual = true)
        if (req.kind == CaptureBus.Kind.GESTURE) {
            OverlayService.recordVirtual(ctx)
            Toast.makeText(ctx, "Do the gesture in the virtual display window, then press Done", Toast.LENGTH_LONG).show()
            (ctx as? Activity)?.moveTaskToBack(true)
        } else {
            ctx.startActivity(Intent(ctx, com.danielthemaniel.tapdroid.capture.CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return true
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
        Toast.makeText(ctx, "Go to the screen you want, then tap the TapDroid notification", Toast.LENGTH_LONG).show()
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
        is Step.ReadText -> step.copy(area = r.area)
        else -> step
    }
    is CaptureBus.Result.Gesture -> if (step is Step.Gesture) step.copy(strokes = r.strokes, recordedOrigin = r.origin) else step
    CaptureBus.Result.Cancelled -> step
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(macroId: String) {
    val ctx = LocalContext.current
    val macros by MacroStore.all.collectAsState()
    val macro = macros.firstOrNull { it.id == macroId }
    var editingSpec by remember { mutableStateOf(false) }
    val editingId by EditorUi.editingId.collectAsState()
    val pending by CaptureBus.pending.collectAsState()
    var addTo by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val sel by EditorUi.selection.collectAsState()
    val clip by StepClipboard.steps.collectAsState()
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(macroId) { EditorUi.selection.value = null }
    BackHandler(enabled = sel != null) { EditorUi.selection.value = null }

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

    fun onRowTap(row: ListRow.StepRow) {
        val cur = sel
        if (cur == null) { EditorUi.editingId.value = row.step.id; return }
        if (row.listKey != cur.listKey) {
            Toast.makeText(ctx, "Pick steps next to each other in the same block", Toast.LENGTH_SHORT).show()
            return
        }
        if (row.step.id == cur.anchorId && cur.ids.size == 1) { EditorUi.selection.value = null; return }
        val list = macro.steps.listByKey(cur.listKey) ?: return
        val a = list.indexOfFirst { it.id == cur.anchorId }
        if (a < 0) { EditorUi.selection.value = null; return }
        val lo = minOf(a, row.index)
        val hi = maxOf(a, row.index)
        EditorUi.selection.value = cur.copy(ids = list.subList(lo, hi + 1).map { it.id }.toSet())
    }

    fun onRowLong(row: ListRow.StepRow) {
        if (sel == null) EditorUi.selection.value = Selection(row.listKey, row.step.id, setOf(row.step.id))
        else onRowTap(row)
    }

    Scaffold(
        topBar = {
            val cur = sel
            if (cur != null) TopAppBar(
                navigationIcon = { IconButton(onClick = { EditorUi.selection.value = null }) { Icon(Icons.Default.Close, "Cancel selection") } },
                title = { Text("${cur.ids.size} selected") },
                actions = {
                    fun selectedSteps() = macro.steps.listByKey(cur.listKey).orEmpty().filter { it.id in cur.ids }
                    TextButton(onClick = {
                        StepClipboard.copy(selectedSteps())
                        EditorUi.selection.value = null
                        Toast.makeText(ctx, "Copied ${cur.ids.size} steps", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        StepClipboard.copy(selectedSteps())
                        editMacro(macroId) { steps -> cur.ids.fold(steps) { acc, id -> acc.removeStep(id) } }
                        EditorUi.selection.value = null
                    }) { Text("Cut") }
                    IconButton(onClick = {
                        editMacro(macroId) { steps -> cur.ids.fold(steps) { acc, id -> acc.removeStep(id) } }
                        EditorUi.selection.value = null
                    }) { Icon(Icons.Default.Delete, "Delete selected") }
                    FilledTonalButton(onClick = { naming = true }, modifier = Modifier.padding(end = 8.dp)) { Text("Group") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) else TopAppBar(
                navigationIcon = { IconButton(onClick = { Nav.editorBack(macroId) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Text(macro.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { renaming = true })
                },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Rename") }
                    IconButton(onClick = { Nav.go(Screen.Variables(macroId)) }) { Icon(Icons.Default.List, "Variables") }
                    IconButton(onClick = { Nav.go(Screen.Log(macroId)) }) { Icon(Icons.Default.Info, "Action log") }
                    if (!macro.isBlock) IconButton(onClick = { launchButton(ctx, macro) }) { Icon(Icons.Default.PlayArrow, "Show floating button") }
                },
            )
        },
    ) { pad ->
        val rows = remember(macro.steps) {
            mutableListOf<ListRow>().also { flatten(macro.steps, ROOT, 0, "", it); it += ListRow.Add(ROOT, 0) }
        }
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (sel != null) {
                Text(
                    "Tap another step in the same block to select everything between. Then press Group.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            macro.block?.let { spec -> BlockHeader(spec) { editingSpec = true } }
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
                        is ListRow.StepRow -> StepCard(
                            macroId, row.step, row.depth, row.number,
                            selected = sel?.ids?.contains(row.step.id) == true,
                            selecting = sel != null,
                            onClick = { onRowTap(row) },
                            onLongClick = { onRowLong(row) },
                        )
                        is ListRow.Label -> Text(
                            row.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(start = (row.depth * 16).dp + 4.dp, top = 2.dp),
                        )
                        is ListRow.Add -> Row(Modifier.padding(start = (row.depth * 16).dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { addTo = row.listKey }) {
                                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (row.listKey == ROOT) "Add step" else "Add step here")
                            }
                            if (clip.isNotEmpty() && sel == null) {
                                TextButton(onClick = { editMacro(macroId) { it.insertAllInto(row.listKey, clip) } }) {
                                    Text("Paste ${clip.size}")
                                }
                            }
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
            if (step !is Step.Break && step !is Step.StopMacro && step !is Step.Return &&
                !(step is Step.CallBlock && MacroStore.get(step.blockId)?.block?.let { it.inputs.isEmpty() && it.outputs.isEmpty() } == true)
            ) EditorUi.editingId.value = step.id
            when {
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

    if (naming && sel != null) {
        val cur = sel!!
        var name by remember { mutableStateOf("Group ${macro.steps.walk().count { it is Step.Group } + 1}") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Group ${cur.ids.size} steps") },
            text = { TextField1("Group name", name) { name = it } },
            confirmButton = {
                TextButton(onClick = {
                    editMacro(macroId) { it.groupSteps(cur.listKey, cur.ids, name.ifBlank { "Group" }).first }
                    EditorUi.selection.value = null
                    naming = false
                }) { Text("Group") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }

    if (editingSpec) macro.block?.let { spec ->
        BlockSpecDialog(spec, onDismiss = { editingSpec = false }) { MacroStore.save(macro.copy(block = it)); editingSpec = false }
    }

    if (renaming) {
        var name by remember { mutableStateOf(macro.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(if (macro.isBlock) "Rename block" else "Rename macro") },
            text = { TextField1("Name", name) { name = it } },
            confirmButton = { TextButton(onClick = { MacroStore.save(macro.copy(name = name.ifBlank { macro.name })); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

private fun stepColor(s: Step): Color = when (s) {
    is Step.Group -> Color(0xFF4DB6AC)
    is Step.PasteText -> Color(0xFF90A4AE)
    is Step.Repeat, is Step.If, is Step.Break, is Step.StopMacro, is Step.GoTo, is Step.Return -> Color(0xFFFFB74D)
    is Step.CallBlock -> Color(0xFFF06292)
    is Step.Label -> Color(0xFFFFFFFF)
    is Step.WaitTime, is Step.WaitFor, is Step.ReadText, is Step.CaptureTap -> Color(0xFFBA68C8)
    is Step.SetVar, is Step.RandomPoint, is Step.VarOp, is Step.CompareText -> Color(0xFF9CCC65)
    is Step.LaunchApp, is Step.Key, is Step.Notify, is Step.Vibrate -> Color(0xFF90A4AE)
    else -> Color(0xFF4FC3F7)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StepCard(
    macroId: String, step: Step, depth: Int, number: String,
    selected: Boolean, selecting: Boolean, onClick: () -> Unit, onLongClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val isGroup = step is Step.Group
    Row(Modifier.fillMaxWidth().padding(start = (depth * 16).dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = when {
                selected -> MaterialTheme.colorScheme.primaryContainer
                isGroup -> Color(0xFF1B2B2A)
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            shape = MaterialTheme.shapes.medium,
            border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier.weight(1f).combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(stepColor(step)))
                if (step.isContainer) {
                    IconButton(
                        onClick = { editMacro(macroId) { it.updateStep(step.id) { g -> g.withCollapsed(!g.isCollapsed) } } },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            if (step.isCollapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
                            if (step.isCollapsed) "Expand" else "Collapse",
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(start = if (step.isContainer) 0.dp else 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(step.title(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        step.summary(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!selecting) {
                    IconButton(onClick = { editMacro(macroId) { it.moveStep(step.id, -1) } }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.KeyboardArrowUp, "Move up")
                    }
                    IconButton(onClick = { editMacro(macroId) { it.moveStep(step.id, 1) } }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.KeyboardArrowDown, "Move down")
                    }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(if (isGroup) "Rename" else "Edit") }, onClick = { menu = false; EditorUi.editingId.value = step.id })
                            DropdownMenuItem(text = { Text("Select") }, onClick = { menu = false; onLongClick() })
                            if (isGroup) DropdownMenuItem(text = { Text("Ungroup") }, onClick = { menu = false; editMacro(macroId) { it.ungroup(step.id) } })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; editMacro(macroId) { it.duplicateStep(step.id) } })
                            DropdownMenuItem(text = { Text("Copy") }, onClick = { menu = false; StepClipboard.copy(listOf(step)) })
                            DropdownMenuItem(text = { Text("Cut") }, onClick = { menu = false; StepClipboard.copy(listOf(step)); editMacro(macroId) { it.removeStep(step.id) } })
                            val clip = StepClipboard.steps.value
                            if (clip.isNotEmpty()) DropdownMenuItem(
                                text = { Text("Paste ${clip.size} after") },
                                onClick = { menu = false; editMacro(macroId) { it.insertAfter(step.id, clip) } },
                            )
                            DropdownMenuItem(text = { Text(if (step.isContainer) "Delete with steps inside" else "Delete") }, onClick = { menu = false; editMacro(macroId) { it.removeStep(step.id) } })
                        }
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
        "Screen" to listOf(
            StepChoice("Read text", "OCR an area once into a variable") { Step.ReadText() },
            StepChoice("Capture tap", "Wait for your tap, save its position") { Step.CaptureTap() },
        ),
        "Logic" to listOf(
            StepChoice("Repeat", "Loop the steps inside") { Step.Repeat() },
            StepChoice("Group", "Named, collapsible set of steps") { Step.Group() },
            StepChoice("If image", "Branch on an image") { Step.If(condition = Condition.Image()) },
            StepChoice("If text", "Branch on text") { Step.If(condition = Condition.Text()) },
            StepChoice("If", "Branch on a formula") { Step.If(condition = Condition.Expr()) },
            StepChoice("Label", "A place to jump to") { Step.Label(name = "label" + (1..99).random()) },
            StepChoice("Go to label", "Jump to a label") { Step.GoTo() },
            StepChoice("Break loop", "Leave the current repeat") { Step.Break() },
            StepChoice("Stop macro", "End here") { Step.StopMacro() },
            StepChoice("Return", "Leave the action block here") { Step.Return() },
        ),
        "Variables" to listOf(
            StepChoice("Variable", "Set, add, list/dict items, clear") { Step.VarOp() },
            StepChoice("Compare text", "Similarity score 0 to 1") { Step.CompareText() },
            StepChoice("Random point", "Random point in an area") { Step.RandomPoint() },
        ),
        "System" to listOf(
            StepChoice("Paste text", "Paste or type text into the focused field") { Step.PasteText() },
            StepChoice("Launch app", "Open an app") { Step.LaunchApp() },
            StepChoice("Press key", "Back, Home, Recents") { Step.Key() },
            StepChoice("Notify", "Post a notification") { Step.Notify() },
            StepChoice("Vibrate", "Buzz the phone") { Step.Vibrate() },
        ),
    )
    val blocks by MacroStore.blocks.collectAsState()
    val allGroups = groups + ("Action blocks" to (
        blocks.map { b ->
            val spec = b.block!!
            StepChoice(b.name, spec.description.ifBlank { "${spec.inputs.size} in, ${spec.outputs.size} out" }) { Step.CallBlock(blockId = b.id) }
        }.ifEmpty { listOf(StepChoice("Run block", "Make blocks on the Macros page first") { Step.CallBlock() }) }
    ))
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            allGroups.forEach { (g, choices) ->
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

