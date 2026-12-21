package com.danielthemaniel.tapdroid.io

import android.content.Context
import android.net.Uri
import com.danielthemaniel.tapdroid.BuildConfig
import com.danielthemaniel.tapdroid.expr.EmptyResolver
import com.danielthemaniel.tapdroid.expr.Expr
import com.danielthemaniel.tapdroid.expr.GlobalVars
import com.danielthemaniel.tapdroid.model.Macro
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.allImageFiles
import com.danielthemaniel.tapdroid.model.newId
import com.danielthemaniel.tapdroid.model.updateStep
import com.danielthemaniel.tapdroid.model.walk
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Macro export/import as a zip: macros.json (macros + optional globals) and images/<file>.png.
 * The same format is used by Tapline (0.5.2+) and TapDroid, so macros move between them.
 */
const val APP_NAME = "TapDroid"

object MacroTransfer {
    const val FORMAT = 1
    private const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
    private val imageName = Regex("[A-Za-z0-9_.-]+\\.png")

    @Serializable
    data class Bundle(
        val format: Int = FORMAT,
        val app: String = "",
        val appVersion: String = "",
        val exportedAt: Long = 0,
        val macros: List<Macro> = emptyList(),
        /** Global variables as formula source (literals). */
        val globals: Map<String, String> = emptyMap(),
    )

    class Preview(val bundle: Bundle, val images: Map<String, ByteArray>)

    data class Result(val macros: Int, val globals: Int, val images: Int, val renamed: Int)

    fun export(ctx: Context, uri: Uri, macros: List<Macro>, includeGlobals: Boolean) {
        val bundle = Bundle(
            app = APP_NAME,
            appVersion = BuildConfig.VERSION_NAME,
            exportedAt = System.currentTimeMillis(),
            macros = macros,
            globals = if (includeGlobals) GlobalVars.values.value.mapValues { it.value.literal() } else emptyMap(),
        )
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalStateException("Can't write to that location")
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("macros.json"))
            zip.write(MacroStore.json.encodeToString(Bundle.serializer(), bundle).toByteArray())
            zip.closeEntry()
            for (name in macros.flatMap { it.steps.allImageFiles() }.distinct()) {
                val f = MacroStore.imageFile(name)
                if (!f.exists()) continue
                zip.putNextEntry(ZipEntry("images/$name"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun read(ctx: Context, uri: Uri): Preview {
        var bundle: Bundle? = null
        val images = HashMap<String, ByteArray>()
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Can't open that file")
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = readCapped(zip)
                when {
                    e.name == "macros.json" -> bundle = MacroStore.json.decodeFromString(Bundle.serializer(), bytes.decodeToString())
                    e.name.startsWith("images/") -> {
                        val n = e.name.removePrefix("images/")
                        if (imageName.matches(n)) images[n] = bytes
                    }
                }
            }
        }
        val b = bundle ?: throw IllegalStateException("Not a TapDroid / Tapline export (no macros.json)")
        if (b.format > FORMAT) throw IllegalStateException("Made by a newer app version (format ${b.format}); update first")
        return Preview(b, images)
    }

    private fun readCapped(zip: ZipInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_IMAGE_BYTES) throw IllegalStateException("File inside the export is too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Adds the chosen macros. Nothing existing is overwritten: a macro whose id is taken gets a new id,
     * and a clashing name gets " (imported)". Images are copied, renamed if a different file has that name.
     */
    fun import(p: Preview, macroIds: Set<String>, importGlobals: Boolean, overwriteGlobals: Boolean): Result {
        val existing = MacroStore.all.value
        val names = existing.map { it.name }.toMutableSet()
        val ids = existing.map { it.id }.toMutableSet()
        val chosen = p.bundle.macros.filter { it.id in macroIds }

        // Images: keep the name unless a different file already uses it.
        val rename = HashMap<String, String>()
        var imageCount = 0
        for (name in chosen.flatMap { it.steps.allImageFiles() }.distinct()) {
            val bytes = p.images[name] ?: continue
            var target = MacroStore.imageFile(name)
            if (target.exists() && !target.readBytes().contentEquals(bytes)) {
                val n = "img_${newId()}.png"
                rename[name] = n
                target = MacroStore.imageFile(n)
            }
            if (!target.exists()) { target.writeBytes(bytes); imageCount++ }
        }

        // New ids first, so Run block steps can be pointed at the imported copies of their blocks.
        val idMap = HashMap<String, String>()
        for (m in chosen) {
            val id = if (m.id in ids) newId() else m.id
            idMap[m.id] = id
            ids += id
        }
        var renamed = 0
        for (m in chosen) {
            var src = MacroStore.json.encodeToString(Macro.serializer(), m)
            for ((old, new) in rename) src = src.replace("\"$old\"", "\"$new\"")
            var copy = MacroStore.json.decodeFromString(Macro.serializer(), src)
            copy = copy.copy(id = idMap.getValue(m.id), steps = copy.steps.remapBlocks(idMap))
            if (copy.name in names) { copy = copy.copy(name = copy.name + " (imported)"); renamed++ }
            names += copy.name
            MacroStore.save(copy)
        }

        var globalCount = 0
        if (importGlobals) {
            for ((k, src) in p.bundle.globals) {
                if (!overwriteGlobals && GlobalVars.get(k) != null) continue
                val v = try { Expr.eval(src, EmptyResolver) } catch (_: Exception) { continue }
                GlobalVars.set(k, v)
                globalCount++
            }
        }
        return Result(chosen.size, globalCount, imageCount, renamed)
    }
}

/** Points Run block steps at new block ids (inside containers too). */
internal fun List<com.danielthemaniel.tapdroid.model.Step>.remapBlocks(idMap: Map<String, String>): List<com.danielthemaniel.tapdroid.model.Step> {
    var out = this
    for (s in walk().filterIsInstance<com.danielthemaniel.tapdroid.model.Step.CallBlock>().toList()) {
        val new = idMap[s.blockId] ?: continue
        if (new != s.blockId) out = out.updateStep(s.id) { (it as com.danielthemaniel.tapdroid.model.Step.CallBlock).copy(blockId = new) }
    }
    return out
}
