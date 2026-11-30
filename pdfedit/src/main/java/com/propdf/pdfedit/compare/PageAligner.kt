package com.propdf.pdfedit.compare

import kotlin.math.abs

/** One row of a page-by-page comparison. [a] or [b] is null when the page exists in only one document. */
class PagePair(val a: Int?, val b: Int?, val similarity: Double)

/**
 * Decides which page of document A corresponds to which page of document B, so that an inserted or removed page does not
 * make every later page look different. Pages are described by their word sets; a weighted longest-common-subsequence over
 * the page similarity (Jaccard index) keeps both documents in order. Pure code, unit tested on the JVM.
 */
object PageAligner {

    fun similarity(x: Set<String>, y: Set<String>): Double {
        if (x.isEmpty() && y.isEmpty()) return 1.0
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val small = if (x.size <= y.size) x else y
        val large = if (x.size <= y.size) y else x
        var common = 0
        for (w in small) if (w in large) common++
        return common.toDouble() / (x.size + y.size - common)
    }

    /**
     * [threshold]: pages at least this similar may be matched. When the comparison would need more than [maxCells] steps the
     * pages are simply matched by position.
     */
    fun align(a: List<Set<String>>, b: List<Set<String>>, threshold: Double = 0.5, maxCells: Long = 250_000L): List<PagePair> {
        val n = a.size
        val m = b.size
        if (n == 0 && m == 0) return emptyList()
        if ((n + 1).toLong() * (m + 1) > maxCells) return byPosition(a, b)

        val dp = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) {
            for (j in 1..m) {
                var best = maxOf(dp[i - 1][j], dp[i][j - 1])
                val s = similarity(a[i - 1], b[j - 1])
                if (s >= threshold) best = maxOf(best, dp[i - 1][j - 1] + s)
                dp[i][j] = best
            }
        }
        val reversed = ArrayList<PagePair>()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0) {
                val s = similarity(a[i - 1], b[j - 1])
                if (s >= threshold && abs(dp[i][j] - (dp[i - 1][j - 1] + s)) < 1e-9) {
                    reversed.add(PagePair(i - 1, j - 1, s)); i--; j--
                    continue
                }
            }
            if (i > 0 && (j == 0 || abs(dp[i][j] - dp[i - 1][j]) < 1e-9)) {
                reversed.add(PagePair(i - 1, null, 0.0)); i--
            } else {
                reversed.add(PagePair(null, j - 1, 0.0)); j--
            }
        }
        reversed.reverse()
        return pairUpReplacements(reversed, a, b)
    }

    private fun byPosition(a: List<Set<String>>, b: List<Set<String>>): List<PagePair> {
        val out = ArrayList<PagePair>()
        for (i in 0 until maxOf(a.size, b.size)) {
            out.add(
                PagePair(
                    if (i < a.size) i else null,
                    if (i < b.size) i else null,
                    if (i < a.size && i < b.size) similarity(a[i], b[i]) else 0.0
                )
            )
        }
        return out
    }

    /**
     * A run of unmatched pages between two matches is a page that was rewritten, not removed and added: its A pages and B pages
     * are paired in order (as changed pages); only the surplus stays one-sided.
     */
    private fun pairUpReplacements(pairs: List<PagePair>, a: List<Set<String>>, b: List<Set<String>>): List<PagePair> {
        val out = ArrayList<PagePair>()
        var idx = 0
        while (idx < pairs.size) {
            if (pairs[idx].a != null && pairs[idx].b != null) { out.add(pairs[idx]); idx++; continue }
            val onlyA = ArrayList<Int>()
            val onlyB = ArrayList<Int>()
            while (idx < pairs.size && (pairs[idx].a == null || pairs[idx].b == null)) {
                pairs[idx].a?.let { onlyA.add(it) }
                pairs[idx].b?.let { onlyB.add(it) }
                idx++
            }
            val common = minOf(onlyA.size, onlyB.size)
            for (k in 0 until common) out.add(PagePair(onlyA[k], onlyB[k], similarity(a[onlyA[k]], b[onlyB[k]])))
            for (k in common until onlyA.size) out.add(PagePair(onlyA[k], null, 0.0))
            for (k in common until onlyB.size) out.add(PagePair(null, onlyB[k], 0.0))
        }
        return out
    }
}
