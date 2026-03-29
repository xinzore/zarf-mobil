package com.zarf.mail.ui.screens.compose

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(
    replyTo: String? = null,
    forwardEmailId: String? = null,
    onBack: () -> Unit,
    onSent: () -> Unit,
    viewModel: ComposeViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val defaultAttachmentName = stringResource(R.string.compose_default_attachment_name)
    val attachmentAddFailed = stringResource(R.string.compose_attachment_add_failed)
    val enterValidLinkError = stringResource(R.string.compose_error_enter_valid_link)
    val defaultLinkText = stringResource(R.string.compose_default_link_text)
    val scope = rememberCoroutineScope()
    var bodyFieldValue by remember { mutableStateOf(TextFieldValue(state.body)) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var linkUrlInput by remember { mutableStateOf("https://") }
    var showAddRecipientDialog by remember { mutableStateOf(false) }
    var recipientInput by remember { mutableStateOf("") }
    var showCcBccFields by rememberSaveable { mutableStateOf(false) }
    val hasAnyRecipients = state.to.isNotBlank() || state.cc.isNotBlank() || state.bcc.isNotBlank()

    val imagePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            scope.launch {
                addPickedAttachments(
                    context = context,
                    uris = uris,
                    onAttachmentReady = { picked ->
                        viewModel.addAttachment(
                            name = picked.name,
                            mimeType = picked.mimeType,
                            sizeBytes = picked.sizeBytes,
                            bytes = picked.bytes
                        )
                    },
                    onError = { viewModel.reportError(it) },
                    defaultAttachmentName = defaultAttachmentName,
                    attachmentReadError = { fileName ->
                        context.getString(R.string.compose_attachment_read_failed, fileName)
                    },
                    attachmentAddFailed = attachmentAddFailed
                )
            }
        }

    val filePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            scope.launch {
                addPickedAttachments(
                    context = context,
                    uris = uris,
                    onAttachmentReady = { picked ->
                        viewModel.addAttachment(
                            name = picked.name,
                            mimeType = picked.mimeType,
                            sizeBytes = picked.sizeBytes,
                            bytes = picked.bytes
                        )
                    },
                    onError = { viewModel.reportError(it) },
                    defaultAttachmentName = defaultAttachmentName,
                    attachmentReadError = { fileName ->
                        context.getString(R.string.compose_attachment_read_failed, fileName)
                    },
                    attachmentAddFailed = attachmentAddFailed
                )
            }
        }

    LaunchedEffect(replyTo) {
        if (!replyTo.isNullOrEmpty()) viewModel.loadReplyData(replyTo)
    }
    LaunchedEffect(forwardEmailId) {
        if (!forwardEmailId.isNullOrEmpty()) viewModel.loadForwardData(forwardEmailId)
    }
    LaunchedEffect(state.isSent) {
        if (state.isSent) onSent()
    }
    LaunchedEffect(state.body) {
        if (state.body != bodyFieldValue.text) {
            bodyFieldValue = TextFieldValue(
                text = state.body,
                selection = TextRange(state.body.length)
            )
        }
    }
    LaunchedEffect(state.cc, state.bcc) {
        if (!showCcBccFields && (state.cc.isNotBlank() || state.bcc.isNotBlank())) {
            showCcBccFields = true
        }
    }

    // Link dialog
    if (showLinkDialog) {
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            title = { Text(stringResource(R.string.compose_add_link_title)) },
            text = {
                OutlinedTextField(
                    value = linkUrlInput,
                    onValueChange = { linkUrlInput = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.compose_url_label)) },
                    placeholder = { Text(stringResource(R.string.compose_url_placeholder)) }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val normalizedUrl = normalizeUrl(linkUrlInput)
                        if (normalizedUrl.isBlank()) {
                            viewModel.reportError(enterValidLinkError)
                            return@TextButton
                        }
                        bodyFieldValue = applyMarkdownLink(
                            value = bodyFieldValue,
                            url = normalizedUrl,
                            defaultLinkText = defaultLinkText
                        )
                        viewModel.updateBody(bodyFieldValue.text)
                        showLinkDialog = false
                    }
                ) {
                    Text(stringResource(R.string.common_add))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLinkDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showAddRecipientDialog) {
        AlertDialog(
            onDismissRequest = { showAddRecipientDialog = false },
            title = { Text(stringResource(R.string.compose_add_recipient_title)) },
            text = {
                OutlinedTextField(
                    value = recipientInput,
                    onValueChange = { recipientInput = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.compose_recipient_email_label)) },
                    placeholder = { Text(stringResource(R.string.compose_recipient_email_placeholder)) }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val added = viewModel.addRecipient(recipientInput)
                        if (added) {
                            recipientInput = ""
                            showAddRecipientDialog = false
                        }
                    }
                ) {
                    Text(stringResource(R.string.common_add))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddRecipientDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.compose),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (state.isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(24.dp)
                                .padding(end = 4.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        IconButton(
                            onClick = { viewModel.sendEmail() },
                            enabled = hasAnyRecipients && state.account != null
                        ) {
                            Icon(
                                Icons.Default.Send,
                                contentDescription = stringResource(R.string.send),
                                tint = if (hasAnyRecipients && state.account != null)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            ComposeBottomToolbar(
                onImageClick = { imagePickerLauncher.launch(arrayOf("image/*")) },
                onAttachClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                onBoldClick = {
                    bodyFieldValue = applyMarkdownWrap(bodyFieldValue, "**", "**")
                    viewModel.updateBody(bodyFieldValue.text)
                },
                onItalicClick = {
                    bodyFieldValue = applyMarkdownWrap(bodyFieldValue, "_", "_")
                    viewModel.updateBody(bodyFieldValue.text)
                },
                onLinkClick = {
                    linkUrlInput = "https://"
                    showLinkDialog = true
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Kimden
            state.account?.let { account ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.compose_from_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${account.displayName} <${account.email}>",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            RecipientInputRow(
                label = stringResource(R.string.to),
                value = state.to,
                onValueChange = viewModel::updateTo,
                placeholder = stringResource(R.string.compose_add_recipient_hint),
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!showCcBccFields) {
                            TextButton(onClick = { showCcBccFields = true }) {
                                Text(text = stringResource(R.string.compose_add_cc_bcc))
                            }
                        }
                        IconButton(
                            onClick = {
                                recipientInput = ""
                                showAddRecipientDialog = true
                            }
                        ) {
                            Icon(
                                Icons.Default.AddCircleOutline,
                                contentDescription = stringResource(R.string.compose_add_recipient_content_desc),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (showCcBccFields) {
                RecipientInputRow(
                    label = stringResource(R.string.compose_cc_label),
                    value = state.cc,
                    onValueChange = viewModel::updateCc,
                    placeholder = stringResource(R.string.compose_add_recipient_hint)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                RecipientInputRow(
                    label = stringResource(R.string.compose_bcc_label),
                    value = state.bcc,
                    onValueChange = viewModel::updateBcc,
                    placeholder = stringResource(R.string.compose_add_recipient_hint)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            // Konu
            BasicTextField(
                value = state.subject,
                onValueChange = { viewModel.updateSubject(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    if (state.subject.isEmpty()) {
                        Text(
                            text = stringResource(R.string.subject),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                    innerTextField()
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Attachments (only shown when there are attachments)
            if (state.attachments.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = state.attachments,
                        key = { it.id }
                    ) { attachment ->
                        AttachmentChip(
                            attachment = attachment,
                            onRemove = { viewModel.removeAttachment(attachment.id) }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            // Body
            BasicTextField(
                value = bodyFieldValue,
                onValueChange = {
                    bodyFieldValue = it
                    viewModel.updateBody(it.text)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                    lineHeight = MaterialTheme.typography.bodyLarge.lineHeight
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    if (bodyFieldValue.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.compose_body_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                    }
                    innerTextField()
                }
            )
        }
    }
}

@Composable
private fun RecipientInputRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(48.dp)
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 10.dp),
            singleLine = true,
            textStyle = TextStyle(
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = MaterialTheme.typography.bodyLarge.fontSize
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                }
                innerTextField()
            }
        )
        trailing?.invoke()
    }
}

// ─── Bottom Toolbar ─────────────────────────────────────────────
@Composable
private fun ComposeBottomToolbar(
    onImageClick: () -> Unit,
    onAttachClick: () -> Unit,
    onBoldClick: () -> Unit,
    onItalicClick: () -> Unit,
    onLinkClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onImageClick) {
                Icon(
                    Icons.Default.Image,
                    contentDescription = stringResource(R.string.compose_add_image_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onAttachClick) {
                Icon(
                    Icons.Default.AttachFile,
                    contentDescription = stringResource(R.string.compose_add_file_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Divider between attachment and formatting
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(24.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            )

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(onClick = onBoldClick) {
                Icon(
                    Icons.Default.FormatBold,
                    contentDescription = stringResource(R.string.compose_bold_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onItalicClick) {
                Icon(
                    Icons.Default.FormatItalic,
                    contentDescription = stringResource(R.string.compose_italic_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onLinkClick) {
                Icon(
                    Icons.Default.Link,
                    contentDescription = stringResource(R.string.compose_insert_link_content_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ─── Attachment Chip ────────────────────────────────────────────
@Composable
private fun AttachmentChip(
    attachment: ComposeAttachment,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (attachment.mimeType.startsWith("image/")) {
                    Icons.Default.Image
                } else {
                    Icons.Default.AttachFile
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.width(120.dp)) {
                Text(
                    text = attachment.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = attachment.sizeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(22.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.compose_remove_attachment_content_desc),
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ─── Utility Functions ──────────────────────────────────────────

private data class PickedAttachment(
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val bytes: ByteArray
)

private suspend fun addPickedAttachments(
    context: Context,
    uris: List<Uri>,
    onAttachmentReady: (PickedAttachment) -> Unit,
    onError: (String) -> Unit,
    defaultAttachmentName: String,
    attachmentReadError: (String) -> String,
    attachmentAddFailed: String
) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver

    uris.forEach { uri ->
        try {
            try {
                resolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }

            var name = defaultAttachmentName
            var sizeBytes = -1L
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0) {
                        name = cursor.getString(nameIndex) ?: name
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }

            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.isEmpty()) {
                onError(attachmentReadError(name))
                return@forEach
            }
            if (sizeBytes <= 0L) sizeBytes = bytes.size.toLong()

            val mimeType = resolver.getType(uri)
                ?: guessMimeTypeFromName(name)
                ?: "application/octet-stream"

            onAttachmentReady(
                PickedAttachment(
                    name = name,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    bytes = bytes
                )
            )
        } catch (e: Exception) {
            onError(e.message ?: attachmentAddFailed)
        }
    }
}

private fun guessMimeTypeFromName(fileName: String): String? {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    if (ext.isBlank()) return null
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
}

private fun applyMarkdownWrap(
    value: TextFieldValue,
    prefix: String,
    suffix: String
): TextFieldValue {
    val start = minOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val end = maxOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val selected = value.text.substring(start, end)

    return if (start == end) {
        val inserted = "$prefix$suffix"
        val newText = value.text.substring(0, start) + inserted + value.text.substring(end)
        TextFieldValue(
            text = newText,
            selection = TextRange(start + prefix.length)
        )
    } else {
        val wrapped = "$prefix$selected$suffix"
        val newText = value.text.substring(0, start) + wrapped + value.text.substring(end)
        TextFieldValue(
            text = newText,
            selection = TextRange(start + wrapped.length)
        )
    }
}

private fun applyMarkdownLink(
    value: TextFieldValue,
    url: String,
    defaultLinkText: String
): TextFieldValue {
    val start = minOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val end = maxOf(value.selection.start, value.selection.end).coerceIn(0, value.text.length)
    val selected = value.text.substring(start, end).ifBlank { defaultLinkText }
    val wrapped = "[$selected]($url)"
    val newText = value.text.substring(0, start) + wrapped + value.text.substring(end)
    return TextFieldValue(
        text = newText,
        selection = TextRange(start + wrapped.length)
    )
}

private fun normalizeUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return ""
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
