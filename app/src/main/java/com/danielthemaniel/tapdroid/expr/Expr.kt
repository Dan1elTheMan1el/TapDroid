package com.danielthemaniel.tapdroid.expr

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

class ExprException(msg: String) : Exception(msg)

/* ============================== Values ============================== */

sealed class Value {
    data class Num(val v: Double) : Value()
    data class Str(val v: String) : Value()
    data class Point(val x: Double, val y: Double) : Value()
    data class ListV(val items: List<Value>) : Value()
    data class MapV(val entries: Map<String, Value>) : Value()

    val typeName: String
        get() = when (this) {
            is Num -> "number"; is Str -> "text"; is Point -> "point"; is ListV -> "list"; is MapV -> "dict"
        }

    /** Source form that parses back to the same value. */
    fun literal(): String = when (this) {
        is Num -> fmt(v)
        is Str -> quote(v)
        is Point -> "point(${fmt(x)}, ${fmt(y)})"
        is ListV -> items.joinToString(", ", "[", "]") { it.literal() }
        is MapV -> entries.entries.joinToString(", ", "{", "}") { "${quote(it.key)}: ${it.value.literal()}" }
    }

    /** Text form used when inserted into text ({...} templates). */
    fun display(): String = if (this is Str) v else literal()

    fun asNum(): Double = when (this) {
        is Num -> v
        is Str -> v.trim().toDoubleOrNull() ?: throw ExprException("\"$v\" is not a number")
        else -> throw ExprException("Expected a number, got a $typeName")
    }

    fun truthy(): Boolean = when (this) {
        is Num -> v != 0.0
        is Str -> v.isNotEmpty() && v != "0" && !v.equals("false", true)
        is ListV -> items.isNotEmpty()
        is MapV -> entries.isNotEmpty()
        is Point -> true
    }

    fun asPoint(): Point = when (this) {
        is Point -> this
        is ListV -> if (items.size >= 2) Point(items[0].asNum(), items[1].asNum()) else throw ExprException("List needs 2 numbers to be a point")
        is MapV -> {
            val x = entries["x"]; val y = entries["y"]
            if (x != null && y != null) Point(x.asNum(), y.asNum()) else throw ExprException("Dict needs x and y to be a point")
        }
        else -> throw ExprException("Expected a point, got a $typeName")
    }

    fun keyString(): String = when (this) {
        is Num -> fmt(v)
        is Str -> v
        else -> throw ExprException("A $typeName can't be a dict key")
    }

    companion object {
        val TRUE = Num(1.0)
        val FALSE = Num(0.0)
        fun bool(b: Boolean) = if (b) TRUE else FALSE
        fun fmt(d: Double): String =
            if (d == floor(d) && abs(d) < 1e15) d.toLong().toString()
            else d.toString()

        fun quote(s: String) = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t")
                else -> append(c)
            }
            append('"')
        }
    }
}

/** Where $local and $$global names are looked up. */
interface Resolver {
    fun get(name: String, global: Boolean): Value?
}

object EmptyResolver : Resolver {
    override fun get(name: String, global: Boolean): Value? = null
}

/** A variable reference written as name, $name (local) or $$name (global). */
data class VarRef(val name: String, val global: Boolean) {
    override fun toString() = (if (global) "$$" else "$") + name

    companion object {
        private val ident = Regex("[A-Za-z_][A-Za-z0-9_]*")
        fun parse(s: String): VarRef? {
            val t = s.trim()
            val (g, n) = when {
                t.startsWith("$$") -> true to t.substring(2)
                t.startsWith("$") -> false to t.substring(1)
                else -> false to t
            }
            return if (ident.matches(n)) VarRef(n, g) else null
        }

        fun isIdent(s: String) = ident.matches(s)
    }
}

/* ============================== Lexer ============================== */

private enum class T { NUM, STR, LOCAL, GLOBAL, IDENT, OP, EOF }
private data class Tok(val t: T, val s: String, val pos: Int)

private fun lex(src: String): List<Tok> {
    val out = ArrayList<Tok>()
    var i = 0
    val two = setOf("==", "!=", "<=", ">=", "&&", "||")
    while (i < src.length) {
        val c = src[i]
        when {
            c.isWhitespace() -> i++
            c.isDigit() || (c == '.' && i + 1 < src.length && src[i + 1].isDigit()) -> {
                val st = i
                while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++
                if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
                    i++
                    if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
                    while (i < src.length && src[i].isDigit()) i++
                }
                out += Tok(T.NUM, src.substring(st, i), st)
            }
            c == '"' || c == '\'' -> {
                val st = i
                i++
                val sb = StringBuilder()
                while (i < src.length && src[i] != c) {
                    if (src[i] == '\\' && i + 1 < src.length) {
                        i++
                        sb.append(when (src[i]) { 'n' -> '\n'; 't' -> '\t'; else -> src[i] })
                    } else sb.append(src[i])
                    i++
                }
                if (i >= src.length) throw ExprException("Unclosed text starting at ${st + 1}")
                i++
                out += Tok(T.STR, sb.toString(), st)
            }
            c == '$' -> {
                val st = i
                val global = i + 1 < src.length && src[i + 1] == '$'
                i += if (global) 2 else 1
                val ns = i
                while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                if (i == ns) throw ExprException("Missing variable name after ${if (global) "$$" else "$"}")
                out += Tok(if (global) T.GLOBAL else T.LOCAL, src.substring(ns, i), st)
            }
            c.isLetter() || c == '_' -> {
                val st = i
                while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                out += Tok(T.IDENT, src.substring(st, i), st)
            }
            else -> {
                if (i + 1 < src.length && src.substring(i, i + 2) in two) {
                    out += Tok(T.OP, src.substring(i, i + 2), i); i += 2
                } else if (c in "+-*/%^()[]{},:.?<>!") {
                    out += Tok(T.OP, c.toString(), i); i++
                } else throw ExprException("Unexpected '$c'")
            }
        }
    }
    out += Tok(T.EOF, "", src.length)
    return out
}

/* ============================== AST + parser ============================== */

sealed class Node {
    data class Lit(val v: Value) : Node()
    data class Var(val name: String, val global: Boolean) : Node()
    data class Unary(val op: String, val a: Node) : Node()
    data class Bin(val op: String, val a: Node, val b: Node) : Node()
    data class Cond(val c: Node, val a: Node, val b: Node) : Node()
    data class Index(val target: Node, val idx: Node) : Node()
    data class Member(val target: Node, val name: String) : Node()
    data class Call(val fn: String, val args: List<Node>) : Node()
    data class ListLit(val items: List<Node>) : Node()
    data class MapLit(val pairs: List<Pair<Node, Node>>) : Node()
}

private class Parser(src: String) {
    private val toks = lex(src)
    private var p = 0
    private fun peek() = toks[p]
    private fun next() = toks[p++]
    private fun isOp(s: String) = peek().t == T.OP && peek().s == s
    private fun expect(s: String) {
        if (!isOp(s)) throw ExprException(if (peek().t == T.EOF) "Expected '$s' at the end" else "Expected '$s' but found '${peek().s}'")
        p++
    }

    fun parseAll(): Node {
        if (peek().t == T.EOF) throw ExprException("Empty expression")
        val n = ternary()
        if (peek().t != T.EOF) throw ExprException("Unexpected '${peek().s}'")
        return n
    }

    private fun ternary(): Node {
        val c = or()
        if (isOp("?")) {
            p++
            val a = ternary()
            expect(":")
            val b = ternary()
            return Node.Cond(c, a, b)
        }
        return c
    }

    private fun or(): Node {
        var a = and()
        while (isOp("||")) { p++; a = Node.Bin("||", a, and()) }
        return a
    }

    private fun and(): Node {
        var a = cmp()
        while (isOp("&&")) { p++; a = Node.Bin("&&", a, cmp()) }
        return a
    }

    private fun cmp(): Node {
        var a = add()
        while (peek().t == T.OP && peek().s in setOf("==", "!=", "<", ">", "<=", ">=")) {
            val op = next().s
            a = Node.Bin(op, a, add())
        }
        return a
    }

    private fun add(): Node {
        var a = mul()
        while (isOp("+") || isOp("-")) { val op = next().s; a = Node.Bin(op, a, mul()) }
        return a
    }

    private fun mul(): Node {
        var a = unary()
        while (isOp("*") || isOp("/") || isOp("%")) { val op = next().s; a = Node.Bin(op, a, unary()) }
        return a
    }

    private fun unary(): Node {
        if (isOp("-") || isOp("!") || isOp("+")) {
            val op = next().s
            val a = unary()
            return if (op == "+") a else Node.Unary(op, a)
        }
        return power()
    }

    private fun power(): Node {
        val a = postfix()
        if (isOp("^")) { p++; return Node.Bin("^", a, unary()) }
        return a
    }

    private fun postfix(): Node {
        var n = primary()
        while (true) {
            n = when {
                isOp("[") -> { p++; val i = ternary(); expect("]"); Node.Index(n, i) }
                isOp(".") -> {
                    p++
                    val t = next()
                    if (t.t != T.IDENT && t.t != T.NUM) throw ExprException("Expected a name after '.'")
                    if (t.t == T.NUM) Node.Index(n, Node.Lit(Value.Num(t.s.toDouble()))) else Node.Member(n, t.s)
                }
                else -> return n
            }
        }
    }

    private fun primary(): Node {
        val t = next()
        return when (t.t) {
            T.NUM -> Node.Lit(Value.Num(t.s.toDoubleOrNull() ?: throw ExprException("Bad number ${t.s}")))
            T.STR -> Node.Lit(Value.Str(t.s))
            T.LOCAL -> Node.Var(t.s, false)
            T.GLOBAL -> Node.Var(t.s, true)
            T.IDENT -> when {
                t.s == "true" -> Node.Lit(Value.TRUE)
                t.s == "false" -> Node.Lit(Value.FALSE)
                isOp("(") -> {
                    p++
                    val args = ArrayList<Node>()
                    if (!isOp(")")) {
                        do { args += ternary() } while (isOp(",").also { if (it) p++ })
                    }
                    expect(")")
                    if (t.s !in Funcs.names) throw ExprException("Unknown function ${t.s}()")
                    Node.Call(t.s, args)
                }
                else -> throw ExprException("Unknown name '${t.s}'. Variables start with \$ or \$\$")
            }
            T.OP -> when (t.s) {
                "(" -> { val n = ternary(); expect(")"); n }
                "[" -> {
                    val items = ArrayList<Node>()
                    if (!isOp("]")) do { items += ternary() } while (isOp(",").also { if (it) p++ })
                    expect("]")
                    Node.ListLit(items)
                }
                "{" -> {
                    val pairs = ArrayList<Pair<Node, Node>>()
                    if (!isOp("}")) do {
                        val k = if (peek().t == T.IDENT && toks[p + 1].s == ":") Node.Lit(Value.Str(next().s)) else ternary()
                        expect(":")
                        pairs += k to ternary()
                    } while (isOp(",").also { if (it) p++ })
                    expect("}")
                    Node.MapLit(pairs)
                }
                else -> throw ExprException("Unexpected '${t.s}'")
            }
            T.EOF -> throw ExprException("Expression ends too early")
        }
    }
}

/* ============================== Evaluator ============================== */

object Funcs {
    val names = setOf(
        "min", "max", "abs", "round", "floor", "ceil", "sqrt", "pow", "rand", "randint",
        "point", "list", "dict", "num", "str", "int", "len", "contains", "keys", "values",
        "now", "similar", "join", "split", "substr", "upper", "lower", "trim", "replace", "if", "dist", "type", "has",
    )

    /** Shown in the formula window. */
    val help = listOf(
        "min(a, b, ...)", "max(a, b, ...)", "abs(x)", "round(x, digits)", "floor(x)", "ceil(x)", "sqrt(x)", "pow(x, y)",
        "rand()", "rand(a, b)", "randint(a, b)", "point(x, y)", "dist(p1, p2)", "list(a, b, ...)", "dict(\"k\", v, ...)",
        "num(x)", "int(x)", "str(x)", "len(x)", "contains(x, item)", "has(dict, key)", "keys(dict)", "values(dict)",
        "join(list, sep)", "split(text, sep)", "substr(text, start, count)", "upper(t)", "lower(t)", "trim(t)",
        "replace(t, a, b)", "similar(a, b)", "if(cond, a, b)", "type(x)", "now()",
    )
}

class Evaluator(private val r: Resolver) {

    fun eval(n: Node): Value = when (n) {
        is Node.Lit -> n.v
        is Node.Var -> r.get(n.name, n.global)
            ?: throw ExprException("Variable ${if (n.global) "$$" else "$"}${n.name} is not set")
        is Node.Unary -> {
            val a = eval(n.a)
            if (n.op == "-") Value.Num(-a.asNum()) else Value.bool(!a.truthy())
        }
        is Node.Cond -> if (eval(n.c).truthy()) eval(n.a) else eval(n.b)
        is Node.Bin -> bin(n)
        is Node.Index -> index(eval(n.target), eval(n.idx))
        is Node.Member -> member(eval(n.target), n.name)
        is Node.Call -> call(n.fn, n.args)
        is Node.ListLit -> Value.ListV(n.items.map { eval(it) })
        is Node.MapLit -> Value.MapV(LinkedHashMap<String, Value>().apply { n.pairs.forEach { (k, v) -> put(eval(k).keyString(), eval(v)) } })
    }

    private fun bin(n: Node.Bin): Value {
        if (n.op == "&&") return Value.bool(eval(n.a).truthy() && eval(n.b).truthy())
        if (n.op == "||") return Value.bool(eval(n.a).truthy() || eval(n.b).truthy())
        val a = eval(n.a)
        val b = eval(n.b)
        return when (n.op) {
            "+" -> plus(a, b)
            "-" -> if (a is Value.Point && b is Value.Point) Value.Point(a.x - b.x, a.y - b.y) else Value.Num(a.asNum() - b.asNum())
            "*" -> if (a is Value.Point) Value.Point(a.x * b.asNum(), a.y * b.asNum()) else Value.Num(a.asNum() * b.asNum())
            "/" -> {
                val d = b.asNum()
                if (d == 0.0) throw ExprException("Division by zero")
                if (a is Value.Point) Value.Point(a.x / d, a.y / d) else Value.Num(a.asNum() / d)
            }
            "%" -> { val d = b.asNum(); if (d == 0.0) throw ExprException("Modulo by zero"); Value.Num(a.asNum().mod(d)) }
            "^" -> Value.Num(a.asNum().pow(b.asNum()))
            "==" -> Value.bool(equal(a, b))
            "!=" -> Value.bool(!equal(a, b))
            "<", ">", "<=", ">=" -> {
                val c = compare(a, b)
                Value.bool(when (n.op) { "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 })
            }
            else -> throw ExprException("Unknown operator ${n.op}")
        }
    }

    private fun numeric(v: Value) = v is Value.Num || (v is Value.Str && v.v.trim().toDoubleOrNull() != null)

    fun plus(a: Value, b: Value): Value = when {
        a is Value.Point && b is Value.Point -> Value.Point(a.x + b.x, a.y + b.y)
        a is Value.ListV && b is Value.ListV -> Value.ListV(a.items + b.items)
        a is Value.ListV -> Value.ListV(a.items + b)
        a is Value.MapV && b is Value.MapV -> Value.MapV(a.entries + b.entries)
        numeric(a) && numeric(b) -> Value.Num(a.asNum() + b.asNum())
        else -> Value.Str(a.display() + b.display())
    }

    private fun equal(a: Value, b: Value): Boolean =
        if (numeric(a) && numeric(b)) a.asNum() == b.asNum() else a.display() == b.display()

    private fun compare(a: Value, b: Value): Int =
        if (numeric(a) && numeric(b)) a.asNum().compareTo(b.asNum()) else a.display().compareTo(b.display())

    private fun listIndex(size: Int, i: Value): Int {
        var k = i.asNum().toInt()
        if (k < 0) k += size
        if (k !in 0 until size) throw ExprException("Index ${Value.fmt(i.asNum())} is out of range (size $size)")
        return k
    }

    fun index(t: Value, i: Value): Value = when (t) {
        is Value.ListV -> t.items[listIndex(t.items.size, i)]
        is Value.MapV -> t.entries[i.keyString()] ?: throw ExprException("Key \"${i.keyString()}\" not in dict")
        is Value.Str -> Value.Str(t.v[listIndex(t.v.length, i)].toString())
        is Value.Point -> when (i.asNum().toInt()) { 0 -> Value.Num(t.x); 1 -> Value.Num(t.y); else -> throw ExprException("A point only has [0] and [1]") }
        is Value.Num -> throw ExprException("Can't index a number")
    }

    private fun member(t: Value, name: String): Value = when {
        t is Value.Point && name == "x" -> Value.Num(t.x)
        t is Value.Point && name == "y" -> Value.Num(t.y)
        (name == "length" || name == "len" || name == "size") && t !is Value.MapV -> len(t)
        t is Value.MapV -> t.entries[name] ?: if (name == "length" || name == "size") len(t) else throw ExprException("Key \"$name\" not in dict")
        else -> throw ExprException("A ${t.typeName} has no .$name")
    }

    private fun len(v: Value): Value = Value.Num(
        when (v) {
            is Value.ListV -> v.items.size; is Value.MapV -> v.entries.size; is Value.Str -> v.v.length
            else -> throw ExprException("A ${v.typeName} has no length")
        }.toDouble()
    )

    private fun call(fn: String, argNodes: List<Node>): Value {
        if (fn == "if") {
            if (argNodes.size != 3) throw ExprException("if() takes 3 values")
            return if (eval(argNodes[0]).truthy()) eval(argNodes[1]) else eval(argNodes[2])
        }
        val a = argNodes.map { eval(it) }
        fun need(n: Int) { if (a.size < n) throw ExprException("$fn() needs $n value${if (n == 1) "" else "s"}") }
        fun nums(): List<Double> = if (a.size == 1 && a[0] is Value.ListV) (a[0] as Value.ListV).items.map { it.asNum() } else a.map { it.asNum() }
        return when (fn) {
            "min" -> Value.Num(nums().minOrNull() ?: throw ExprException("min() needs values"))
            "max" -> Value.Num(nums().maxOrNull() ?: throw ExprException("max() needs values"))
            "abs" -> { need(1); Value.Num(abs(a[0].asNum())) }
            "round" -> {
                need(1)
                val d = if (a.size > 1) a[1].asNum().toInt() else 0
                val f = 10.0.pow(d)
                Value.Num((a[0].asNum() * f).roundToLong() / f)
            }
            "floor" -> { need(1); Value.Num(floor(a[0].asNum())) }
            "ceil" -> { need(1); Value.Num(ceil(a[0].asNum())) }
            "sqrt" -> { need(1); Value.Num(sqrt(a[0].asNum())) }
            "pow" -> { need(2); Value.Num(a[0].asNum().pow(a[1].asNum())) }
            "rand" -> if (a.size >= 2) Value.Num(Random.nextDouble(a[0].asNum(), a[1].asNum().coerceAtLeast(a[0].asNum() + 1e-9))) else Value.Num(Random.nextDouble())
            "randint" -> {
                need(2)
                val lo = a[0].asNum().toLong(); val hi = a[1].asNum().toLong()
                Value.Num(if (hi <= lo) lo.toDouble() else Random.nextLong(lo, hi + 1).toDouble())
            }
            "point" -> { need(1); if (a.size == 1) a[0].asPoint() else Value.Point(a[0].asNum(), a[1].asNum()) }
            "dist" -> { need(2); val p = a[0].asPoint(); val q = a[1].asPoint(); Value.Num(hypot(p.x - q.x, p.y - q.y)) }
            "list" -> Value.ListV(a)
            "dict" -> {
                if (a.size % 2 != 0) throw ExprException("dict() takes key, value pairs")
                Value.MapV(LinkedHashMap<String, Value>().apply { for (i in a.indices step 2) put(a[i].keyString(), a[i + 1]) })
            }
            "num" -> { need(1); Value.Num(a[0].asNum()) }
            "int" -> { need(1); Value.Num(a[0].asNum().toLong().toDouble()) }
            "str" -> { need(1); Value.Str(a[0].display()) }
            "len" -> { need(1); len(a[0]) }
            "contains" -> {
                need(2)
                Value.bool(when (val c = a[0]) {
                    is Value.ListV -> c.items.any { equal(it, a[1]) }
                    is Value.MapV -> c.entries.containsKey(a[1].keyString())
                    else -> c.display().contains(a[1].display())
                })
            }
            "has" -> { need(2); Value.bool((a[0] as? Value.MapV)?.entries?.containsKey(a[1].keyString()) ?: false) }
            "keys" -> { need(1); Value.ListV(((a[0] as? Value.MapV) ?: throw ExprException("keys() needs a dict")).entries.keys.map { Value.Str(it) }) }
            "values" -> { need(1); Value.ListV(((a[0] as? Value.MapV) ?: throw ExprException("values() needs a dict")).entries.values.toList()) }
            "now" -> Value.Num(System.currentTimeMillis().toDouble())
            "similar" -> {
                need(2)
                val x = TextSim.normalize(a[0].display(), true, false)
                val y = TextSim.normalize(a[1].display(), true, false)
                Value.Num(TextSim.levenshtein(x, y))
            }
            "join" -> {
                need(1)
                val l = (a[0] as? Value.ListV) ?: throw ExprException("join() needs a list")
                Value.Str(l.items.joinToString(if (a.size > 1) a[1].display() else ", ") { it.display() })
            }
            "split" -> { need(2); Value.ListV(a[0].display().split(a[1].display()).map { Value.Str(it) }) }
            "substr" -> {
                need(2)
                val s = a[0].display()
                val st = a[1].asNum().toInt().coerceIn(0, s.length)
                val cnt = if (a.size > 2) a[2].asNum().toInt().coerceIn(0, s.length - st) else s.length - st
                Value.Str(s.substring(st, st + cnt))
            }
            "upper" -> { need(1); Value.Str(a[0].display().uppercase()) }
            "lower" -> { need(1); Value.Str(a[0].display().lowercase()) }
            "trim" -> { need(1); Value.Str(a[0].display().trim()) }
            "replace" -> { need(3); Value.Str(a[0].display().replace(a[1].display(), a[2].display())) }
            "type" -> { need(1); Value.Str(a[0].typeName) }
            else -> throw ExprException("Unknown function $fn()")
        }
    }
}

/* ============================== Public API ============================== */

object Expr {
    private val cache = object : LinkedHashMap<String, Node>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Node>?) = size > 512
    }

    @Synchronized
    fun parse(src: String): Node = cache.getOrPut(src) { Parser(src).parseAll() }

    fun eval(src: String, r: Resolver): Value = Evaluator(r).eval(parse(src))

    fun evalNum(src: String, r: Resolver): Double {
        if (src.isBlank()) return 0.0
        src.trim().toDoubleOrNull()?.let { return it }
        return eval(src, r).asNum()
    }

    fun evalInt(src: String, r: Resolver): Int = evalNum(src, r).let { if (it.isNaN()) 0 else it.roundToLong().toInt() }

    /** Error message for an expression, or null when it parses. */
    fun syntaxError(src: String): String? = try { parse(src); null } catch (e: ExprException) { e.message }

    fun isPlainNumber(s: String) = s.isBlank() || s.trim().toDoubleOrNull() != null

    /* ---- {expr} templates for text fields. "{{" and "}}" give literal braces. ---- */

    private sealed class Seg {
        data class Text(val s: String) : Seg()
        data class Code(val src: String) : Seg()
    }

    private fun segments(t: String): List<Seg> {
        val out = ArrayList<Seg>()
        val sb = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c == '{' && i + 1 < t.length && t[i + 1] == '{') { sb.append('{'); i += 2; continue }
            if (c == '}' && i + 1 < t.length && t[i + 1] == '}') { sb.append('}'); i += 2; continue }
            if (c == '{') {
                var depth = 1
                var j = i + 1
                var quote: Char? = null
                while (j < t.length && depth > 0) {
                    val d = t[j]
                    if (quote != null) {
                        if (d == '\\') j++ else if (d == quote) quote = null
                    } else when (d) {
                        '"', '\'' -> quote = d
                        '{' -> depth++
                        '}' -> depth--
                    }
                    j++
                }
                if (depth != 0) throw ExprException("Missing } in text")
                if (sb.isNotEmpty()) { out += Seg.Text(sb.toString()); sb.clear() }
                out += Seg.Code(t.substring(i + 1, j - 1))
                i = j
                continue
            }
            sb.append(c); i++
        }
        if (sb.isNotEmpty()) out += Seg.Text(sb.toString())
        return out
    }

    fun template(t: String, r: Resolver): String {
        if (!t.contains('{') && !t.contains('}')) return t
        return segments(t).joinToString("") {
            when (it) {
                is Seg.Text -> it.s
                is Seg.Code -> eval(it.src, r).display()
            }
        }
    }

    fun templateError(t: String): String? = try {
        segments(t).forEach { if (it is Seg.Code) parse(it.src) }
        null
    } catch (e: ExprException) { e.message }

    fun hasDynamic(t: String) = t.contains('{')
}
