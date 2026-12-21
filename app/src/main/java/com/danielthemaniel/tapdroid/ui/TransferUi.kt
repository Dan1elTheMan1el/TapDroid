package com.danielthemaniel.tapdroid.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.danielthemaniel.tapdroid.expr.GlobalVars
import com.danielthemaniel.tapdroid.io.APP_NAME
import com.danielthemaniel.tapdroid.io.MacroTransfer
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.countAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Set to a macro id list to open the export dialog with those preselected. */
object TransferUi {
    val exportPreselect = mutableStateOf<Set<String>?>(null)
}

/** Top-bar overflow with Import / Export, plus the dialogs and file pickers behind them. */
@Composable
fun TransferMenu() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<MacroTransfer.Preview?>(null) }
    var pendingExport by remember { mutableStateOf<Pair<Set<String>, Boolean>?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val job = pendingExport
        pendingExport = null
        if (uri == null || job == null) return@rememberLauncherForActivityResult
        scope.launch {
            val msg = try {
                // Blocks the chosen macros run come along, so the export works on its own.
                val wanted = MacroStore.withBlocks(job.first)
                val macros = MacroStore.all.value.filter { it.id in wanted }
                withContext(Dispatchers.IO) { MacroTransfer.export(ctx, uri, macros, job.second) }
                val nb = macros.count { it.isBlock }
                val nm = macros.size - nb
                "Exported " + listOfNotNull(
                    if (nm > 0) "$nm macro${if (nm == 1) "" else "s"}" else null,
                    if (nb > 0) "$nb block${if (nb == 1) "" else "s"}" else null,
                ).joinToString(" and ")
            } catch (e: Exception) { "Export failed: ${e.message}" }
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                preview = withContext(Dispatchers.IO) { MacroTransfer.read(ctx, uri) }
            } catch (e: Exception) {
                Toast.makeText(ctx, "Can't import: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Action log") }, onClick = { menu = false; Nav.go(Screen.Log(null)) })
            DropdownMenuItem(text = { Text("Import macros") }, onClick = {
                menu = false
                importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
            })
            DropdownMenuItem(text = { Text("Export macros") }, onClick = {
                menu = false
                TransferUi.exportPreselect.value = MacroStore.all.value.map { it.id }.toSet()
            })
        }
    }

    TransferUi.exportPreselect.value?.let { pre ->
        ExportDialog(pre, onDismiss = { TransferUi.exportPreselect.value = null }) { ids, globals ->
            TransferUi.exportPreselect.value = null
            pendingExport = ids to globals
            val one = if (ids.size == 1) MacroStore.get(ids.first())?.name else null
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val base = one?.replace(Regex("[^A-Za-z0-9 _.-]"), "")?.trim()?.ifBlank { null } ?: "$APP_NAME macros $date"
            exportLauncher.launch("$base.zip")
        }
    }

    preview?.let { p ->
        ImportDialog(p, onDismiss = { preview = null }) { ids, globals, overwrite ->
            preview = null
            scope.launch {
                val msg = try {
                    val r = withContext(Dispatchers.IO) { MacroTransfer.import(p, ids, globals, overwrite) }
                    buildString {
                        append("Imported ${r.macros} macro${if (r.macros == 1) "" else "s"}")
                        if (r.globals > 0) append(", ${r.globals} global variable${if (r.globals == 1) "" else "s"}")
                        if (r.renamed > 0) append(" (${r.renamed} renamed to avoid duplicate names)")
                    }
                } catch (e: Exception) { "Import failed: ${e.message}" }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
private fun CheckRow(checked: Boolean, title: String, sub: String?, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Column(Modifier.weight(1f)) {
            Text(title)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ExportDialog(preselected: Set<String>, onDismiss: () -> Unit, onExport: (Set<String>, Boolean) -> Unit) {
    val macros by MacroStore.all.collectAsState()
    val globalCount = GlobalVars.values.collectAsState().value.size
    var sel by remember { mutableStateOf(preselected) }
    var globals by remember { mutableStateOf(globalCount > 0 && preselected.size > 1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export macros") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${sel.size} of ${macros.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { sel = if (sel.size == macros.size) emptySet() else macros.map { it.id }.toSet() }) {
                        Text(if (sel.size == macros.size) "None" else "All")
                    }
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(macros, key = { it.id }) { m ->
                        CheckRow(m.id in sel, m.name, (if (m.isBlock) "Action block, " else "") + "${m.steps.countAll()} steps") { c -> sel = if (c) sel + m.id else sel - m.id }
                    }
                }
                val extra = MacroStore.withBlocks(sel).size - sel.size
                if (extra > 0) Text("Plus $extra action block${if (extra == 1) "" else "s"} the chosen macros use.", style = MaterialTheme.typography.bodySmall)
                if (globalCount > 0) CheckRow(globals, "Include global variables", "$globalCount shared \$\$ variables") { globals = it }
                Text("Saved as a .zip with any captured images. Import it in TapDroid or Tapline.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = sel.isNotEmpty(), onClick = { onExport(sel, globals) }) { Text("Export") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ImportDialog(p: MacroTransfer.Preview, onDismiss: () -> Unit, onImport: (Set<String>, Boolean, Boolean) -> Unit) {
    val all = p.bundle.macros
    val existingNames = MacroStore.all.value.map { it.name }.toSet()
    var sel by remember { mutableStateOf(all.map { it.id }.toSet()) }
    var globals by remember { mutableStateOf(p.bundle.globals.isNotEmpty()) }
    var overwrite by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import macros") },
        text = {
            Column {
                Text(
                    "From ${p.bundle.app.ifBlank { "an export" }} ${p.bundle.appVersion}".trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(all, key = { it.id }) { m ->
                        CheckRow(
                            m.id in sel, m.name,
                            (if (m.isBlock) "Action block, " else "") + "${m.steps.countAll()} steps" + if (m.name in existingNames) "; you already have one with this name, it'll be added as \"${m.name} (imported)\"" else "",
                        ) { c -> sel = if (c) sel + m.id else sel - m.id }
                    }
                }
                if (p.bundle.globals.isNotEmpty()) {
                    CheckRow(globals, "Import global variables", "${p.bundle.globals.size}: " + p.bundle.globals.keys.take(6).joinToString { "\$\$$it" }) { globals = it }
                    if (globals) CheckRow(overwrite, "Replace globals that already exist", "Off: keep your current values") { overwrite = it }
                }
                Text("Nothing you already have is changed or deleted.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = sel.isNotEmpty() || globals, onClick = { onImport(sel, globals, overwrite) }) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
