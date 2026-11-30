package com.propdf.pdfedit

import com.propdf.pdfedit.compare.TextDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class TextDiffTest {

    private fun words(s: String) = if (s.isEmpty()) emptyList() else s.split(" ")

    private fun lcs(a: List<String>, b: List<String>): Int {
        var prev = IntArray(b.size + 1)
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            for (j in 1..b.size) {
                cur[j] = if (a[i - 1] == b[j - 1]) prev[j - 1] + 1 else maxOf(prev[j], cur[j - 1])
            }
            prev = cur
        }
        return prev[b.size]
    }

    /** Rebuilds B from A and the operations: proves the script is a valid description of the change. */
    private fun apply(ops: List<TextDiff.Op>, a: List<String>): List<String> {
        val out = ArrayList<String>()
        var i = 0
        for (op in ops) {
            when (op) {
                is TextDiff.Op.Equal -> { out.addAll(a.subList(i, i + op.count)); i += op.count }
                is TextDiff.Op.Delete -> { assertEquals(op.words, a.subList(i, i + op.words.size)); i += op.words.size }
                is TextDiff.Op.Insert -> out.addAll(op.words)
            }
        }
        assertEquals(a.size, i)
        return out
    }

    @Test
    fun identicalTextsHaveNoChanges() {
        val r = TextDiff.diff(words("a b c d"), words("a b c d"))
        assertEquals(0, r.added); assertEquals(0, r.removed); assertEquals(4, r.unchanged)
        assertFalse(r.truncated)
    }

    @Test
    fun aReplacedWordIsOneRemovalAndOneAddition() {
        val a = words("the quick brown fox jumps")
        val b = words("the quick red fox jumps")
        val r = TextDiff.diff(a, b)
        assertEquals(1, r.added); assertEquals(1, r.removed); assertEquals(4, r.unchanged)
        assertEquals(b, apply(r.ops, a))
    }

    @Test
    fun insertionsAndDeletionsAreCounted() {
        val r1 = TextDiff.diff(words("a b c"), words("a x y b c"))
        assertEquals(2, r1.added); assertEquals(0, r1.removed)
        val r2 = TextDiff.diff(words("a x y b c"), words("a b c"))
        assertEquals(0, r2.added); assertEquals(2, r2.removed)
    }

    @Test
    fun emptyInputs() {
        val r1 = TextDiff.diff(emptyList(), words("a b"))
        assertEquals(2, r1.added); assertEquals(0, r1.removed)
        val r2 = TextDiff.diff(words("a b"), emptyList())
        assertEquals(2, r2.removed); assertEquals(0, r2.added)
        val r3 = TextDiff.diff(emptyList(), emptyList())
        assertTrue(r3.ops.isEmpty())
    }

    @Test
    fun changesBetweenEqualRunsListDeletionsBeforeInsertions() {
        val r = TextDiff.diff(words("a b c d e"), words("a X c Y e"))
        val kinds = r.ops.map { it.javaClass.simpleName }
        assertEquals(listOf("Equal", "Delete", "Insert", "Equal", "Delete", "Insert", "Equal"), kinds)
    }

    @Test
    fun theEditScriptIsAlwaysMinimalAndReproducesB() {
        val rnd = Random(7)
        for (case in 0 until 2500) {
            val alphabet = intArrayOf(2, 3, 5, 20)[rnd.nextInt(4)]
            val a = List(rnd.nextInt(25)) { rnd.nextInt(alphabet).toString() }
            val b = ArrayList(a)
            repeat(rnd.nextInt(8)) {
                val r = rnd.nextDouble()
                if (r < 0.4 && b.isNotEmpty()) b.removeAt(rnd.nextInt(b.size))
                else if (r < 0.8) b.add(rnd.nextInt(b.size + 1), rnd.nextInt(alphabet).toString())
                else if (b.isNotEmpty()) b[rnd.nextInt(b.size)] = rnd.nextInt(alphabet).toString()
            }
            val res = TextDiff.diff(a, b)
            assertFalse(res.truncated)
            val l = lcs(a, b)
            assertEquals("case $case removed", a.size - l, res.removed)
            assertEquals("case $case added", b.size - l, res.added)
            assertEquals("case $case unchanged", l, res.unchanged)
            assertEquals("case $case rebuilt", b, apply(res.ops, a))
        }
    }

    @Test
    fun aHugeDifferenceIsReportedAsOneReplacement() {
        val rnd = Random(3)
        val a = List(400) { rnd.nextInt(1000).toString() }
        val b = List(400) { (1000 + rnd.nextInt(1000)).toString() }
        val r = TextDiff.diff(a, b, maxEdits = 50)
        assertTrue(r.truncated)
        assertEquals(400, r.removed + r.unchanged)
        assertEquals(400, r.added + r.unchanged)
        assertEquals(b, apply(r.ops, a))
    }

    @Test
    fun fewScatteredEditsInALongTextAreFastAndExact() {
        val a = List(5000) { "w$it" }
        val b = a.toMutableList()
        for (i in 0 until 5000 step 100) b[i] = "changed$i"
        val r = TextDiff.diff(a, b)
        assertFalse(r.truncated)
        assertEquals(50, r.removed); assertEquals(50, r.added)
    }

    @Test
    fun tokenizeNormalizesLigaturesAndSplitsOnAnyWhiteSpace() {
        assertEquals(listOf("final", "ofice", "line2"), TextDiff.tokenize("  \uFB01nal \t ofice\n\nline2  "))
        assertTrue(TextDiff.tokenize("   \n ").isEmpty())
    }
}
