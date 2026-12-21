package com.danielthemaniel.tapdroid.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.danielthemaniel.tapdroid.model.BlockSpec
import com.danielthemaniel.tapdroid.model.Macro
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.countAll
import com.danielthemaniel.tapdroid.overlay.OverlayService
import com.danielthemaniel.tapdroid.shell.Shell

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val macros by MacroStore.macros.collectAsState()
    var renaming by remember { mutableStateOf<Macro?>(null) }
    var deleting by remember { mutableStateOf<Macro?>(null) }
    val blocks by MacroStore.blocks.collectAsState()
    val showBlocks by Nav.showBlocks.collectAsState()
    val tab by Nav.tab.collectAsState()
    val runState by OverlayService.runState.collectAsState()

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == HomeTab.MACROS,
                    onClick = { Nav.tab.value = HomeTab.MACROS },
                    icon = { Icon(Icons.Default.List, null) },
                    label = { Text("Macros") },
                )
                NavigationBarItem(
                    selected = tab == HomeTab.RUNNING,
                    onClick = { Nav.tab.value = HomeTab.RUNNING },
                    icon = {
                        BadgedBox(badge = { if (runState is com.danielthemaniel.tapdroid.engine.MacroRunner.Status.Running) Badge() }) {
                            Icon(Icons.Default.PlayArrow, null)
                        }
                    },
                    label = { Text("Running") },
                )
            }
        },
        topBar = {
            TopAppBar(
                title = { Text(if (tab == HomeTab.MACROS) "TapDroid" else "Running") },
                actions = {
                    if (tab == HomeTab.RUNNING) TextButton(onClick = { Nav.go(Screen.Log(null)) }) { Text("Full log") }
                    IconButton(onClick = { Nav.go(Screen.Variables(null)) }) { Text("\$\$", style = MaterialTheme.typography.titleMedium) }
                    IconButton(onClick = { Nav.go(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
                    TransferMenu()
                },
            )
        },
        floatingActionButton = {
            if (tab == HomeTab.MACROS) ExtendedFloatingActionButton(
                onClick = {
                    val m = if (showBlocks) Macro(name = "Block ${blocks.size + 1}", block = BlockSpec())
                    else Macro(name = "Macro ${macros.size + 1}")
                    MacroStore.save(m)
                    Nav.openEditor(m.id)
                },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(if (showBlocks) "New block" else "New macro") },
            )
        },
    ) { pad ->
        if (tab == HomeTab.RUNNING) {
            RunningPage(Modifier.fillMaxSize().padding(pad))
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { UpdateBanner() }
            item { StatusCard() }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(
                        selected = !showBlocks, onClick = { Nav.showBlocks.value = false },
                        label = { Text("Macros (${macros.size})") },
                    )
                    androidx.compose.material3.FilterChip(
                        selected = showBlocks, onClick = { Nav.showBlocks.value = true },
                        label = { Text("Action blocks (${blocks.size})") },
                    )
                }
            }
            if (showBlocks) {
                if (blocks.isEmpty()) item {
                    Text(
                        "Action blocks are reusable sets of steps with their own inputs, outputs and variables. " +
                            "Make one here, then add it to any macro from the Action blocks section of Add step.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
                items(blocks, key = { it.id }) { b ->
                    BlockCard(b, onRename = { renaming = b }, onDelete = { deleting = b })
                }
            } else {
                if (macros.isEmpty()) item {
                    Text(
                        "No macros yet. Create one, add steps, then press play to get the floating button.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
                items(macros, key = { it.id }) { m ->
                    MacroCard(m, onRename = { renaming = m }, onDelete = { deleting = m })
                }
            }
        }
    }

    renaming?.let { m ->
        var name by remember(m.id) { mutableStateOf(m.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(if (m.isBlock) "Rename block" else "Rename macro") },
            text = { TextField1("Name", name) { name = it } },
            confirmButton = { TextButton(onClick = { MacroStore.save(m.copy(name = name.ifBlank { m.name })); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${m.name}\"?") },
            text = {
                val users = remember(m.id) { MacroStore.usersOf(m.id) }
                Text(
                    if (m.isBlock && users.isNotEmpty())
                        "Used by ${users.joinToString { "\"${it.name}\"" }}. Their Run block steps will stop with an error until you pick another block."
                    else "This removes the ${if (m.isBlock) "block" else "macro"} and its captured images."
                )
            },
            confirmButton = { TextButton(onClick = { MacroStore.delete(m.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MacroCard(m: Macro, onRename: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val active by OverlayService.activeMacro.collectAsState()
    var menu by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().clickable { Nav.openEditor(m.id) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.titleMedium)
                val n = m.steps.countAll()
                Text(
                    (if (n == 1) "1 step" else "$n steps") + if (active == m.id) "  |  button active" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active == m.id) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (active == m.id) {
                IconButton(onClick = { OverlayService.close(ctx) }) { Icon(Icons.Default.Close, "Close floating button") }
            } else {
                IconButton(onClick = { launchButton(ctx, m) }) { Icon(Icons.Default.PlayArrow, "Show floating button") }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; MacroStore.duplicate(m.id) })
                    DropdownMenuItem(text = { Text("Export") }, onClick = { menu = false; TransferUi.exportPreselect.value = setOf(m.id) })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

fun launchButton(ctx: android.content.Context, m: Macro) {
    if (!OverlayService.canDraw(ctx)) {
        Toast.makeText(ctx, "Allow \"Display over other apps\" first", Toast.LENGTH_LONG).show()
        ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        return
    }
    if (Shell.state.value != Shell.State.READY) {
        Toast.makeText(ctx, "Shizuku isn't connected yet; the macro won't be able to tap", Toast.LENGTH_LONG).show()
    }
    OverlayService.show(ctx, m.id)
    Toast.makeText(ctx, "Floating button ready. Tap it to run \"${m.name}\"", Toast.LENGTH_SHORT).show()
}

@Composable
private fun StatusCard() {
    val ctx = LocalContext.current
    val shell by Shell.state.collectAsState()
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick.intValue
    val overlayOk = OverlayService.canDraw(ctx)
    val notifOk = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    var notifTick by remember { mutableStateOf(0) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifTick++ }
    @Suppress("UNUSED_EXPRESSION") notifTick

    if (shell == Shell.State.READY && overlayOk && notifOk) return

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Setup", style = MaterialTheme.typography.titleSmall)
            StatusRow(
                ok = shell == Shell.State.READY,
                title = "Shizuku",
                detail = when (shell) {
                    Shell.State.NOT_RUNNING -> "Not running. Start Shizuku, then come back."
                    Shell.State.NO_PERMISSION -> "Running, needs permission"
                    Shell.State.CONNECTING -> "Connecting"
                    Shell.State.READY -> "Connected"
                },
                action = when (shell) {
                    Shell.State.NO_PERMISSION -> "Grant" to { Shell.requestPermission() }
                    Shell.State.NOT_RUNNING -> "Retry" to { Shell.refresh() }
                    else -> null
                },
            )
            StatusRow(
                ok = overlayOk, title = "Display over other apps", detail = if (overlayOk) "Allowed" else "Needed for the floating button",
                action = if (overlayOk) null else "Allow" to {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                },
            )
            StatusRow(
                ok = notifOk, title = "Notifications", detail = if (notifOk) "Allowed" else "Needed for capture prompts",
                action = if (notifOk) null else "Allow" to {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
            )
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, title: String, detail: String, action: Pair<String, () -> Unit>?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (ok) Color(0xFF66BB6A) else Color(0xFFFFB74D)))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null) FilledTonalButton(onClick = action.second) { Text(action.first) }
    }
}
