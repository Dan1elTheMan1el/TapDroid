package com.danielthemaniel.tapdroid.model

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** Copied steps (with their children). Kept on disk so it works across macros and restarts. */
object StepClipboard {
    private var file: File? = null
    private val ser = ListSerializer(Step.serializer())
    private val _steps = MutableStateFlow<List<Step>>(emptyList())
    val steps: StateFlow<List<Step>> = _steps

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "step_clipboard.json")
        file = f
        if (f.exists()) _steps.value = try { MacroStore.json.decodeFromString(ser, f.readText()) } catch (_: Exception) { emptyList() }
    }

    fun copy(s: List<Step>) {
        _steps.value = s
        try { file?.writeText(MacroStore.json.encodeToString(ser, s)) } catch (_: Exception) {}
    }

    fun count(): Int = _steps.value.countAll()
}
