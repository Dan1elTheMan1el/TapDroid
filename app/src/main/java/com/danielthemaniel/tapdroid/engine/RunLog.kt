package com.danielthemaniel.tapdroid.engine

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What happened during the most recent macro runs, with millisecond timing. Kept in memory. */
object RunLog {
    enum class Kind { RUN, STEP, TOUCH, WAIT, CHECK, INFO, ERROR }

    data class Entry(val t: Long, val kind: Kind, val text: String)

    class Run(val id: Int, val macroName: String, val target: String, val startedAt: Long) {
        internal val startUptime = SystemClock.uptimeMillis()
        internal val list = ArrayList<Entry>()
        @Volatile var ended: String? = null
        fun entries(): List<Entry> = synchronized(list) { list.toList() }
        val size get() = synchronized(list) { list.size }
    }

    private const val MAX_RUNS = 10
    private const val MAX_ENTRIES = 5000
    private var nextId = 1
    private val _runs = MutableStateFlow<List<Run>>(emptyList())
    val runs: StateFlow<List<Run>> = _runs
    /** Bumped on every new entry so the log screen can refresh. */
    val version = MutableStateFlow(0L)

    @Volatile private var current: Run? = null

    @Synchronized
    fun begin(macroName: String, target: String): Run {
        val r = Run(nextId++, macroName, target, System.currentTimeMillis())
        current = r
        _runs.value = (listOf(r) + _runs.value).take(MAX_RUNS)
        add(Kind.RUN, "Start \"$macroName\" on $target")
        return r
    }

    fun add(kind: Kind, text: String) {
        val r = current ?: return
        synchronized(r.list) {
            if (r.list.size >= MAX_ENTRIES) {
                if (r.list.size == MAX_ENTRIES) r.list += Entry(SystemClock.uptimeMillis() - r.startUptime, Kind.INFO, "Log full; later entries dropped")
                return
            }
            r.list += Entry(SystemClock.uptimeMillis() - r.startUptime, kind, text)
        }
        version.value = version.value + 1
    }

    fun end(message: String, error: Boolean) {
        val r = current ?: return
        add(if (error) Kind.ERROR else Kind.RUN, "End: $message")
        r.ended = message
        current = null
        version.value = version.value + 1
    }

    fun clear() {
        _runs.value = emptyList()
        version.value = version.value + 1
    }

    fun format(r: Run): String = buildString {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        append("TapDroid run #${r.id}: ${r.macroName} on ${r.target}, started ${df.format(Date(r.startedAt))}\n")
        for (e in r.entries()) append(String.format(Locale.US, "%8d ms  %-5s %s\n", e.t, e.kind.name, e.text))
    }
}
