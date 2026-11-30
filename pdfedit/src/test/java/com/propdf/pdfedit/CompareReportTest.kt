package com.propdf.pdfedit

import com.propdf.pdfedit.compare.CompareReport
import com.propdf.pdfedit.compare.CompareResult
import com.propdf.pdfedit.compare.CompareWarning
import com.propdf.pdfedit.compare.PageComparison
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompareReportTest {

    private fun row(a: Int?, b: Int?, added: Int = 0, removed: Int = 0, percent: Double? = 0.0, addedWords: List<String> = emptyList(), removedWords: List<String> = emptyList(), sizeDiffers: Boolean = false) =
        PageComparison(a, b, 1.0, added, removed, 10, false, addedWords, removedWords, percent, emptyList(), null, sizeDiffers)

    @Test
    fun identicalDocuments() {
        val result = CompareResult(2, 2, listOf(row(0, 0), row(1, 1)), 72, emptySet())
        assertTrue(result.identical)
        assertEquals(2, result.identicalPages)
        val text = CompareReport.format(result, "a.pdf", "b.pdf")
        assertTrue(text.contains("The documents are identical."))
        assertTrue(text.contains("A page 1 = B page 1: identical"))
    }

    @Test
    fun countsAndLinesForChangedAndOneSidedPages() {
        val result = CompareResult(
            3, 3,
            listOf(
                row(0, 0),
                row(1, 1, added = 3, removed = 1, percent = 0.5, addedWords = listOf("x", "y", "z"), removedWords = listOf("q")),
                row(2, null),
                row(null, 2)
            ),
            72, setOf(CompareWarning.PAGE_COUNT_DIFFERS)
        )
        assertFalse(result.identical)
        assertEquals(1, result.identicalPages); assertEquals(1, result.changedPages)
        assertEquals(1, result.pagesOnlyInA); assertEquals(1, result.pagesOnlyInB)
        assertEquals(3, result.wordsAdded); assertEquals(1, result.wordsRemoved)
        val text = CompareReport.format(result, "a.pdf", "b.pdf")
        assertTrue(text.contains("Identical pages: 1, changed pages: 1, only in A: 1, only in B: 1"))
        assertTrue(text.contains("A page 2 ~ B page 2: +3 / -1 words, 0.50% of the page differs"))
        assertTrue(text.contains("  added: x y z"))
        assertTrue(text.contains("  removed: q"))
        assertTrue(text.contains("A page 3: only in A (removed)"))
        assertTrue(text.contains("B page 3: only in B (added)"))
        assertTrue(text.contains("different numbers of pages"))
    }

    @Test
    fun longSamplesAreCutWithTheRemainingCount() {
        val words = (1..30).map { "w$it" }
        val result = CompareResult(1, 1, listOf(row(0, 0, added = 30, addedWords = words)), 72, emptySet())
        val text = CompareReport.format(result, "a", "b", maxSampleWords = 5)
        assertTrue(text.contains("added: w1 w2 w3 w4 w5 ... (25 more)"))
    }

    @Test
    fun aPageSizeChangeMakesAPageNonIdentical() {
        val r = row(0, 0, sizeDiffers = true)
        assertFalse(r.identical)
        assertTrue(CompareReport.format(CompareResult(1, 1, listOf(r), 72, emptySet()), "a", "b").contains("page size differs"))
    }

    @Test
    fun visualChangeAloneMakesAPageNonIdentical() {
        assertFalse(row(0, 0, percent = 0.2).identical)
        assertTrue(row(0, 0, percent = null).identical) // pictures not compared: only the words decide
    }
}
