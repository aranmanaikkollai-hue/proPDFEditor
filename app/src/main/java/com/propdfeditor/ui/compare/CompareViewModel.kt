package com.propdfeditor.ui.compare

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.propdf.pdfedit.compare.CompareException
import com.propdf.pdfedit.compare.CompareOptions
import com.propdf.pdfedit.compare.CompareReport
import com.propdf.pdfedit.compare.CompareResult
import com.propdf.pdfedit.compare.CompareRunner
import com.propdf.pdfedit.compare.CompareSession
import com.propdf.pdfedit.compare.PageComparison
import com.propdf.pdfedit.convert.ConvertException
import com.propdf.pdfedit.convert.ConvertInput
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface CompareStatus {
    object Idle : CompareStatus
    class Running(val done: Int, val total: Int) : CompareStatus
    class Done(val result: CompareResult) : CompareStatus

    /** [document] is 'A' or 'B' when one specific file is the cause, otherwise null. */
    class Failed(val reason: ConvertException.Reason, val document: Char?) : CompareStatus
}

sealed interface DiffState {
    object None : DiffState
    class Loading(val row: PageComparison) : DiffState
    class Ready(val row: PageComparison, val bitmap: Bitmap) : DiffState
    class Failed(val row: PageComparison) : DiffState
}

data class CompareUiState(
    val nameA: String? = null,
    val nameB: String? = null,
    val compareWords: Boolean = true,
    val comparePictures: Boolean = true,
    val status: CompareStatus = CompareStatus.Idle,
    /** 'A' or 'B' while a password is being asked for. */
    val askPasswordFor: Char? = null,
    val passwordWasWrong: Boolean = false,
    val diff: DiffState = DiffState.None
) {
    val canStart: Boolean get() = nameA != null && nameB != null && status !is CompareStatus.Running && (compareWords || comparePictures)
}

@HiltViewModel
class CompareViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val runner = CompareRunner(context)

    private val _ui = MutableStateFlow(CompareUiState())
    val ui: StateFlow<CompareUiState> = _ui.asStateFlow()

    private var inputA: ConvertInput? = null
    private var inputB: ConvertInput? = null
    private var passwordA: String? = null
    private var passwordB: String? = null
    private var session: CompareSession? = null
    private var job: Job? = null
    private var diffJob: Job? = null

    init {
        PDFBoxResourceLoader.init(context)
    }

    fun pickA(uri: Uri) = pick(uri, true)
    fun pickB(uri: Uri) = pick(uri, false)

    private fun pick(uri: Uri, first: Boolean) {
        if (_ui.value.status is CompareStatus.Running) return
        val name = DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file.pdf"
        val input = ConvertInput(uri, name)
        discardSession()
        if (first) { inputA = input; passwordA = null } else { inputB = input; passwordB = null }
        _ui.update {
            (if (first) it.copy(nameA = name) else it.copy(nameB = name)).copy(status = CompareStatus.Idle, diff = DiffState.None)
        }
    }

    fun setCompareWords(v: Boolean) = _ui.update { it.copy(compareWords = v, comparePictures = if (!v) true else it.comparePictures) }
    fun setComparePictures(v: Boolean) = _ui.update { it.copy(comparePictures = v, compareWords = if (!v) true else it.compareWords) }

    private fun options(): CompareOptions {
        val s = _ui.value
        return CompareOptions(compareText = s.compareWords, compareVisual = s.comparePictures)
    }

    fun start() {
        val a = inputA ?: return
        val b = inputB ?: return
        if (!_ui.value.canStart) return
        discardSession()
        _ui.update { it.copy(status = CompareStatus.Running(0, 0), askPasswordFor = null, diff = DiffState.None) }
        job = viewModelScope.launch {
            try {
                val opened = runner.open(a, b)
                opened.passwordA = passwordA
                opened.passwordB = passwordB
                session = opened
                val result = runner.compare(opened, options()) { done, total ->
                    _ui.update { u -> u.copy(status = CompareStatus.Running(done, total)) }
                }
                _ui.update { it.copy(status = CompareStatus.Done(result)) }
            } catch (e: CancellationException) {
                discardSession()
                _ui.update { it.copy(status = CompareStatus.Idle) }
                throw e
            } catch (e: CompareException) {
                discardSession()
                _ui.update {
                    when (e.reason) {
                        ConvertException.Reason.PASSWORD_REQUIRED -> it.copy(status = CompareStatus.Idle, askPasswordFor = e.document, passwordWasWrong = false)
                        ConvertException.Reason.WRONG_PASSWORD -> it.copy(status = CompareStatus.Idle, askPasswordFor = e.document, passwordWasWrong = true)
                        else -> it.copy(status = CompareStatus.Failed(e.reason, e.document))
                    }
                }
            } catch (e: Exception) {
                discardSession()
                _ui.update { it.copy(status = CompareStatus.Failed(ConvertException.Reason.UNREADABLE, null)) }
            }
        }
    }

    fun submitPassword(which: Char, password: String) {
        if (which == 'A') passwordA = password else passwordB = password
        _ui.update { it.copy(askPasswordFor = null) }
        start()
    }

    fun dismissPassword() = _ui.update { it.copy(askPasswordFor = null, passwordWasWrong = false) }

    fun cancel() {
        job?.cancel()
    }

    fun dismissError() = _ui.update { it.copy(status = CompareStatus.Idle) }

    fun showDiff(row: PageComparison) {
        val open = session ?: return
        if (row.pageA == null || row.pageB == null) return
        diffJob?.cancel()
        _ui.update { it.copy(diff = DiffState.Loading(row)) }
        diffJob = viewModelScope.launch {
            try {
                val bitmap = runner.diffBitmap(open, row, options())
                _ui.update { it.copy(diff = DiffState.Ready(row, bitmap)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(diff = DiffState.Failed(row)) }
            }
        }
    }

    fun closeDiff() {
        diffJob?.cancel()
        _ui.update { it.copy(diff = DiffState.None) }
    }

    /** Plain-text report of the finished comparison for sharing, or null before one exists. */
    fun reportText(): String? {
        val s = _ui.value
        val done = s.status as? CompareStatus.Done ?: return null
        return CompareReport.format(done.result, s.nameA ?: "A", s.nameB ?: "B")
    }

    private fun discardSession() {
        session?.close()
        session = null
    }

    override fun onCleared() {
        super.onCleared()
        job?.cancel()
        diffJob?.cancel()
        discardSession()
    }
}
