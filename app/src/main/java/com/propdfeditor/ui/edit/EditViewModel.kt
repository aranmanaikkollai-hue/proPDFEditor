package com.propdfeditor.ui.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.propdf.pdfedit.convert.ConvertInput
import com.propdf.pdfedit.convert.InputStager
import com.propdf.pdfedit.engine.DocumentInfo
import com.propdf.pdfedit.engine.EditRefusedException
import com.propdf.pdfedit.engine.EditSession
import com.propdf.pdfedit.engine.EditWarning
import com.propdf.pdfedit.engine.PdfEditEngine
import com.propdf.pdfedit.geometry.RectPds
import com.propdf.pdfedit.ops.AddImage
import com.propdf.pdfedit.ops.AddText
import com.propdf.pdfedit.ops.DeleteImage
import com.propdf.pdfedit.ops.EditOperation
import com.propdf.pdfedit.ops.FontChoice
import com.propdf.pdfedit.ops.ImageRef
import com.propdf.pdfedit.ops.ImageSource
import com.propdf.pdfedit.ops.TransformImage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/** What the next tap on the page picture does. */
enum class EditMode { NONE, PLACE_TEXT, PLACE_IMAGE, MOVE_IMAGE }

/** Why the last action failed. The screen maps each to one message. */
enum class EditProblem { ENCRYPTED, UNREADABLE, OUT_OF_MEMORY, IMAGE_UNREADABLE, IMAGE_TOO_LARGE, PREVIEW_FAILED, SAVE_FAILED }

/** Text waiting to be placed: it is added where the person taps next. */
class PendingText(val text: String, val sizePt: Double, val bold: Boolean, val colorRgb: Int)

private class PendingImage(val bytes: ByteArray, val width: Int, val height: Int)

data class EditUiState(
    val fileName: String? = null,
    val loading: Boolean = false,
    /** True while the preview is being rebuilt or the file is being saved. */
    val busy: Boolean = false,
    val pageCount: Int = 0,
    val pageIndex: Int = 0,
    val preview: Bitmap? = null,
    val pageWidthPts: Double = 0.0,
    val pageHeightPts: Double = 0.0,
    val signed: Boolean = false,
    val certified: Boolean = false,
    /** Images on this page that cannot be moved or deleted (inline images, images inside form drawings). */
    val uneditableImages: Int = 0,
    /** Existing images on this page that can be selected. */
    val selectableImages: Int = 0,
    val mode: EditMode = EditMode.NONE,
    val selectedBounds: RectPds? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** There are edits that have not been saved. */
    val dirty: Boolean = false,
    val warnings: Set<EditWarning> = emptySet(),
    val problem: EditProblem? = null,
    /** Set after a successful save: the name that was saved. */
    val savedFileName: String? = null,
    val suggestedSaveName: String = "edited.pdf"
) {
    val isOpen: Boolean get() = fileName != null && pageCount > 0
}

@HiltViewModel
class EditViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _ui = MutableStateFlow(EditUiState())
    val ui: StateFlow<EditUiState> = _ui.asStateFlow()

    /** The engine works on one document at a time, so every action waits for the one before it. */
    private val mutex = Mutex()
    private val engine: PdfEditEngine
    private var session: EditSession? = null
    private var info: DocumentInfo? = null
    private var selectedRef: ImageRef? = null
    private var pendingText: PendingText? = null
    private var pendingImage: PendingImage? = null
    private val root = File(context.cacheDir, "edit")

    init {
        PDFBoxResourceLoader.init(context)
        engine = PdfEditEngine(context)
    }

    private fun enqueue(block: suspend () -> Unit) {
        viewModelScope.launch { mutex.withLock { block() } }
    }

    // ---- opening ---------------------------------------------------------------------------------------------

    fun open(uri: Uri) = enqueue {
        _ui.update { it.copy(loading = true, problem = null, savedFileName = null) }
        try {
            val name = DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
            val opened = withContext(Dispatchers.IO) {
                root.deleteRecursively()
                val staged = InputStager.stage(context, listOf(ConvertInput(uri, name)), File(root, "base")).first()
                staged to engine.inspect(staged)
            }
            session = EditSession(engine, opened.first)
            info = opened.second
            selectedRef = null
            pendingText = null
            pendingImage = null
            val page = opened.second.pages.first()
            _ui.update {
                EditUiState(
                    fileName = name,
                    loading = true,
                    pageCount = opened.second.pageCount,
                    pageIndex = 0,
                    pageWidthPts = page.widthPts,
                    pageHeightPts = page.heightPts,
                    signed = opened.second.signed,
                    certified = opened.second.certified,
                    suggestedSaveName = name.removeSuffix(".pdf").removeSuffix(".PDF") + "-edited.pdf"
                )
            }
            renderCurrent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: EditRefusedException) {
            closeSession()
            val problem = if (e.reason == EditRefusedException.Reason.ENCRYPTED) EditProblem.ENCRYPTED else EditProblem.UNREADABLE
            _ui.update { EditUiState(problem = problem) }
        } catch (e: OutOfMemoryError) {
            closeSession()
            _ui.update { EditUiState(problem = EditProblem.OUT_OF_MEMORY) }
        } catch (e: Exception) {
            closeSession()
            _ui.update { EditUiState(problem = EditProblem.UNREADABLE) }
        }
    }

    // ---- page and tools --------------------------------------------------------------------------------------

    fun goToPage(index: Int) = enqueue {
        val i = info ?: return@enqueue
        if (index !in 0 until i.pageCount || index == _ui.value.pageIndex) return@enqueue
        val page = i.pages[index]
        selectedRef = null
        pendingText = null
        pendingImage = null
        _ui.update {
            it.copy(pageIndex = index, pageWidthPts = page.widthPts, pageHeightPts = page.heightPts, mode = EditMode.NONE, selectedBounds = null)
        }
        renderCurrent()
    }

    fun startText(text: PendingText) {
        if (text.text.isBlank()) return
        pendingText = text
        pendingImage = null
        _ui.update { it.copy(mode = EditMode.PLACE_TEXT, problem = null) }
    }

    /** Reads the chosen picture. JPEG and PNG are used as they are; any other format is converted to PNG. */
    fun startImage(uri: Uri) = enqueue {
        _ui.update { it.copy(busy = true, problem = null) }
        try {
            val prepared = withContext(Dispatchers.IO) { prepareImage(uri) }
            pendingImage = prepared
            pendingText = null
            _ui.update { it.copy(mode = EditMode.PLACE_IMAGE, busy = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImageProblem) {
            _ui.update { it.copy(busy = false, problem = e.problem) }
        } catch (e: OutOfMemoryError) {
            _ui.update { it.copy(busy = false, problem = EditProblem.OUT_OF_MEMORY) }
        } catch (e: Exception) {
            _ui.update { it.copy(busy = false, problem = EditProblem.IMAGE_UNREADABLE) }
        }
    }

    fun cancelMode() {
        pendingText = null
        pendingImage = null
        _ui.update { it.copy(mode = EditMode.NONE) }
    }

    fun startMove() {
        if (selectedRef == null) return
        _ui.update { it.copy(mode = EditMode.MOVE_IMAGE) }
    }

    /** A tap on the page picture ([viewW] x [viewH] pixels). What it does depends on [EditUiState.mode]. */
    fun onPageTap(px: Double, py: Double, viewW: Double, viewH: Double) = enqueue {
        val s = session ?: return@enqueue
        val i = info ?: return@enqueue
        val st = _ui.value
        val p = EditGeometry.tapToPds(px, py, viewW, viewH, st.pageWidthPts, st.pageHeightPts) ?: return@enqueue
        when (st.mode) {
            EditMode.PLACE_TEXT -> {
                val t = pendingText ?: return@enqueue
                pendingText = null
                _ui.update { it.copy(mode = EditMode.NONE) }
                applyOp(
                    AddText(
                        id = newId(), pageIndex = st.pageIndex, text = t.text, origin = p, fontSizePt = t.sizePt,
                        font = if (t.bold) FontChoice.BundledBold else FontChoice.BundledRegular, colorRgb = t.colorRgb
                    )
                )
            }
            EditMode.PLACE_IMAGE -> {
                val img = pendingImage ?: return@enqueue
                pendingImage = null
                _ui.update { it.copy(mode = EditMode.NONE) }
                val (w, h) = EditGeometry.defaultImageSize(img.width, img.height, st.pageWidthPts, st.pageHeightPts)
                val bounds = EditGeometry.boundsAround(p, w, h, st.pageWidthPts, st.pageHeightPts)
                val bytes = img.bytes
                applyOp(AddImage(newId(), st.pageIndex, bounds, ImageSource { bytes }))
            }
            EditMode.MOVE_IMAGE -> {
                val ref = selectedRef
                val current = selectedBounds()
                _ui.update { it.copy(mode = EditMode.NONE) }
                if (ref != null && current != null) {
                    val target = EditGeometry.moved(current, p, st.pageWidthPts, st.pageHeightPts)
                    applyOp(TransformImage(newId(), st.pageIndex, ref, target))
                }
            }
            EditMode.NONE -> {
                val page = i.pages.getOrNull(st.pageIndex) ?: return@enqueue
                val hit = EditGeometry.hitImage(EditGeometry.effectiveImages(page, s.log.active), p)
                selectedRef = hit?.ref
                _ui.update { it.copy(selectedBounds = hit?.bounds) }
            }
        }
    }

    fun scaleSelected(factor: Double) = enqueue {
        val ref = selectedRef ?: return@enqueue
        val current = selectedBounds() ?: return@enqueue
        val st = _ui.value
        val target = EditGeometry.scaled(current, factor, st.pageWidthPts, st.pageHeightPts)
        if (target == current) return@enqueue
        applyOp(TransformImage(newId(), st.pageIndex, ref, target))
    }

    fun deleteSelected() = enqueue {
        val ref = selectedRef ?: return@enqueue
        selectedRef = null
        _ui.update { it.copy(selectedBounds = null, mode = EditMode.NONE) }
        applyOp(DeleteImage(newId(), _ui.value.pageIndex, ref))
    }

    fun undo() = enqueue {
        val s = session ?: return@enqueue
        if (s.undo() == null) return@enqueue
        _ui.update { it.copy(dirty = true, savedFileName = null, mode = EditMode.NONE) }
        if (!renderCurrent()) {
            s.redo()
            renderCurrent()
            _ui.update { it.copy(problem = EditProblem.PREVIEW_FAILED) }
        }
    }

    fun redo() = enqueue {
        val s = session ?: return@enqueue
        if (s.redo() == null) return@enqueue
        _ui.update { it.copy(dirty = true, savedFileName = null, mode = EditMode.NONE) }
        if (!renderCurrent()) {
            s.undo()
            renderCurrent()
            _ui.update { it.copy(problem = EditProblem.PREVIEW_FAILED) }
        }
    }

    fun dismissProblem() = _ui.update { it.copy(problem = null) }

    fun dismissSaved() = _ui.update { it.copy(savedFileName = null) }

    // ---- saving ----------------------------------------------------------------------------------------------

    /** Writes the edited PDF to [target] (a document the person just created). The opened file is never changed. */
    fun save(target: Uri) = enqueue {
        val s = session ?: return@enqueue
        _ui.update { it.copy(busy = true, problem = null) }
        val staged = File(root, "out/" + UUID.randomUUID().toString() + ".pdf")
        try {
            val report = withContext(Dispatchers.Default) {
                staged.parentFile?.mkdirs()
                s.save(staged, File(root, "work"))
            }
            withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Cannot open the destination")
                out.use { sink -> staged.inputStream().use { source -> source.copyTo(sink) } }
            }
            val name = DocumentFile.fromSingleUri(context, target)?.name ?: _ui.value.suggestedSaveName
            _ui.update { it.copy(busy = false, dirty = false, savedFileName = name, warnings = report.warnings) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            discardDestination(target)
            _ui.update { it.copy(busy = false, problem = EditProblem.OUT_OF_MEMORY) }
        } catch (e: Exception) {
            discardDestination(target)
            _ui.update { it.copy(busy = false, problem = EditProblem.SAVE_FAILED) }
        } finally {
            staged.delete()
        }
    }

    /** Best effort: a half-written destination is removed so the person is not left with a broken file. */
    private fun discardDestination(target: Uri) {
        try {
            DocumentsContract.deleteDocument(context.contentResolver, target)
        } catch (e: Exception) {
            // nothing more can be done; the failure message is already shown
        }
    }

    // ---- internals -------------------------------------------------------------------------------------------

    private fun newId(): String = UUID.randomUUID().toString()

    private fun selectedBounds(): RectPds? {
        val ref = selectedRef ?: return null
        val s = session ?: return null
        val page = info?.pages?.getOrNull(ref.pageIndex) ?: return null
        return EditGeometry.effectiveImages(page, s.log.active).firstOrNull { it.ref == ref }?.bounds
    }

    /** Adds [op] and rebuilds the preview. If the engine cannot produce the page, the operation is taken back. */
    private suspend fun applyOp(op: EditOperation) {
        val s = session ?: return
        s.apply(op)
        _ui.update { it.copy(dirty = true, savedFileName = null) }
        if (!renderCurrent()) {
            s.undo()
            renderCurrent()
            _ui.update { it.copy(problem = EditProblem.PREVIEW_FAILED) }
        }
    }

    /**
     * Replays the active operations on the original file into a preview file and draws the current page from it.
     * Returns false when that failed (the previous picture stays).
     */
    private suspend fun renderCurrent(): Boolean {
        val s = session ?: return false
        val i = info ?: return false
        val pageIndex = _ui.value.pageIndex
        _ui.update { it.copy(busy = true) }
        try {
            val rendered = withContext(Dispatchers.Default) {
                val ops = s.log.active
                val file: File
                var warnings: Set<EditWarning> = emptySet()
                if (ops.isEmpty()) {
                    file = s.baseFile
                } else {
                    val out = File(root, "preview/preview.pdf")
                    out.parentFile?.mkdirs()
                    if (out.exists()) out.delete()
                    warnings = s.materialize(out).warnings
                    file = out
                }
                renderPage(file, pageIndex) to warnings
            }
            val page = i.pages[pageIndex]
            if (selectedRef != null && selectedBounds() == null) selectedRef = null
            val selectable = EditGeometry.effectiveImages(page, s.log.active).size
            _ui.update {
                it.copy(
                    loading = false,
                    busy = false,
                    preview = rendered.first,
                    warnings = rendered.second,
                    selectedBounds = selectedBounds(),
                    selectableImages = selectable,
                    uneditableImages = page.inlineImages + page.formDrawings,
                    canUndo = s.log.canUndo,
                    canRedo = s.log.canRedo
                )
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            _ui.update { it.copy(loading = false, busy = false, problem = EditProblem.OUT_OF_MEMORY) }
            return false
        } catch (e: Exception) {
            _ui.update { it.copy(loading = false, busy = false, canUndo = s.log.canUndo, canRedo = s.log.canRedo) }
            return false
        }
    }

    private fun renderPage(file: File, pageIndex: Int): Bitmap {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val renderer = PdfRenderer(pfd)
            try {
                val page = renderer.openPage(pageIndex)
                try {
                    val scale = minOf(MAX_WIDTH_PX.toFloat() / page.width, MAX_HEIGHT_PX.toFloat() / page.height)
                    val w = max(1, (page.width * scale).roundToInt())
                    val h = max(1, (page.height * scale).roundToInt())
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bitmap
                } finally {
                    page.close()
                }
            } finally {
                renderer.close()
            }
        } finally {
            pfd.close()
        }
    }

    private class ImageProblem(val problem: EditProblem) : Exception()

    private fun prepareImage(uri: Uri): PendingImage {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes(MAX_IMAGE_BYTES + 1) }
            ?: throw ImageProblem(EditProblem.IMAGE_UNREADABLE)
        if (raw.size > MAX_IMAGE_BYTES) throw ImageProblem(EditProblem.IMAGE_TOO_LARGE)
        val isJpeg = raw.size > 3 && raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte() && raw[2] == 0xFF.toByte()
        val isPng = raw.size > 4 && raw[0] == 0x89.toByte() && raw[1] == 'P'.code.toByte() && raw[2] == 'N'.code.toByte() && raw[3] == 'G'.code.toByte()
        val bytes: ByteArray = if (isJpeg || isPng) {
            raw
        } else {
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: throw ImageProblem(EditProblem.IMAGE_UNREADABLE)
            try {
                val out = ByteArrayOutputStream()
                decoded.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            } finally {
                decoded.recycle()
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ImageProblem(EditProblem.IMAGE_UNREADABLE)
        return PendingImage(bytes, bounds.outWidth, bounds.outHeight)
    }

    /** Reads at most [limit] bytes. */
    private fun java.io.InputStream.readBytes(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (total < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - total))
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun closeSession() {
        session = null
        info = null
        selectedRef = null
        pendingText = null
        pendingImage = null
    }

    override fun onCleared() {
        super.onCleared()
        closeSession()
        root.deleteRecursively()
    }

    private companion object {
        const val MAX_WIDTH_PX = 1200
        const val MAX_HEIGHT_PX = 3000
        const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
    }
}
