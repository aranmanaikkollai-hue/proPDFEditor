package com.propdf.pdfedit.compare

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.propdf.pdfedit.convert.ConvertException
import com.propdf.pdfedit.convert.PdfUnlock
import com.propdf.pdfedit.convert.RenderSizing
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * Compares two PDFs page by page: which words were added or removed (PDFBox text, Myers word diff) and which pixels
 * changed (PdfRenderer pictures). Pages are matched by content, so an inserted or removed page does not shift the rest.
 * Every renderer call is serialized by [rendererMutex]. Both inputs are only read; password-protected files are unlocked
 * into temporary copies that are always deleted. The caller must have initialized PDFBox-Android once.
 */
class PdfComparer {
    private val rendererMutex = Mutex()

    private class Session(val renderer: PdfRenderer, val descriptor: ParcelFileDescriptor) {
        fun close() {
            try { renderer.close() } catch (e: Exception) { /* best effort */ }
            try { descriptor.close() } catch (e: Exception) { /* best effort */ }
        }
    }

    private class Gray(val width: Int, val height: Int, val pixels: ByteArray, val pointsWide: Int, val pointsHigh: Int)

    suspend fun compare(
        a: File,
        b: File,
        options: CompareOptions,
        tempDir: File,
        passwordA: String? = null,
        passwordB: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): CompareResult = withContext(Dispatchers.IO) {
        val temps = ArrayList<File>()
        var sessionA: Session? = null
        var sessionB: Session? = null
        try {
            val warnings = LinkedHashSet<CompareWarning>()
            val textsA = if (options.compareText) pageTexts(a, passwordA, 'A', warnings) else null
            val textsB = if (options.compareText) pageTexts(b, passwordB, 'B', warnings) else null
            val openA = open(a, passwordA, 'A', tempDir, temps)
            sessionA = openA
            val openB = open(b, passwordB, 'B', tempDir, temps)
            sessionB = openB
            val pagesA = openA.renderer.pageCount
            val pagesB = openB.renderer.pageCount
            if (pagesA <= 0) throw CompareException(ConvertException.Reason.UNREADABLE, 'A', "The first PDF has no pages")
            if (pagesB <= 0) throw CompareException(ConvertException.Reason.UNREADABLE, 'B', "The second PDF has no pages")
            if (pagesA != pagesB) warnings.add(CompareWarning.PAGE_COUNT_DIFFERS)

            val usableTexts = textsA != null && textsB != null && textsA.size == pagesA && textsB.size == pagesB
            val tokensA = if (usableTexts) textsA!!.map { TextDiff.tokenize(it) } else null
            val tokensB = if (usableTexts) textsB!!.map { TextDiff.tokenize(it) } else null
            val anyTextA = tokensA?.any { it.isNotEmpty() } == true
            val anyTextB = tokensB?.any { it.isNotEmpty() } == true
            if (usableTexts && !anyTextA && !anyTextB) warnings.add(CompareWarning.NO_TEXT_LAYER)

            val pairs: List<PagePair> = if (usableTexts && anyTextA && anyTextB) {
                PageAligner.align(tokensA!!.map { it.toSet() }, tokensB!!.map { it.toSet() }, options.pageMatchThreshold)
            } else {
                (0 until maxOf(pagesA, pagesB)).map { i -> PagePair(if (i < pagesA) i else null, if (i < pagesB) i else null, 0.0) }
            }

            val rows = ArrayList<PageComparison>(pairs.size)
            for ((i, pair) in pairs.withIndex()) {
                ensureActive()
                rows.add(comparePair(pair, tokensA, tokensB, openA, openB, options))
                onProgress(i + 1, pairs.size)
            }
            CompareResult(pagesA, pagesB, rows, options.dpi, warnings)
        } finally {
            sessionA?.close()
            sessionB?.close()
            for (t in temps) t.delete()
        }
    }

    /** Renders the differences of one page pair as a picture: ink only in A red, ink only in B green, the rest light gray. */
    suspend fun renderDiffBitmap(
        a: File,
        b: File,
        pageA: Int,
        pageB: Int,
        options: CompareOptions,
        tempDir: File,
        passwordA: String? = null,
        passwordB: String? = null
    ): Bitmap = withContext(Dispatchers.IO) {
        val temps = ArrayList<File>()
        var sessionA: Session? = null
        var sessionB: Session? = null
        try {
            val openA = open(a, passwordA, 'A', tempDir, temps)
            sessionA = openA
            val openB = open(b, passwordB, 'B', tempDir, temps)
            sessionB = openB
            val grayA = renderGray(openA, pageA, options, 'A')
            val grayB = renderGray(openB, pageB, options, 'B')
            val diff = VisualDiff.compare(grayA.pixels, grayA.width, grayA.height, grayB.pixels, grayB.width, grayB.height, options.diffThreshold, makeImage = true)
            val bitmap = Bitmap.createBitmap(diff.width, diff.height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(diff.image!!, 0, diff.width, 0, 0, diff.width, diff.height)
            bitmap
        } finally {
            sessionA?.close()
            sessionB?.close()
            for (t in temps) t.delete()
        }
    }

    // ---- one page pair ---------------------------------------------------------------------------------------

    private suspend fun comparePair(
        pair: PagePair,
        tokensA: List<List<String>>?,
        tokensB: List<List<String>>?,
        sessionA: Session,
        sessionB: Session,
        options: CompareOptions
    ): PageComparison {
        val ia = pair.a
        val ib = pair.b
        if (ia == null || ib == null) {
            return PageComparison(
                ia, ib, 0.0,
                wordsAdded = if (ib != null) tokensB?.get(ib)?.size ?: 0 else 0,
                wordsRemoved = if (ia != null) tokensA?.get(ia)?.size ?: 0 else 0,
                wordsUnchanged = 0, textTruncated = false, addedSample = emptyList(), removedSample = emptyList(),
                visualChangedPercent = null, visualRegions = emptyList(), visualBoundingBox = null, sizeDiffers = false
            )
        }
        var added = 0
        var removed = 0
        var unchanged = 0
        var truncated = false
        var addedSample: List<String> = emptyList()
        var removedSample: List<String> = emptyList()
        if (tokensA != null && tokensB != null) {
            val diff = TextDiff.diff(tokensA[ia], tokensB[ib])
            added = diff.added
            removed = diff.removed
            unchanged = diff.unchanged
            truncated = diff.truncated
            addedSample = diff.ops.filterIsInstance<TextDiff.Op.Insert>().flatMap { it.words }.take(SAMPLE_LIMIT)
            removedSample = diff.ops.filterIsInstance<TextDiff.Op.Delete>().flatMap { it.words }.take(SAMPLE_LIMIT)
        }
        var percent: Double? = null
        var regions: List<IntArray> = emptyList()
        var box: IntArray? = null
        var sizeDiffers = false
        if (options.compareVisual) {
            val grayA = renderGray(sessionA, ia, options, 'A')
            val grayB = renderGray(sessionB, ib, options, 'B')
            sizeDiffers = abs(grayA.pointsWide - grayB.pointsWide) > 1 || abs(grayA.pointsHigh - grayB.pointsHigh) > 1
            val diff = VisualDiff.compare(grayA.pixels, grayA.width, grayA.height, grayB.pixels, grayB.width, grayB.height, options.diffThreshold)
            percent = diff.percent
            regions = diff.regions
            box = diff.boundingBox
        }
        return PageComparison(ia, ib, pair.similarity, added, removed, unchanged, truncated, addedSample, removedSample, percent, regions, box, sizeDiffers)
    }

    private suspend fun renderGray(session: Session, pageIndex: Int, options: CompareOptions, which: Char): Gray =
        rendererMutex.withLock {
            session.renderer.openPage(pageIndex).use { page ->
                val size = RenderSizing.compute(page.width.toDouble(), page.height.toDouble(), options.dpi, options.maxPixels)
                val bitmap = try {
                    Bitmap.createBitmap(size.widthPx, size.heightPx, Bitmap.Config.ARGB_8888)
                } catch (e: OutOfMemoryError) {
                    throw CompareException(ConvertException.Reason.OUT_OF_MEMORY, which, "Not enough memory for this page", e)
                }
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val w = bitmap.width
                    val h = bitmap.height
                    val px = IntArray(w * h)
                    bitmap.getPixels(px, 0, w, 0, 0, w, h)
                    val gray = ByteArray(w * h)
                    for (i in px.indices) {
                        val c = px[i]
                        gray[i] = ((((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000).toByte()
                    }
                    Gray(w, h, gray, page.width, page.height)
                } finally {
                    bitmap.recycle()
                }
            }
        }

    // ---- opening and text ------------------------------------------------------------------------------------

    private fun open(file: File, password: String?, which: Char, tempDir: File, temps: MutableList<File>): Session {
        openRenderer(file, which)?.let { return it }
        if (password.isNullOrEmpty()) {
            throw CompareException(ConvertException.Reason.PASSWORD_REQUIRED, which, "This PDF needs a password")
        }
        val unlocked = try {
            PdfUnlock.decryptToTemp(file, password, tempDir)
        } catch (e: ConvertException) {
            throw CompareException(e.reason, which, e.message ?: "The PDF could not be unlocked", e)
        }
        temps.add(unlocked)
        return openRenderer(unlocked, which)
            ?: throw CompareException(ConvertException.Reason.UNREADABLE, which, "The PDF could not be read")
    }

    /** Opens a renderer, or returns null when the document needs a password. */
    private fun openRenderer(file: File, which: Char): Session? {
        val descriptor = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: IOException) {
            throw CompareException(ConvertException.Reason.UNREADABLE, which, "The PDF could not be opened", e)
        }
        return try {
            Session(PdfRenderer(descriptor), descriptor)
        } catch (e: SecurityException) {
            descriptor.close()
            null
        } catch (e: Exception) {
            descriptor.close()
            throw CompareException(ConvertException.Reason.UNREADABLE, which, "The PDF could not be read", e)
        }
    }

    /** Text of every page, or null when the file forbids text extraction. */
    private fun pageTexts(file: File, password: String?, which: Char, warnings: MutableSet<CompareWarning>): List<String>? {
        val document = try {
            PDDocument.load(file, password ?: "")
        } catch (e: InvalidPasswordException) {
            val reason = if (password.isNullOrEmpty()) ConvertException.Reason.PASSWORD_REQUIRED else ConvertException.Reason.WRONG_PASSWORD
            throw CompareException(reason, which, if (password.isNullOrEmpty()) "This PDF needs a password" else "The password is not correct", e)
        } catch (e: IOException) {
            throw CompareException(ConvertException.Reason.UNREADABLE, which, "The PDF could not be read", e)
        }
        return document.use { doc ->
            if (!doc.currentAccessPermission.canExtractContent()) {
                warnings.add(if (which == 'A') CompareWarning.TEXT_NOT_PERMITTED_A else CompareWarning.TEXT_NOT_PERMITTED_B)
                return@use null
            }
            val texts = ArrayList<String>(doc.numberOfPages)
            for (p in 1..doc.numberOfPages) {
                val stripper = VisibleTextStripper()
                stripper.startPage = p
                stripper.endPage = p
                stripper.lineSeparator = "\n"
                texts.add(stripper.getText(doc))
            }
            texts
        }
    }

    /**
     * Text extraction that, like a viewer and like Poppler, ignores text outside the visible page (the CropBox). Without
     * this, words cut off by a smaller page size would still count as present.
     */
    private class VisibleTextStripper : PDFTextStripper() {
        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            val box = currentPage.cropBox
            val quarterTurn = currentPage.rotation % 180 != 0
            val width = if (quarterTurn) box.height else box.width
            val height = if (quarterTurn) box.width else box.height
            val kept = textPositions.filter { it.x >= -2f && it.x <= width + 2f && it.y >= -2f && it.y <= height + 2f }
            when {
                kept.size == textPositions.size -> super.writeString(text, textPositions)
                kept.isEmpty() -> {}
                else -> super.writeString(kept.joinToString("") { it.unicode ?: "" }, kept.toMutableList())
            }
        }
    }

    private companion object {
        const val SAMPLE_LIMIT = 200
    }
}
