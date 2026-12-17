package com.danielthemaniel.tapdroid.expr

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Variables shared by all macros ($$name). Persisted as literal source text. */
object GlobalVars {
    private val json = Json { prettyPrint = true }
    private val ser = MapSerializer(String.serializer(), String.serializer())
    private var file: File? = null
    private val io = Executors.newSingleThreadScheduledExecutor()
    private val saveQueued = AtomicBoolean(false)

    private val _values = MutableStateFlow<Map<String, Value>>(emptyMap())
    val values: StateFlow<Map<String, Value>> = _values

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "globals.json")
        file = f
        if (f.exists()) {
            val raw = try { json.decodeFromString(ser, f.readText()) } catch (_: Exception) { emptyMap() }
            _values.value = LinkedHashMap<String, Value>().apply {
                raw.forEach { (k, src) -> put(k, try { Expr.eval(src, EmptyResolver) } catch (_: Exception) { Value.Str(src) }) }
            }
        }
    }

    fun get(name: String): Value? = _values.value[name]

    @Synchronized
    fun set(name: String, v: Value) {
        _values.value = LinkedHashMap(_values.value).apply { put(name, v) }
        queueSave()
    }

    @Synchronized
    fun remove(name: String) {
        _values.value = LinkedHashMap(_values.value).apply { remove(name) }
        queueSave()
    }

    @Synchronized
    fun rename(old: String, new: String, v: Value) {
        val m = LinkedHashMap<String, Value>()
        _values.value.forEach { (k, value) -> if (k == old) m[new] = v else m[k] = value }
        if (old !in _values.value) m[new] = v
        _values.value = m
        queueSave()
    }

    private fun queueSave() {
        if (saveQueued.compareAndSet(false, true)) {
            io.schedule({
                saveQueued.set(false)
                val snapshot = _values.value.mapValues { it.value.literal() }
                try { file?.writeText(json.encodeToString(ser, snapshot)) } catch (_: Exception) {}
            }, 300, TimeUnit.MILLISECONDS)
        }
    }
}

/** Latest local values of each macro's most recent run, for the variables screen. */
object LastRun {
    val locals = MutableStateFlow<Map<String, Map<String, Value>>>(emptyMap())
    fun publish(macroId: String, vars: Map<String, Value>) {
        locals.value = locals.value + (macroId to LinkedHashMap(vars))
    }
}

/** Runtime resolver: locals of one run + globals. */
class Scope(val locals: MutableMap<String, Value> = LinkedHashMap()) : Resolver {
    override fun get(name: String, global: Boolean): Value? = if (global) GlobalVars.get(name) else locals[name]

    fun set(ref: VarRef, v: Value) {
        if (ref.global) GlobalVars.set(ref.name, v) else locals[ref.name] = v
    }

    fun remove(ref: VarRef) {
        if (ref.global) GlobalVars.remove(ref.name) else locals.remove(ref.name)
    }

    fun read(ref: VarRef): Value? = get(ref.name, ref.global)
}
