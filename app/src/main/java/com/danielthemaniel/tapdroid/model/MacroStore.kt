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

    private val _all = MutableStateFlow<List<Macro>>(emptyList())
    /** Macros and action blocks. */
    val all: StateFlow<List<Macro>> = _all
    private val _macros = MutableStateFlow<List<Macro>>(emptyList())
    /** Macros only (no action blocks). */
    val macros: StateFlow<List<Macro>> = _macros
    private val _blocks = MutableStateFlow<List<Macro>>(emptyList())
    val blocks: StateFlow<List<Macro>> = _blocks

    private fun publish(list: List<Macro>) {
        _all.value = list
        _macros.value = list.filter { !it.isBlock }
        _blocks.value = list.filter { it.isBlock }.sortedBy { it.name.lowercase() }
    }

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "macros").apply { mkdirs() }
        imageDir = File(ctx.filesDir, "images").apply { mkdirs() }
        reload()
    }

    private fun reload() {
        publish(dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull {
            try { json.decodeFromString(Macro.serializer(), it.readText()) } catch (_: Exception) { null }
        }.sortedByDescending { it.updated })
    }

    fun get(id: String): Macro? = _all.value.firstOrNull { it.id == id }

    /** Macros and blocks that run block [id] directly. */
    fun usersOf(id: String): List<Macro> = _all.value.filter { it.id != id && id in it.steps.blockIds() }

    /** [ids] plus every block they run, directly or through other blocks. */
    fun withBlocks(ids: Set<String>): Set<String> {
        val out = LinkedHashSet(ids)
        var frontier = ids.toList()
        while (frontier.isNotEmpty()) {
            val next = frontier.flatMap { get(it)?.steps?.blockIds().orEmpty() }.filter { get(it) != null && out.add(it) }
            frontier = next
        }
        return out
    }

    @Synchronized
    fun save(m: Macro) {
        val stamped = m.copy(updated = System.currentTimeMillis())
        File(dir, "${m.id}.json").writeText(json.encodeToString(Macro.serializer(), stamped))
        publish((_all.value.filter { it.id != m.id } + stamped).sortedByDescending { it.updated })
    }

    @Synchronized
    fun delete(id: String) {
        val m = get(id) ?: return
        File(dir, "$id.json").delete()
        publish(_all.value.filter { it.id != id })
        val stillUsed = (_all.value.flatMap { it.steps.allImageFiles() } + StepClipboard.steps.value.allImageFiles()).toSet()
        m.steps.allImageFiles().filter { it !in stillUsed }.forEach { File(imageDir, it).delete() }
    }

    fun duplicate(id: String) {
        val m = get(id) ?: return
        save(m.copy(id = newId(), name = m.name + " copy", steps = m.steps.map { it.cloneFresh() }))
    }

    fun imageFile(name: String) = File(imageDir, name)
}
