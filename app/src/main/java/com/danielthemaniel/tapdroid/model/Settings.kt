package com.danielthemaniel.tapdroid.model

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ButtonAction(val label: String) {
    NONE("Nothing"),
    PLAY_PAUSE("Play / pause"),
    STOP("Stop macro"),
    RESTART("Restart macro"),
    OPEN_APP("Open TapDroid"),
    CLOSE("Close button"),
}

data class AppSettings(
    val buttonSizeDp: Int = 56,
    val buttonOpacity: Float = 0.85f,
    val showLabel: Boolean = true,
    val tapAction: ButtonAction = ButtonAction.PLAY_PAUSE,
    val doubleTapAction: ButtonAction = ButtonAction.NONE,
    val longPressAction: ButtonAction = ButtonAction.STOP,
    val hideDuringCapture: Boolean = false,
    val matchScale: Float = 0.5f,
    val captureDelayMs: Int = 700,
    val vibrateOnStop: Boolean = true,
    val autoUpdateCheck: Boolean = true,
    /** Pause after an image/text match on the virtual display, where checks are far faster than screenshots. */
    val virtualSettleMs: Int = 200,
    /** Window opacity in ghost mode (max 0.8: Android blocks touches through more opaque overlays). */
    val ghostOpacity: Float = 0.4f,
    /** The window's hide button minimizes it to a small bubble (true) or hides it completely (false). */
    val hideToBubble: Boolean = true,
)

object Settings {
    private lateinit var prefs: SharedPreferences
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state
    val value get() = _state.value

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val d = AppSettings()
        _state.value = AppSettings(
            buttonSizeDp = prefs.getInt("size", d.buttonSizeDp),
            buttonOpacity = prefs.getFloat("opacity", d.buttonOpacity),
            showLabel = prefs.getBoolean("label", d.showLabel),
            tapAction = action("tap", d.tapAction),
            doubleTapAction = action("double", d.doubleTapAction),
            longPressAction = action("long", d.longPressAction),
            hideDuringCapture = prefs.getBoolean("hideCap", d.hideDuringCapture),
            matchScale = prefs.getFloat("scale", d.matchScale),
            captureDelayMs = prefs.getInt("capDelay", d.captureDelayMs),
            vibrateOnStop = prefs.getBoolean("vibStop", d.vibrateOnStop),
            autoUpdateCheck = prefs.getBoolean("autoUpdate", d.autoUpdateCheck),
            virtualSettleMs = prefs.getInt("vSettle", d.virtualSettleMs),
            ghostOpacity = prefs.getFloat("ghostAlpha", d.ghostOpacity),
            hideToBubble = prefs.getBoolean("hideBubble", d.hideToBubble),
        )
    }

    private fun action(k: String, def: ButtonAction) =
        prefs.getString(k, null)?.let { runCatching { ButtonAction.valueOf(it) }.getOrNull() } ?: def

    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_state.value)
        _state.value = s
        prefs.edit()
            .putInt("size", s.buttonSizeDp)
            .putFloat("opacity", s.buttonOpacity)
            .putBoolean("label", s.showLabel)
            .putString("tap", s.tapAction.name)
            .putString("double", s.doubleTapAction.name)
            .putString("long", s.longPressAction.name)
            .putBoolean("hideCap", s.hideDuringCapture)
            .putFloat("scale", s.matchScale)
            .putInt("capDelay", s.captureDelayMs)
            .putBoolean("vibStop", s.vibrateOnStop)
            .putBoolean("autoUpdate", s.autoUpdateCheck)
            .putInt("vSettle", s.virtualSettleMs)
            .putFloat("ghostAlpha", s.ghostOpacity)
            .putBoolean("hideBubble", s.hideToBubble)
            .apply()
    }

    // Floating button position
    fun buttonPos(): Pair<Int, Int> = prefs.getInt("bx", 40) to prefs.getInt("by", 400)
    fun saveButtonPos(x: Int, y: Int) = prefs.edit().putInt("bx", x).putInt("by", y).apply()
}
