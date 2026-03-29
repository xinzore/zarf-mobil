package com.zarf.mail.ui.components.toast

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class ToastType {
    SUCCESS,
    ERROR,
    INFO,
    WARNING
}

data class ToastData(
    val message: String,
    val type: ToastType = ToastType.INFO,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val durationMs: Long = 3000L,
    val id: Long = System.currentTimeMillis()
)

@Singleton
class ToastManager @Inject constructor() {

    private val _toastFlow = MutableSharedFlow<ToastData>(extraBufferCapacity = 5)
    val toastFlow = _toastFlow.asSharedFlow()

    fun showSuccess(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _toastFlow.tryEmit(
            ToastData(message, ToastType.SUCCESS, actionLabel, onAction)
        )
    }

    fun showError(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _toastFlow.tryEmit(
            ToastData(message, ToastType.ERROR, actionLabel, onAction, durationMs = 4000L)
        )
    }

    fun showInfo(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _toastFlow.tryEmit(
            ToastData(message, ToastType.INFO, actionLabel, onAction)
        )
    }

    fun showWarning(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _toastFlow.tryEmit(
            ToastData(message, ToastType.WARNING, actionLabel, onAction)
        )
    }
}
