package com.danielthemaniel.tapdroid.ui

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
import com.danielthemaniel.tapdroid.capture.CaptureBus
import com.danielthemaniel.tapdroid.model.*
import com.danielthemaniel.tapdroid.model.Target
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun StepEditorDialog(macroId: String, step: Step, fctx: FormulaContext, labels: List<String>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val update: (Step) -> Unit = { new -> editMacro(macroId) { it.updateStep(step.id) { new } } }
    fun pick(field: String, kind: CaptureBus.Kind, saveImage: Boolean = false) {
        startPick(ctx, CaptureBus.Request(macroId, step.id, field, kind, saveImage))
    }

    CompositionLocalProvider(LocalFormula provides fctx) {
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
                        is Step.Group -> {
                            TextField1("Group name", step.name) { update(step.copy(name = it)) }
                            SwitchRow("Collapsed in the list", step.collapsed) { update(step.copy(collapsed = it)) }
                            Hint("A group just runs its steps in order. Long-press steps in the list to group them; use Ungroup in the step menu to undo.")
                        }
                        is Step.PasteText -> {
                            DynTextField("Text", step.text, singleLine = false) { update(step.copy(text = it)) }
                            ChipRow(PasteMode.entries, step.mode, { it.label }) { update(step.copy(mode = it)) }
                            if (step.mode == PasteMode.SET_TEXT) {
                                SwitchRow("Add to existing text", step.append, sub = "Off: replaces what's in the field") { update(step.copy(append = it)) }
                                SwitchRow("Retry if it fails", step.retry, sub = "Keeps trying until a text field is focused and takes the text") { update(step.copy(retry = it)) }
                                if (step.retry) {
                                    DynField("Try every (ms)", step.retryMs) { update(step.copy(retryMs = it)) }
                                    DynField("Give up after (ms, 0 = never)", step.timeoutMs) { update(step.copy(timeoutMs = it)) }
                                    SectionLabel("If it never works")
                                    TimeoutChoice(step.onTimeout, step.timeoutLabel, labels) { o, l -> update(step.copy(onTimeout = o, timeoutLabel = l)) }
                                }
                                val tick = resumeTick.intValue
                                val on = remember(tick) { com.danielthemaniel.tapdroid.overlay.TextAccessibilityService.isEnabled(ctx) }
                                if (!on) {
                                    Text("Needs the \"TapDroid text fill\" accessibility service.", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = {
                                        ctx.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }) { Text("Open Accessibility settings") }
                                    Hint("If the switch is greyed out: Settings > Apps > TapDroid > three-dot menu > Allow restricted settings, then try again.")
                                }
                            }
                            if (step.mode == PasteMode.PASTE || step.mode == PasteMode.TYPE) {
                                SwitchRow("Use Ctrl+V", step.ctrlV, sub = "Try this if the Paste key does nothing in your app") { update(step.copy(ctrlV = it)) }
                            }
                            Hint(
                                when (step.mode) {
                                    PasteMode.SET_TEXT -> "Writes the text straight into the focused field, no clipboard or typing (like MacroDroid). Works in normal Android fields and most web pages, not in fields a game draws itself. Tap the field first."
                                    PasteMode.PASTE -> "Copies the text, then pastes into whatever field has focus. Tap the field first. Any text and emoji work."
                                    PasteMode.TYPE -> "Types the text key by key, for fields that block pasting. Plain ASCII only; anything else falls back to pasting."
                                    PasteMode.COPY -> "Only puts the text on the clipboard."
                                }
                            )
                        }
                        is Step.Repeat -> {
                            DynField("Times (0 = forever)", step.count) { update(step.copy(count = it)) }
                            Hint("Add the steps to repeat under this block in the list. Use \"Break loop\" inside to exit early.")
                        }
                        is Step.Tap -> {
                            TargetEditor(step.target, onPick = { pick("target", CaptureBus.Kind.POINT) }) { update(step.copy(target = it)) }
                            DynField("Hold (ms)", step.holdMs) { update(step.copy(holdMs = it)) }
                        }
                        is Step.LongPress -> {
                            TargetEditor(step.target, onPick = { pick("target", CaptureBus.Kind.POINT) }) { update(step.copy(target = it)) }
                            DynField("Duration (ms)", step.durationMs) { update(step.copy(durationMs = it)) }
                        }
                        is Step.Swipe -> {
                            SectionLabel("From")
                            TargetEditor(step.from, onPick = { pick("from", CaptureBus.Kind.POINT) }) { update(step.copy(from = it)) }
                            SectionLabel("To")
                            TargetEditor(step.to, onPick = { pick("to", CaptureBus.Kind.POINT) }) { update(step.copy(to = it)) }
                            DynField("Duration (ms)", step.durationMs) { update(step.copy(durationMs = it)) }
                        }
                        is Step.Gesture -> GestureEditor(step, update,
                            onRecord = { pick("gesture", CaptureBus.Kind.GESTURE) },
                            onPickOrigin = { pick("origin", CaptureBus.Kind.POINT) })
                        is Step.WaitTime -> {
                            DynField("Wait (ms)", step.ms) { update(step.copy(ms = it)) }
                            DynField("Random up to (ms, 0 = fixed)", step.maxMs) { update(step.copy(maxMs = it)) }
                        }
                        is Step.WaitFor -> {
                            ConditionEditor(step.condition, { update(step.copy(condition = it)) }) { saveImage ->
                                pick("cond", CaptureBus.Kind.AREA, saveImage)
                            }
                            SectionLabel("Timing")
                            DynField("Timeout (ms, 0 = wait forever)", step.timeoutMs) { update(step.copy(timeoutMs = it)) }
                            if (step.timeoutMs.trim() != "0") {
                                Text("On timeout")
                                TimeoutChoice(step.onTimeout, step.timeoutLabel, labels) { o, l -> update(step.copy(onTimeout = o, timeoutLabel = l)) }
                            }
                            DynField("Check every (ms)", step.pollMs) { update(step.copy(pollMs = it)) }
                            if (step.condition !is Condition.Expr) {
                                DynField("Must stay visible for (ms, 0 = off)", step.stableMs) { update(step.copy(stableMs = it)) }
                                Hint("Keeps checking until the match holds still this long, so buttons that are fading or sliding in aren't tapped too early.")
                            }
                        }
                        is Step.If -> {
                            ConditionEditor(step.condition, { update(step.copy(condition = it)) }) { saveImage ->
                                pick("cond", CaptureBus.Kind.AREA, saveImage)
                            }
                            SectionLabel("Timing")
                            DynField("Keep checking for (ms, 0 = check once)", step.waitMs) { update(step.copy(waitMs = it)) }
                            if (step.condition !is Condition.Expr) {
                                DynField("Must stay visible for (ms, 0 = off)", step.stableMs) { update(step.copy(stableMs = it)) }
                            }
                            Hint("Add steps under Then / Else in the list.")
                        }
                        is Step.VarOp -> VarOpEditor(step, update)
                        is Step.SetVar -> {
                            VarRefField("Variable", step.name) { update(step.copy(name = it)) }
                            SectionLabel("Value")
                            TargetEditor(step.value, onPick = { pick("value", CaptureBus.Kind.POINT) }) { update(step.copy(value = it)) }
                            Hint("Older step type. The \"Variable\" step can do this and more.")
                        }
                        is Step.RandomPoint -> {
                            VarRefField("Save to variable", step.name) { update(step.copy(name = it)) }
                            SectionLabel("Area")
                            AreaEditor(step.area, optional = false, emptyLabel = "No area set", onPick = { pick("area", CaptureBus.Kind.AREA) }) { update(step.copy(area = it)) }
                        }
                        is Step.CaptureTap -> {
                            VarRefField("Save position to variable", step.saveVar) { update(step.copy(saveVar = it)) }
                            SwitchRow(
                                "Block the tap", step.block,
                                sub = if (step.block) "A see-through layer catches it; the app underneath doesn't react"
                                else "The tap also goes to the app underneath",
                            ) { update(step.copy(block = it)) }
                            DynField("Timeout (ms, 0 = wait forever)", step.timeoutMs) { update(step.copy(timeoutMs = it)) }
                            if (step.timeoutMs.trim() != "0") {
                                Text("On timeout")
                                TimeoutChoice(step.onTimeout, step.timeoutLabel, labels) { o, l -> update(step.copy(onTimeout = o, timeoutLabel = l)) }
                            }
                            Hint("The floating button shows \"Waiting for your tap\". Taps on the button itself are ignored. Saved as a point: use \$tap, \$tap.x, \$tap.y.")
                        }
                        is Step.CompareText -> {
                            DynTextField("Text A", step.a) { update(step.copy(a = it)) }
                            DynTextField("Text B", step.b) { update(step.copy(b = it)) }
                            Hint("Use f(x) to insert variables, e.g. {\$text} vs {\$\$expected}.")
                            SectionLabel("Method")
                            ChipRow(SimMethod.entries, step.method, { it.label }) { update(step.copy(method = it)) }
                            Hint(
                                when (step.method) {
                                    SimMethod.EDIT -> "1 minus the share of characters that must change. Handles OCR typos well: \"Pikachu\" vs \"Pikachv\" = 0.86."
                                    SimMethod.JARO -> "Weights matching starts more. Good for short names."
                                    SimMethod.WORDS -> "Share of words in common, ignoring order."
                                }
                            )
                            SwitchRow("Ignore case", step.ignoreCase) { update(step.copy(ignoreCase = it)) }
                            SwitchRow("Ignore spaces", step.ignoreSpaces) { update(step.copy(ignoreSpaces = it)) }
                            SectionLabel("Save")
                            VarRefField("Score to variable", step.saveVar) { update(step.copy(saveVar = it)) }
                            Hint("Then branch with an If step, e.g. \$score >= 0.8. In formulas you can also use similar(a, b).")
                        }
                        is Step.ReadText -> {
                            SectionLabel("Where")
                            AreaEditor(step.area, optional = true, emptyLabel = "Entire screen", onPick = { pick("area", CaptureBus.Kind.AREA) }) { update(step.copy(area = it)) }
                            SectionLabel("Save")
                            VarRefField("Text to variable", step.saveVar) { update(step.copy(saveVar = it)) }
                            DynTextField("Extract with regex (optional)", step.pattern) { update(step.copy(pattern = it)) }
                            if (step.pattern.isNotBlank()) {
                                DynField("Regex group (0 = whole match)", step.group) { update(step.copy(group = it)) }
                                Hint("Saves the first match, or empty text if nothing matches. Example: (\\d+) with group 1 grabs the first number.")
                            } else {
                                SwitchRow("Save as a list of lines", step.asLines, sub = "Off: one text with line breaks") { update(step.copy(asLines = it)) }
                            }
                            VarRefField("Text position to variable (optional)", step.posVar, optional = true) { update(step.copy(posVar = it)) }
                            Hint("Reads once and moves on; nothing is waited for. Use num(\$text) in formulas to treat it as a number.")
                        }
                        is Step.Label -> {
                            TextField1("Label name", step.name) { update(step.copy(name = it.trim())) }
                            if (labels.count { it == step.name } > 1) {
                                Text("Another label has this name; Go to will use the first one it finds.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Hint("Go to label steps jump here, from anywhere in the macro.")
                        }
                        is Step.GoTo -> {
                            LabelPicker(step.label, labels) { update(step.copy(label = it)) }
                            Hint("Jumping into a repeat or if block starts inside it. Use {formula} in the name to pick a label at run time.")
                        }
                        is Step.LaunchApp -> AppPickerField(step) { pkg, label -> update(step.copy(packageName = pkg, label = label)) }
                        is Step.Key -> ChipRow(SysKey.entries, step.key, { it.label }) { update(step.copy(key = it)) }
                        is Step.Notify -> DynTextField("Text", step.text, singleLine = false) { update(step.copy(text = it)) }
                        is Step.Vibrate -> DynField("Duration (ms)", step.ms) { update(step.copy(ms = it)) }
                        is Step.Break -> Hint("Exits the innermost Repeat block and continues after it.")
                        is Step.StopMacro -> Hint("Ends the macro when reached, also from inside an action block.")
                        is Step.CallBlock -> CallBlockEditor(macroId, step, update)
                        is Step.Return -> Hint("Leaves the action block here; its outputs are taken from its variables as they are now. Used in a macro, it ends the macro.")
                    }
                }
            }
        }
    }
    }
}

private fun Expr_hasDynamic(s: String) = com.danielthemaniel.tapdroid.expr.Expr.hasDynamic(s)

/** Area as X / Y / width / height entries, with optional on-screen selection. */
@Composable
fun AreaEditor(area: Area?, optional: Boolean, emptyLabel: String, onPick: (() -> Unit)?, onChange: (Area?) -> Unit) {
    if (area == null) {
        Text(emptyLabel, color = if (optional) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onPick != null) OutlinedButton(onClick = onPick) { Text("Select on screen") }
            OutlinedButton(onClick = { onChange(Area("0", "0", "300", "150")) }) { Text("Enter coordinates") }
        }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DynField("X", area.x, Modifier.weight(1f)) { onChange(area.copy(x = it)) }
        DynField("Y", area.y, Modifier.weight(1f)) { onChange(area.copy(y = it)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DynField("Width", area.w, Modifier.weight(1f)) { onChange(area.copy(w = it)) }
        DynField("Height", area.h, Modifier.weight(1f)) { onChange(area.copy(h = it)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onPick != null) OutlinedButton(onClick = onPick) { Text("Select on screen") }
        if (optional) OutlinedButton(onClick = { onChange(null) }) { Text("Clear") }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun VarOpEditor(step: Step.VarOp, update: (Step) -> Unit) {
    VarRefField("Variable", step.target) { update(step.copy(target = it)) }
    SectionLabel("Action")
    ChipRow(VarOpKind.entries, step.op, { it.label }) { update(step.copy(op = it)) }
    if (step.op == VarOpKind.PUT || step.op == VarOpKind.REMOVE) {
        DynField("Index (list) or key (dict)", step.key) { update(step.copy(key = it)) }
    }
    if (step.op in setOf(VarOpKind.SET, VarOpKind.ADD, VarOpKind.APPEND, VarOpKind.PUT)) {
        DynField("Value", step.value) { update(step.copy(value = it)) }
    }
    Hint(
        when (step.op) {
            VarOpKind.SET -> "Value is a formula: 5, \"text\", [1, 2], {\"k\": 1}, point(100, 200), \$a + 1 ..."
            VarOpKind.ADD -> "Numbers add, text joins, lists get the item appended, points add x/y."
            VarOpKind.APPEND -> "Adds the value to the end of a list (creates the list if the variable isn't set)."
            VarOpKind.PUT -> "Lists: index 0 is the first item; an index equal to the length appends. Dicts: sets the key (creates the dict if needed)."
            VarOpKind.REMOVE -> "Removes the list item at the index, or the dict key."
            VarOpKind.CLEAR -> "Empties a list/dict/text, or sets a number to 0."
            VarOpKind.DELETE -> "Removes the variable entirely."
        }
    )
}

@Composable
fun TargetEditor(target: Target, showVarOffset: Boolean = true, onPick: (() -> Unit)?, onChange: (Target) -> Unit) {
    val fctx = LocalFormula.current
    val isVar = target is Target.Var
    ChipRow(listOf(false, true), isVar, { if (it) "Variable" else "Point" }) { wantVar ->
        if (wantVar != isVar) onChange(
            if (wantVar) Target.Var(fctx.locals.firstOrNull()?.let { "\$$it" } ?: fctx.globals.firstOrNull()?.let { "\$\$$it" } ?: "\$p")
            else Target.Point()
        )
    }
    when (target) {
        is Target.Point -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DynField("X", target.x, Modifier.weight(1f)) { onChange(target.copy(x = it)) }
                DynField("Y", target.y, Modifier.weight(1f)) { onChange(target.copy(y = it)) }
            }
            if (onPick != null) OutlinedButton(onClick = onPick) { Text("Pick on screen") }
        }
        is Target.Var -> {
            PointVarField(target.name) { onChange(target.copy(name = it)) }
            if (showVarOffset) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DynField("Offset X", target.dx, Modifier.weight(1f)) { onChange(target.copy(dx = it)) }
                DynField("Offset Y", target.dy, Modifier.weight(1f)) { onChange(target.copy(dy = it)) }
            }
        }
    }
}

/** A point-valued expression, usually just a variable ($pos, $$home, $list[2]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PointVarField(value: String, onChange: (String) -> Unit) {
    val fctx = LocalFormula.current
    DynField("Point variable or formula", value) { onChange(it) }
    val chips = fctx.locals.map { "\$$it" } + fctx.globals.map { "\$\$$it" }
    if (chips.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.filter { it != value.trim() }.forEach { v -> AssistChip(onClick = { onChange(v) }, label = { Text(v) }) }
    }
}

@Composable
private fun ConditionEditor(c: Condition, onChange: (Condition) -> Unit, onPickArea: (saveImage: Boolean) -> Unit) {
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
            } else Text("No image captured yet", color = MaterialTheme.colorScheme.tertiary)
            OutlinedButton(onClick = { onPickArea(true) }) { Text(if (bmp == null) "Capture image from screen" else "Recapture image") }
            SectionLabel("Location")
            AreaEditor(c.area, optional = true, emptyLabel = "Not set (searches the entire screen)", onPick = null) {
                onChange(c.copy(area = it, searchMode = if (it == null) SearchMode.FULL else if (c.searchMode == SearchMode.FULL && c.area == null) SearchMode.EXPANDED else c.searchMode))
            }
            Hint("Where the image is expected. Capturing fills this in; edit it to move the search.")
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
            SectionLabel("Save")
            VarRefField("Match center to variable (optional)", c.saveVar, optional = true) { onChange(c.copy(saveVar = it)) }
        }
        is Condition.Text -> {
            SectionLabel("Text")
            DynTextField(if (c.regex) "Regex" else "Text to find", c.pattern) { onChange(c.copy(pattern = it)) }
            val regexError = remember(c.pattern, c.regex) {
                if (c.regex && !Expr_hasDynamic(c.pattern)) runCatching { Regex(c.pattern) }.exceptionOrNull()?.message else null
            }
            if (regexError != null) Text("Invalid regex", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            SwitchRow("Regex", c.regex) { onChange(c.copy(regex = it)) }
            SwitchRow("Ignore case", c.ignoreCase) { onChange(c.copy(ignoreCase = it)) }
            SectionLabel("Where")
            AreaEditor(c.area, optional = true, emptyLabel = "Whole screen", onPick = { onPickArea(false) }) {
                onChange(c.copy(area = it, searchMode = if (it == null) SearchMode.FULL else if (c.searchMode == SearchMode.FULL) SearchMode.AREA else c.searchMode))
            }
            if (c.area != null) {
                ChipRow(SearchMode.entries, c.searchMode, { it.label }) { onChange(c.copy(searchMode = it)) }
                if (c.searchMode == SearchMode.EXPANDED) {
                    SliderRow("Enlarge area by", c.expandPct.toFloat(), 10f..400f, format = { "${it.roundToInt()}%" }) {
                        onChange(c.copy(expandPct = (it / 10).roundToInt() * 10))
                    }
                }
            }
            SectionLabel("Save")
            VarRefField("Text to variable (optional)", c.saveTextVar, optional = true) { onChange(c.copy(saveTextVar = it)) }
            if (c.saveTextVar.isNotBlank()) {
                SwitchRow("Save all text in the area", c.saveAllText, sub = "Off: only the matched part") { onChange(c.copy(saveAllText = it)) }
                if (!c.saveAllText && c.regex) {
                    DynField("Regex group (0 = whole match)", c.textGroup) { onChange(c.copy(textGroup = it)) }
                }
                if (c.saveAllText) Hint("Leave the text empty to grab whatever text is there.")
            }
            VarRefField("Text position to variable (optional)", c.saveVar, optional = true) { onChange(c.copy(saveVar = it)) }
        }
        is Condition.Expr -> {
            SectionLabel("Condition")
            DynField("Formula (true when not 0 / not empty)", c.expr) { onChange(c.copy(expr = it)) }
            Hint("Examples: \$count >= 10,  \$\$mode == \"farm\",  contains(\$seen, \$name),  len(\$list) > 0")
        }
    }
}

@Composable
private fun GestureEditor(
    step: Step.Gesture, update: (Step) -> Unit,
    onRecord: () -> Unit, onPickOrigin: () -> Unit,
) {
    val fctx = LocalFormula.current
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
                    1 -> step.recordedOrigin?.let { o -> Target.Point(o.x.toString(), o.y.toString()) } ?: Target.Point()
                    else -> Target.Var(fctx.locals.firstOrNull()?.let { n -> "\$$n" } ?: "\$p")
                }
            )
        )
    }
    step.origin?.let { o ->
        when (o) {
            is Target.Point -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DynField("X", o.x, Modifier.weight(1f)) { update(step.copy(origin = o.copy(x = it))) }
                    DynField("Y", o.y, Modifier.weight(1f)) { update(step.copy(origin = o.copy(y = it))) }
                }
                OutlinedButton(onClick = onPickOrigin) { Text("Pick on screen") }
            }
            is Target.Var -> PointVarField(o.name) { update(step.copy(origin = o.copy(name = it))) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DynField("Offset X", step.offX, Modifier.weight(1f)) { update(step.copy(offX = it)) }
        DynField("Offset Y", step.offY, Modifier.weight(1f)) { update(step.copy(offY = it)) }
    }
    SliderRow("Speed", step.speed, 0.25f..4f, format = { "%.2fx".format(it) }) {
        update(step.copy(speed = (it * 4).roundToInt() / 4f))
    }
}

@Composable
private fun GesturePreview(strokes: List<com.danielthemaniel.tapdroid.model.Stroke>) {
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
    OutlinedButton(onClick = { open = true }) { Text(if (step.label.isBlank()) "Choose app" else step.label) }
    DynTextField("Package name", step.packageName) { onPick(it, if (it == step.packageName) step.label else "") }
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

/** Label name field with the existing labels as chips. */
@Composable
private fun LabelPicker(label: String, labels: List<String>, onChange: (String) -> Unit) {
    DynTextField("Label", label) { onChange(it) }
    if (labels.isNotEmpty()) ChipRow(labels.distinct(), label, { it }) { onChange(it) }
    else Hint("Add a Label step first.")
    if (!Expr_hasDynamic(label) && label.isNotBlank() && label !in labels) {
        Text("No label named \"$label\" yet", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** What to do when a step times out; Go to label also asks which one. */
@Composable
private fun TimeoutChoice(value: OnTimeout, label: String, labels: List<String>, onChange: (OnTimeout, String) -> Unit) {
    ChipRow(OnTimeout.entries, value, { it.label }) { o ->
        onChange(o, if (o == OnTimeout.GOTO && label.isBlank()) labels.firstOrNull().orEmpty() else label)
    }
    if (value == OnTimeout.GOTO) LabelPicker(label, labels) { onChange(value, it) }
}
