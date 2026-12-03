package com.propdf.pdfedit.compare

import android.content.Context
import android.graphics.Bitmap
import com.propdf.pdfedit.convert.ConvertException
import com.propdf.pdfedit.convert.ConvertInput
import com.propdf.pdfedit.convert.InputStager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Two PDFs copied into a private work folder so they can be compared and re-read later (for the difference pictures).
 * Call [close] when done: it removes the work folder, including any decrypted copies. The passwords may be set after a
 * "password needed" error and the comparison started again.
 */
class CompareSession internal constructor(
    val fileA: File,
    val fileB: File,
    private val workDir: File
) {
    var passwordA: String? = null
    var passwordB: String? = null

    internal val tempDir: File get() = File(workDir, "tmp")

    fun close() {
        workDir.deleteRecursively()
    }
}

/** What the Compare screen uses: stages the two files, runs [PdfComparer], renders difference pictures. PDFBox must be initialized. */
class CompareRunner(private val context: Context) {
    private val comparer = PdfComparer()

    /** Copies both inputs. A file that cannot be read raises [CompareException] naming A or B; nothing is left behind. */
    suspend fun open(a: ConvertInput, b: ConvertInput): CompareSession = withContext(Dispatchers.IO) {
        val work = File(context.cacheDir, "compare-" + UUID.randomUUID().toString())
        try {
            val fileA = stage(a, File(work, "a"), 'A')
            val fileB = stage(b, File(work, "b"), 'B')
            CompareSession(fileA, fileB, work)
        } catch (e: Throwable) {
            work.deleteRecursively()
            throw e
        }
    }

    suspend fun compare(
        session: CompareSession,
        options: CompareOptions = CompareOptions(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): CompareResult =
        comparer.compare(session.fileA, session.fileB, options, session.tempDir, session.passwordA, session.passwordB, onProgress)

    /** The red/green difference picture of a row that has a page in both documents. */
    suspend fun diffBitmap(session: CompareSession, row: PageComparison, options: CompareOptions = CompareOptions()): Bitmap {
        val pageA = row.pageA ?: throw IllegalArgumentException("The page is not in document A")
        val pageB = row.pageB ?: throw IllegalArgumentException("The page is not in document B")
        return comparer.renderDiffBitmap(session.fileA, session.fileB, pageA, pageB, options, session.tempDir, session.passwordA, session.passwordB)
    }

    private fun stage(input: ConvertInput, dir: File, which: Char): File =
        try {
            InputStager.stage(context, listOf(input), dir)[0]
        } catch (e: ConvertException) {
            throw CompareException(e.reason, which, e.message ?: "The file could not be read", e)
        }
}
