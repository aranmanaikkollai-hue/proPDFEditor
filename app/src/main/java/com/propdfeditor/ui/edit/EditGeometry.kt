package com.propdfeditor.ui.edit

import com.propdf.pdfedit.engine.ImageInfo
import com.propdf.pdfedit.engine.PageInfo
import com.propdf.pdfedit.geometry.PointPds
import com.propdf.pdfedit.geometry.RectPds
import com.propdf.pdfedit.ops.DeleteImage
import com.propdf.pdfedit.ops.EditOperation
import com.propdf.pdfedit.ops.ImageRef
import com.propdf.pdfedit.ops.TransformImage
import kotlin.math.min

/**
 * Pure helpers of the Edit PDF screen: tap to Page Display Space (PDS) conversion, image placement and the
 * "which existing images are on the page now" question. No Android types, so they are unit tested on the JVM.
 */
object EditGeometry {

    /** A new image is placed this fraction of the page width wide (limited by page height). */
    const val IMAGE_WIDTH_FRACTION = 0.4

    /** An image is never made smaller than this on its shorter side, in points. */
    const val MIN_SIDE_PTS = 12.0

    /**
     * Converts a tap inside the shown page picture (origin top-left, y down, [viewW] x [viewH] pixels) to PDS
     * (points, origin bottom-left, y up). Returns null when any size is not positive.
     */
    fun tapToPds(px: Double, py: Double, viewW: Double, viewH: Double, pageW: Double, pageH: Double): PointPds? {
        if (viewW <= 0.0 || viewH <= 0.0 || pageW <= 0.0 || pageH <= 0.0) return null
        val x = (px / viewW * pageW).coerceIn(0.0, pageW)
        val y = (pageH - py / viewH * pageH).coerceIn(0.0, pageH)
        return PointPds(x, y)
    }

    /** Size in points for a new image of [imgW] x [imgH] pixels: 40% of the page width, at most 80% of its height. */
    fun defaultImageSize(imgW: Int, imgH: Int, pageW: Double, pageH: Double): Pair<Double, Double> {
        if (imgW <= 0 || imgH <= 0 || pageW <= 0.0 || pageH <= 0.0) return Pair(0.0, 0.0)
        var w = pageW * IMAGE_WIDTH_FRACTION
        var h = w * imgH / imgW
        if (h > pageH * 0.8) {
            h = pageH * 0.8
            w = h * imgW / imgH
        }
        return Pair(w, h)
    }

    /** A [w] x [h] rectangle centred on [center], moved as little as needed to lie inside the page. */
    fun boundsAround(center: PointPds, w: Double, h: Double, pageW: Double, pageH: Double): RectPds {
        val cw = min(w, pageW)
        val ch = min(h, pageH)
        val left = (center.x - cw / 2).coerceIn(0.0, pageW - cw)
        val bottom = (center.y - ch / 2).coerceIn(0.0, pageH - ch)
        return RectPds(left, bottom, left + cw, bottom + ch)
    }

    /** [b] moved so that its centre is at [center] (kept inside the page). Size is unchanged. */
    fun moved(b: RectPds, center: PointPds, pageW: Double, pageH: Double): RectPds =
        boundsAround(center, b.width, b.height, pageW, pageH)

    /**
     * [b] scaled about its centre by [factor], kept inside the page. If the result would be thinner than
     * [MIN_SIDE_PTS], [b] is returned unchanged.
     */
    fun scaled(b: RectPds, factor: Double, pageW: Double, pageH: Double): RectPds {
        var w = b.width * factor
        var h = b.height * factor
        if (min(w, h) < MIN_SIDE_PTS) return b
        if (w > pageW || h > pageH) {
            val f = min(pageW / w, pageH / h)
            w *= f
            h *= f
        }
        return boundsAround(PointPds((b.left + b.right) / 2, (b.bottom + b.top) / 2), w, h, pageW, pageH)
    }

    /**
     * The images of [page] that exist after the active [ops]: deleted ones are gone, moved ones have their new
     * bounds. Drawing order is kept (later = on top).
     */
    fun effectiveImages(page: PageInfo, ops: List<EditOperation>): List<ImageInfo> {
        val bounds = LinkedHashMap<ImageRef, RectPds>()
        for (image in page.images) bounds[image.ref] = image.bounds
        for (op in ops) {
            if (op.pageIndex != page.pageIndex) continue
            when (op) {
                is TransformImage -> if (bounds.containsKey(op.target)) bounds[op.target] = op.newBounds
                is DeleteImage -> bounds.remove(op.target)
                else -> Unit
            }
        }
        return bounds.map { ImageInfo(it.key, it.value) }
    }

    /** The topmost image that contains [p], or null. */
    fun hitImage(images: List<ImageInfo>, p: PointPds): ImageInfo? =
        images.lastOrNull { p.x >= it.bounds.left && p.x <= it.bounds.right && p.y >= it.bounds.bottom && p.y <= it.bounds.top }
}
