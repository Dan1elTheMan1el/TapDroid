package com.danielthemaniel.tapdroid.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.danielthemaniel.tapdroid.engine.RunLog

private fun kindColor(k: RunLog.Kind) = when (k) {
    RunLog.Kind.RUN -> Color(0xFF4FC3F7)
    RunLog.Kind.STEP -> Color(0xFFE3E6EA)
    RunLog.Kind.TOUCH -> Color(0xFF9CCC65)
    RunLog.Kind.WAIT -> Color(0xFFBA68C8)
    RunLog.Kind.CHECK -> Color(0xFFFFB74D)
    RunLog.Kind.INFO -> Color(0xFF90A4AE)
    RunLog.Kind.ERROR -> Color(0xFFEF5350)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(back: Screen) {
    val ctx = LocalContext.current
    val runs by RunLog.runs.collectAsState()
    val version by RunLog.version.collectAsState()
    var selectedId by remember { mutableStateOf<Int?>(null) }
    val run = runs.firstOrNull { it.id == selectedId } ?: runs.firstOrNull()
    val entries = remember(run, version) { run?.entries().orEmpty() }
    val listState = rememberLazyListState()
    val live = run != null && run.ended == null

    LaunchedEffect(entries.size, run?.id) {
        if (entries.isNotEmpty() && (live || listState.firstVisibleItemIndex == 0)) listState.scrollToItem(entries.size - 1)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Action log") },
            navigationIcon = { IconButton(onClick = { Nav.go(back) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (run != null) {
                    TextButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("TapDroid log", RunLog.format(run)))
                        Toast.makeText(ctx, "Log copied", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        ctx.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, RunLog.format(run)), "Share log",
                        ))
                    }) { Text("Share") }
                }
                TextButton(onClick = { RunLog.clear(); selectedId = null }) { Text("Clear") }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (runs.isEmpty()) {
                Text(
                    "No runs yet. Start a macro and its steps, taps, waits and screen checks show up here with timings.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                return@Column
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                runs.forEach { r ->
                    FilterChip(
                        selected = r.id == run?.id,
                        onClick = { selectedId = r.id },
                        label = { Text("#${r.id} ${r.macroName}" + if (r.ended == null) " (running)" else "") },
                    )
                }
            }
            if (run != null) Text(
                "On ${run.target}" + (run.ended?.let { "  |  $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LogEntries(entries, listState, Modifier.fillMaxSize())
        }
    }
}

/** The timed list of log entries (shared by the log screen and the Running page). */
@Composable
fun LogEntries(entries: List<RunLog.Entry>, listState: androidx.compose.foundation.lazy.LazyListState, modifier: Modifier = Modifier) {
    LazyColumn(state = listState, modifier = modifier, contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 32.dp)) {
        itemsIndexed(entries) { i, e ->
            val gap = if (i > 0) e.t - entries[i - 1].t else 0
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Column(Modifier.width(64.dp)) {
                    Text("%.2fs".format(e.t / 1000.0), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    if (gap > 0) Text("+${gap}ms", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    e.text,
                    color = kindColor(e.kind),
                    fontFamily = if (e.kind == RunLog.Kind.STEP) FontFamily.Default else FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
