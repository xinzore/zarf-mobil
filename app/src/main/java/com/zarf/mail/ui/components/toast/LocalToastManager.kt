package com.zarf.mail.ui.components.toast

import androidx.compose.runtime.compositionLocalOf

val LocalToastManager = compositionLocalOf<ToastManager> {
    error("ToastManager not provided. Wrap your composable tree with ProvideToastManager.")
}
