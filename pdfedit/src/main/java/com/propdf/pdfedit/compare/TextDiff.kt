package com.propdf.pdfedit.compare

import java.text.Normalizer

/**
 * Word-level difference between two texts (Myers' O(ND) algorithm, with common start and end trimmed first). Pure code,
 * unit tested on the JVM. The result is a minimal edit script: the number of removed and added words is the smallest possible.
 */
object TextDiff {

    sealed interface Op {
        class Equal(val count: Int) : Op
        class Delete(val words: List<String>) : Op
        class Insert(val words: List<String>) : Op
    }

    class Result(
        val ops: List<Op>,
        val added: Int,
        val removed: Int,
        val unchanged: Int,
        /** True when the texts differed by more than the edit limit and the middle part was reported as one replacement. */
        val truncated: Boolean
    )

    private val WHITESPACE = Regex("\\s+")

    /** Splits text into words at white space after Unicode compatibility normalisation (so ligatures and full-width letters compare equal). */
    fun tokenize(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKC).split(WHITESPACE).filter { it.isNotEmpty() }

    fun diff(a: List<String>, b: List<String>, maxEdits: Int = 2000): Result {
        val n0 = a.size
        val m0 = b.size
        var prefix = 0
        while (prefix < n0 && prefix < m0 && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < n0 - prefix && suffix < m0 - prefix && a[n0 - 1 - suffix] == b[m0 - 1 - suffix]) suffix++
        val midA = a.subList(prefix, n0 - suffix)
        val midB = b.subList(prefix, m0 - suffix)

        val raw = ArrayList<Op>()
        if (prefix > 0) raw.add(Op.Equal(prefix))
        val truncated = middle(midA, midB, maxEdits, raw)
        if (suffix > 0) raw.add(Op.Equal(suffix))
        return summarise(raw, truncated)
    }

    /** Appends single-step operations for the middle part; returns true when the edit limit was exceeded. */
    private fun middle(a: List<String>, b: List<String>, maxEdits: Int, out: MutableList<Op>): Boolean {
        val n = a.size
        val m = b.size
        if (n == 0 && m == 0) return false
        if (n == 0) { out.add(Op.Insert(ArrayList(b))); return false }
        if (m == 0) { out.add(Op.Delete(ArrayList(a))); return false }

        val mx = minOf(n + m, maxEdits)
        val off = mx + 1
        val v = IntArray(2 * mx + 3)
        val trace = ArrayList<IntArray>()   // trace[d] = v[-(d+1)..(d+1)] before iteration d, index k + d + 1
        var found = -1
        var d = 0
        while (d <= mx && found < 0) {
            trace.add(v.copyOfRange(off - d - 1, off + d + 2))
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[off + k - 1] < v[off + k + 1])) v[off + k + 1] else v[off + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) { x++; y++ }
                v[off + k] = x
                if (x >= n && y >= m) { found = d; break }
                k += 2
            }
            d++
        }
        if (found < 0) {
            out.add(Op.Delete(ArrayList(a)))
            out.add(Op.Insert(ArrayList(b)))
            return true
        }

        val reversed = ArrayList<Op>()
        var x = n
        var y = m
        var step = found
        while (step > 0) {
            val snap = trace[step]
            val k = x - y
            val prevK = if (k == -step || (k != step && snap[k - 1 + step + 1] < snap[k + 1 + step + 1])) k + 1 else k - 1
            val prevX = snap[prevK + step + 1]
            val prevY = prevX - prevK
            while (x > prevX && y > prevY) { reversed.add(Op.Equal(1)); x--; y-- }
            if (x == prevX) reversed.add(Op.Insert(listOf(b[prevY]))) else reversed.add(Op.Delete(listOf(a[prevX])))
            x = prevX
            y = prevY
            step--
        }
        while (x > 0 && y > 0) { reversed.add(Op.Equal(1)); x--; y-- }
        reversed.reverse()
        out.addAll(reversed)
        return false
    }

    /** Merges neighbouring operations; between two runs of equal words all deletions are listed first, then all insertions. */
    private fun summarise(raw: List<Op>, truncated: Boolean): Result {
        val out = ArrayList<Op>()
        var equal = 0
        val dels = ArrayList<String>()
        val ins = ArrayList<String>()
        var added = 0
        var removed = 0
        var unchanged = 0
        fun flushChanges() {
            if (dels.isNotEmpty()) { out.add(Op.Delete(ArrayList(dels))); removed += dels.size; dels.clear() }
            if (ins.isNotEmpty()) { out.add(Op.Insert(ArrayList(ins))); added += ins.size; ins.clear() }
        }
        fun flushEqual() {
            if (equal > 0) { out.add(Op.Equal(equal)); unchanged += equal; equal = 0 }
        }
        for (op in raw) {
            when (op) {
                is Op.Equal -> { flushChanges(); equal += op.count }
                is Op.Delete -> { flushEqual(); dels.addAll(op.words) }
                is Op.Insert -> { flushEqual(); ins.addAll(op.words) }
            }
        }
        flushChanges()
        flushEqual()
        return Result(out, added, removed, unchanged, truncated)
    }
}
