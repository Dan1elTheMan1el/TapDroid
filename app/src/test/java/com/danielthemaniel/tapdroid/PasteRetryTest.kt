package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.model.*
import org.junit.Assert.*
import org.junit.Test

class PasteRetryTest {
    @Test fun oldStepsDontRetryAndNewOptionsRoundTrip() {
        val old = MacroStore.json.decodeFromString(Macro.serializer(), """{"id":"a","name":"m","steps":[{"type":"paste","id":"s","text":"hi","mode":"SET_TEXT"}]}""")
        assertFalse((old.steps.single() as Step.PasteText).retry)
        val m = Macro(name = "n", steps = listOf(Step.PasteText(mode = PasteMode.SET_TEXT, retry = true, retryMs = "\$x", timeoutMs = "0")))
        assertEquals(m, MacroStore.json.decodeFromString(Macro.serializer(), MacroStore.json.encodeToString(Macro.serializer(), m)))
    }
}
