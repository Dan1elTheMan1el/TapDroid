package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.expr.*
import org.junit.Assert.*
import org.junit.Test

class SimTest {
    @Test fun scores() {
        assertEquals(1.0, TextSim.levenshtein("abc", "abc"), 0.0)
        assertEquals(0.0, TextSim.levenshtein("", "abc"), 0.0)
        assertEquals(6.0 / 7, TextSim.levenshtein("pikachu", "pikachv"), 1e-9)
        assertEquals(0.961, TextSim.jaroWinkler("martha", "marhta"), 0.001)
        assertEquals(0.5, TextSim.words("red apple", "apple green"), 1e-9 + 0.17)
        assertEquals(1.0, Expr.evalNum("similar(\"Hello  World\", \"hello world\")", EmptyResolver), 0.0)
        assertTrue(Expr.evalNum("similar(\"cat\", \"dog\")", EmptyResolver) < 0.01)
    }
}
