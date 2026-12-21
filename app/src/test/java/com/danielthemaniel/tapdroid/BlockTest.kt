package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.io.remapBlocks
import com.danielthemaniel.tapdroid.model.*
import org.junit.Assert.*
import org.junit.Test

class BlockTest {
    private val block = Macro(
        id = "blk1", name = "Find and tap",
        block = BlockSpec(
            description = "Taps text if it's there",
            inputs = listOf(BlockInput("label", InputKind.TEXT, "OK"), BlockInput("tries", InputKind.VALUE, "3")),
            outputs = listOf(BlockOutput("found"), BlockOutput("pos")),
        ),
        steps = listOf(Step.VarOp(target = "\$found", value = "1"), Step.Return()),
    )

    @Test fun blockAndCallRoundTrip() {
        val call = Step.CallBlock(blockId = "blk1", args = mapOf("label" to "Next {\$n}"), outs = mapOf("found" to "\$ok", "pos" to "\$\$p"))
        val m = Macro(name = "Uses it", steps = listOf(Step.Repeat(children = listOf(call))))
        for (x in listOf(block, m)) {
            val back = MacroStore.json.decodeFromString(Macro.serializer(), MacroStore.json.encodeToString(Macro.serializer(), x))
            assertEquals(x, back)
        }
        assertTrue(block.isBlock)
        assertFalse(m.isBlock)
        assertEquals(setOf("blk1"), m.steps.blockIds())
        assertEquals(call.id, m.steps.walk().filterIsInstance<Step.CallBlock>().single().id)
    }

    @Test fun oldMacrosAreNotBlocks() {
        val m = MacroStore.json.decodeFromString(Macro.serializer(), """{"id":"a","name":"Old","steps":[]}""")
        assertNull(m.block)
        assertFalse(m.isBlock)
    }

    @Test fun importRemapsNestedCalls() {
        val inner = Step.CallBlock(blockId = "blk1")
        val other = Step.CallBlock(blockId = "keep")
        val steps = listOf(Step.If(then = listOf(Step.Group(children = listOf(inner))), otherwise = listOf(other)))
        val out = steps.remapBlocks(mapOf("blk1" to "new9"))
        val calls = out.walk().filterIsInstance<Step.CallBlock>().associateBy { it.id }
        assertEquals("new9", calls.getValue(inner.id).blockId)
        assertEquals("keep", calls.getValue(other.id).blockId)
    }

    @Test fun cloneKeepsBlockLink() {
        val c = Step.CallBlock(blockId = "blk1", args = mapOf("tries" to "5")).cloneFresh() as Step.CallBlock
        assertEquals("blk1", c.blockId)
        assertEquals(mapOf("tries" to "5"), c.args)
    }
}
