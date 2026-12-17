package com.danielthemaniel.tapdroid

import com.danielthemaniel.tapdroid.expr.*
import org.junit.Assert.*
import org.junit.Test

class ExprTest {
    private val locals = mapOf(
        "dict" to Expr.eval("""{"a": 1, "3": 40, items: [1, 2, 3]}""", EmptyResolver),
        "list" to Expr.eval("[10, 20, 30]", EmptyResolver),
        "p" to Value.Point(100.0, 200.0),
        "s" to Value.Str("12"),
        "name" to Value.Str("Bob"),
    )
    private val r = object : Resolver {
        override fun get(name: String, global: Boolean) =
            if (global) (if (name == "globalVar") Value.Num(5.0) else null) else locals[name]
    }

    private fun n(s: String) = Expr.evalNum(s, r)
    private fun v(s: String) = Expr.eval(s, r)

    @Test fun math() {
        assertEquals(50.0, n("\$dict[3] + 2 * \$\$globalVar"), 0.0)
        assertEquals(14.0, n("2 + 3 * 4"), 0.0)
        assertEquals(20.0, n("(2 + 3) * 4"), 0.0)
        assertEquals(8.0, n("2 ^ 3"), 0.0)
        assertEquals(-4.0, n("-2 * 2"), 0.0)
        assertEquals(1.0, n("7 % 3"), 0.0)
        assertEquals(15.0, n("\$s + 3"), 0.0)
        assertEquals(30.0, n("\$list[-1]"), 0.0)
        assertEquals(3.0, n("\$dict.items.length"), 0.0)
        assertEquals(1.0, n("\$dict.a"), 0.0)
        assertEquals(110.0, n("\$p.x + 10"), 0.0)
        assertEquals(1.0, n("\$p.y > 100 && \$\$globalVar == 5"), 0.0)
        assertEquals(7.0, n("\$p.x > 1000 ? 3 : 7"), 0.0)
        assertEquals(3.0, n("max(1, 3, 2)"), 0.0)
        assertEquals(3.14, n("round(3.14159, 2)"), 1e-9)
        assertEquals(60.0, n("len(\$list) * 20"), 0.0)
    }

    @Test fun values() {
        assertEquals(Value.Str("Hi Bob"), v("\"Hi \" + \$name"))
        assertEquals(Value.Point(110.0, 205.0), v("\$p + point(10, 5)"))
        assertEquals("[10, 20, 30, 4]", v("\$list + 4").literal())
        assertEquals("{\"a\": 1, \"b\": [1, \"x\"]}", v("{a: 1, \"b\": [1, 'x']}").literal())
        val lit = v("{\"k\": point(1.5, 2), \"t\": \"q\\\"uote\"}").literal()
        assertEquals(lit, Expr.eval(lit, EmptyResolver).literal())
    }

    @Test fun template() {
        assertEquals("Bob has 3 items, {literal}", Expr.template("{\$name} has {len(\$dict.items)} items, {{literal}}", r))
        assertEquals("no braces", Expr.template("no braces", r))
        assertEquals("x={\"a\": 1}", Expr.template("x={ {a: 1} }", r))
    }

    @Test fun errors() {
        assertNotNull(Expr.syntaxError("2 +"))
        assertNotNull(Expr.syntaxError("foo(1)"))
        assertNotNull(Expr.syntaxError("bare"))
        assertNull(Expr.syntaxError("\$a[\$b + 1].x"))
        try { n("\$missing + 1"); fail() } catch (e: ExprException) { assertTrue(e.message!!.contains("missing")) }
        assertEquals(VarRef("x", true), VarRef.parse("$\$x"))
        assertEquals(VarRef("x", false), VarRef.parse("x"))
        assertNull(VarRef.parse("1x"))
    }
}
