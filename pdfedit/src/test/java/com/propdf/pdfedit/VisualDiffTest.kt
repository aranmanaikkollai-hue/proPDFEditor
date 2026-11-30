package com.propdf.pdfedit

import com.propdf.pdfedit.compare.VisualDiff
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VisualDiffTest {

    private fun page(w: Int, h: Int, fill: Int = 255) = ByteArray(w * h) { fill.toByte() }

    private fun block(p: ByteArray, w: Int, x0: Int, y0: Int, size: Int, value: Int = 0) {
        for (y in y0 until y0 + size) for (x in x0 until x0 + size) p[y * w + x] = value.toByte()
    }

    @Test
    fun identicalPagesHaveNoChange() {
        val a = page(64, 64)
        block(a, 64, 10, 10, 8)
        val r = VisualDiff.compare(a, 64, 64, a.copyOf(), 64, 64)
        assertEquals(0L, r.changedPixels)
        assertEquals(0.0, r.percent, 0.0)
        assertNull(r.boundingBox)
        assertEquals(0, r.regions.size)
    }

    @Test
    fun aBlockOfChangeIsCountedMeasuredAndBoxed() {
        val a = page(64, 64)
        val b = page(64, 64)
        block(a, 64, 5, 5, 10)
        val r = VisualDiff.compare(a, 64, 64, b, 64, 64)
        assertEquals(100L, r.changedPixels)
        assertEquals(100.0 * 100 / 4096, r.percent, 1e-9)
        assertArrayEquals(intArrayOf(5, 5, 15, 15), r.boundingBox)
        assertEquals(1, r.regions.size)
        assertArrayEquals(intArrayOf(5, 5, 15, 15), r.regions[0])
    }

    @Test
    fun theThresholdDecidesWhatCountsAsChanged() {
        val a = page(8, 8, 100)
        assertEquals(0L, VisualDiff.compare(a, 8, 8, page(8, 8, 124), 8, 8, threshold = 24).changedPixels)
        assertEquals(64L, VisualDiff.compare(a, 8, 8, page(8, 8, 125), 8, 8, threshold = 24).changedPixels)
    }

    @Test
    fun farApartChangesAreTwoRegionsAndNearbyOnesAreOne() {
        val far = page(64, 64)
        block(far, 64, 5, 5, 10)
        block(far, 64, 50, 50, 10)
        assertEquals(2, VisualDiff.compare(far, 64, 64, page(64, 64), 64, 64).regions.size)

        val near = page(64, 64)
        block(near, 64, 5, 5, 10)
        block(near, 64, 30, 5, 10)
        val r = VisualDiff.compare(near, 64, 64, page(64, 64), 64, 64)
        assertEquals(1, r.regions.size)
        assertArrayEquals(intArrayOf(5, 5, 40, 15), r.regions[0])
    }

    @Test
    fun theLargestRegionComesFirst() {
        val a = page(128, 64)
        block(a, 128, 4, 4, 4)
        block(a, 128, 90, 20, 20)
        val r = VisualDiff.compare(a, 128, 64, page(128, 64), 128, 64)
        assertEquals(2, r.regions.size)
        assertArrayEquals(intArrayOf(90, 20, 110, 40), r.regions[0])
    }

    @Test
    fun aLargerPageCountsItsExtraAreaAsWhitePaper() {
        val a = page(10, 10)
        val bWhite = page(20, 20)
        assertEquals(0L, VisualDiff.compare(a, 10, 10, bWhite, 20, 20).changedPixels)
        val bInk = page(20, 20)
        block(bInk, 20, 15, 15, 5)
        val r = VisualDiff.compare(a, 10, 10, bInk, 20, 20)
        assertEquals(25L, r.changedPixels)
        assertEquals(20, r.width); assertEquals(20, r.height)
        assertEquals(25.0 / 400 * 100, r.percent, 1e-9)
    }

    @Test
    fun theDifferencePictureColoursRemovedAndAddedInk() {
        val a = page(4, 1)
        val b = page(4, 1)
        a[0] = 0                // ink only in A: removed
        b[1] = 0                // ink only in B: added
        a[2] = 100; b[2] = 110  // unchanged: averaged and lightened
        val r = VisualDiff.compare(a, 4, 1, b, 4, 1, makeImage = true)
        val img = r.image!!
        assertEquals(0xFFE53935.toInt(), img[0])
        assertEquals(0xFF43A047.toInt(), img[1])
        assertEquals(0xFFDADADA.toInt(), img[2])
        assertEquals(0xFFFFFFFF.toInt(), img[3])
    }

    @Test
    fun noPictureIsMadeUnlessRequested() {
        assertNull(VisualDiff.compare(page(4, 4), 4, 4, page(4, 4), 4, 4).image)
        assertNotNull(VisualDiff.compare(page(4, 4), 4, 4, page(4, 4), 4, 4, makeImage = true).image)
    }

    @Test
    fun emptyPagesAreHandled() {
        val r = VisualDiff.compare(ByteArray(0), 0, 0, ByteArray(0), 0, 0)
        assertEquals(0L, r.changedPixels)
        assertEquals(0.0, r.percent, 0.0)
    }
}
