package com.propdfeditor.ui.edit

import com.propdf.pdfedit.engine.ImageInfo
import com.propdf.pdfedit.engine.PageInfo
import com.propdf.pdfedit.geometry.PointPds
import com.propdf.pdfedit.geometry.RectPds
import com.propdf.pdfedit.ops.AddText
import com.propdf.pdfedit.ops.DeleteImage
import com.propdf.pdfedit.ops.ImageRef
import com.propdf.pdfedit.ops.TransformImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EditGeometryTest {

    private val eps = 1e-9

    @Test
    fun tapToPds_flipsYAndScales() {
        // a 600x800 picture of a 300x400 pt page: pixel (150, 200) is the page centre
        val p = EditGeometry.tapToPds(150.0, 200.0, 600.0, 800.0, 300.0, 400.0)!!
        assertEquals(75.0, p.x, eps)
        assertEquals(300.0, p.y, eps)
        val topLeft = EditGeometry.tapToPds(0.0, 0.0, 600.0, 800.0, 300.0, 400.0)!!
        assertEquals(0.0, topLeft.x, eps)
        assertEquals(400.0, topLeft.y, eps)
        val bottomRight = EditGeometry.tapToPds(600.0, 800.0, 600.0, 800.0, 300.0, 400.0)!!
        assertEquals(300.0, bottomRight.x, eps)
        assertEquals(0.0, bottomRight.y, eps)
    }

    @Test
    fun tapToPds_clampsOutsideAndRejectsBadSizes() {
        val p = EditGeometry.tapToPds(-50.0, 9999.0, 600.0, 800.0, 300.0, 400.0)!!
        assertEquals(0.0, p.x, eps)
        assertEquals(0.0, p.y, eps)
        assertNull(EditGeometry.tapToPds(1.0, 1.0, 0.0, 800.0, 300.0, 400.0))
        assertNull(EditGeometry.tapToPds(1.0, 1.0, 600.0, 800.0, 0.0, 400.0))
    }

    @Test
    fun defaultImageSize_usesFortyPercentOfWidthAndKeepsAspect() {
        val (w, h) = EditGeometry.defaultImageSize(400, 200, 600.0, 800.0)
        assertEquals(240.0, w, eps)
        assertEquals(120.0, h, eps)
    }

    @Test
    fun defaultImageSize_limitsVeryTallImagesToEightyPercentOfHeight() {
        val (w, h) = EditGeometry.defaultImageSize(100, 1000, 600.0, 800.0)
        assertEquals(640.0, h, eps)
        assertEquals(64.0, w, eps)
    }

    @Test
    fun boundsAround_staysInsideThePage() {
        val b = EditGeometry.boundsAround(PointPds(5.0, 5.0), 100.0, 50.0, 600.0, 800.0)
        assertEquals(0.0, b.left, eps)
        assertEquals(0.0, b.bottom, eps)
        assertEquals(100.0, b.width, eps)
        assertEquals(50.0, b.height, eps)
        val c = EditGeometry.boundsAround(PointPds(599.0, 799.0), 100.0, 50.0, 600.0, 800.0)
        assertEquals(600.0, c.right, eps)
        assertEquals(800.0, c.top, eps)
    }

    @Test
    fun moved_keepsSizeAndCentresOnTarget() {
        val b = RectPds(10.0, 10.0, 110.0, 60.0)
        val m = EditGeometry.moved(b, PointPds(300.0, 400.0), 600.0, 800.0)
        assertEquals(250.0, m.left, eps)
        assertEquals(375.0, m.bottom, eps)
        assertEquals(100.0, m.width, eps)
        assertEquals(50.0, m.height, eps)
    }

    @Test
    fun scaled_growsAboutTheCentre() {
        val b = RectPds(100.0, 100.0, 200.0, 150.0)
        val s = EditGeometry.scaled(b, 1.5, 600.0, 800.0)
        assertEquals(150.0, s.width, eps)
        assertEquals(75.0, s.height, eps)
        assertEquals(75.0, s.left, eps)
        assertEquals(87.5, s.bottom, eps)
    }

    @Test
    fun scaled_refusesToGoBelowMinimumAndLimitsToPage() {
        val small = RectPds(0.0, 0.0, 20.0, 20.0)
        assertSame(small, EditGeometry.scaled(small, 0.5, 600.0, 800.0))
        val big = RectPds(0.0, 0.0, 500.0, 400.0)
        val s = EditGeometry.scaled(big, 2.0, 600.0, 800.0)
        assertEquals(600.0, s.width, eps)
        assertEquals(480.0, s.height, eps)
    }

    private fun page(): PageInfo {
        val a = ImageInfo(ImageRef(0, 0, "Im0"), RectPds(0.0, 0.0, 100.0, 100.0))
        val b = ImageInfo(ImageRef(0, 1, "Im1"), RectPds(50.0, 50.0, 150.0, 150.0))
        return PageInfo(0, 600.0, 800.0, 0, listOf(a, b), 0, 0)
    }

    @Test
    fun effectiveImages_appliesDeleteAndTransformInOrder() {
        val page = page()
        val ops = listOf(
            TransformImage("t1", 0, ImageRef(0, 0, "Im0"), RectPds(200.0, 200.0, 260.0, 260.0)),
            DeleteImage("d1", 0, ImageRef(0, 1, "Im1")),
            AddText("x", 0, "hello", PointPds(10.0, 10.0), 12.0)
        )
        val result = EditGeometry.effectiveImages(page, ops)
        assertEquals(1, result.size)
        assertEquals(ImageRef(0, 0, "Im0"), result[0].ref)
        assertEquals(200.0, result[0].bounds.left, eps)
    }

    @Test
    fun effectiveImages_ignoresOperationsOfOtherPagesAndUnknownTargets() {
        val page = page()
        val ops = listOf(
            DeleteImage("d1", 1, ImageRef(1, 0, "Im0")),
            TransformImage("t1", 0, ImageRef(0, 9, "ImX"), RectPds(1.0, 1.0, 2.0, 2.0))
        )
        assertEquals(2, EditGeometry.effectiveImages(page, ops).size)
    }

    @Test
    fun hitImage_picksTheTopmostAndNullOutside() {
        val images = page().images
        // (75, 75) is inside both; the later image is drawn on top
        assertEquals(1, EditGeometry.hitImage(images, PointPds(75.0, 75.0))!!.ref.ordinal)
        assertEquals(0, EditGeometry.hitImage(images, PointPds(10.0, 10.0))!!.ref.ordinal)
        assertNull(EditGeometry.hitImage(images, PointPds(400.0, 400.0)))
        assertNotNull(EditGeometry.hitImage(images, PointPds(150.0, 150.0)))
    }
}
