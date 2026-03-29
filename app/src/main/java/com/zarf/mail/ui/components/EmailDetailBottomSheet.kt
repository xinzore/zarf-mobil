package com.zarf.mail.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.Html
import android.util.Base64
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.filled.Send
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Forward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zarf.mail.R
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.ui.theme.StarYellow
import com.zarf.mail.ui.util.applyThunderbirdThemeMode
import com.zarf.mail.ui.util.configureThunderbirdMessageView
import com.zarf.mail.ui.util.MailRenderEngine
import com.zarf.mail.ui.util.MailRenderStrategy
import java.text.SimpleDateFormat
import java.util.Locale
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun EmailDetailBottomSheet(
    conversation: List<Email>,
    accountAvatarsByEmail: Map<String, String> = emptyMap(),
    onDismiss: () -> Unit,
    onStarClick: (String) -> Unit,
    onDeleteClick: (String) -> Unit,
    onAttachmentClick: (String, Attachment) -> Unit,
    onAttachmentDownloadClick: (String, Attachment) -> Unit,
    onReplyClick: (String) -> Unit,
    onForwardClick: (String) -> Unit,
    onQuickReply: (String) -> Unit,
    isLoading: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
) {
    if (conversation.isEmpty() && !isLoading) return

    val orderedConversation = remember(conversation) { conversation.sortedBy { it.date.time } }
    val latestEmail = orderedConversation.lastOrNull()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 4.dp)
                        .clip(RoundedCornerShape(100))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
        ) {
            latestEmail?.let { email ->
                TopActionRow(
                    email = email,
                    onStarClick = onStarClick,
                    onDeleteClick = onDeleteClick,
                    onReplyClick = onReplyClick,
                    onForwardClick = onForwardClick
                )

                SubjectSection(
                    subject = email.subject,
                    conversationCount = orderedConversation.size
                )
            }

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 1.dp,
                        end = 1.dp,
                        top = 1.dp,
                        bottom = 1.dp
                    )
                ) {
                    items(
                        items = orderedConversation,
                        key = { it.id }
                    ) { email ->
                        ConversationMessageCardV1(
                            email = email,
                            accountAvatarsByEmail = accountAvatarsByEmail,
                            isNewest = email.id == latestEmail?.id,
                            onAttachmentClick = { attachment ->
                                onAttachmentClick(email.id, attachment)
                            },
                            onAttachmentDownloadClick = { attachment ->
                                onAttachmentDownloadClick(email.id, attachment)
                            }
                        )
                    }

                    item {
                        QuickReplySection(
                            onSendClick = onQuickReply
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopActionRow(
    email: Email,
    onStarClick: (String) -> Unit,
    onDeleteClick: (String) -> Unit,
    onReplyClick: (String) -> Unit,
    onForwardClick: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onStarClick(email.id) }) {
                Icon(
                    imageVector = if (email.starred) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = stringResource(if (email.starred) R.string.unstar else R.string.star),
                    tint = if (email.starred) StarYellow else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { onDeleteClick(email.id) }) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SheetPillButton(
                text = stringResource(R.string.reply),
                icon = { Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(16.dp)) },
                filled = true,
                onClick = { onReplyClick(email.from.email) }
            )
            SheetPillButton(
                text = stringResource(R.string.forward),
                icon = { Icon(Icons.Default.Forward, contentDescription = null, modifier = Modifier.size(16.dp)) },
                filled = false,
                onClick = { onForwardClick(email.id) }
            )
        }
    }
}

@Composable
private fun SheetPillButton(
    text: String,
    icon: @Composable () -> Unit,
    filled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (filled) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon()
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SubjectSection(
    subject: String,
    conversationCount: Int
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = subject,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Medium
        )
        if (conversationCount > 1) {
            Text(
                text = stringResource(R.string.email_detail_conversation_count, conversationCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

@Composable
private fun ConversationMessageCardV1(
    email: Email,
    accountAvatarsByEmail: Map<String, String>,
    isNewest: Boolean,
    onAttachmentClick: (Attachment) -> Unit,
    onAttachmentDownloadClick: (Attachment) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }
    val initial = (email.from.name.firstOrNull() ?: email.from.email.firstOrNull() ?: '?').uppercaseChar()
    val avatarPalette = remember(email.from.email) { avatarPaletteFor(email.from.email) }
    val avatarUrl = remember(accountAvatarsByEmail, email.from.email) {
        normalizeEmailForLookup(email.from.email)?.let(accountAvatarsByEmail::get)
    }
    val context = LocalContext.current
    var showMetaDetails by remember(email.id) { androidx.compose.runtime.mutableStateOf(false) }
    val isDark = isSystemInDarkTheme()
    val cardColor = if (isNewest) {
        MaterialTheme.colorScheme.surfaceContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Surface(
        color = cardColor,
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(avatarPalette.background),
                    contentAlignment = Alignment.Center
                ) {
                    AccountAvatarImage(
                        avatarUrl = avatarUrl,
                        contentDescription = stringResource(
                            R.string.email_detail_avatar_content_desc,
                            email.from.email
                        ),
                        fallback = {
                            Text(
                                text = initial.toString(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = avatarPalette.content
                            )
                        }
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMetaDetails = !showMetaDetails },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = email.from.name.ifEmpty { email.from.email },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = dateFormat.format(email.date),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            IconButton(
                                onClick = { showMetaDetails = !showMetaDetails },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = if (showMetaDetails) {
                                        Icons.Default.KeyboardArrowUp
                                    } else {
                                        Icons.Default.KeyboardArrowDown
                                    },
                                    contentDescription = if (showMetaDetails) {
                                        stringResource(R.string.email_detail_hide_details)
                                    } else {
                                        stringResource(R.string.email_detail_show_details)
                                    },
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    val toText = email.to.joinToString(", ") { it.email }
                    Text(
                        text = if (toText.isNotEmpty()) {
                            stringResource(R.string.email_detail_to, toText)
                        } else {
                            email.from.email
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (showMetaDetails) {
                        val fromEmail = email.from.email.trim()
                        val fromLabel = email.from.name.ifBlank { fromEmail }
                        Column(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (fromEmail.isNotEmpty()) {
                                        stringResource(
                                            R.string.email_detail_from_with_email,
                                            fromLabel,
                                            fromEmail
                                        )
                                    } else {
                                        stringResource(R.string.email_detail_from_without_email, fromLabel)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                if (fromEmail.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(
                                                ClipData.newPlainText(
                                                    context.getString(R.string.email_detail_from_clip_label),
                                                    fromEmail
                                                )
                                            )
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.email_detail_copied),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = stringResource(R.string.email_detail_copy_from_email),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // HTML or Text Content
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                if (!email.html.isNullOrBlank()) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { context ->
                            android.webkit.WebView(context).apply {
                                layoutParams = android.view.ViewGroup.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                                )
                                configureThunderbirdMessageView(
                                    autoFitWidth = true,
                                    textZoomPercent = 100,
                                    onLinkOpenFailed = {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.email_detail_link_open_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                                applyThunderbirdThemeMode(isDarkMode = isDark)
                                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            }
                        },
                        update = { webView ->
                            val finalHtml = MailRenderEngine.render(
                                rawHtml = email.html.orEmpty(),
                                isDark = isDark,
                                strategy = MailRenderStrategy.THUNDERBIRD_STYLE
                            )
                            webView.applyThunderbirdThemeMode(isDarkMode = isDark)
                            webView.loadDataWithBaseURL("about:blank", finalHtml, "text/html", "utf-8", null)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp)
                    )
                } else {
                    Text(
                        text = email.text ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (email.attachments.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.email_detail_attachments_count, email.attachments.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    email.attachments.forEach { attachment ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onAttachmentClick(attachment) },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AttachFile,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = attachment.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = "${attachment.type} • ${attachment.size}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { onAttachmentClick(attachment) }) {
                                        Icon(
                                            imageVector = Icons.Default.AttachFile,
                                            contentDescription = stringResource(R.string.common_open),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onAttachmentDownloadClick(attachment) }) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = stringResource(R.string.common_download),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickReplySection(
    onSendClick: (String) -> Unit
) {
    var text by remember { androidx.compose.runtime.mutableStateOf("") }
    var isSending by remember { androidx.compose.runtime.mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp), // More rounded for input feel
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(8.dp)
        ) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .heightIn(min = 40.dp, max = 120.dp), // Allow multiline growth
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.email_detail_quick_reply_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        innerTextField()
                    }
                }
            )

            if (text.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    androidx.compose.material3.FilledIconButton(
                        onClick = {
                            if (text.isNotBlank()) {
                                isSending = true
                                onSendClick(text)
                                // We don't clear text here immediately; wait for success or optimistic update
                                // But for quick reply, we can probably clear it or let the parent dismiss/handle it.
                                // Given the requirement "stay on same page", we might want to keep it or show loading.
                                // The ViewModel callback `onSuccess` isn't propagated back here easily without more state.
                                // For now, let's assume fire-and-forget from UI perspective or clear it.
                                text = "" 
                                isSending = false
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        if (isSending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Send,
                                contentDescription = stringResource(R.string.send),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class BodyParts(
    val main: String,
    val quoted: String
)

private fun splitQuotedBody(raw: String): BodyParts {
    if (raw.isBlank()) return BodyParts(main = "", quoted = "")

    val normalized = raw.replace("\r\n", "\n").trim()
    val wroteRegex = Regex("(?im)^.*(wrote:|şunu yazdı:).*$")
    val markers = listOf("\nFrom:", "\nGönderen:", "\nOn ", "\n-----Original Message-----")

    var splitIndex = markers
        .map { normalized.indexOf(it, ignoreCase = true) }
        .filter { it > 0 }
        .minOrNull()

    val wroteMatch = wroteRegex.find(normalized)
    if (wroteMatch != null) {
        splitIndex = when (splitIndex) {
            null -> wroteMatch.range.first
            else -> minOf(splitIndex, wroteMatch.range.first)
        }
    }

    return if (splitIndex != null && splitIndex > 0) {
        BodyParts(
            main = normalized.substring(0, splitIndex).trim(),
            quoted = normalized.substring(splitIndex).trim()
        )
    } else {
        BodyParts(main = normalized, quoted = "")
    }
}

private fun htmlToPlainText(html: String?): String {
    if (html.isNullOrBlank()) return ""
    return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString().trim()
}

private data class AvatarPalette(
    val background: Color,
    val content: Color
)

private fun avatarPaletteFor(seed: String): AvatarPalette {
    val palettes = listOf(
        AvatarPalette(background = Color(0xFFFFE3BF), content = Color(0xFF8C4A00)),
        AvatarPalette(background = Color(0xFFDDEAFF), content = Color(0xFF1D4C91)),
        AvatarPalette(background = Color(0xFFFFDCE5), content = Color(0xFF892046)),
        AvatarPalette(background = Color(0xFFDDF7EB), content = Color(0xFF175A3C))
    )
    val index = ((seed.hashCode().toLong() and 0x7FFFFFFF) % palettes.size).toInt()
    return palettes[index]
}

@Composable
private fun AccountAvatarImage(
    avatarUrl: String?,
    contentDescription: String?,
    fallback: @Composable () -> Unit
) {
    if (avatarUrl.isNullOrBlank()) {
        fallback()
        return
    }

    val inlineBitmap = remember(avatarUrl) { decodeDataUriAvatar(avatarUrl) }
    if (inlineBitmap != null) {
        Image(
            bitmap = inlineBitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    val painter = rememberAsyncImagePainter(model = avatarUrl)
    if (painter.state is AsyncImagePainter.State.Success) {
        Image(
            painter = painter,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        fallback()
    }
}

private fun decodeDataUriAvatar(avatarUrl: String): Bitmap? {
    if (!avatarUrl.startsWith("data:", ignoreCase = true)) return null
    val commaIndex = avatarUrl.indexOf(',')
    if (commaIndex <= 0) return null
    val metadata = avatarUrl.substring(0, commaIndex)
    if (!metadata.contains(";base64", ignoreCase = true)) return null
    val encoded = avatarUrl.substring(commaIndex + 1)
    if (encoded.isBlank()) return null

    return runCatching {
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        if (bytes.isEmpty()) {
            null
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull()
}

private fun normalizeEmailForLookup(value: String?): String? {
    if (value.isNullOrBlank()) return null
    return value.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
}
