package com.danielthemaniel.tapdroid.expr

import kotlin.math.max
import kotlin.math.min

/** String similarity scores from 0 (nothing alike) to 1 (identical). */
object TextSim {
    /** 1 - edit distance / longer length. Good general-purpose score, robust to OCR typos. */
    fun levenshtein(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
    }

    /** Jaro-Winkler: favours strings that share a beginning. Good for short names. */
    fun jaroWinkler(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val range = max(0, max(a.length, b.length) / 2 - 1)
        val am = BooleanArray(a.length)
        val bm = BooleanArray(b.length)
        var matches = 0
        for (i in a.indices) {
            val lo = max(0, i - range)
            val hi = min(b.length - 1, i + range)
            for (j in lo..hi) if (!bm[j] && a[i] == b[j]) { am[i] = true; bm[j] = true; matches++; break }
        }
        if (matches == 0) return 0.0
        var k = 0
        var trans = 0
        for (i in a.indices) if (am[i]) {
            while (!bm[k]) k++
            if (a[i] != b[k]) trans++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / a.length + m / b.length + (m - trans / 2.0) / m) / 3.0
        var prefix = 0
        while (prefix < min(4, min(a.length, b.length)) && a[prefix] == b[prefix]) prefix++
        return jaro + prefix * 0.1 * (1 - jaro)
    }

    /** Share of words in common (order ignored). Good when word order varies. */
    fun words(a: String, b: String): Double {
        val wa = a.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
        val wb = b.split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
        if (wa.isEmpty() && wb.isEmpty()) return 1.0
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        return (wa intersect wb).size.toDouble() / (wa union wb).size
    }

    fun normalize(s: String, ignoreCase: Boolean, ignoreSpaces: Boolean): String {
        var t = s.trim()
        if (ignoreCase) t = t.lowercase()
        t = if (ignoreSpaces) t.replace(Regex("\\s+"), "") else t.replace(Regex("\\s+"), " ")
        return t
    }
}
