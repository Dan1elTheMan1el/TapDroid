package com.danielthemaniel.tapdroid.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.danielthemaniel.tapdroid.expr.VarRef
import com.danielthemaniel.tapdroid.model.*

/** Inputs and outputs of an action block, shown above its steps in the editor. */
@Composable
fun BlockHeader(spec: BlockSpec, onEdit: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clickable(onClick = onEdit),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Action block", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    "In: " + spec.inputs.joinToString { "\$" + it.name }.ifBlank { "none" },
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Out: " + spec.outputs.joinToString { "\$" + it.name }.ifBlank { "none" },
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onEdit) { Text("Edit") }
        }
    }
}

private fun cleanName(s: String) = s.filter { it.isLetterOrDigit() || it == '_' }

/** Edits a block's description, inputs and outputs. */
@Composable
fun BlockSpecDialog(spec: BlockSpec, onDismiss: () -> Unit, onSave: (BlockSpec) -> Unit) {
    var desc by remember { mutableStateOf(spec.description) }
    val inputs = remember { mutableStateListOf(*spec.inputs.toTypedArray()) }
    val outputs = remember { mutableStateListOf(*spec.outputs.toTypedArray()) }
    val names = inputs.map { it.name } + outputs.map { it.name }
    fun bad(n: String) = !VarRef.isIdent(n)
    val dupIn = inputs.map { it.name }.groupBy { it }.filter { it.value.size > 1 }.keys
    val dupOut = outputs.map { it.name }.groupBy { it }.filter { it.value.size > 1 }.keys
    val valid = names.none { bad(it) } && dupIn.isEmpty() && dupOut.isEmpty()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f),
        ) {
            Column {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Inputs and outputs", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(enabled = valid, onClick = { onSave(BlockSpec(desc.trim(), inputs.toList(), outputs.toList())) }) { Text("Save") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextField1("Description (optional)", desc) { desc = it }
                    SectionLabel("Inputs")
                    Text(
                        "Each input becomes a local variable (\$name) in the block, set by the Run block step. " +
                            "The block's variables are its own: it can't see or change the macro's \$locals. \$\$globals are shared.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    inputs.forEachIndexed { i, inp ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = inp.name,
                                        onValueChange = { inputs[i] = inp.copy(name = cleanName(it)) },
                                        label = { Text("Name") },
                                        prefix = { Text("\$") },
                                        singleLine = true,
                                        isError = bad(inp.name) || inp.name in dupIn,
                                        supportingText = when {
                                            bad(inp.name) -> ({ Text("Letters, digits and _; not starting with a digit") })
                                            inp.name in dupIn -> ({ Text("Two inputs have this name") })
                                            else -> null
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { inputs.removeAt(i) }) { Icon(Icons.Default.Delete, "Remove input") }
                                }
                                ChipRow(InputKind.entries, inp.kind, { it.label }) { inputs[i] = inp.copy(kind = it) }
                                if (inp.kind == InputKind.TEXT) DynTextField("Default (optional)", inp.default) { inputs[i] = inp.copy(default = it) }
                                else DynField("Default (optional, 0 if empty)", inp.default) { inputs[i] = inp.copy(default = it) }
                                TextField1("Description (optional)", inp.description) { inputs[i] = inp.copy(description = it) }
                            }
                        }
                    }
                    TextButton(onClick = {
                        var n = 1
                        while ("input$n" in inputs.map { it.name }) n++
                        inputs += BlockInput(name = "input$n")
                    }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add input") }

                    SectionLabel("Outputs")
                    Text(
                        "When the block ends (or reaches a Return step), each output is read from the block's variable with that name. " +
                            "The Run block step picks where each one goes. A block can have any number of outputs, or none.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    outputs.forEachIndexed { i, o ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(
                                        value = o.name,
                                        onValueChange = { outputs[i] = o.copy(name = cleanName(it)) },
                                        label = { Text("Variable") },
                                        prefix = { Text("\$") },
                                        singleLine = true,
                                        isError = bad(o.name) || o.name in dupOut,
                                        supportingText = when {
                                            bad(o.name) -> ({ Text("Letters, digits and _; not starting with a digit") })
                                            o.name in dupOut -> ({ Text("Two outputs have this name") })
                                            else -> null
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { outputs.removeAt(i) }) { Icon(Icons.Default.Delete, "Remove output") }
                                }
                                TextField1("Description (optional)", o.description) { outputs[i] = o.copy(description = it) }
                            }
                        }
                    }
                    TextButton(onClick = {
                        val taken = outputs.map { it.name }
                        val name = generateSequence(1) { it + 1 }.map { if (it == 1) "result" else "result$it" }.first { it !in taken }
                        outputs += BlockOutput(name = name)
                    }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add output") }
                }
            }
        }
    }
}

/** Body of the Run block step's editor. */
@Composable
fun CallBlockEditor(macroId: String, step: Step.CallBlock, update: (Step) -> Unit) {
    val blocks by MacroStore.blocks.collectAsState()
    val block = blocks.firstOrNull { it.id == step.blockId }
    if (blocks.isEmpty()) {
        Text(
            "No action blocks yet. Make one on the Macros page (Action blocks), then pick it here.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    if (block == null) {
        if (step.blockId.isNotBlank()) Text("The block this step ran was deleted.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        SectionLabel("Block")
        for (b in blocks) OutlinedButton(onClick = { update(step.copy(blockId = b.id, args = emptyMap(), outs = emptyMap())) }, modifier = Modifier.fillMaxWidth()) {
            Text(b.name)
        }
        return
    }
    val spec = block.block!!
    DropdownRow("Block", blocks, block, { it.name }) { b ->
        if (b.id != block.id) update(step.copy(blockId = b.id, args = emptyMap(), outs = emptyMap()))
    }
    if (spec.description.isNotBlank()) Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (block.id == macroId) Text(
        "This block runs itself. Make sure something stops it (blocks stop after 32 levels).",
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
    )

    if (spec.inputs.isNotEmpty()) SectionLabel("Inputs")
    for (inp in spec.inputs) {
        val v = step.args[inp.name].orEmpty()
        val label = "\$${inp.name}" + if (inp.description.isNotBlank()) ": ${inp.description}" else ""
        val set: (String) -> Unit = { nv -> update(step.copy(args = step.args + (inp.name to nv))) }
        if (inp.kind == InputKind.TEXT) DynTextField(label, v, onChange = set) else DynField(label, v, onChange = set)
        if (v.isBlank()) Text(
            "Empty: uses the default" + if (inp.default.isNotBlank()) " (${inp.default})" else if (inp.kind == InputKind.TEXT) " (empty text)" else " (0)",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (spec.outputs.isNotEmpty()) SectionLabel("Outputs")
    for (o in spec.outputs) {
        VarRefField(
            "\$${o.name}" + (if (o.description.isNotBlank()) ": ${o.description}" else "") + " to variable (optional)",
            step.outs[o.name].orEmpty(), optional = true,
        ) { nv -> update(step.copy(outs = step.outs + (o.name to nv))) }
    }
    if (spec.inputs.isEmpty() && spec.outputs.isEmpty()) Text(
        "This block has no inputs or outputs. Add them from the block's editor.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = {
        EditorUi.editingId.value = null
        Nav.openEditor(block.id, from = macroId)
    }) { Text("Edit \"${block.name}\"") }
}

/** An action block in the home list. */
@Composable
fun BlockCard(b: Macro, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val spec = b.block ?: return
    val users = remember(b, MacroStore.all.collectAsState().value) { MacroStore.usersOf(b.id) }
    Card(
        Modifier.fillMaxWidth().clickable { Nav.openEditor(b.id) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(b.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (spec.description.isNotBlank()) Text(spec.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val n = b.steps.countAll()
                Text(
                    "${spec.inputs.size} in, ${spec.outputs.size} out  |  " + (if (n == 1) "1 step" else "$n steps") +
                        "  |  " + when (users.size) { 0 -> "unused"; 1 -> "used by ${users[0].name}"; else -> "used by ${users.size}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; MacroStore.duplicate(b.id) })
                    DropdownMenuItem(text = { Text("Export") }, onClick = { menu = false; TransferUi.exportPreselect.value = setOf(b.id) })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
