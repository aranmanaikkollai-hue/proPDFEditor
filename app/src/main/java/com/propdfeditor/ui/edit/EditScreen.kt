package com.propdfeditor.ui.edit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.propdf.pdfedit.engine.EditWarning
import com.propdfeditor.R

private val COLORS = listOf(
    Triple(0x000000, R.string.editpdf_color_black, 0),
    Triple(0xC62828, R.string.editpdf_color_red, 1),
    Triple(0x1565C0, R.string.editpdf_color_blue, 2),
    Triple(0x2E7D32, R.string.editpdf_color_green, 3)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(
    onNavigateBack: () -> Unit,
    viewModel: EditViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var showTextDialog by remember { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.open(it) }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.startImage(it) }
    }
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.save(it) }
    }

    val leave: () -> Unit = { if (ui.dirty) { showDiscard = true } else { onNavigateBack() } }
    BackHandler(enabled = ui.dirty) { showDiscard = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.editpdf_title)) },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.editpdf_back))
                    }
                },
                actions = {
                    if (ui.isOpen) {
                        IconButton(enabled = ui.canUndo && !ui.busy, onClick = { viewModel.undo() }) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.editpdf_undo))
                        }
                        IconButton(enabled = ui.canRedo && !ui.busy, onClick = { viewModel.redo() }) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.editpdf_redo))
                        }
                        IconButton(enabled = !ui.busy, onClick = { savePicker.launch(ui.suggestedSaveName) }) {
                            Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.editpdf_save))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ui.problem?.let { problem ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(stringResource(problemText(problem)), color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = { viewModel.dismissProblem() }) { Text(stringResource(R.string.editpdf_dismiss)) }
                    }
                }
            }

            ui.savedFileName?.let { name ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(stringResource(R.string.editpdf_saved, name))
                        TextButton(onClick = { viewModel.dismissSaved() }) { Text(stringResource(R.string.editpdf_dismiss)) }
                    }
                }
            }

            if (!ui.isOpen) {
                Text(stringResource(R.string.editpdf_intro), style = MaterialTheme.typography.bodyMedium)
                if (ui.loading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.editpdf_loading))
                    }
                } else {
                    Button(onClick = { pdfPicker.launch(arrayOf("application/pdf")) }) {
                        Icon(Icons.Filled.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.editpdf_choose))
                    }
                }
            } else {
                if (ui.signed) WarningCard(R.string.editpdf_signed_warning)
                if (ui.certified) WarningCard(R.string.editpdf_certified_warning)

                // ---- page navigation ---------------------------------------------------------------------
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(enabled = ui.pageIndex > 0 && !ui.busy, onClick = { viewModel.goToPage(ui.pageIndex - 1) }) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = stringResource(R.string.editpdf_prev_page))
                    }
                    Text(stringResource(R.string.editpdf_page_of, ui.pageIndex + 1, ui.pageCount))
                    IconButton(enabled = ui.pageIndex < ui.pageCount - 1 && !ui.busy, onClick = { viewModel.goToPage(ui.pageIndex + 1) }) {
                        Icon(Icons.Filled.ChevronRight, contentDescription = stringResource(R.string.editpdf_next_page))
                    }
                }

                // ---- tools -------------------------------------------------------------------------------
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(enabled = !ui.busy, onClick = { showTextDialog = true }) { Text(stringResource(R.string.editpdf_add_text)) }
                    OutlinedButton(enabled = !ui.busy, onClick = { imagePicker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.editpdf_add_image)) }
                    if (ui.selectedBounds != null) {
                        OutlinedButton(enabled = !ui.busy, onClick = { viewModel.startMove() }) { Text(stringResource(R.string.editpdf_move)) }
                        OutlinedButton(enabled = !ui.busy, onClick = { viewModel.scaleSelected(1.25) }) { Text(stringResource(R.string.editpdf_bigger)) }
                        OutlinedButton(enabled = !ui.busy, onClick = { viewModel.scaleSelected(0.8) }) { Text(stringResource(R.string.editpdf_smaller)) }
                        OutlinedButton(enabled = !ui.busy, onClick = { viewModel.deleteSelected() }) { Text(stringResource(R.string.editpdf_delete)) }
                    }
                }

                // ---- hint --------------------------------------------------------------------------------
                val hint = when (ui.mode) {
                    EditMode.PLACE_TEXT -> R.string.editpdf_hint_text
                    EditMode.PLACE_IMAGE -> R.string.editpdf_hint_image
                    EditMode.MOVE_IMAGE -> R.string.editpdf_hint_move
                    EditMode.NONE -> if (ui.selectedBounds != null) R.string.editpdf_hint_selected else R.string.editpdf_hint_idle
                }
                Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium)
                if (ui.mode != EditMode.NONE) {
                    TextButton(onClick = { viewModel.cancelMode() }) { Text(stringResource(R.string.editpdf_cancel_mode)) }
                }
                if (ui.selectableImages == 0 && ui.uneditableImages == 0) {
                    Text(stringResource(R.string.editpdf_no_selectable), style = MaterialTheme.typography.bodySmall)
                }
                if (ui.uneditableImages > 0) {
                    Text(stringResource(R.string.editpdf_uneditable, ui.uneditableImages), style = MaterialTheme.typography.bodySmall)
                }
                for (warning in ui.warnings) {
                    warningText(warning)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                }

                if (ui.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

                // ---- the page ----------------------------------------------------------------------------
                val bitmap = ui.preview
                if (bitmap != null && ui.pageWidthPts > 0.0 && ui.pageHeightPts > 0.0) {
                    val outline = MaterialTheme.colorScheme.primary
                    val selected = ui.selectedBounds
                    val pageW = ui.pageWidthPts
                    val pageH = ui.pageHeightPts
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.editpdf_preview_desc),
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat())
                            .pointerInput(bitmap) {
                                detectTapGestures { offset ->
                                    viewModel.onPageTap(offset.x.toDouble(), offset.y.toDouble(), size.width.toDouble(), size.height.toDouble())
                                }
                            }
                            .drawWithContent {
                                drawContent()
                                if (selected != null) {
                                    val left = (selected.left / pageW * size.width).toFloat()
                                    val top = ((pageH - selected.top) / pageH * size.height).toFloat()
                                    val w = (selected.width / pageW * size.width).toFloat()
                                    val h = (selected.height / pageH * size.height).toFloat()
                                    drawRect(color = outline, topLeft = Offset(left, top), size = Size(w, h), style = Stroke(width = 3.dp.toPx()))
                                }
                            }
                    )
                }
            }
        }
    }

    // ---- add-text dialog ------------------------------------------------------------------------------------
    if (showTextDialog) {
        var text by remember { mutableStateOf("") }
        var sizeText by remember { mutableStateOf("14") }
        var bold by remember { mutableStateOf(false) }
        var colorIndex by remember { mutableIntStateOf(0) }
        val size = sizeText.toDoubleOrNull()
        val sizeOk = size != null && size >= 4.0 && size <= 200.0
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text(stringResource(R.string.editpdf_text_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.editpdf_text_label)) },
                        minLines = 2
                    )
                    OutlinedTextField(
                        value = sizeText,
                        onValueChange = { sizeText = it.filter { c -> c.isDigit() || c == '.' }.take(5) },
                        singleLine = true,
                        isError = !sizeOk,
                        label = { Text(stringResource(R.string.editpdf_text_size_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    FilterChip(selected = bold, onClick = { bold = !bold }, label = { Text(stringResource(R.string.editpdf_text_bold)) })
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((_, label, index) in COLORS) {
                            FilterChip(selected = colorIndex == index, onClick = { colorIndex = index }, label = { Text(stringResource(label)) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank() && sizeOk,
                    onClick = {
                        viewModel.startText(PendingText(text, size ?: 14.0, bold, COLORS[colorIndex].first))
                        showTextDialog = false
                    }
                ) { Text(stringResource(R.string.editpdf_text_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text(stringResource(R.string.editpdf_text_cancel)) }
            }
        )
    }

    // ---- unsaved edits --------------------------------------------------------------------------------------
    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            title = { Text(stringResource(R.string.editpdf_discard_title)) },
            text = { Text(stringResource(R.string.editpdf_discard_message)) },
            confirmButton = {
                TextButton(onClick = { showDiscard = false; onNavigateBack() }) { Text(stringResource(R.string.editpdf_discard_leave)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscard = false }) { Text(stringResource(R.string.editpdf_discard_stay)) }
            }
        )
    }
}

@Composable
private fun WarningCard(text: Int) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Text(stringResource(text), modifier = Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onTertiaryContainer)
    }
}

private fun problemText(p: EditProblem): Int = when (p) {
    EditProblem.ENCRYPTED -> R.string.editpdf_error_encrypted
    EditProblem.UNREADABLE -> R.string.editpdf_error_unreadable
    EditProblem.OUT_OF_MEMORY -> R.string.editpdf_error_memory
    EditProblem.IMAGE_UNREADABLE -> R.string.editpdf_error_image_unreadable
    EditProblem.IMAGE_TOO_LARGE -> R.string.editpdf_error_image_large
    EditProblem.PREVIEW_FAILED -> R.string.editpdf_error_preview
    EditProblem.SAVE_FAILED -> R.string.editpdf_error_save
}

/** SIGNATURE_WILL_BE_INVALID and CERTIFIED_DOCUMENT are shown by their own banners, so they have no line here. */
private fun warningText(w: EditWarning): Int? = when (w) {
    EditWarning.SIGNATURE_WILL_BE_INVALID -> null
    EditWarning.CERTIFIED_DOCUMENT -> null
    EditWarning.CHARACTERS_REPLACED -> R.string.editpdf_warning_characters
    EditWarning.STALE_IMAGE_REFERENCE -> R.string.editpdf_warning_stale_image
    EditWarning.IMAGE_NOT_TRANSFORMABLE -> R.string.editpdf_warning_not_transformable
    EditWarning.EMPTY_BOUNDS -> R.string.editpdf_warning_empty_bounds
    EditWarning.IMAGE_UNREADABLE -> R.string.editpdf_warning_image_unreadable
    EditWarning.FONT_UNAVAILABLE -> R.string.editpdf_warning_font
}
