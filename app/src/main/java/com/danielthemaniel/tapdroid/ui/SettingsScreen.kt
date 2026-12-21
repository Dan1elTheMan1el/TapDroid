package com.danielthemaniel.tapdroid.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.danielthemaniel.tapdroid.model.ButtonAction
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.overlay.OverlayService
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val s by Settings.state.collectAsState()
    val active by OverlayService.activeMacro.collectAsState()

    fun set(f: (com.danielthemaniel.tapdroid.model.AppSettings) -> com.danielthemaniel.tapdroid.model.AppSettings) {
        Settings.update(f)
        // refresh the live button if it's showing
        active?.let { OverlayService.show(ctx, it) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = { IconButton(onClick = { Nav.go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            SectionLabel("Floating button")
            SliderRow("Size", s.buttonSizeDp.toFloat(), 36f..96f, format = { "${it.roundToInt()} dp" }) { v ->
                set { it.copy(buttonSizeDp = v.roundToInt()) }
            }
            SliderRow("Opacity", s.buttonOpacity, 0.2f..1f, format = { "${(it * 100).roundToInt()}%" }) { v ->
                set { it.copy(buttonOpacity = v) }
            }
            SwitchRow("Show current step next to the button", s.showLabel) { v -> set { it.copy(showLabel = v) } }
            DropdownRow("Tap", ButtonAction.entries, s.tapAction, { it.label }) { v -> set { it.copy(tapAction = v) } }
            DropdownRow("Double tap", ButtonAction.entries, s.doubleTapAction, { it.label }) { v -> set { it.copy(doubleTapAction = v) } }
            DropdownRow("Long press", ButtonAction.entries, s.longPressAction, { it.label }) { v -> set { it.copy(longPressAction = v) } }
            SwitchRow("Vibrate when a macro ends", s.vibrateOnStop) { v -> set { it.copy(vibrateOnStop = v) } }
            SwitchRow(
                "Hide button while scanning the screen", s.hideDuringCapture,
                sub = "Keeps it out of image/text searches; adds a short flicker",
            ) { v -> set { it.copy(hideDuringCapture = v) } }

            SectionLabel("Detection")
            SliderRow("Image search scale", s.matchScale, 0.25f..1f, format = { "${(it * 100).roundToInt()}%" }) { v ->
                set { it.copy(matchScale = (v * 20).roundToInt() / 20f) }
            }
            Text(
                "Lower is faster; 100% is most precise.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SliderRow("Delay before capture", s.captureDelayMs.toFloat(), 200f..2000f, format = { "${it.roundToInt()} ms" }) { v ->
                set { it.copy(captureDelayMs = (v / 50).roundToInt() * 50) }
            }
            Text(
                "Time after tapping the capture notification, so the shade can close.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SectionLabel("Virtual display")
            Text("Window hide button (yellow)", modifier = Modifier.padding(top = 8.dp))
            ChipRow(listOf(true, false), s.hideToBubble, { if (it) "Minimize to bubble" else "Hide completely" }) { v ->
                set { it.copy(hideToBubble = v) }
            }
            Text(
                "Either way the app keeps running and macros keep running in it. Bring a hidden window back from TapDroid or the notification.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SliderRow("Pause after a screen match", s.virtualSettleMs.toFloat(), 0f..1000f, format = { "${it.roundToInt()} ms" }) { v ->
                set { it.copy(virtualSettleMs = (v / 25).roundToInt() * 25) }
            }
            Text(
                "Image and text checks on the virtual display are about 10x faster than main-screen screenshots, so macros can tap buttons " +
                    "that are still animating in. This pause after each match keeps them behaving like on the main screen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SliderRow("Ghost mode opacity", s.ghostOpacity, 0.1f..0.8f, format = { "${(it * 100).roundToInt()}%" }) { v ->
                set { it.copy(ghostOpacity = (v * 20).roundToInt() / 20f) }
            }
            Text(
                "The ghost button in the window header makes it see-through and lets taps reach the app underneath. " +
                    "Android only allows that up to 80% opacity.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SectionLabel("Updates")
            UpdatesSection(s.autoUpdateCheck) { v -> set { it.copy(autoUpdateCheck = v) } }
            Spacer(Modifier.height(32.dp))
        }
    }
}
