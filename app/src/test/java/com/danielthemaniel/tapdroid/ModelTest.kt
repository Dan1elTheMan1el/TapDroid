package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.model.*
import com.danielthemaniel.tapdroid.model.Target
import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun roundTripAndTreeOps() {
        val tap = Step.Tap(target = Target.Var("\$btn", "5", "-3"))
        val inner = Step.WaitFor(condition = Condition.Text("Hello\\d+", regex = true, area = Area("1", "2", "30", "40")), timeoutMs = "5000")
        val rep = Step.Repeat(count = "0", children = listOf(inner))
        val iff = Step.If(condition = Condition.Image("a.png", Area("0", "0", "10", "10")), then = listOf(Step.Break()))
        val g = Step.Gesture(strokes = listOf(Stroke(listOf(GP(0, 0f, 0f), GP(16, 5f, 5f)))), recordedOrigin = Pt(10, 20))
        var steps: List<Step> = listOf(tap, rep, iff, g)
        val m = Macro(name = "t", steps = steps)
        val js = MacroStore.json.encodeToString(Macro.serializer(), m)
        val back = MacroStore.json.decodeFromString(Macro.serializer(), js)
        assertEquals(m, back)
        assertTrue(js.contains("\"type\":\"waitfor\""))

        steps = steps.insertInto("${rep.id}/children", Step.WaitTime(ms = "5"))
        assertEquals(2, (steps.findStep(rep.id) as Step.Repeat).children.size)
        steps = steps.insertInto("${iff.id}/else", Step.StopMacro())
        assertEquals(1, (steps.findStep(iff.id) as Step.If).otherwise.size)
        steps = steps.moveStep(tap.id, 2)
        assertEquals(tap.id, steps[2].id)
        steps = steps.duplicateStep(inner.id)
        assertEquals(3, (steps.findStep(rep.id) as Step.Repeat).children.size)
        steps = steps.updateStep(inner.id) { (it as Step.WaitFor).copy(timeoutMs = "1") }
        assertEquals("1", (steps.findStep(inner.id) as Step.WaitFor).timeoutMs)
        steps = steps.removeStep(inner.id)
        assertNull(steps.findStep(inner.id))
        assertEquals(listOf("a.png"), steps.allImageFiles())
        assertEquals(8, steps.countAll())
        assertTrue(steps.first { it is Step.If }.containsLabel("x").not())
        println(steps.joinToString("\n") { it.title() + " | " + it.summary() })
    }

    @Test fun oldFormatStillLoads() {
        val old = """{"id":"m1","name":"old","steps":[
          {"type":"tap","id":"a","target":{"type":"point","x":100,"y":200},"holdMs":40},
          {"type":"tap","id":"b","target":{"type":"var","name":"btn","dx":5,"dy":0},"holdMs":40},
          {"type":"repeat","id":"c","count":3,"children":[{"type":"wait","id":"d","ms":500,"maxMs":0}]},
          {"type":"waitfor","id":"e","condition":{"type":"text","pattern":"Hi","area":null,"saveVar":"pos"},"timeoutMs":0,"onTimeout":"STOP","pollMs":400}
        ],"updated":1}"""
        val m = MacroStore.json.decodeFromString(Macro.serializer(), old)
        assertEquals(Target.Point("100", "200"), (m.steps[0] as Step.Tap).target)
        assertEquals("\$btn + (5, 0)", (m.steps[1] as Step.Tap).target.label())
        assertEquals("3", (m.steps[2] as Step.Repeat).count)
        assertEquals("pos", (m.steps[3] as Step.WaitFor).condition.saveVar)
        assertTrue(m.vars.isEmpty())
        val withArea = """{"id":"m2","steps":[{"type":"randpoint","id":"r","name":"p","area":{"x":5,"y":6,"w":70,"h":80}}]}"""
        val m2 = MacroStore.json.decodeFromString(Macro.serializer(), withArea)
        assertEquals(Area("5", "6", "70", "80"), (m2.steps[0] as Step.RandomPoint).area)
    }
}
