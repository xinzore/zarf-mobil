package com.zarf.mail.ui.components.toast

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// Toast colors
private val SuccessGreen = Color(0xFF22C55E)
private val SuccessBg = Color(0xFF052E16)
private val SuccessBgLight = Color(0xFFF0FDF4)
private val ErrorRed = Color(0xFFEF4444)
private val ErrorBg = Color(0xFF450A0A)
private val ErrorBgLight = Color(0xFFFEF2F2)
private val InfoBlue = Color(0xFF3B82F6)
private val InfoBg = Color(0xFF172554)
private val InfoBgLight = Color(0xFFEFF6FF)
private val WarningAmber = Color(0xFFF59E0B)
private val WarningBg = Color(0xFF451A03)
private val WarningBgLight = Color(0xFFFFFBEB)

@Composable
fun ZarfToastHost(
    toastManager: ToastManager,
    modifier: Modifier = Modifier
) {
    var currentToast by remember { mutableStateOf<ToastData?>(null) }
    var isVisible by remember { mutableStateOf(false) }

    LaunchedEffect(toastManager) {
        toastManager.toastFlow.collect { toast ->
            // Dismiss current toast first
            if (currentToast != null) {
                isVisible = false
                delay(250)
            }
            currentToast = toast
            isVisible = true
            delay(toast.durationMs)
            isVisible = false
            delay(300)
            currentToast = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        AnimatedVisibility(
            visible = isVisible && currentToast != null,
            enter = slideInVertically(
                initialOffsetY = { -it },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            ) + fadeIn(animationSpec = tween(200)),
            exit = slideOutVertically(
                targetOffsetY = { -it },
                animationSpec = tween(250, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(200))
        ) {
            currentToast?.let { toast ->
                ZarfToastContent(
                    toast = toast,
                    onDismiss = {
                        isVisible = false
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun ZarfToastContent(
    toast: ToastData,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background == com.zarf.mail.ui.theme.DarkBackground

    val (icon, accentColor, bgColor, contentColor) = when (toast.type) {
        ToastType.SUCCESS -> ToastStyle(
            icon = Icons.Default.CheckCircle,
            accent = SuccessGreen,
            bg = if (isDark) SuccessBg else SuccessBgLight,
            content = if (isDark) Color(0xFFBBF7D0) else Color(0xFF166534)
        )
        ToastType.ERROR -> ToastStyle(
            icon = Icons.Default.Error,
            accent = ErrorRed,
            bg = if (isDark) ErrorBg else ErrorBgLight,
            content = if (isDark) Color(0xFFFECACA) else Color(0xFF991B1B)
        )
        ToastType.INFO -> ToastStyle(
            icon = Icons.Default.Info,
            accent = InfoBlue,
            bg = if (isDark) InfoBg else InfoBgLight,
            content = if (isDark) Color(0xFFBFDBFE) else Color(0xFF1E40AF)
        )
        ToastType.WARNING -> ToastStyle(
            icon = Icons.Default.Warning,
            accent = WarningAmber,
            bg = if (isDark) WarningBg else WarningBgLight,
            content = if (isDark) Color(0xFFFDE68A) else Color(0xFF92400E)
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = RoundedCornerShape(12.dp),
                ambientColor = accentColor.copy(alpha = 0.2f),
                spotColor = accentColor.copy(alpha = 0.3f)
            ),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Accent icon
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )

            // Message
            Text(
                text = toast.message,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                modifier = Modifier.weight(1f)
            )

            // Action button
            if (toast.actionLabel != null && toast.onAction != null) {
                TextButton(
                    onClick = {
                        toast.onAction.invoke()
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = accentColor
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        toast.actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Close button
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Kapat",
                    tint = contentColor.copy(alpha = 0.6f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

private data class ToastStyle(
    val icon: ImageVector,
    val accent: Color,
    val bg: Color,
    val content: Color
)
