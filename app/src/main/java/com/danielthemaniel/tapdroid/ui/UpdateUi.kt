package com.danielthemaniel.tapdroid.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.danielthemaniel.tapdroid.update.Installer
import com.danielthemaniel.tapdroid.update.UpdateChecker
import com.danielthemaniel.tapdroid.update.UpdateInfo
import kotlinx.coroutines.launch

/** Which update the dialog shows; set by the banner or the settings screen. */
private val dialogFor = mutableStateOf<UpdateInfo?>(null)

/** Home screen banner when a newer release exists (and the user hasn't dismissed that version). */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val state by UpdateChecker.state.collectAsState()
    val info = when (val s = state) {
        is UpdateChecker.State.Available -> s.info
        is UpdateChecker.State.Downloading -> s.info
        is UpdateChecker.State.Installing -> s.info
        is UpdateChecker.State.Failed -> s.info
        else -> null
    } ?: return
    var dismissed by remember(info.version) { mutableStateOf(UpdateChecker.dismissedVersion(ctx) == info.version) }
    if (dismissed && state is UpdateChecker.State.Available) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("TapDroid ${info.version} is available", style = MaterialTheme.typography.titleSmall)
                Text("You have ${UpdateChecker.currentVersion}", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { UpdateChecker.dismiss(ctx, info.version); dismissed = true }) { Text("Later") }
            FilledTonalButton(onClick = { dialogFor.value = info }) { Text("View") }
        }
    }
}

/** Settings section: auto-check toggle, current version, manual check. */
@Composable
fun UpdatesSection(auto: Boolean, onAuto: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by UpdateChecker.state.collectAsState()
    SwitchRow("Check for updates automatically", auto, sub = "At most twice a day, from GitHub releases") { onAuto(it) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text("Version ${UpdateChecker.currentVersion}")
            Text(
                when (val s = state) {
                    UpdateChecker.State.Idle -> "Not checked yet"
                    UpdateChecker.State.Checking -> "Checking..."
                    is UpdateChecker.State.UpToDate -> "Up to date"
                    is UpdateChecker.State.Available -> "${s.info.version} available"
                    is UpdateChecker.State.Downloading -> "Downloading ${(s.progress * 100).toInt()}%"
                    is UpdateChecker.State.Installing -> "Installing..."
                    is UpdateChecker.State.Failed -> s.message
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (state is UpdateChecker.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val available = (state as? UpdateChecker.State.Available)?.info
        if (available != null) Button(onClick = { dialogFor.value = available }) { Text("View") }
        else OutlinedButton(
            enabled = state !is UpdateChecker.State.Checking,
            onClick = { scope.launch { UpdateChecker.check(ctx, force = true) } },
        ) { Text("Check now") }
    }
    TextButton(onClick = {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.releasesPage)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }) { Text("All releases on GitHub") }
}

/** Release notes + download/install. Placed once at the app root. */
@Composable
fun UpdateDialogHost() {
    val info = dialogFor.value ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by UpdateChecker.state.collectAsState()
    val busy = state is UpdateChecker.State.Downloading || state is UpdateChecker.State.Installing
    @Suppress("UNUSED_VARIABLE") val tick = resumeTick.intValue
    val canInstall = Installer.canInstall(ctx)

    AlertDialog(
        onDismissRequest = { if (!busy) dialogFor.value = null },
        title = { Text("TapDroid ${info.version}") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Installed: ${UpdateChecker.currentVersion}", style = MaterialTheme.typography.bodySmall)
                Text(info.notes.ifBlank { "No release notes." })
                when (val s = state) {
                    is UpdateChecker.State.Downloading -> {
                        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                        Text("Downloading ${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    }
                    is UpdateChecker.State.Installing -> Text("Waiting for the installer...", style = MaterialTheme.typography.bodySmall)
                    is UpdateChecker.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> {}
                }
                if (!canInstall) {
                    Text(
                        "TapDroid needs permission to install apps to update itself.",
                        color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            if (!canInstall) TextButton(onClick = { Installer.openInstallPermissionSettings(ctx) }) { Text("Allow installs") }
            else TextButton(
                enabled = !busy,
                onClick = { scope.launch { UpdateChecker.downloadAndInstall(ctx.applicationContext, info) } },
            ) { Text(if (info.apkSize > 0) "Download & install (${info.apkSize / 1_000_000} MB)" else "Download & install") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open on GitHub") }
                if (!busy) TextButton(onClick = { dialogFor.value = null }) { Text("Close") }
            }
        },
    )
}
