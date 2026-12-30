package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.model.*
import org.junit.Assert.*
import org.junit.Test

class TimeoutTest {
    @Test fun gotoOnTimeoutRoundTripsAndShows() {
        val steps = listOf(
            Step.WaitFor(timeoutMs = "500", onTimeout = OnTimeout.GOTO, timeoutLabel = "retry"),
            Step.CaptureTap(timeoutMs = "500", onTimeout = OnTimeout.GOTO, timeoutLabel = "retry"),
            Step.PasteText(mode = PasteMode.SET_TEXT, retry = true, onTimeout = OnTimeout.GOTO, timeoutLabel = "retry"),
        )
        val m = Macro(name = "m", steps = steps)
        assertEquals(m, MacroStore.json.decodeFromString(Macro.serializer(), MacroStore.json.encodeToString(Macro.serializer(), m)))
        steps.forEach { assertTrue(it.summary(), it.summary().endsWith("then go to retry") || "then go to retry" in it.summary()) }
    }

    @Test fun oldTimeoutsKeepTheirChoice() {
        val m = MacroStore.json.decodeFromString(Macro.serializer(), """{"id":"a","name":"m","steps":[{"type":"capturetap","id":"s","timeoutMs":"9","onTimeout":"CONTINUE"}]}""".replace("capturetap", tapName()))
        assertEquals(OnTimeout.CONTINUE, (m.steps.single() as Step.CaptureTap).onTimeout)
    }

    private fun tapName() = Regex("\"type\":\"(\\w+)\"").find(
        MacroStore.json.encodeToString(Macro.serializer(), Macro(name = "x", steps = listOf(Step.CaptureTap())))
    )!!.groupValues[1]
}
