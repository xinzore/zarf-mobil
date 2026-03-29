package com.zarf.mail.ui.screens.compose

import android.content.Context
import android.util.Base64
import android.util.Log
import android.util.Patterns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zarf.mail.R
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.data.repository.EmailRepository
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.OutgoingMail
import com.zarf.mail.ui.components.toast.ToastManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.mail.internet.InternetAddress

data class ComposeAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sizeLabel: String,
    val contentBase64: String
)

data class ComposeUiState(
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val body: String = "",
    val attachments: List<ComposeAttachment> = emptyList(),
    val isSending: Boolean = false,
    val isSent: Boolean = false,
    val error: String? = null,
    val account: EmailAccount? = null
)

@HiltViewModel
class ComposeViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val emailRepository: EmailRepository,
    private val toastManager: ToastManager,
    @ApplicationContext private val context: Context
) : ViewModel() {
    companion object {
        private const val TAG = "ComposeSend"
        private const val MAX_ATTACHMENT_SIZE_BYTES = 10L * 1024L * 1024L // 10 MB
        private val LINK_REGEX = Regex("""\[(.+?)]\((https?://.+?)\)""")
        private val BOLD_REGEX = Regex("""\*\*(.+?)\*\*""")
        private val ITALIC_REGEX = Regex("""(?<!\w)_(?!\s)(.+?)(?<!\s)_(?!\w)""")
    }

    private val _uiState = MutableStateFlow(ComposeUiState())
    val uiState: StateFlow<ComposeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val account = accountRepository.getActiveAccount()
            _uiState.update { it.copy(account = account) }
        }
    }

    fun updateTo(value: String) = _uiState.update { it.copy(to = value) }
    fun updateCc(value: String) = _uiState.update { it.copy(cc = value) }
    fun updateBcc(value: String) = _uiState.update { it.copy(bcc = value) }
    fun addRecipient(value: String): Boolean {
        val candidate = value.trim()
        if (candidate.isBlank()) {
            setError(context.getString(R.string.compose_error_recipient_blank))
            return false
        }

        val parsed = try {
            InternetAddress.parse(candidate.replace(';', ','), false)
                .mapNotNull { it.address?.trim() }
                .filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }

        if (parsed.size != 1) {
            setError(context.getString(R.string.compose_error_single_valid_recipient))
            return false
        }

        val recipient = parsed.first()
        if (!Patterns.EMAIL_ADDRESS.matcher(recipient).matches()) {
            setError(context.getString(R.string.compose_error_invalid_recipient, recipient))
            return false
        }

        val state = _uiState.value
        val existing = (parseRecipients(state.to) + parseRecipients(state.cc) + parseRecipients(state.bcc))
            .map { it.lowercase(Locale.ROOT) }
            .toSet()
        if (existing.contains(recipient.lowercase(Locale.ROOT))) {
            setError(context.getString(R.string.compose_error_recipient_already_added, recipient))
            return false
        }

        val currentRaw = state.to.trim()
        val separator = if (currentRaw.isBlank()) {
            ""
        } else if (currentRaw.endsWith(",") || currentRaw.endsWith(";")) {
            " "
        } else {
            ", "
        }

        _uiState.update {
            it.copy(
                to = "$currentRaw$separator$recipient",
                error = null
            )
        }
        return true
    }
    fun updateSubject(value: String) = _uiState.update { it.copy(subject = value) }
    fun updateBody(value: String) = _uiState.update { it.copy(body = value) }
    fun removeAttachment(attachmentId: String) {
        _uiState.update { state ->
            state.copy(
                attachments = state.attachments.filterNot { it.id == attachmentId },
                error = null
            )
        }
    }

    fun addAttachment(
        name: String,
        mimeType: String,
        sizeBytes: Long,
        bytes: ByteArray
    ) {
        if (sizeBytes > MAX_ATTACHMENT_SIZE_BYTES) {
            setError(context.getString(R.string.compose_error_attachment_too_large, name))
            return
        }

        val duplicate = _uiState.value.attachments.any { it.name == name && it.sizeBytes == sizeBytes }
        if (duplicate) {
            setError(context.getString(R.string.compose_error_attachment_already_added, name))
            return
        }

        _uiState.update { state ->
            state.copy(
                attachments = state.attachments + ComposeAttachment(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    mimeType = mimeType.ifBlank { "application/octet-stream" },
                    sizeBytes = sizeBytes,
                    sizeLabel = formatSize(sizeBytes),
                    contentBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                ),
                error = null
            )
        }
    }

    fun loadReplyData(replyTo: String) {
        _uiState.update { it.copy(to = replyTo) }
    }

    fun loadForwardData(emailId: String) {
        viewModelScope.launch {
            val email = emailRepository.getEmailById(emailId)
            if (email != null) {
                _uiState.update {
                    it.copy(
                        subject = context.getString(R.string.compose_forward_subject_prefix, email.subject),
                        body = context.getString(
                            R.string.compose_forward_body_template,
                            email.from.name,
                            email.from.email,
                            email.subject,
                            email.text.orEmpty()
                        )
                    )
                }
            }
        }
    }

    fun sendEmail() {
        val state = _uiState.value
        Log.d(
            TAG,
            "sendEmail tapped. to='${state.to}', cc='${state.cc}', bcc='${state.bcc}', subjectLength=${state.subject.length}, attachments=${state.attachments.size}"
        )

        val toRecipients = deduplicateRecipients(parseRecipients(state.to))
        val seen = toRecipients.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
        val ccRecipients = deduplicateRecipients(parseRecipients(state.cc))
            .filter { seen.add(it.lowercase(Locale.ROOT)) }
        val bccRecipients = deduplicateRecipients(parseRecipients(state.bcc))
            .filter { seen.add(it.lowercase(Locale.ROOT)) }
        val allRecipients = toRecipients + ccRecipients + bccRecipients

        if (allRecipients.isEmpty()) {
            setError(context.getString(R.string.compose_error_recipient_required))
            return
        }
        val account = state.account ?: run {
            setError(context.getString(R.string.compose_error_no_active_account))
            return
        }

        val invalidRecipient = allRecipients.firstOrNull { !Patterns.EMAIL_ADDRESS.matcher(it).matches() }
        if (invalidRecipient != null) {
            setError(context.getString(R.string.compose_error_invalid_recipient, invalidRecipient))
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSending = true, error = null) }
            Log.d(
                TAG,
                "Sending with account=${account.email}, type=${account.type}, hasAccessToken=${!account.accessToken.isNullOrBlank()}, hasRefreshToken=${!account.refreshToken.isNullOrBlank()}"
            )
            try {
                val plainBody = markdownToPlainText(state.body)
                val htmlBody = markdownToHtml(state.body)
                val outgoingMail = OutgoingMail(
                    to = toRecipients,
                    cc = ccRecipients,
                    bcc = bccRecipients,
                    subject = state.subject,
                    bodyText = plainBody,
                    bodyHtml = htmlBody.takeIf { it.isNotBlank() },
                    attachments = state.attachments.map {
                        Attachment(
                            id = it.id,
                            name = it.name,
                            type = it.mimeType,
                            size = it.sizeLabel,
                            content = it.contentBase64
                        )
                    }
                )
                
                emailRepository.sendEmail(account, outgoingMail)
                Log.i(TAG, "Email sent successfully")
                _uiState.update { it.copy(isSending = false, isSent = true) }
                toastManager.showSuccess(context.getString(R.string.compose_email_sent_success))
            } catch (e: Exception) {
                val errorMsg = buildErrorMessage(e)
                Log.e(TAG, "Send failed: $errorMsg", e)
                setError(errorMsg, stopSending = true)
            }
        }
    }

    fun clearError() = _uiState.update { it.copy(error = null) }
    fun reportError(message: String) = setError(message)

    private fun setError(message: String, stopSending: Boolean = false) {
        _uiState.update { state ->
            state.copy(
                error = message,
                isSending = if (stopSending) false else state.isSending
            )
        }
        toastManager.showError(message)
    }

    private fun parseRecipients(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            InternetAddress.parse(raw.replace(';', ','), false)
                .mapNotNull { it.address?.trim() }
                .filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun deduplicateRecipients(recipients: List<String>): List<String> {
        val seen = mutableSetOf<String>()
        return recipients.filter { seen.add(it.lowercase(Locale.ROOT)) }
    }

    private fun buildErrorMessage(error: Throwable): String {
        val firstMeaningful = generateSequence(error) { it.cause }
            .mapNotNull { it.message?.trim()?.takeIf { msg -> msg.isNotBlank() } }
            .firstOrNull()

        return firstMeaningful ?: context.getString(
            R.string.compose_error_generic_fallback,
            error::class.simpleName ?: context.getString(R.string.compose_error_unknown)
        )
    }

    private fun formatSize(sizeBytes: Long): String {
        if (sizeBytes <= 0L) return "0 B"
        val units = listOf("B", "KB", "MB", "GB")
        var value = sizeBytes.toDouble()
        var unitIndex = 0
        while (value >= 1024 && unitIndex < units.lastIndex) {
            value /= 1024
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${value.toInt()} ${units[unitIndex]}"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIndex])
        }
    }

    private fun markdownToPlainText(markdown: String): String {
        var text = markdown
        text = LINK_REGEX.replace(text) { match ->
            "${match.groupValues[1]} (${match.groupValues[2]})"
        }
        text = BOLD_REGEX.replace(text) { match -> match.groupValues[1] }
        text = ITALIC_REGEX.replace(text) { match -> match.groupValues[1] }
        return text
    }

    private fun markdownToHtml(markdown: String): String {
        if (!containsRichFormatting(markdown)) return ""

        var html = escapeHtml(markdown)
        html = LINK_REGEX.replace(html) { match ->
            val label = match.groupValues[1]
            val url = match.groupValues[2]
            "<a href=\"$url\">$label</a>"
        }
        html = BOLD_REGEX.replace(html) { match -> "<b>${match.groupValues[1]}</b>" }
        html = ITALIC_REGEX.replace(html) { match -> "<i>${match.groupValues[1]}</i>" }
        html = html.replace("\n", "<br>")

        return """
            <div style="font-family: sans-serif; font-size: 15px; line-height: 1.5; margin: 0; padding: 0; background: transparent; color: inherit;">
                $html
            </div>
        """.trimIndent()
    }

    private fun containsRichFormatting(markdown: String): Boolean {
        if (markdown.isBlank()) return false
        return LINK_REGEX.containsMatchIn(markdown) ||
            BOLD_REGEX.containsMatchIn(markdown) ||
            ITALIC_REGEX.containsMatchIn(markdown)
    }

    private fun escapeHtml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }
}
