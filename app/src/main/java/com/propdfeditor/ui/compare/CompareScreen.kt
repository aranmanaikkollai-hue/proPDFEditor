package com.propdfeditor.ui.compare

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.propdf.core.share.ShareStaging
import com.propdf.pdfedit.compare.CompareResult
import com.propdf.pdfedit.compare.CompareWarning
import com.propdf.pdfedit.compare.PageComparison
import com.propdf.pdfedit.convert.ConvertException
import com.propdfeditor.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(
    onNavigateBack: () -> Unit,
    viewModel: CompareViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val running = ui.status is CompareStatus.Running
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val shareFailedText = stringResource(R.string.compare_share_failed)
    val shareTitle = stringResource(R.string.compare_share_title)

    val pickerA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { viewModel.pickA(it) }
    }
    val pickerB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { viewModel.pickB(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compare_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.compare_back))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.compare_intro), style = MaterialTheme.typography.bodyMedium)
            }

            // ---- the two files -------------------------------------------------------------------------
            item {
                FilePicker(
                    chooseLabel = R.string.compare_choose_a,
                    changeLabel = R.string.compare_change_a,
                    nameLabel = R.string.compare_name_a,
                    name = ui.nameA,
                    enabled = !running,
                    onClick = { pickerA.launch(arrayOf("application/pdf")) }
                )
            }
            item {
                FilePicker(
                    chooseLabel = R.string.compare_choose_b,
                    changeLabel = R.string.compare_change_b,
                    nameLabel = R.string.compare_name_b,
                    name = ui.nameB,
                    enabled = !running,
                    onClick = { pickerB.launch(arrayOf("application/pdf")) }
                )
            }

            // ---- options -------------------------------------------------------------------------------
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.compare_options), style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = ui.compareWords,
                            enabled = !running,
                            onClick = { viewModel.setCompareWords(!ui.compareWords) },
                            label = { Text(stringResource(R.string.compare_option_words)) }
                        )
                        FilterChip(
                            selected = ui.comparePictures,
                            enabled = !running,
                            onClick = { viewModel.setComparePictures(!ui.comparePictures) },
                            label = { Text(stringResource(R.string.compare_option_pictures)) }
                        )
                    }
                }
            }

            // ---- run -----------------------------------------------------------------------------------
            item {
                val status = ui.status
                if (status is CompareStatus.Running) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (status.total > 0) {
                            LinearProgressIndicator(
                                progress = status.done.toFloat() / status.total,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(stringResource(R.string.compare_progress, status.done, status.total))
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.compare_working))
                        }
                        OutlinedButton(onClick = { viewModel.cancel() }) { Text(stringResource(R.string.compare_cancel)) }
                    }
                } else {
                    Button(
                        enabled = ui.canStart,
                        onClick = { viewModel.start() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.compare_start)) }
                }
            }

            // ---- failure -------------------------------------------------------------------------------
            val failed = ui.status as? CompareStatus.Failed
            if (failed != null) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(failureText(failed)), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { viewModel.dismissError() }) { Text(stringResource(R.string.compare_error_dismiss)) }
                        }
                    }
                }
            }

            // ---- result --------------------------------------------------------------------------------
            val done = ui.status as? CompareStatus.Done
            if (done != null) {
                item { ResultSummary(done.result) }
                item {
                    OutlinedButton(onClick = {
                        val text = viewModel.reportText()
                        if (text != null) {
                            scope.launch {
                                try {
                                    val uri = withContext(Dispatchers.IO) { stageReport(context, text) }
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(send, shareTitle))
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    snackbarHostState.showSnackbar(shareFailedText)
                                }
                            }
                        }
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.compare_share))
                    }
                }
                itemsIndexed(done.result.pairs, key = { index, _ -> index }) { _, row ->
                    PageRow(row, onShow = { viewModel.showDiff(row) })
                }
            }
        }
    }

    // ---- password -------------------------------------------------------------------------------------
    val askFor = ui.askPasswordFor
    if (askFor != null) {
        var password by remember(askFor) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.dismissPassword() },
            title = { Text(stringResource(R.string.compare_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (askFor == 'A') R.string.compare_password_for_a else R.string.compare_password_for_b))
                    if (ui.passwordWasWrong) {
                        Text(stringResource(R.string.compare_password_wrong), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.compare_password_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotEmpty(), onClick = { viewModel.submitPassword(askFor, password) }) {
                    Text(stringResource(R.string.compare_password_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPassword() }) { Text(stringResource(R.string.compare_password_cancel)) }
            }
        )
    }

    // ---- difference picture ---------------------------------------------------------------------------
    when (val diff = ui.diff) {
        is DiffState.None -> Unit
        is DiffState.Loading -> DiffDialog(diff.row, onClose = { viewModel.closeDiff() }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text(stringResource(R.string.compare_diff_loading))
            }
        }
        is DiffState.Failed -> DiffDialog(diff.row, onClose = { viewModel.closeDiff() }) {
            Text(stringResource(R.string.compare_diff_failed), color = MaterialTheme.colorScheme.error)
        }
        is DiffState.Ready -> DiffDialog(diff.row, onClose = { viewModel.closeDiff() }) {
            ZoomableDiff(diff.bitmap)
        }
    }
}

@Composable
private fun FilePicker(
    chooseLabel: Int,
    changeLabel: Int,
    nameLabel: Int,
    name: String?,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(enabled = enabled, onClick = onClick) {
            Icon(Icons.Filled.FileOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (name == null) chooseLabel else changeLabel))
        }
        Text(
            text = if (name == null) stringResource(R.string.compare_not_chosen) else stringResource(nameLabel, name),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun ResultSummary(result: CompareResult) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.compare_result_title), style = MaterialTheme.typography.titleMedium)
            if (result.identical) {
                Text(stringResource(R.string.compare_identical))
            } else {
                Text(
                    stringResource(
                        R.string.compare_summary_pages,
                        result.identicalPages, result.changedPages, result.pagesOnlyInA, result.pagesOnlyInB
                    )
                )
                Text(stringResource(R.string.compare_summary_words, result.wordsAdded, result.wordsRemoved))
            }
            for (warning in result.warnings) {
                Text(stringResource(warningText(warning)), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PageRow(row: PageComparison, onShow: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                row.onlyInA -> Text(stringResource(R.string.compare_row_only_a, row.pageA!! + 1))
                row.onlyInB -> Text(stringResource(R.string.compare_row_only_b, row.pageB!! + 1))
                row.identical -> Text(stringResource(R.string.compare_row_identical, row.pageA!! + 1, row.pageB!! + 1))
                else -> {
                    Text(
                        stringResource(R.string.compare_row_changed, row.pageA!! + 1, row.pageB!! + 1),
                        style = MaterialTheme.typography.titleSmall
                    )
                    // The words line is only meaningful when text was compared (then some word was seen).
                    if (row.wordsAdded + row.wordsRemoved + row.wordsUnchanged > 0) {
                        Text(stringResource(R.string.compare_row_words, row.wordsAdded, row.wordsRemoved), style = MaterialTheme.typography.bodySmall)
                    }
                    row.visualChangedPercent?.let { percent ->
                        Text(
                            stringResource(R.string.compare_row_pixels, String.format(Locale.getDefault(), "%.1f", percent)),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (row.sizeDiffers) {
                        Text(stringResource(R.string.compare_row_size), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onShow) { Text(stringResource(R.string.compare_row_show)) }
                }
            }
        }
    }
}

@Composable
private fun DiffDialog(row: PageComparison, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.compare_diff_title, (row.pageA ?: 0) + 1, (row.pageB ?: 0) + 1),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.compare_diff_close))
                    }
                }
                Text(stringResource(R.string.compare_diff_legend), style = MaterialTheme.typography.bodySmall)
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    content()
                }
            }
        }
    }
}

/** The difference picture with pinch zoom and drag. Zoom is limited to 1x-6x; at 1x the picture is always centred. */
@Composable
private fun ZoomableDiff(bitmap: Bitmap) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = stringResource(R.string.compare_diff_image_desc),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 6f)
                    offset = if (scale <= 1f) Offset.Zero else offset + pan
                }
            }
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            )
    )
}

/** Writes the report into the share staging area (never a broad folder) and returns its content Uri. */
private fun stageReport(context: Context, text: String): Uri {
    val file = ShareStaging.newFile(context, "comparison-report.txt")
    try {
        file.writeText(text, Charsets.UTF_8)
    } catch (e: Exception) {
        file.parentFile?.deleteRecursively()
        throw e
    }
    return ShareStaging.uriFor(context, file)
}

private fun warningText(w: CompareWarning): Int = when (w) {
    CompareWarning.TEXT_NOT_PERMITTED_A -> R.string.compare_warning_not_permitted_a
    CompareWarning.TEXT_NOT_PERMITTED_B -> R.string.compare_warning_not_permitted_b
    CompareWarning.NO_TEXT_LAYER -> R.string.compare_warning_no_text
    CompareWarning.PAGE_COUNT_DIFFERS -> R.string.compare_warning_page_count
}

private fun failureText(failed: CompareStatus.Failed): Int = when (failed.reason) {
    ConvertException.Reason.UNREADABLE -> when (failed.document) {
        'A' -> R.string.compare_error_unreadable_a
        'B' -> R.string.compare_error_unreadable_b
        else -> R.string.compare_error_unreadable
    }
    ConvertException.Reason.OUT_OF_MEMORY -> R.string.compare_error_memory
    else -> R.string.compare_error_other
}
