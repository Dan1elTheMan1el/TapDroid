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
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.danielthemaniel.tapdroid.overlay.OverlayService
import com.danielthemaniel.tapdroid.shell.Shell
import com.danielthemaniel.tapdroid.vdisplay.VirtualScreen
import kotlinx.coroutines.launch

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
                    "Run an app on a hidden second screen. While it's running (shown, minimized or hidden), macros run in it, so you can keep using your phone.",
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
                        when (mode) { VirtualScreen.Mode.HIDDEN -> "  |  hidden"; VirtualScreen.Mode.BUBBLE -> "  |  minimized"; else -> "" },
                    style = MaterialTheme.typography.bodySmall,
                )
                // While the floating window is hidden or minimized, the picture lives here instead.
                if (mode != VirtualScreen.Mode.WINDOW) {
                    var showPreview by remember { mutableStateOf(prefs.getBoolean("appPreview", true)) }
                    if (showPreview) VirtualPreview(info, 240.dp)
                    TextButton(
                        onClick = { showPreview = !showPreview; prefs.edit().putBoolean("appPreview", showPreview).apply() },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text(if (showPreview) "Hide preview" else "Show live preview") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode != VirtualScreen.Mode.WINDOW) FilledTonalButton(onClick = { OverlayService.startVirtualShow(ctx) }) { Text("Float") }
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
    var restart by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxHeight(0.85f)) {
            Column(Modifier.padding(16.dp)) {
                Text("Open on the virtual display", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                TextField1("Search", q) { q = it }
                SwitchRow("Restart the app", restart, sub = "Closes it on the main screen first so it opens fresh in the virtual display") { restart = it }
                LazyColumn(Modifier.weight(1f)) {
                    items(apps.filter { q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true) }, key = { it.pkg }) { a ->
                        val icon = remember(a.pkg) {
                            runCatching { ctx.packageManager.getApplicationIcon(a.pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(a.pkg, restart) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (icon != null) Image(icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.label + if (a.pkg == lastPackage) "  (last used)" else "", fontWeight = FontWeight.SemiBold)
                                Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
            }
        }
    }
}
