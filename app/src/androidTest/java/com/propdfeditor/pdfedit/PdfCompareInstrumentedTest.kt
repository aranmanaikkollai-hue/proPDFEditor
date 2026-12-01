package com.propdfeditor.pdfedit

import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.propdf.corpus.CorpusAssets
import com.propdf.pdfedit.compare.CompareException
import com.propdf.pdfedit.compare.CompareOptions
import com.propdf.pdfedit.compare.CompareReport
import com.propdf.pdfedit.compare.CompareResult
import com.propdf.pdfedit.compare.CompareWarning
import com.propdf.pdfedit.compare.PdfComparer
import com.propdf.pdfedit.convert.ConvertException
import com.propdf.pdfedit.engine.PdfEditEngine
import com.propdf.pdfedit.geometry.PointPds
import com.propdf.pdfedit.ops.AddText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * PDF comparison on pairs built from the regression corpus: identical copies, an added word, a removed page, an inserted page,
 * a rewritten page, a changed page size, protected and scanned files. exportVerificationSet() also writes the pairs and the
 * app's results for tools/conversion/verify_compare.py, which re-derives them with Poppler and difflib in CI.
 */
@RunWith(AndroidJUnit4::class)
class PdfCompareInstrumentedTest {

    private lateinit var work: File
    private lateinit var src: File
    private lateinit var engine: PdfEditEngine
    private val comparer = PdfComparer()
    private val options = CompareOptions()

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(target)
        engine = PdfEditEngine(target)
        work = CorpusAssets.workDir("compare")
        src = File(work, "src").apply { mkdirs() }
    }

    private fun tmp() = File(work, "tmp")
    private fun corpus(name: String): File = CorpusAssets.copyTo(src, name)

    private fun compare(a: File, b: File, passwordA: String? = null, passwordB: String? = null, opts: CompareOptions = options): CompareResult =
        runBlocking { comparer.compare(a, b, opts, tmp(), passwordA, passwordB) }

    // ---- variants of 01_normal.pdf ---------------------------------------------------------------------------

    private fun withAddedText(base: File, name: String): File {
        val out = File(work, name)
        engine.materialize(base, listOf(AddText("t", 1, "INSERTED-WORD ZEBRA", PointPds(72.0, 400.0), 14.0)), out)
        return out
    }

    private fun withoutPage(base: File, index: Int, name: String): File {
        val out = File(work, name)
        PDDocument.load(base).use { doc -> doc.removePage(index); doc.save(out) }
        return out
    }

    private fun newPage(doc: PDDocument, text: String): PDPage {
        val page = PDPage(PDRectangle.A4)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font.HELVETICA, 14f)
            cs.newLineAtOffset(72f, 700f)
            cs.showText(text)
            cs.endText()
        }
        return page
    }

    private fun withInsertedPage(base: File, afterIndex: Int, text: String, name: String): File {
        val out = File(work, name)
        PDDocument.load(base).use { doc ->
            doc.pages.insertAfter(newPage(doc, text), doc.getPage(afterIndex))
            doc.save(out)
        }
        return out
    }

    private fun withRewrittenPage(base: File, index: Int, text: String, name: String): File {
        val out = File(work, name)
        PDDocument.load(base).use { doc ->
            val replacement = newPage(doc, text)
            doc.pages.insertAfter(replacement, doc.getPage(index))
            doc.removePage(index)
            doc.save(out)
        }
        return out
    }

    private fun withSmallerFirstPage(base: File, name: String): File {
        val out = File(work, name)
        PDDocument.load(base).use { doc ->
            doc.getPage(0).mediaBox = PDRectangle(0f, 0f, 400f, 600f)
            doc.getPage(0).cropBox = PDRectangle(0f, 0f, 400f, 600f)
            doc.save(out)
        }
        return out
    }

    private fun shape(r: CompareResult) = r.pairs.map { Pair(it.pageA, it.pageB) }

    // ---- behaviour -------------------------------------------------------------------------------------------

    @Test
    fun aDocumentComparedWithACopyIsIdentical() {
        val a = corpus("01_normal.pdf")
        val b = File(work, "copy.pdf").also { a.copyTo(it, overwrite = true) }
        val r = compare(a, b)
        assertTrue(r.identical)
        assertEquals(3, r.identicalPages)
        assertEquals(0, r.wordsAdded + r.wordsRemoved)
        assertTrue(r.pairs.all { it.visualChangedPercent == 0.0 })
        assertTrue(r.warnings.isEmpty())
    }

    @Test
    fun anAddedWordIsFoundOnThatPageOnly() {
        val a = corpus("01_normal.pdf")
        val b = withAddedText(a, "added.pdf")
        val r = compare(a, b)
        assertEquals(listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)), shape(r))
        assertTrue(r.pairs[0].identical)
        assertTrue(r.pairs[2].identical)
        val p = r.pairs[1]
        assertEquals(0, p.wordsRemoved)
        assertTrue("added words: " + p.addedSample, p.wordsAdded >= 2)
        assertTrue(p.addedSample.contains("INSERTED-WORD") && p.addedSample.contains("ZEBRA"))
        assertTrue((p.visualChangedPercent ?: 0.0) > 0.0)
        assertTrue(p.visualRegions.isNotEmpty())
        assertFalse(r.identical)
    }

    @Test
    fun aRemovedPageDoesNotShiftTheOthers() {
        val a = corpus("01_normal.pdf")
        val b = withoutPage(a, 1, "removed.pdf")
        val r = compare(a, b)
        assertEquals(listOf(Pair(0, 0), Pair(1, null), Pair(2, 1)), shape(r))
        assertEquals(2, r.identicalPages)
        assertEquals(1, r.pagesOnlyInA)
        assertTrue(r.warnings.contains(CompareWarning.PAGE_COUNT_DIFFERS))
        assertTrue(r.pairs[1].wordsRemoved > 0)
    }

    @Test
    fun anInsertedPageDoesNotShiftTheOthers() {
        val a = corpus("01_normal.pdf")
        val b = withInsertedPage(a, 0, "NEWPAGE-TEXT entirely fresh content for the added page", "inserted.pdf")
        val r = compare(a, b)
        assertEquals(listOf(Pair(0, 0), Pair(null, 1), Pair(1, 2), Pair(2, 3)), shape(r))
        assertEquals(3, r.identicalPages)
        assertEquals(1, r.pagesOnlyInB)
        assertTrue(r.pairs[1].wordsAdded >= 6)
    }

    @Test
    fun aRewrittenPageIsAChangedPage() {
        val a = corpus("01_normal.pdf")
        val b = withRewrittenPage(a, 1, "Totally different sentence replaces everything that was written here before", "rewritten.pdf")
        val r = compare(a, b)
        assertEquals(listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)), shape(r))
        val p = r.pairs[1]
        assertTrue("added " + p.wordsAdded, p.wordsAdded >= 6)
        assertTrue("removed " + p.wordsRemoved, p.wordsRemoved >= 3)
        assertFalse(p.identical)
    }

    @Test
    fun aChangedPageSizeIsReported() {
        val a = corpus("01_normal.pdf")
        val b = withSmallerFirstPage(a, "smaller.pdf")
        val r = compare(a, b)
        assertTrue(r.pairs[0].sizeDiffers)
        assertFalse(r.pairs[0].identical)
        assertTrue(r.pairs[1].identical)
        // text that the smaller page cuts off is no longer visible, so it counts as removed (as Poppler's pdftotext sees it)
        assertTrue("removed words: " + r.pairs[0].wordsRemoved, r.pairs[0].wordsRemoved > 0)
    }

    @Test
    fun protectedFilesNeedTheirPasswords() {
        val a = corpus("04_encrypted_aes256.pdf")
        try {
            compare(a, a)
            fail("expected a password request")
        } catch (e: CompareException) {
            assertEquals(ConvertException.Reason.PASSWORD_REQUIRED, e.reason)
            assertEquals('A', e.document)
        }
        try {
            compare(a, a, CorpusAssets.USER_PW, "wrong")
            fail("expected a wrong password")
        } catch (e: CompareException) {
            assertEquals(ConvertException.Reason.WRONG_PASSWORD, e.reason)
            assertEquals('B', e.document)
        }
        val ok = compare(a, a, CorpusAssets.USER_PW, CorpusAssets.USER_PW)
        assertTrue(ok.identical)
        assertTrue("decrypted temp copies must be removed", tmp().list().orEmpty().isEmpty())
    }

    @Test
    fun aFileThatForbidsTextExtractionIsStillComparedVisually() {
        val a = corpus("04_owner_restricted_no_user_pw.pdf")
        val r = compare(a, a)
        assertTrue(r.warnings.contains(CompareWarning.TEXT_NOT_PERMITTED_A))
        assertTrue(r.warnings.contains(CompareWarning.TEXT_NOT_PERMITTED_B))
        assertTrue(r.identical)
        assertTrue(r.pairs.all { it.visualChangedPercent == 0.0 })
    }

    @Test
    fun scannedDocumentsAreComparedByTheirPictures() {
        val a = corpus("03_scanned_2pages.pdf")
        val r = compare(a, a)
        assertTrue(r.warnings.contains(CompareWarning.NO_TEXT_LAYER))
        assertTrue(r.identical)
        assertEquals(2, r.pairs.size)
    }

    @Test
    fun theDifferencePictureShowsRedAndGreenInk() {
        val a = corpus("01_normal.pdf")
        val b = withAddedText(a, "added2.pdf")
        val bmp = runBlocking { comparer.renderDiffBitmap(a, b, 1, 1, options, tmp()) }
        // 01_normal.pdf is A4: about 595 x 842 points at 72 dpi
        assertTrue("size " + bmp.width + " x " + bmp.height, bmp.width in 590..600 && bmp.height in 835..850)
        var green = 0
        var red = 0
        for (y in 0 until bmp.height step 2) for (x in 0 until bmp.width step 2) {
            val c = bmp.getPixel(x, y)
            if (c == 0xFF43A047.toInt()) green++
            if (c == 0xFFE53935.toInt()) red++
        }
        assertTrue("added ink must be green", green > 20)
        assertTrue("nothing was removed (red pixels: " + red + ")", red < 10)
        bmp.recycle()
    }

    @Test
    fun theTextReportNamesTheChanges() {
        val a = corpus("01_normal.pdf")
        val b = withAddedText(a, "added3.pdf")
        val text = CompareReport.format(compare(a, b), "a.pdf", "b.pdf")
        assertTrue(text, text.contains("A page 2 ~ B page 2"))
        assertTrue(text, text.contains("INSERTED-WORD"))
        assertTrue(text, text.contains("A page 1 = B page 1: identical"))
    }

    @Test
    fun textOnlyAndPicturesOnlyModesWork() {
        val a = corpus("01_normal.pdf")
        val b = withAddedText(a, "added4.pdf")
        val textOnly = compare(a, b, opts = CompareOptions(compareVisual = false))
        assertTrue(textOnly.pairs.all { it.visualChangedPercent == null })
        assertTrue(textOnly.pairs[1].wordsAdded >= 2)
        val visualOnly = compare(a, b, opts = CompareOptions(compareText = false))
        assertTrue(visualOnly.pairs.all { it.wordsAdded == 0 && it.wordsRemoved == 0 })
        assertTrue((visualOnly.pairs[1].visualChangedPercent ?: 0.0) > 0.0)
    }

    @Test
    fun cancellingStopsTheComparisonAndLeavesNoTemporaryFiles() {
        val a = corpus("02_large_300pages.pdf")
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.Default) {
                comparer.compare(a, a, options, tmp()) { done, _ -> if (done >= 2) started.complete(Unit) }
            }
            started.await()
            job.cancelAndJoin()
        }
        assertTrue(tmp().list().orEmpty().isEmpty())
    }

    // ---- output for the independent check --------------------------------------------------------------------

    private fun verifyDir(): File {
        val arg = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
        val candidates = listOfNotNull(
            arg?.takeIf { it.isNotEmpty() }?.let { File(it) },
            File(CorpusAssets.targetContext.getExternalFilesDir(null), "additional_test_output")
        )
        for (base in candidates) {
            try {
                val dir = File(base, "compare-verify")
                dir.deleteRecursively()
                if (dir.mkdirs() || dir.isDirectory) return dir
            } catch (e: Exception) {
                // try the next location
            }
        }
        return File(work, "compare-verify").apply { mkdirs() }
    }

    @Test
    fun exportVerificationSet() {
        val out = verifyDir()
        val entries = JSONArray()
        val base = corpus("01_normal.pdf")

        fun entry(id: String, a: File, b: File, expectPairs: List<Pair<Int?, Int?>>) {
            val dir = File(out, id).apply { mkdirs() }
            a.copyTo(File(dir, "a.pdf"), overwrite = true)
            b.copyTo(File(dir, "b.pdf"), overwrite = true)
            val r = compare(File(dir, "a.pdf"), File(dir, "b.pdf"))
            val pairs = JSONArray()
            for (p in r.pairs) {
                pairs.put(
                    JSONObject()
                        .put("a", p.pageA ?: JSONObject.NULL).put("b", p.pageB ?: JSONObject.NULL)
                        .put("words_added", p.wordsAdded).put("words_removed", p.wordsRemoved)
                        .put("percent", p.visualChangedPercent ?: JSONObject.NULL)
                        .put("bbox", p.visualBoundingBox?.let { JSONArray(it.toList()) } ?: JSONObject.NULL)
                        .put("size_differs", p.sizeDiffers).put("identical", p.identical)
                )
            }
            File(dir, "result.json").writeText(
                JSONObject().put("pages_a", r.pagesA).put("pages_b", r.pagesB).put("dpi", r.dpi)
                    .put("threshold", options.diffThreshold).put("words_added", r.wordsAdded).put("words_removed", r.wordsRemoved)
                    .put("pairs", pairs).toString(2)
            )
            val expected = JSONArray()
            for ((x, y) in expectPairs) expected.put(JSONArray().put(x ?: JSONObject.NULL).put(y ?: JSONObject.NULL))
            entries.put(JSONObject().put("id", id).put("expect_pairs", expected))
        }

        entry("cmp_identical", base, File(work, "c.pdf").also { base.copyTo(it, overwrite = true) }, listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)))
        entry("cmp_added_word", base, withAddedText(base, "v1.pdf"), listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)))
        entry("cmp_removed_page", base, withoutPage(base, 1, "v2.pdf"), listOf(Pair(0, 0), Pair(1, null), Pair(2, 1)))
        entry("cmp_inserted_page", base, withInsertedPage(base, 0, "NEWPAGE-TEXT entirely fresh content for the added page", "v3.pdf"), listOf(Pair(0, 0), Pair(null, 1), Pair(1, 2), Pair(2, 3)))
        entry("cmp_rewritten_page", base, withRewrittenPage(base, 1, "Totally different sentence replaces everything that was written here before", "v4.pdf"), listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)))
        entry("cmp_page_size", base, withSmallerFirstPage(base, "v5.pdf"), listOf(Pair(0, 0), Pair(1, 1), Pair(2, 2)))

        File(out, "manifest.json").writeText(JSONObject().put("version", 1).put("entries", entries).toString(2))
        assertNotNull(File(out, "manifest.json").length())
        assertTrue(entries.length() >= 6)
    }
}
