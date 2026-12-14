package com.tapline

import com.tapline.model.*
import org.junit.Assert.*
import org.junit.Test

class GroupTest {
    @Test fun groupAndUngroup() {
        val a = Step.Tap(); val b = Step.WaitTime(); val c = Step.Label(name = "x"); val d = Step.Notify()
        val rep = Step.Repeat(children = listOf(a, b, c, d))
        var steps: List<Step> = listOf(Step.Vibrate(), rep)
        val key = "${rep.id}/children"
        assertEquals(4, steps.listByKey(key)!!.size)
        val (grouped, gid) = steps.groupSteps(key, setOf(b.id, c.id), "Mid")
        steps = grouped
        val kids = (steps.findStep(rep.id) as Step.Repeat).children
        assertEquals(listOf(a.id, gid, d.id), kids.map { it.id })
        val g = kids[1] as Step.Group
        assertEquals("Mid", g.name); assertEquals(listOf(b.id, c.id), g.children.map { it.id })
        assertTrue(steps[1].containsLabel("x"))
        assertEquals(listOf("x"), steps.labels())
        assertEquals(2, steps.listByKey("$gid/children")!!.size)
        // round trip through JSON
        val m = Macro(steps = steps)
        assertEquals(m, MacroStore.json.decodeFromString(Macro.serializer(), MacroStore.json.encodeToString(Macro.serializer(), m)))
        steps = steps.ungroup(gid!!)
        assertEquals(listOf(a.id, b.id, c.id, d.id), (steps.findStep(rep.id) as Step.Repeat).children.map { it.id })
    }
}
