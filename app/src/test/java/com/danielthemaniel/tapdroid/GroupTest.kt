package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.model.*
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
        // copy/paste keeps children and gives fresh ids
        val pasted = steps.insertAfter(rep.id, listOf(steps.findStep(rep.id)!!))
        assertEquals(3, pasted.size)
        val copy = pasted[2] as Step.Repeat
        assertNotEquals(rep.id, copy.id)
        assertEquals(steps.findStep(rep.id)!!.childLists()[0].countAll(), copy.children.countAll())
        assertTrue(copy.children.walk().none { s -> steps.walk().any { it.id == s.id } })
        val intoGroup = steps.insertAllInto("$gid/children", listOf(Step.Vibrate()))
        assertEquals(3, intoGroup.listByKey("$gid/children")!!.size)
        assertTrue(steps.findStep(rep.id)!!.withCollapsed(true).isCollapsed)
        steps = steps.ungroup(gid!!)
        assertEquals(listOf(a.id, b.id, c.id, d.id), (steps.findStep(rep.id) as Step.Repeat).children.map { it.id })
    }
}
