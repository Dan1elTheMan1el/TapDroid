package com.danielthemaniel.tapdroid.model

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File

object MacroStore {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "type"; isLenient = true; coerceInputValues = true }

    private lateinit var dir: File
    lateinit var imageDir: File
        private set

    private val _macros = MutableStateFlow<List<Macro>>(emptyList())
    val macros: StateFlow<List<Macro>> = _macros

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "macros").apply { mkdirs() }
        imageDir = File(ctx.filesDir, "images").apply { mkdirs() }
        reload()
    }

    private fun reload() {
        _macros.value = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull {
            try { json.decodeFromString(Macro.serializer(), it.readText()) } catch (_: Exception) { null }
        }.sortedByDescending { it.updated }
    }

    fun get(id: String): Macro? = _macros.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(m: Macro) {
        val stamped = m.copy(updated = System.currentTimeMillis())
        File(dir, "${m.id}.json").writeText(json.encodeToString(Macro.serializer(), stamped))
        _macros.value = (_macros.value.filter { it.id != m.id } + stamped).sortedByDescending { it.updated }
    }

    @Synchronized
    fun delete(id: String) {
        val m = get(id) ?: return
        File(dir, "$id.json").delete()
        _macros.value = _macros.value.filter { it.id != id }
        val stillUsed = (_macros.value.flatMap { it.steps.allImageFiles() } + StepClipboard.steps.value.allImageFiles()).toSet()
        m.steps.allImageFiles().filter { it !in stillUsed }.forEach { File(imageDir, it).delete() }
    }

    fun duplicate(id: String) {
        val m = get(id) ?: return
        save(m.copy(id = newId(), name = m.name + " copy", steps = m.steps.map { it.cloneFresh() }))
    }

    fun imageFile(name: String) = File(imageDir, name)
}
