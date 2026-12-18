package com.danielthemaniel.tapdroid.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.danielthemaniel.tapdroid.model.Macro
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.RunOn
import com.danielthemaniel.tapdroid.overlay.OverlayService
import com.danielthemaniel.tapdroid.shell.Shell
import com.danielthemaniel.tapdroid.vdisplay.VirtualScreen
import kotlinx.coroutines.launch

/** Editor row: where this macro's taps and screen checks go. */
@Composable
fun RunOnRow(macro: Macro) {
    val vd by VirtualScreen.info.collectAsState()
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Runs on", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 12.dp))
            ChipRow(RunOn.entries, macro.runOn, { it.label }) { MacroStore.save(macro.copy(runOn = it)) }
        }
        if (macro.runOn == RunOn.VIRTUAL) {
            Text(
                if (vd == null) "Start the virtual display from the home screen before running or picking points."
                else "Taps, gestures, keys, screen checks and Launch app go to the virtual display (${vd?.appLabel ?: "no app yet"}). Pick on screen uses its picture.",
                style = MaterialTheme.typography.bodySmall,
                color = if (vd == null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Home screen card to start, show, hide and stop the virtual display. */
@Composable
fun VirtualDisplayCard() {
    val ctx = LocalContext.current
    val vd by VirtualScreen.info.collectAsState()
    val mode by VirtualScreen.mode.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val prefs = remember { ctx.getSharedPreferences("vwindow", 0) }
    val scope = rememberCoroutineScope()
    val shell by Shell.state.collectAsState()
    var forceResizable by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(shell) {
        if (shell == Shell.State.READY) forceResizable = runCatching {
            Shell.require().exec("settings get global force_resizable_activities").trim() == "1"
        }.getOrNull()
    }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Virtual display", style = MaterialTheme.typography.titleSmall)
            val info = vd
            if (info == null) {
                Text(
                    "Run an app on a hidden second screen. Macros set to \"Virtual display\" tap it there while you keep using your phone.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = {
                    when {
                        Shell.state.value != Shell.State.READY -> Toast.makeText(ctx, "Connect Shizuku first", Toast.LENGTH_LONG).show()
                        !OverlayService.canDraw(ctx) -> Toast.makeText(ctx, "Allow \"Display over other apps\" first", Toast.LENGTH_LONG).show()
                        else -> picking = true
                    }
                }) { Text("Start with an app") }
            } else {
                Text(
                    "Running: ${info.appLabel ?: "no app"}  |  ${info.width}x${info.height}, display ${info.displayId}" +
                        if (mode == VirtualScreen.Mode.HIDDEN) "  |  hidden" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode != VirtualScreen.Mode.WINDOW) FilledTonalButton(onClick = { OverlayService.startVirtualShow(ctx) }) { Text("Show") }
                    else OutlinedButton(onClick = { VirtualScreen.mode.value = VirtualScreen.Mode.HIDDEN }) { Text("Hide") }
                    OutlinedButton(onClick = { picking = true }) { Text("Open app") }
                    OutlinedButton(onClick = { OverlayService.stopVirtual(ctx) }) { Text("Stop") }
                }
            }
            forceResizable?.let { on ->
                SwitchRow(
                    "Let every app open on it", on,
                    sub = "Android's \"force activities to be resizable\" developer option. Turn on if an app keeps opening on the main screen.",
                ) { v ->
                    scope.launch {
                        runCatching { Shell.require().exec("settings put global force_resizable_activities ${if (v) 1 else 0}") }
                        forceResizable = v
                    }
                }
            }
        }
    }

    if (picking) {
        AppPickDialog(
            lastPackage = prefs.getString("lastPkg", null),
            onDismiss = { picking = false },
        ) { pkg, restart ->
            picking = false
            prefs.edit().putString("lastPkg", pkg).apply()
            OverlayService.startVirtual(ctx, pkg, restart)
        }
    }
}

private data class LaunchApp(val label: String, val pkg: String)

@Composable
private fun AppPickDialog(lastPackage: String?, onDismiss: () -> Unit, onPick: (String, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { LaunchApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedWith(compareBy<LaunchApp> { it.pkg != lastPackage }.thenBy { it.label.lowercase() })
    }
    var q by remember { mutableStateOf("") }
    var restart by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxHeight(0.85f)) {
            Column(Modifier.padding(16.dp)) {
                Text("Open on the virtual display", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                TextField1("Search", q) { q = it }
                SwitchRow("Restart the app", restart, sub = "Closes it on the main screen first so it opens fresh in the virtual display") { restart = it }
                LazyColumn(Modifier.weight(1f)) {
                    items(apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }) { a ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(a.pkg, restart) }.padding(vertical = 10.dp)) {
                            Text(a.label + if (a.pkg == lastPackage) "  (last used)" else "", fontWeight = FontWeight.SemiBold)
                            Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
}
