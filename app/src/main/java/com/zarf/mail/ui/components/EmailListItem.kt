package com.zarf.mail.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Report
import androidx.compose.material.icons.filled.ReportOff
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import androidx.compose.ui.res.stringResource
import com.zarf.mail.domain.model.Email
import com.zarf.mail.ui.model.SwipeActionType
import com.zarf.mail.ui.theme.StarYellow
import com.zarf.mail.ui.theme.UnreadDot
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.*
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EmailListItem(
    email: Email,
    onClick: () -> Unit,
    onStarClick: () -> Unit,
    primaryContactLabel: String? = null,
    avatarUrl: String? = null,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onAvatarClick: () -> Unit = {},
    swipeEnabled: Boolean = false,
    leftSwipeAction: SwipeActionType = SwipeActionType.ARCHIVE,
    rightSwipeAction: SwipeActionType = SwipeActionType.TOGGLE_READ,
    isInSpamFolder: Boolean = false,
    onSwipeLeft: () -> Unit = {},
    onSwipeRight: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)
    val currentLeftAction by rememberUpdatedState(leftSwipeAction)
    val currentRightAction by rememberUpdatedState(rightSwipeAction)
    val showSwipe =
        swipeEnabled &&
        !isSelectionMode &&
        (leftSwipeAction != SwipeActionType.DISABLED || rightSwipeAction != SwipeActionType.DISABLED)

    if (showSwipe) {
        val dismissStateRef = remember { mutableStateOf<SwipeToDismissBoxState?>(null) }
        val dismissState = rememberSwipeToDismissBoxState(
            positionalThreshold = { totalDistance -> totalDistance * SWIPE_TRIGGER_FRACTION },
            confirmValueChange = { value ->
                val progress = dismissStateRef.value?.progress ?: 0f
                if (value != SwipeToDismissBoxValue.Settled && progress < SWIPE_TRIGGER_FRACTION) {
                    return@rememberSwipeToDismissBoxState false
                }
                when (value) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        if (currentRightAction == SwipeActionType.DISABLED) return@rememberSwipeToDismissBoxState false
                        currentOnSwipeRight()
                        false
                    }

                    SwipeToDismissBoxValue.EndToStart -> {
                        if (currentLeftAction == SwipeActionType.DISABLED) return@rememberSwipeToDismissBoxState false
                        currentOnSwipeLeft()
                        false
                    }

                    SwipeToDismissBoxValue.Settled -> true
                }
            }
        )
        dismissStateRef.value = dismissState

        SwipeToDismissBox(
            state = dismissState,
            modifier = modifier.fillMaxWidth(),
            backgroundContent = {
                SwipeBackground(
                    direction = dismissState.dismissDirection,
                    leftAction = leftSwipeAction,
                    rightAction = rightSwipeAction,
                    isRead = email.read,
                    isInSpamFolder = isInSpamFolder
                )
            },
            content = {
                EmailListItemCard(
                    email = email,
                    onClick = onClick,
                    onStarClick = onStarClick,
                    primaryContactLabel = primaryContactLabel,
                    avatarUrl = avatarUrl,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    onAvatarClick = onAvatarClick
                )
            }
        )
    } else {
        EmailListItemCard(
            email = email,
            onClick = onClick,
            onStarClick = onStarClick,
            primaryContactLabel = primaryContactLabel,
            avatarUrl = avatarUrl,
            isSelected = isSelected,
            isSelectionMode = isSelectionMode,
            onAvatarClick = onAvatarClick,
            modifier = modifier
        )
    }
}

private const val SWIPE_TRIGGER_FRACTION = 0.40f

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EmailListItemCard(
    email: Email,
    onClick: () -> Unit,
    onStarClick: () -> Unit,
    primaryContactLabel: String? = null,
    avatarUrl: String? = null,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    onAvatarClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val dateFormat = SimpleDateFormat("dd MMM", Locale("tr"))
    val resolvedPrimaryContact = primaryContactLabel
        ?.takeIf { it.isNotBlank() }
        ?: email.from.name.ifEmpty { email.from.email }
    val initial = (resolvedPrimaryContact.firstOrNull() ?: '?').uppercaseChar()
    val previewText = remember(email.id, email.text, email.html, email.hasAttachments) {
        buildPreviewText(email).take(80)
    }

    val avatarBg by animateColorAsState(
        targetValue = if (isSelected)
            MaterialTheme.colorScheme.primary
        else
            MaterialTheme.colorScheme.primaryContainer,
        label = "avatar_bg"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) onAvatarClick() else onClick()
                },
                onLongClick = {
                    if (!isSelectionMode) onAvatarClick()
                }
            ),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else if (!email.read) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surface
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Avatar / Selection indicator
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(avatarBg)
                    .clickable(onClick = onAvatarClick),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Seçili",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                } else {
                    AvatarImageContent(
                        avatarUrl = avatarUrl,
                        contentDescription = "$resolvedPrimaryContact profil fotoğrafı",
                        fallback = {
                            Text(
                                text = initial.toString(),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    )
                }
            }

            // Content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Top row: sender + date
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = resolvedPrimaryContact,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (!email.read) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (email.threadCount > 1) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = CircleShape
                            ) {
                                Text(
                                    text = email.threadCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = dateFormat.format(email.date),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Subject
                Text(
                    text = email.subject,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (!email.read) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Preview + indicators
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!email.read) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(UnreadDot)
                        )
                    }
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (email.hasAttachments) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onStarClick,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = if (email.starred) Icons.Default.Star else Icons.Default.StarBorder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (email.starred) StarYellow else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvatarImageContent(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeBackground(
    direction: SwipeToDismissBoxValue,
    leftAction: SwipeActionType,
    rightAction: SwipeActionType,
    isRead: Boolean,
    isInSpamFolder: Boolean
) {
    val isRight = direction == SwipeToDismissBoxValue.StartToEnd
    val action = if (isRight) rightAction else leftAction
    val actionMeta = when (action) {
        SwipeActionType.DISABLED -> Icons.Default.Block to MaterialTheme.colorScheme.surfaceVariant
        SwipeActionType.DELETE -> Icons.Default.Delete to MaterialTheme.colorScheme.errorContainer
        SwipeActionType.SPAM -> {
            val spamIcon = if (isInSpamFolder) Icons.Default.ReportOff else Icons.Default.Report
            spamIcon to MaterialTheme.colorScheme.tertiaryContainer
        }
        SwipeActionType.ARCHIVE -> Icons.Default.Archive to MaterialTheme.colorScheme.secondaryContainer
        SwipeActionType.TOGGLE_READ -> Icons.Default.MarkEmailRead to MaterialTheme.colorScheme.primaryContainer
    }
    val icon: ImageVector = actionMeta.first
    val containerColor = actionMeta.second
    val contentColor = when (action) {
        SwipeActionType.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
        SwipeActionType.DELETE -> MaterialTheme.colorScheme.onErrorContainer
        SwipeActionType.SPAM -> MaterialTheme.colorScheme.onTertiaryContainer
        SwipeActionType.ARCHIVE -> MaterialTheme.colorScheme.onSecondaryContainer
        SwipeActionType.TOGGLE_READ -> MaterialTheme.colorScheme.onPrimaryContainer
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(containerColor)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (isRight) Arrangement.Start else Arrangement.End
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!isRight) {
                Text(
                    text = stringResource(action.runtimeLabelRes(isRead, isInSpamFolder)),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor
                )
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor
            )
            if (isRight) {
                Text(
                    text = stringResource(action.runtimeLabelRes(isRead, isInSpamFolder)),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor
                )
            }
        }
    }
}

private fun buildPreviewText(email: Email): String {
    val plainText = email.text?.takeIf { it.isNotBlank() }
    val htmlText = email.html
        ?.takeIf { it.isNotBlank() }
        ?.let { extractTextFromHtml(it) }

    val sourceText = when {
        plainText.isNullOrBlank() -> htmlText.orEmpty()
        looksLikeMarkupNoise(plainText) && !htmlText.isNullOrBlank() -> htmlText
        else -> plainText
    }

    val cleaned = cleanPreviewText(sourceText)

    if (cleaned.isNotBlank()) return cleaned
    return if (email.hasAttachments) "Ekli içerik" else ""
}

private val IMAGE_PLACEHOLDER_REGEX = Regex("""\[\s*image:[^\]]*]""", RegexOption.IGNORE_CASE)
private val MARKDOWN_LINK_REGEX = Regex("""\[(.+?)]\((https?://[^)\s]+)\)""", setOf(RegexOption.IGNORE_CASE))
private val MARKDOWN_IMAGE_REGEX = Regex("""!\[[^\]]*]\(([^)\s]+)\)""", setOf(RegexOption.IGNORE_CASE))
private val URL_REGEX = Regex("""https?://\S+""", setOf(RegexOption.IGNORE_CASE))
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
private val WHITESPACE_REGEX = Regex("""\s+""")
private val CSS_PROPERTY_PREFIX_REGEX = Regex(
    """^(margin|padding|font|color|background|line-height|text-|display|width|height|max-|min-|border|letter-spacing|word-break|white-space|float|clear|position)\b""",
    RegexOption.IGNORE_CASE
)
private val CSS_NOISE_TOKENS = listOf(
    "a[href",
    "text-decoration",
    "padding:",
    "margin:",
    "font-family:",
    "line-height:",
    "@media",
    "@font-face",
    "body {",
    "table {",
    ".mail-address"
)

private fun cleanPreviewText(text: String): String {
    return text
        .replace(IMAGE_PLACEHOLDER_REGEX, " ")
        .replace(MARKDOWN_IMAGE_REGEX, " ")
        .replace(MARKDOWN_LINK_REGEX, "$1")
        .replace(HTML_TAG_REGEX, " ")
        .replace('\u00A0', ' ')
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .filterNot(::looksLikeCssLine)
        .joinToString(" ")
        .replace(URL_REGEX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
}

private fun extractTextFromHtml(html: String): String {
    return runCatching {
        val document = Jsoup.parse(html)
        document.select("style, script, noscript, head, meta, link, title").remove()
        document.body()?.text().orEmpty()
    }.getOrElse {
        HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
    }
}

private fun looksLikeMarkupNoise(text: String): Boolean {
    val sample = text.take(600)
    if (sample.count { it == '<' } >= 2 && sample.count { it == '>' } >= 2) return true
    val tokenHits = CSS_NOISE_TOKENS.count { sample.contains(it, ignoreCase = true) }
    val symbolHits = sample.count { it == '{' || it == '}' || it == ';' }
    return tokenHits >= 2 || symbolHits >= 4 || MARKDOWN_LINK_REGEX.containsMatchIn(sample)
}

private fun looksLikeCssLine(line: String): Boolean {
    if (line.startsWith(".") || line.startsWith("#")) return true
    if (line.contains('{') || line.contains('}')) return true
    if (line.contains(':') && CSS_PROPERTY_PREFIX_REGEX.containsMatchIn(line)) return true
    return CSS_NOISE_TOKENS.any { line.contains(it, ignoreCase = true) }
}
