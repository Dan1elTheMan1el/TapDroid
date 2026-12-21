package com.danielthemaniel.tapdroid.ui

import android.annotation.SuppressLint
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.danielthemaniel.tapdroid.engine.MacroRunner
import com.danielthemaniel.tapdroid.engine.RunLog
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.overlay.OverlayService
import com.danielthemaniel.tapdroid.shell.Shell
import com.danielthemaniel.tapdroid.vdisplay.VirtualScreen

/** Second home page: the virtual display, what's running, controls and a live log. */
@Composable
fun RunningPage(modifier: Modifier) {
    val runs by RunLog.runs.collectAsState()
    val version by RunLog.version.collectAsState()
    val run = runs.firstOrNull()
    val entries = remember(run, version) { run?.entries().orEmpty() }
    val listState = rememberLazyListState()
    // Follow new entries unless the user scrolled up to read.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            val info = listState.layoutInfo
            follow = (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 2
        }
    }
    LaunchedEffect(entries.size, run?.id) {
        if (entries.isNotEmpty() && follow) listState.scrollToItem(entries.size - 1)
    }

    // The whole page scrolls; the log has its own fixed-height box that scrolls inside it.
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(0.dp))
        VirtualDisplayCard()
        RunControlsCard()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Live log", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (run != null) Text(
                "#${run.id} ${run.macroName}" + (run.ended?.let { "  |  $it" } ?: "  |  running"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(360.dp),
        ) {
            if (entries.isEmpty()) Text(
                "Steps, taps, waits and screen checks show up here as a macro runs.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(12.dp),
            ) else LogEntries(entries, listState, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Pick a macro and play, pause or stop it; mirrors the floating button. */
@Composable
private fun RunControlsCard() {
    val ctx = LocalContext.current
    val macros by MacroStore.macros.collectAsState()
    val active by OverlayService.activeMacro.collectAsState()
    val st by OverlayService.runState.collectAsState()
    val prefs = remember { ctx.getSharedPreferences("running", 0) }
    var chosen by remember { mutableStateOf(prefs.getString("macro", null)) }
    LaunchedEffect(active) { if (active != null) chosen = active }
    val macro = macros.firstOrNull { it.id == chosen } ?: macros.firstOrNull()
    val running = st as? MacroRunner.Status.Running
    val busy = running != null && active == macro?.id

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (macro == null) {
                Text("No macros yet. Make one on the Macros page.", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            DropdownRow("Macro", macros, macro, { it.name }) { m ->
                chosen = m.id
                prefs.edit().putString("macro", m.id).apply()
                // Re-point an existing floating button; doesn't start anything.
                if (active != null && active != m.id && OverlayService.runState.value !is MacroRunner.Status.Running) OverlayService.show(ctx, m.id)
            }
            val statusLine = when {
                running != null && active == macro.id -> (if (running.paused) "Paused: " else "") + running.label.ifBlank { "Running" }
                st is MacroRunner.Status.Ended && active == macro.id -> (st as MacroRunner.Status.Ended).message
                active == macro.id -> "Floating button ready" + if (VirtualScreen.isRunning) "  |  runs on the virtual display" else ""
                else -> if (VirtualScreen.isRunning) "Will run on the virtual display" else "Will run on the main screen"
            }
            Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    when {
                        busy -> OverlayService.playPause(ctx)
                        !OverlayService.canDraw(ctx) -> Toast.makeText(ctx, "Allow \"Display over other apps\" first", Toast.LENGTH_LONG).show()
                        macro.steps.isEmpty() -> Toast.makeText(ctx, "This macro has no steps", Toast.LENGTH_SHORT).show()
                        else -> {
                            if (Shell.state.value != Shell.State.READY) Toast.makeText(ctx, "Shizuku isn't connected", Toast.LENGTH_LONG).show()
                            OverlayService.run(ctx, macro.id)
                        }
                    }
                }) {
                    Icon(Icons.Default.PlayArrow, null)
                    Spacer(Modifier.width(4.dp))
                    Text(if (busy) (if (running!!.paused) "Resume" else "Pause") else "Run")
                }
                OutlinedButton(enabled = busy, onClick = { OverlayService.stopMacro(ctx) }) { Text("Stop") }
                Spacer(Modifier.weight(1f))
                if (active == macro.id) IconButton(onClick = { OverlayService.close(ctx) }) {
                    Icon(Icons.Default.Close, "Close floating button")
                }
            }
        }
    }
}

/**
 * Live, touchable picture of the virtual display inside the app, used while the floating window is hidden or
 * minimized (two pictures of the same screen would be pointless).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun VirtualPreview(info: VirtualScreen.Info, maxHeight: androidx.compose.ui.unit.Dp = 300.dp) {
    val ratio = info.width.toFloat() / info.height
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c ->
                SurfaceView(c).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) = VirtualScreen.setAppPreview(h)
                        override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = VirtualScreen.setAppPreview(h)
                        override fun surfaceDestroyed(h: SurfaceHolder) = VirtualScreen.setAppPreview(null, clearing = h)
                    })
                    setOnTouchListener { v, e ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        VirtualScreen.onWindowTouch(e, v.width, v.height); true
                    }
                }
            },
            modifier = Modifier
                .height(maxHeight)
                .aspectRatio(ratio)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black),
        )
    }
}
