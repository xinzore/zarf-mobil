package com.zarf.mail.ui.screens.settings

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.R
import com.zarf.mail.ui.model.AppLanguage
import com.zarf.mail.ui.model.SwipeActionType
import com.zarf.mail.ui.theme.ThemeMode
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val appVersion = remember(context) { resolveAppVersion(context) }
    val state by viewModel.uiState.collectAsState()
    var showRemoveDialog by remember { mutableStateOf<String?>(null) }
    var showSyncIntervalDialog by remember { mutableStateOf(false) }
    var showLeftSwipeDialog by remember { mutableStateOf(false) }
    var showRightSwipeDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }

    // Confirm dialog for account removal
    showRemoveDialog?.let { email ->
        AlertDialog(
            onDismissRequest = { showRemoveDialog = null },
            icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.settings_logout_title)) },
            text = { Text(stringResource(R.string.settings_logout_message, email)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeAccount(email)
                        showRemoveDialog = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.settings_logout_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDialog = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(R.string.language)) },
            text = {
                Column {
                    AppLanguage.entries.forEach { language ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setAppLanguage(language)
                                    showLanguageDialog = false
                                    context.findActivity()?.recreate()
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = state.appLanguage == language,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(languageLabelRes(language)),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // ── Accounts Section ──
            SettingsSectionHeader(stringResource(R.string.settings_accounts_section))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                state.accounts.forEachIndexed { index, account ->
                    val initial = (account.name?.firstOrNull()
                        ?: account.email.firstOrNull()
                        ?: '?').uppercaseChar()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Avatar
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            AccountAvatarContent(
                                avatarUrl = account.avatar,
                                contentDescription = "${account.displayName} profil fotoğrafı",
                                fallback = {
                                    Text(
                                        text = initial.toString(),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            )
                        }

                        // Name & email
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = account.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = account.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Logout button
                        FilledTonalIconButton(
                            onClick = { showRemoveDialog = account.email },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Logout,
                                contentDescription = stringResource(R.string.settings_logout_content_desc),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (index < state.accounts.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Theme Section ──
            SettingsSectionHeader(stringResource(R.string.settings_appearance_section))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.theme),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when (state.themeMode) {
                            ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_desc_system)
                            ThemeMode.LIGHT -> stringResource(R.string.settings_theme_desc_light)
                            ThemeMode.DARK -> stringResource(R.string.settings_theme_desc_dark)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ThemeChip(
                            label = stringResource(R.string.system_theme),
                            icon = Icons.Default.SettingsBrightness,
                            selected = state.themeMode == ThemeMode.SYSTEM,
                            onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeChip(
                            label = stringResource(R.string.light_mode),
                            icon = Icons.Default.LightMode,
                            selected = state.themeMode == ThemeMode.LIGHT,
                            onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) },
                            modifier = Modifier.weight(1f)
                        )
                        ThemeChip(
                            label = stringResource(R.string.dark_mode),
                            icon = Icons.Default.DarkMode,
                            selected = state.themeMode == ThemeMode.DARK,
                            onClick = { viewModel.setThemeMode(ThemeMode.DARK) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsInfoRow(
                        icon = Icons.Default.Language,
                        title = stringResource(R.string.language),
                        subtitle = stringResource(languageLabelRes(state.appLanguage)),
                        onClick = { showLanguageDialog = true }
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Sync Section ──
            SettingsSectionHeader(stringResource(R.string.settings_sync_section))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                SettingsToggleRow(
                    icon = Icons.Default.Sync,
                    title = stringResource(R.string.auto_sync),
                    subtitle = stringResource(R.string.settings_auto_sync_subtitle),
                    checked = state.autoSyncEnabled,
                    onCheckedChange = { viewModel.setAutoSync(it) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.Timer,
                    title = stringResource(R.string.sync_interval),
                    subtitle = stringResource(R.string.settings_sync_interval_minutes, state.syncIntervalMinutes),
                    onClick = { showSyncIntervalDialog = true }
                )
            }

            if (showSyncIntervalDialog) {
                AlertDialog(
                    onDismissRequest = { showSyncIntervalDialog = false },
                    title = { Text(stringResource(R.string.sync_interval)) },
                    text = {
                        Column {
                            val intervals = listOf(1, 5, 10, 15, 30)
                            intervals.forEach { interval ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.setSyncInterval(interval)
                                            showSyncIntervalDialog = false
                                        }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = state.syncIntervalMinutes == interval,
                                        onClick = null
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.settings_sync_interval_minutes, interval),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showSyncIntervalDialog = false }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Swipe Gestures Section ──
            SettingsSectionHeader(stringResource(R.string.settings_swipe_section))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                SettingsToggleRow(
                    icon = Icons.Default.Swipe,
                    title = stringResource(R.string.settings_swipe_enable_title),
                    subtitle = stringResource(R.string.settings_swipe_enable_subtitle),
                    checked = state.swipeEnabled,
                    onCheckedChange = { viewModel.setSwipeEnabled(it) }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    title = stringResource(R.string.settings_swipe_left_title),
                    subtitle = stringResource(state.leftSwipeAction.titleRes),
                    onClick = { showLeftSwipeDialog = true }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.ArrowForward,
                    title = stringResource(R.string.settings_swipe_right_title),
                    subtitle = stringResource(state.rightSwipeAction.titleRes),
                    onClick = { showRightSwipeDialog = true }
                )
            }

            if (showLeftSwipeDialog) {
                SwipeActionDialog(
                    title = stringResource(R.string.settings_swipe_left_action_dialog_title),
                    selected = state.leftSwipeAction,
                    onSelect = {
                        viewModel.setLeftSwipeAction(it)
                        showLeftSwipeDialog = false
                    },
                    onDismiss = { showLeftSwipeDialog = false }
                )
            }

            if (showRightSwipeDialog) {
                SwipeActionDialog(
                    title = stringResource(R.string.settings_swipe_right_action_dialog_title),
                    selected = state.rightSwipeAction,
                    onSelect = {
                        viewModel.setRightSwipeAction(it)
                        showRightSwipeDialog = false
                    },
                    onDismiss = { showRightSwipeDialog = false }
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── Notifications Section ──
            SettingsSectionHeader(stringResource(R.string.notifications))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                SettingsToggleRow(
                    icon = Icons.Default.Notifications,
                    title = stringResource(R.string.settings_email_notifications_title),
                    subtitle = stringResource(R.string.settings_email_notifications_subtitle),
                    checked = state.notificationsEnabled,
                    onCheckedChange = { viewModel.setNotifications(it) }
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // ── About Section ──
            SettingsSectionHeader(stringResource(R.string.about))
            Spacer(modifier = Modifier.height(4.dp))
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                SettingsInfoRow(
                    icon = Icons.Default.Info,
                    title = "Zarf Mail",
                    subtitle = stringResource(R.string.settings_version_format, appVersion)
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.Language,
                    title = stringResource(R.string.settings_website),
                    subtitle = "zarfmail.vercel.app"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.Code,
                    title = "GitHub",
                    subtitle = "github.com/xinzore/Zarf-Mail"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.settings_developer),
                    subtitle = "xinzore.vercel.app"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                SettingsInfoRow(
                    icon = Icons.Default.Email,
                    title = stringResource(R.string.settings_contact),
                    subtitle = "xinzore@gmail.com"
                )
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

private tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

private fun resolveAppVersion(context: Context): String {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager
                .getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
                .versionName
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }
    }.getOrNull().orEmpty().ifBlank { "-" }
}

@Composable
private fun AccountAvatarContent(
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

@Composable
private fun SwipeActionDialog(
    title: String,
    selected: SwipeActionType,
    onSelect: (SwipeActionType) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                val options = listOf(SwipeActionType.DISABLED) +
                    SwipeActionType.entries.filterNot { it == SwipeActionType.DISABLED }
                options.forEach { action ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(action) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected == action,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(action.titleRes),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}

@StringRes
private fun languageLabelRes(language: AppLanguage): Int {
    return when (language) {
        AppLanguage.SYSTEM -> R.string.language_option_system
        AppLanguage.TURKISH -> R.string.language_option_turkish
        AppLanguage.ENGLISH -> R.string.language_option_english
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
    )
}

@Composable
private fun ThemeChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected)
            MaterialTheme.colorScheme.primaryContainer
        else
            MaterialTheme.colorScheme.surfaceContainerHigh,
        label = "chip_color"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected)
            MaterialTheme.colorScheme.onPrimaryContainer
        else
            MaterialTheme.colorScheme.onSurfaceVariant,
        label = "chip_content"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected)
            MaterialTheme.colorScheme.primary
        else
            MaterialTheme.colorScheme.outlineVariant,
        label = "chip_border"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = containerColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingsInfoRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
