package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.io.MacroTransfer
import com.danielthemaniel.tapdroid.model.*
import org.junit.Assert.*
import org.junit.Test

class TransferTest {
    @Test fun bundleRoundTripAndTaplineFormat() {
        val m = Macro(name = "Farm", steps = listOf(Step.WaitFor(condition = Condition.Image("img_1.png", Area("1", "2", "3", "4")))))
        val b = MacroTransfer.Bundle(app = "Tapline", appVersion = "0.5.2", macros = listOf(m), globals = mapOf("n" to "5"))
        val js = MacroStore.json.encodeToString(MacroTransfer.Bundle.serializer(), b)
        val back = MacroStore.json.decodeFromString(MacroTransfer.Bundle.serializer(), js)
        assertEquals(b, back)
        assertEquals(listOf("img_1.png"), back.macros[0].steps.allImageFiles())
    }
}
