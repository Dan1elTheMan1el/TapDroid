package com.tapline

import com.tapline.model.*
import com.tapline.model.Target
import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun roundTripAndTreeOps() {
        val tap = Step.Tap(target = Target.Var("btn", 5, -3))
        val inner = Step.WaitFor(condition = Condition.Text("Hello\\d+", regex = true, area = Area(1, 2, 30, 40)), timeoutMs = 5000)
        val rep = Step.Repeat(count = 0, children = listOf(inner))
        val iff = Step.If(condition = Condition.Image("a.png", Area(0, 0, 10, 10)), then = listOf(Step.Break()))
        val g = Step.Gesture(strokes = listOf(Stroke(listOf(GP(0, 0f, 0f), GP(16, 5f, 5f)))), recordedOrigin = Pt(10, 20))
        var steps: List<Step> = listOf(tap, rep, iff, g)
        val m = Macro(name = "t", steps = steps)
        val js = MacroStore.json.encodeToString(Macro.serializer(), m)
        val back = MacroStore.json.decodeFromString(Macro.serializer(), js)
        assertEquals(m, back)
        assertTrue(js.contains("\"type\":\"waitfor\""))

        steps = steps.insertInto("${rep.id}/children", Step.WaitTime(ms = 5))
        assertEquals(2, (steps.findStep(rep.id) as Step.Repeat).children.size)
        steps = steps.insertInto("${iff.id}/else", Step.StopMacro())
        assertEquals(1, (steps.findStep(iff.id) as Step.If).otherwise.size)
        steps = steps.moveStep(tap.id, 2)
        assertEquals(tap.id, steps[2].id)
        steps = steps.duplicateStep(inner.id)
        assertEquals(3, (steps.findStep(rep.id) as Step.Repeat).children.size)
        steps = steps.updateStep(inner.id) { (it as Step.WaitFor).copy(timeoutMs = 1) }
        assertEquals(1, (steps.findStep(inner.id) as Step.WaitFor).timeoutMs)
        steps = steps.removeStep(inner.id)
        assertNull(steps.findStep(inner.id))
        assertEquals(listOf("a.png"), steps.allImageFiles())
        assertEquals(8, steps.countAll())
        println(steps.joinToString("\n") { it.title() + " | " + it.summary() })
    }
}
