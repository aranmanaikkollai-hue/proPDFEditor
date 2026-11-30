package com.propdf.pdfedit.compare

import kotlin.math.abs
import kotlin.math.max

class VisualDiffResult(
    /** Size of the compared area: the larger of the two pages in each direction. */
    val width: Int,
    val height: Int,
    val changedPixels: Long,
    /** Regions of change as [left, top, right, bottom] in pixels (right and bottom exclusive), largest first. */
    val regions: List<IntArray>,
    /** [left, top, right, bottom] around all changes, or null when nothing changed. */
    val boundingBox: IntArray?,
    /** ARGB picture of the differences (see [VisualDiff.compare]) or null when not requested. */
    val image: IntArray?
) {
    val totalPixels: Long get() = width.toLong() * height
    val percent: Double get() = if (totalPixels == 0L) 0.0 else changedPixels * 100.0 / totalPixels
}

/**
 * Pixel comparison of two rendered pages (8-bit gray, row by row). Where one page is smaller the missing area counts as
 * white paper. A pixel is changed when the two grays differ by more than the threshold. Pure code, unit tested on the JVM.
 */
object VisualDiff {
    private const val MAX_REGIONS = 50
    private const val MIN_CELL_PIXELS = 2
    private const val RED = 0xFFE53935.toInt()     // ink only in A: removed
    private const val GREEN = 0xFF43A047.toInt()   // ink only in B: added

    fun compare(
        a: ByteArray, aw: Int, ah: Int,
        b: ByteArray, bw: Int, bh: Int,
        threshold: Int = 24,
        makeImage: Boolean = false,
        cell: Int = 16
    ): VisualDiffResult {
        val w = max(aw, bw)
        val h = max(ah, bh)
        if (w <= 0 || h <= 0) return VisualDiffResult(w, h, 0L, emptyList(), null, null)
        val cols = (w + cell - 1) / cell
        val rows = (h + cell - 1) / cell
        val count = IntArray(cols * rows)
        val minX = IntArray(cols * rows) { Int.MAX_VALUE }
        val minY = IntArray(cols * rows) { Int.MAX_VALUE }
        val maxX = IntArray(cols * rows) { -1 }
        val maxY = IntArray(cols * rows) { -1 }
        val image = if (makeImage) IntArray(w * h) else null
        var changed = 0L
        var bl = Int.MAX_VALUE
        var bt = Int.MAX_VALUE
        var br = -1
        var bb = -1

        for (y in 0 until h) {
            for (x in 0 until w) {
                val av = if (x < aw && y < ah) a[y * aw + x].toInt() and 0xFF else 255
                val bv = if (x < bw && y < bh) b[y * bw + x].toInt() and 0xFF else 255
                if (abs(av - bv) > threshold) {
                    changed++
                    val c = (y / cell) * cols + (x / cell)
                    count[c]++
                    if (x < minX[c]) minX[c] = x
                    if (y < minY[c]) minY[c] = y
                    if (x > maxX[c]) maxX[c] = x
                    if (y > maxY[c]) maxY[c] = y
                    if (x < bl) bl = x
                    if (y < bt) bt = y
                    if (x > br) br = x
                    if (y > bb) bb = y
                    if (image != null) image[y * w + x] = if (av < bv) RED else GREEN
                } else if (image != null) {
                    val g = (av + bv) / 2
                    val light = 255 - (255 - g) / 4
                    image[y * w + x] = (0xFF shl 24) or (light shl 16) or (light shl 8) or light
                }
            }
        }
        val box = if (changed > 0) intArrayOf(bl, bt, br + 1, bb + 1) else null
        return VisualDiffResult(w, h, changed, regionsOf(count, minX, minY, maxX, maxY, cols, rows), box, image)
    }

    /** Joins cells that hold changes and lie within two cells of each other into regions with tight bounding boxes. */
    private fun regionsOf(count: IntArray, minX: IntArray, minY: IntArray, maxX: IntArray, maxY: IntArray, cols: Int, rows: Int): List<IntArray> {
        val seen = BooleanArray(count.size)
        val regions = ArrayList<IntArray>()
        val stack = ArrayList<Int>()
        for (start in count.indices) {
            if (seen[start] || count[start] < MIN_CELL_PIXELS) continue
            var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var bo = -1
            seen[start] = true
            stack.add(start)
            while (stack.isNotEmpty()) {
                val c = stack.removeAt(stack.size - 1)
                if (minX[c] < l) l = minX[c]
                if (minY[c] < t) t = minY[c]
                if (maxX[c] > r) r = maxX[c]
                if (maxY[c] > bo) bo = maxY[c]
                val cx = c % cols
                val cy = c / cols
                for (dy in -2..2) {
                    val ny = cy + dy
                    if (ny < 0 || ny >= rows) continue
                    for (dx in -2..2) {
                        val nx = cx + dx
                        if (nx < 0 || nx >= cols) continue
                        val nc = ny * cols + nx
                        if (!seen[nc] && count[nc] >= MIN_CELL_PIXELS) {
                            seen[nc] = true
                            stack.add(nc)
                        }
                    }
                }
            }
            regions.add(intArrayOf(l, t, r + 1, bo + 1))
        }
        regions.sortByDescending { (it[2] - it[0]).toLong() * (it[3] - it[1]) }
        return if (regions.size > MAX_REGIONS) regions.subList(0, MAX_REGIONS).toList() else regions
    }
}
