package com.propdf.pdfedit.compare

import com.propdf.pdfedit.convert.ConvertException

enum class CompareWarning {
    /** The first PDF forbids text extraction, so text was not compared. */
    TEXT_NOT_PERMITTED_A,

    /** The second PDF forbids text extraction, so text was not compared. */
    TEXT_NOT_PERMITTED_B,

    /** Neither PDF has a text layer (scans); only the pictures were compared and pages were matched by position. */
    NO_TEXT_LAYER,

    /** The documents have different page counts. */
    PAGE_COUNT_DIFFERS
}

/** [document] is 'A' or 'B': which of the two PDFs caused the problem. [reason] is one of the conversion reasons. */
class CompareException(val reason: ConvertException.Reason, val document: Char, message: String, cause: Throwable? = null) :
    Exception(message, cause)

class CompareOptions(
    /** Resolution of the page pictures that are compared. */
    val dpi: Int = 72,
    /** A pixel counts as changed when the two gray values differ by more than this (0-255). */
    val diffThreshold: Int = 24,
    val compareText: Boolean = true,
    val compareVisual: Boolean = true,
    /** Upper limit of pixels per page picture. */
    val maxPixels: Long = 6_000_000L,
    /** Pages whose word sets are at least this similar (0-1) can be matched to each other. */
    val pageMatchThreshold: Double = 0.5
)

/** One row of the comparison: a page of A, a page of B, or both. */
class PageComparison(
    /** 0-based page numbers; null when the page exists in only one document. */
    val pageA: Int?,
    val pageB: Int?,
    val similarity: Double,
    val wordsAdded: Int,
    val wordsRemoved: Int,
    val wordsUnchanged: Int,
    val textTruncated: Boolean,
    /** The first added and removed words (at most 200 each) for display. */
    val addedSample: List<String>,
    val removedSample: List<String>,
    /** Share of pixels that changed, 0-100; null when pictures were not compared or the page is in one document only. */
    val visualChangedPercent: Double?,
    /** Regions of change as [left, top, right, bottom] pixels in the compared picture (see [CompareResult.dpi]). */
    val visualRegions: List<IntArray>,
    val visualBoundingBox: IntArray?,
    val sizeDiffers: Boolean
) {
    val onlyInA: Boolean get() = pageA != null && pageB == null
    val onlyInB: Boolean get() = pageA == null && pageB != null

    /** Both pages exist, no word changed, the page size is the same and no pixel changed. */
    val identical: Boolean
        get() = pageA != null && pageB != null && wordsAdded == 0 && wordsRemoved == 0 && !sizeDiffers && (visualChangedPercent ?: 0.0) == 0.0
}

class CompareResult(
    val pagesA: Int,
    val pagesB: Int,
    val pairs: List<PageComparison>,
    val dpi: Int,
    val warnings: Set<CompareWarning>
) {
    val identicalPages: Int get() = pairs.count { it.identical }
    val changedPages: Int get() = pairs.count { it.pageA != null && it.pageB != null && !it.identical }
    val pagesOnlyInA: Int get() = pairs.count { it.onlyInA }
    val pagesOnlyInB: Int get() = pairs.count { it.onlyInB }
    val wordsAdded: Int get() = pairs.sumOf { it.wordsAdded }
    val wordsRemoved: Int get() = pairs.sumOf { it.wordsRemoved }

    /** Every page matched and unchanged. */
    val identical: Boolean get() = pairs.all { it.identical }
}
