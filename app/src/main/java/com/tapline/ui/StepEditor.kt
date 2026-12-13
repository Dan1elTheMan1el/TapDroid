package com.tapline.ui

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tapline.capture.CaptureBus
import com.tapline.model.*
import com.tapline.model.Target
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun StepEditorDialog(macroId: String, step: Step, vars: List<String>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val update: (Step) -> Unit = { new -> editMacro(macroId) { it.updateStep(step.id) { new } } }
    fun pick(field: String, kind: CaptureBus.Kind, saveImage: Boolean = false) {
        startPick(ctx, CaptureBus.Request(macroId, step.id, field, kind, saveImage))
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f),
        ) {
            Column {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(step.title(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Done") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (step) {
                        is Step.Repeat -> {
                            IntField("Times (0 = forever)", step.count, Modifier.fillMaxWidth()) { update(step.copy(count = it)) }
                            Hint("Add the steps to repeat under this block in the list. Use \"Break loop\" inside to exit early.")
                        }
                        is Step.Tap -> {
                            TargetEditor(step.target, vars, onPick = { pick("target", CaptureBus.Kind.POINT) }) { update(step.copy(target = it)) }
                            IntField("Hold (ms)", step.holdMs, Modifier.fillMaxWidth()) { update(step.copy(holdMs = it)) }
                        }
                        is Step.LongPress -> {
                            TargetEditor(step.target, vars, onPick = { pick("target", CaptureBus.Kind.POINT) }) { update(step.copy(target = it)) }
                            IntField("Duration (ms)", step.durationMs, Modifier.fillMaxWidth()) { update(step.copy(durationMs = it)) }
                        }
                        is Step.Swipe -> {
                            SectionLabel("From")
                            TargetEditor(step.from, vars, onPick = { pick("from", CaptureBus.Kind.POINT) }) { update(step.copy(from = it)) }
                            SectionLabel("To")
                            TargetEditor(step.to, vars, onPick = { pick("to", CaptureBus.Kind.POINT) }) { update(step.copy(to = it)) }
                            IntField("Duration (ms)", step.durationMs, Modifier.fillMaxWidth()) { update(step.copy(durationMs = it)) }
                        }
                        is Step.Gesture -> GestureEditor(step, vars, update,
                            onRecord = { pick("gesture", CaptureBus.Kind.GESTURE) },
                            onPickOrigin = { pick("origin", CaptureBus.Kind.POINT) })
                        is Step.WaitTime -> {
                            IntField("Wait (ms)", step.ms, Modifier.fillMaxWidth()) { update(step.copy(ms = it)) }
                            IntField("Random up to (ms, 0 = fixed)", step.maxMs, Modifier.fillMaxWidth()) { update(step.copy(maxMs = it)) }
                        }
                        is Step.WaitFor -> {
                            ConditionEditor(step.condition, vars, { update(step.copy(condition = it)) }) { saveImage ->
                                pick("cond", CaptureBus.Kind.AREA, saveImage)
                            }
                            SectionLabel("Timing")
                            IntField("Timeout (ms, 0 = wait forever)", step.timeoutMs, Modifier.fillMaxWidth()) { update(step.copy(timeoutMs = it)) }
                            if (step.timeoutMs > 0) {
                                Text("On timeout")
                                ChipRow(OnTimeout.entries, step.onTimeout, { it.label }) { update(step.copy(onTimeout = it)) }
                            }
                            IntField("Check every (ms)", step.pollMs, Modifier.fillMaxWidth()) { update(step.copy(pollMs = it)) }
                        }
                        is Step.If -> {
                            ConditionEditor(step.condition, vars, { update(step.copy(condition = it)) }) { saveImage ->
                                pick("cond", CaptureBus.Kind.AREA, saveImage)
                            }
                            SectionLabel("Timing")
                            IntField("Keep checking for (ms, 0 = check once)", step.waitMs, Modifier.fillMaxWidth()) { update(step.copy(waitMs = it)) }
                            Hint("Add steps under Then / Else in the list.")
                        }
                        is Step.SetVar -> {
                            VarNameField("Variable name", step.name, vars) { update(step.copy(name = it)) }
                            SectionLabel("Value")
                            TargetEditor(step.value, vars.filter { it != step.name } + listOf(step.name).filter { it.isNotBlank() },
                                onPick = { pick("value", CaptureBus.Kind.POINT) }) { update(step.copy(value = it)) }
                            Hint("Pick \"Variable\" with an offset to make \$name = \$other + (dx, dy). Using the same name offsets it in place.")
                        }
                        is Step.RandomPoint -> {
                            VarNameField("Variable name", step.name, vars) { update(step.copy(name = it)) }
                            SectionLabel("Area")
                            Text(step.area?.toString() ?: "No area selected")
                            OutlinedButton(onClick = { pick("area", CaptureBus.Kind.AREA) }) { Text("Select area on screen") }
                        }
                        is Step.LaunchApp -> AppPickerField(step) { pkg, label -> update(step.copy(packageName = pkg, label = label)) }
                        is Step.Key -> ChipRow(SysKey.entries, step.key, { it.label }) { update(step.copy(key = it)) }
                        is Step.Notify -> TextField1("Text", step.text) { update(step.copy(text = it)) }
                        is Step.Vibrate -> IntField("Duration (ms)", step.ms, Modifier.fillMaxWidth()) { update(step.copy(ms = it)) }
                        is Step.Break -> Hint("Exits the innermost Repeat block and continues after it.")
                        is Step.StopMacro -> Hint("Ends the macro when reached.")
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VarNameField(label: String, value: String, vars: List<String>, onChange: (String) -> Unit) {
    TextField1(label, value) { onChange(it.filter { c -> c.isLetterOrDigit() || c == '_' }) }
    val others = vars.filter { it != value }
    if (others.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            others.forEach { v -> AssistChip(onClick = { onChange(v) }, label = { Text("\$$v") }) }
        }
    }
}

@Composable
fun TargetEditor(target: Target, vars: List<String>, showVarOffset: Boolean = true, onPick: (() -> Unit)?, onChange: (Target) -> Unit) {
    val isVar = target is Target.Var
    ChipRow(listOf(false, true), isVar, { if (it) "Variable" else "Point" }) { wantVar ->
        if (wantVar != isVar) onChange(if (wantVar) Target.Var(vars.firstOrNull() ?: "p") else Target.Point())
    }
    when (target) {
        is Target.Point -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IntField("X", target.x, Modifier.weight(1f)) { onChange(target.copy(x = it)) }
                IntField("Y", target.y, Modifier.weight(1f)) { onChange(target.copy(y = it)) }
            }
            if (onPick != null) OutlinedButton(onClick = onPick) { Text("Pick on screen") }
        }
        is Target.Var -> {
            VarNameField("Variable", target.name, vars) { onChange(target.copy(name = it)) }
            if (showVarOffset) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IntField("Offset X", target.dx, Modifier.weight(1f), allowNegative = true) { onChange(target.copy(dx = it)) }
                IntField("Offset Y", target.dy, Modifier.weight(1f), allowNegative = true) { onChange(target.copy(dy = it)) }
            }
        }
    }
}

@Composable
private fun ConditionEditor(c: Condition, vars: List<String>, onChange: (Condition) -> Unit, onPickArea: (saveImage: Boolean) -> Unit) {
    when (c) {
        is Condition.Image -> {
            SectionLabel("Image")
            val bmp = remember(c.imageFile) {
                c.imageFile?.let { BitmapFactory.decodeFile(MacroStore.imageFile(it).absolutePath)?.asImageBitmap() }
            }
            if (bmp != null) {
                Box(Modifier.fillMaxWidth().heightIn(max = 140.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                    Image(bmp, "Captured image", contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = 140.dp))
                }
                Text("Captured at ${c.area}", style = MaterialTheme.typography.bodySmall)
            } else Text("No image captured yet", color = MaterialTheme.colorScheme.tertiary)
            OutlinedButton(onClick = { onPickArea(true) }) { Text(if (bmp == null) "Capture image" else "Recapture") }
            SectionLabel("Search in")
            ChipRow(SearchMode.entries, c.searchMode, { it.label }) { onChange(c.copy(searchMode = it)) }
            if (c.searchMode == SearchMode.EXPANDED) {
                SliderRow("Enlarge area by", c.expandPct.toFloat(), 10f..400f, format = { "${it.roundToInt()}%" }) {
                    onChange(c.copy(expandPct = (it / 10).roundToInt() * 10))
                }
            }
            SliderRow("Match threshold", c.threshold, 0.5f..0.99f, format = { "%.2f".format(it) }) {
                onChange(c.copy(threshold = (it * 100).roundToInt() / 100f))
            }
            VarNameField("Save match center to variable (optional)", c.saveVar, vars) { onChange(c.copy(saveVar = it)) }
        }
        is Condition.Text -> {
            SectionLabel("Text")
            TextField1(if (c.regex) "Regex" else "Text to find", c.pattern) { onChange(c.copy(pattern = it)) }
            val regexError = remember(c.pattern, c.regex) {
                if (c.regex) runCatching { Regex(c.pattern) }.exceptionOrNull()?.message else null
            }
            if (regexError != null) Text("Invalid regex", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            SwitchRow("Regex", c.regex) { onChange(c.copy(regex = it)) }
            SwitchRow("Ignore case", c.ignoreCase) { onChange(c.copy(ignoreCase = it)) }
            SectionLabel("Where")
            if (c.area == null) {
                Text("Whole screen")
                OutlinedButton(onClick = { onPickArea(false) }) { Text("Limit to an area") }
            } else {
                Text("Area ${c.area}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onPickArea(false) }) { Text("Reselect") }
                    OutlinedButton(onClick = { onChange(c.copy(area = null, searchMode = SearchMode.FULL)) }) { Text("Whole screen") }
                }
                ChipRow(SearchMode.entries, c.searchMode, { it.label }) { onChange(c.copy(searchMode = it)) }
                if (c.searchMode == SearchMode.EXPANDED) {
                    SliderRow("Enlarge area by", c.expandPct.toFloat(), 10f..400f, format = { "${it.roundToInt()}%" }) {
                        onChange(c.copy(expandPct = (it / 10).roundToInt() * 10))
                    }
                }
            }
            VarNameField("Save text position to variable (optional)", c.saveVar, vars) { onChange(c.copy(saveVar = it)) }
        }
    }
}

@Composable
private fun GestureEditor(
    step: Step.Gesture, vars: List<String>, update: (Step) -> Unit,
    onRecord: () -> Unit, onPickOrigin: () -> Unit,
) {
    SectionLabel("Recording")
    if (step.strokes.isEmpty()) {
        Text("Nothing recorded yet", color = MaterialTheme.colorScheme.tertiary)
    } else {
        val dur = step.strokes.maxOf { s -> s.points.maxOfOrNull { it.t } ?: 0L }
        Text("${step.strokes.size} strokes, ${dur} ms. Recorded origin ${step.recordedOrigin?.let { "(${it.x}, ${it.y})" } ?: "?"}")
        GesturePreview(step.strokes)
    }
    Button(onClick = onRecord) { Text(if (step.strokes.isEmpty()) "Record" else "Re-record") }
    Hint("The origin is where your first touch landed. Strokes are stored relative to it.")

    SectionLabel("Play at")
    val mode = when (step.origin) { null -> 0; is Target.Point -> 1; is Target.Var -> 2 }
    ChipRow(listOf(0, 1, 2), mode, { listOf("Recorded spot", "Point", "Variable")[it] }) {
        update(
            step.copy(
                origin = when (it) {
                    0 -> null
                    1 -> step.recordedOrigin?.let { o -> Target.Point(o.x, o.y) } ?: Target.Point()
                    else -> Target.Var(vars.firstOrNull() ?: "p")
                }
            )
        )
    }
    step.origin?.let { o ->
        TargetEditor(o, vars, showVarOffset = false, onPick = onPickOrigin) { update(step.copy(origin = it)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IntField("Offset X", step.offX, Modifier.weight(1f), allowNegative = true) { update(step.copy(offX = it)) }
        IntField("Offset Y", step.offY, Modifier.weight(1f), allowNegative = true) { update(step.copy(offY = it)) }
    }
    SliderRow("Speed", step.speed, 0.25f..4f, format = { "%.2fx".format(it) }) {
        update(step.copy(speed = (it * 4).roundToInt() / 4f))
    }
}

@Composable
private fun GesturePreview(strokes: List<com.tapline.model.Stroke>) {
    val colors = listOf(Color(0xFF4FC3F7), Color(0xFF9CCC65), Color(0xFFFFB74D), Color(0xFFBA68C8), Color(0xFFEF5350))
    Canvas(Modifier.fillMaxWidth().height(160.dp).background(Color(0xFF0B0E12), MaterialTheme.shapes.small)) {
        val pts = strokes.flatMap { it.points }
        if (pts.isEmpty()) return@Canvas
        val minX = minOf(0f, pts.minOf { it.x }); val maxX = maxOf(0f, pts.maxOf { it.x })
        val minY = minOf(0f, pts.minOf { it.y }); val maxY = maxOf(0f, pts.maxOf { it.y })
        val pad = 16f
        val sc = minOf((size.width - 2 * pad) / max(1f, maxX - minX), (size.height - 2 * pad) / max(1f, maxY - minY))
        val ox = (size.width - (maxX - minX) * sc) / 2f
        val oy = (size.height - (maxY - minY) * sc) / 2f
        fun m(x: Float, y: Float) = Offset(ox + (x - minX) * sc, oy + (y - minY) * sc)
        strokes.forEachIndexed { i, s ->
            val col = colors[i % colors.size]
            if (s.points.size == 1) {
                drawCircle(col, 6f, m(s.points[0].x, s.points[0].y))
            } else {
                val path = Path()
                s.points.forEachIndexed { j, p -> val o = m(p.x, p.y); if (j == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                drawPath(path, col, style = DrawStroke(4f))
                drawCircle(col, 6f, m(s.points[0].x, s.points[0].y))
            }
        }
        drawCircle(Color.White, 9f, m(0f, 0f), style = DrawStroke(2f))
    }
}

private data class AppEntry(val label: String, val pkg: String)

@Composable
private fun AppPickerField(step: Step.LaunchApp, onPick: (String, String) -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Text(if (step.packageName.isBlank()) "No app chosen" else "${step.label}\n${step.packageName}")
    OutlinedButton(onClick = { open = true }) { Text("Choose app") }
    if (open) {
        val apps = remember {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
        }
        var q by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { open = false }) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxHeight(0.8f)) {
                Column(Modifier.padding(16.dp)) {
                    TextField1("Search", q) { q = it }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn {
                        items(apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }) { a ->
                            Column(Modifier.fillMaxWidth().clickable { onPick(a.pkg, a.label); open = false }.padding(vertical = 10.dp)) {
                                Text(a.label, fontWeight = FontWeight.SemiBold)
                                Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
