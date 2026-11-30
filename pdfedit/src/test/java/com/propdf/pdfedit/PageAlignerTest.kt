package com.propdf.pdfedit

import com.propdf.pdfedit.compare.PageAligner
import com.propdf.pdfedit.compare.PagePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageAlignerTest {
    private fun s(text: String): Set<String> = text.split(" ").toSet()

    private val p1 = s("alpha beta gamma delta epsilon")
    private val p2 = s("one two three four five")
    private val p3 = s("red green blue yellow pink")
    private val p4 = s("cat dog bird fish cow")

    private fun shape(pairs: List<PagePair>) = pairs.map { Pair(it.a, it.b) }

    @Test
    fun identicalDocumentsMatchPageForPage() {
        assertEquals(listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2), Pair(3, 3)), shape(PageAligner.align(listOf(p1, p2, p3, p4), listOf(p1, p2, p3, p4))))
    }

    @Test
    fun aRemovedPageDoesNotShiftTheRest() {
        val r = PageAligner.align(listOf(p1, p2, p3, p4), listOf(p1, p3, p4))
        assertEquals(listOf(Pair(0, 0), Pair(1, null), Pair(2, 1), Pair(3, 2)), shape(r))
    }

    @Test
    fun anInsertedPageDoesNotShiftTheRest() {
        val extra = s("brand new page words here")
        val r = PageAligner.align(listOf(p1, p2, p3, p4), listOf(p1, extra, p2, p3, p4))
        assertEquals(listOf(Pair(0, 0), Pair(null, 1), Pair(1, 2), Pair(2, 3), Pair(3, 4)), shape(r))
    }

    @Test
    fun aRewrittenPageIsAChangedPageNotARemovalPlusAnAddition() {
        val rewritten = s("completely different words appear here")
        val r = PageAligner.align(listOf(p1, p2, p3, p4), listOf(p1, rewritten, p3, p4))
        assertEquals(listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2), Pair(3, 3)), shape(r))
        assertTrue(r[1].similarity < 0.5)
    }

    @Test
    fun aLightlyEditedPageStillMatches() {
        val edited = s("one two three four SIX")
        val r = PageAligner.align(listOf(p1, p2, p3, p4), listOf(p1, edited, p3, p4))
        assertEquals(listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2), Pair(3, 3)), shape(r))
        assertTrue(r[1].similarity >= 0.5)
    }

    @Test
    fun surplusPagesStayOneSided() {
        val r = PageAligner.align(listOf(p1), listOf(p1, p2, p3))
        assertEquals(listOf(Pair(0, 0), Pair(null, 1), Pair(null, 2)), shape(r))
    }

    @Test
    fun emptyAndBlankDocuments() {
        assertTrue(PageAligner.align(emptyList(), emptyList()).isEmpty())
        assertEquals(listOf(Pair(null, 0), Pair(null, 1)), shape(PageAligner.align(emptyList(), listOf(p1, p2))))
        assertEquals(listOf(Pair(0, 0), Pair(1, 1)), shape(PageAligner.align(listOf(emptySet(), emptySet()), listOf(emptySet(), emptySet()))))
        assertEquals(listOf(Pair(0, null), Pair(1, 0)), shape(PageAligner.align(listOf(emptySet(), p1), listOf(p1))))
    }

    @Test
    fun hugeDocumentsFallBackToMatchingByPosition() {
        val a = List(10) { p1 }
        val b = List(8) { p1 }
        val r = PageAligner.align(a, b, maxCells = 10L)
        assertEquals(10, r.size)
        assertEquals(Pair(7, 7), Pair(r[7].a, r[7].b))
        assertEquals(Pair(8, null), Pair(r[8].a, r[8].b))
    }

    @Test
    fun similarityIsTheJaccardIndex() {
        assertEquals(1.0, PageAligner.similarity(p1, p1), 1e-9)
        assertEquals(0.0, PageAligner.similarity(p1, p2), 1e-9)
        assertEquals(1.0, PageAligner.similarity(emptySet(), emptySet()), 1e-9)
        assertEquals(0.0, PageAligner.similarity(emptySet(), p1), 1e-9)
        assertEquals(2.0 / 4.0, PageAligner.similarity(s("a b c"), s("b c d")), 1e-9)
    }
}
