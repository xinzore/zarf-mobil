package com.zarf.mail.ui.screens.emaildetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zarf.mail.data.repository.EmailRepository
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EmailDetailUiState(
    val email: Email? = null,
    val conversation: List<Email> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
class EmailDetailViewModel @Inject constructor(
    private val emailRepository: EmailRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(EmailDetailUiState())
    val uiState: StateFlow<EmailDetailUiState> = _uiState.asStateFlow()

    fun loadEmail(emailId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val seed = emailRepository.getEmailById(emailId)
                if (seed == null) {
                    _uiState.update { it.copy(email = null, conversation = emptyList(), isLoading = false) }
                    return@launch
                }

                if (seed.threadId.isNotBlank()) {
                    emailRepository.setReadByThread(seed.accountEmail, seed.threadId, true)
                } else {
                    emailRepository.setRead(emailId, true)
                }

                val refreshedSeed = emailRepository.getEmailById(emailId) ?: seed.copy(read = true)
                val baseConversation = emailRepository
                    .getConversationEmails(refreshedSeed)
                    .ifEmpty { listOf(refreshedSeed) }
                    .sortedBy { it.date.time }
                val hydratedConversation = runCatching {
                    emailRepository.hydrateConversationDetails(baseConversation)
                }.getOrDefault(baseConversation)
                val latest = hydratedConversation.maxByOrNull { it.date.time } ?: refreshedSeed

                _uiState.update {
                    it.copy(
                        email = latest,
                        conversation = hydratedConversation,
                        isLoading = false,
                        error = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message, isLoading = false) }
            }
        }
    }

    fun toggleStar() {
        viewModelScope.launch {
            val email = _uiState.value.email ?: return@launch
            emailRepository.setStarred(email.id, !email.starred)
            _uiState.update { state ->
                state.copy(
                    email = email.copy(starred = !email.starred),
                    conversation = state.conversation.map {
                        if (it.id == email.id) it.copy(starred = !it.starred) else it
                    }
                )
            }
        }
    }

    fun deleteEmail() {
        viewModelScope.launch {
            val email = _uiState.value.email ?: return@launch
            emailRepository.deleteEmail(email.id)
        }
    }

    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<EmailDetailEvent>()
    val events = _events.asSharedFlow()

    fun openAttachment(emailId: String, attachment: Attachment) {
        viewModelScope.launch {
            val uri = emailRepository.saveAttachmentForEmail(emailId, attachment)
            if (uri != null) {
                _events.emit(EmailDetailEvent.OpenFile(uri, attachment.type.ifBlank { "*/*" }))
            } else {
                _uiState.update { it.copy(error = "Ek dosyası açılamadı") }
            }
        }
    }

    fun downloadAttachment(emailId: String, attachment: Attachment) {
        viewModelScope.launch {
            val uri = emailRepository.saveAttachmentForEmail(emailId, attachment)
            if (uri != null) {
                _events.emit(
                    EmailDetailEvent.SaveFile(
                        sourceUri = uri,
                        mimeType = attachment.type.ifBlank { "*/*" },
                        fileName = attachment.name
                    )
                )
            } else {
                _uiState.update { it.copy(error = "Ek dosyası indirilemedi") }
            }
        }
    }
}

sealed class EmailDetailEvent {
    data class OpenFile(val uri: android.net.Uri, val mimeType: String) : EmailDetailEvent()
    data class SaveFile(
        val sourceUri: android.net.Uri,
        val mimeType: String,
        val fileName: String
    ) : EmailDetailEvent()
}
