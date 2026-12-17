package com.danielthemaniel.tapdroid.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.danielthemaniel.tapdroid.expr.Expr
import com.danielthemaniel.tapdroid.expr.ExprException
import com.danielthemaniel.tapdroid.expr.GlobalVars
import com.danielthemaniel.tapdroid.expr.LastRun
import com.danielthemaniel.tapdroid.expr.Value
import com.danielthemaniel.tapdroid.expr.VarRef
import com.danielthemaniel.tapdroid.model.Macro
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.VarDecl

private sealed class VarEdit {
    data class Local(val index: Int, val name: String, val init: String) : VarEdit()
    data class Global(val oldName: String?, val name: String, val source: String) : VarEdit()
}

/** macroId == null: globals only (from the home screen). Otherwise this macro's locals plus globals. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VariablesScreen(macroId: String?) {
    val macros by MacroStore.macros.collectAsState()
    val macro: Macro? = macroId?.let { id -> macros.firstOrNull { it.id == id } }
    val globals by GlobalVars.values.collectAsState()
    val lastRun by LastRun.locals.collectAsState()
    val last = macroId?.let { lastRun[it] } ?: emptyMap()
    var editing by remember { mutableStateOf<VarEdit?>(null) }
    val back = { Nav.go(if (macroId != null) Screen.Editor(macroId) else Screen.Home) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (macro != null) "Variables" else "Global variables") },
            navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 48.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (macro != null) {
                item {
                    SectionHeader("This macro  (\$name)", "Starting values, reset every run") {
                        editing = VarEdit.Local(-1, "", "0")
                    }
                }
                if (macro.vars.isEmpty()) item { Empty("No local variables declared. Steps can still create them while running.") }
                items(macro.vars.size) { i ->
                    val d = macro.vars[i]
                    val now = last[d.name]
                    VarRow(
                        name = "\$${d.name}",
                        value = d.init,
                        extra = now?.let { "last run: ${it.literal()}" },
                    ) { editing = VarEdit.Local(i, d.name, d.init) }
                }
                val undeclared = last.filterKeys { k -> macro.vars.none { it.name == k } }
                if (undeclared.isNotEmpty()) {
                    item { Text("Created during the last run", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
                    items(undeclared.entries.toList(), key = { "u:" + it.key }) { (k, v) ->
                        VarRow(name = "\$$k", value = v.literal(), extra = "tap to declare with this value", italic = true) {
                            editing = VarEdit.Local(-1, k, v.literal())
                        }
                    }
                }
            }
            item {
                SectionHeader("Global  (\$\$name)", "Shared by all macros, kept between runs") {
                    editing = VarEdit.Global(null, "", "0")
                }
            }
            if (globals.isEmpty()) item { Empty("No global variables yet.") }
            items(globals.entries.toList(), key = { "g:" + it.key }) { (k, v) ->
                VarRow(name = "\$\$$k", value = v.literal(), extra = v.typeName) {
                    editing = VarEdit.Global(k, k, v.literal())
                }
            }
            item {
                Text(
                    "Values are formulas: 5, \"text\", [1, 2, 3], {\"key\": 1}, point(540, 1200). Use the Variable step to change them while a macro runs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }

    editing?.let { e -> VarEditDialog(e, macro, onDismiss = { editing = null }) }
}

@Composable
private fun SectionHeader(title: String, sub: String, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalButton(onClick = onAdd) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Add")
        }
    }
}

@Composable
private fun Empty(t: String) {
    Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun VarRow(name: String, value: String, extra: String?, italic: Boolean = false, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(name, fontFamily = FontFamily.Monospace, fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal)
            Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (extra != null) Text(extra, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun VarEditDialog(e: VarEdit, macro: Macro?, onDismiss: () -> Unit) {
    val isGlobal = e is VarEdit.Global
    var name by remember { mutableStateOf(if (e is VarEdit.Local) e.name else (e as VarEdit.Global).name) }
    var src by remember { mutableStateOf(if (e is VarEdit.Local) e.init else (e as VarEdit.Global).source) }
    val existing = when (e) {
        is VarEdit.Local -> e.index >= 0
        is VarEdit.Global -> e.oldName != null
    }
    val fctx = remember(macro) { if (macro != null) formulaContext(macro) else FormulaContext(emptyList(), GlobalVars.values.value.keys.toList(), PreviewResolver(null)) }

    val nameOk = VarRef.isIdent(name)
    val clash = when (e) {
        is VarEdit.Local -> macro?.vars?.withIndex()?.any { it.value.name == name && it.index != e.index } == true
        is VarEdit.Global -> name != e.oldName && GlobalVars.values.value.containsKey(name)
    }
    val result: Pair<Value?, String?> = remember(src, fctx) {
        try { Expr.eval(src, fctx.resolver) to null } catch (x: ExprException) { null to x.message } catch (x: Exception) { null to x.message }
    }
    val syntax = remember(src) { Expr.syntaxError(src) }
    // Globals are stored as values, so they must evaluate now. Locals keep the formula and evaluate at run start.
    val canSave = nameOk && !clash && syntax == null && (!isGlobal || result.first != null)

    fun save() {
        when (e) {
            is VarEdit.Local -> {
                val m = macro ?: return
                val list = m.vars.toMutableList()
                if (e.index >= 0) list[e.index] = VarDecl(name, src.trim()) else list += VarDecl(name, src.trim())
                MacroStore.save(m.copy(vars = list))
            }
            is VarEdit.Global -> GlobalVars.rename(e.oldName ?: name, name, result.first!!)
        }
        onDismiss()
    }

    fun delete() {
        when (e) {
            is VarEdit.Local -> macro?.let { m -> MacroStore.save(m.copy(vars = m.vars.filterIndexed { i, _ -> i != e.index })) }
            is VarEdit.Global -> e.oldName?.let { GlobalVars.remove(it) }
        }
        onDismiss()
    }

    CompositionLocalProvider(LocalFormula provides fctx) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (existing) "Edit variable" else if (isGlobal) "New global variable" else "New local variable") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.filter { c -> c.isLetterOrDigit() || c == '_' } },
                        label = { Text("Name") },
                        prefix = { Text(if (isGlobal) "\$\$" else "\$") },
                        singleLine = true,
                        isError = name.isNotEmpty() && (!nameOk || clash),
                        supportingText = if (clash) ({ Text("Name already used") }) else if (name.isNotEmpty() && !nameOk) ({ Text("Letters, digits and _; can't start with a digit") }) else null,
                    )
                    DynField(if (isGlobal) "Value" else "Starting value", src) { src = it }
                    Text(
                        result.first?.let { "= ${it.literal()}  (${it.typeName})" } ?: (result.second ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (result.first != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = { TextButton(enabled = canSave, onClick = { save() }) { Text("Save") } },
            dismissButton = {
                Row {
                    if (existing) TextButton(onClick = { delete() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            },
        )
    }
}
