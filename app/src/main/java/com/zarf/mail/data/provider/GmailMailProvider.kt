package com.zarf.mail.data.provider

import android.util.Base64
import com.zarf.mail.data.remote.api.GmailApi
import com.zarf.mail.data.remote.model.gmail.GmailLabel
import com.zarf.mail.data.remote.model.gmail.GmailMessage
import com.zarf.mail.data.remote.model.gmail.GmailMessagePart
import com.zarf.mail.data.remote.model.gmail.GmailMessageRequest
import com.zarf.mail.data.remote.model.gmail.GmailModifyRequest
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.EmailAddress
import com.zarf.mail.domain.model.FetchResult
import com.zarf.mail.domain.model.FolderType
import com.zarf.mail.domain.model.MailFolder
import com.zarf.mail.domain.model.OutgoingMail
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.UUID
import javax.activation.DataHandler
import javax.inject.Inject
import javax.mail.Message
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimeUtility
import javax.mail.util.ByteArrayDataSource
import retrofit2.HttpException

class GmailMailProvider @Inject constructor(
    private val api: GmailApi
) : MailProvider {
    private companion object {
        private const val DELTA_TOKEN_PREFIX = "gmail_delta:"
        // Gmail detail rendering needs the real MIME body parts. "metadata"
        // only gives headers/snippet and makes HTML messages look like plain text.
        private const val LIST_MESSAGE_FORMAT = "full"
        private const val LIST_FETCH_CONCURRENCY = 8
    }

    override suspend fun getFolders(account: EmailAccount): List<MailFolder> {
        val auth = "Bearer ${account.accessToken}"
        val response = api.listLabels(auth = auth, accountEmail = account.email)
        return response.labels?.map { it.toDomain() }?.sortedBy { it.type } ?: emptyList()
    }

    override suspend fun getMessages(
        account: EmailAccount,
        folderId: String,
        limit: Int,
        pageToken: String?,
        query: String?
    ): FetchResult {
        val auth = "Bearer ${account.accessToken}"
        val localFolder = normalizeLocalFolder(folderId)
        val targetFolderForStorage = if (localFolder == "starred") "inbox" else localFolder
        val gmailLabelId = resolveGmailLabelId(localFolder)

        val extraQuery = if (localFolder == "archive") {
            "-in:inbox -in:trash -in:spam -in:sent -in:drafts"
        } else {
            null
        }

        val response = api.listMessages(
            auth = auth,
            accountEmail = account.email,
            labelIds = gmailLabelId?.let { listOf(it) },
            maxResults = limit,
            pageToken = pageToken,
            query = mergeQueries(query, extraQuery)
        )

        val messageIds = response.messages.orEmpty().map { it.id }
        val fetchedMessages = fetchMessagesForList(
            account = account,
            auth = auth,
            messageIds = messageIds
        )

        val maxHistoryId = fetchedMessages
            .asSequence()
            .mapNotNull { it.historyId?.toLongOrNull() }
            .maxOrNull()
            ?.toString()

        val messages = fetchedMessages.map { it.toDomain(account, targetFolderForStorage) }

        return FetchResult(
            emails = messages,
            totalCount = response.resultSizeEstimate ?: 0,
            lastUid = 0,
            hasMore = response.nextPageToken != null,
            nextPageToken = response.nextPageToken,
            syncToken = maxHistoryId
        )
    }

    override suspend fun getDeltaMessages(
        account: EmailAccount,
        folderId: String,
        syncToken: String?,
        limit: Int
    ): FetchResult? {
        if (syncToken.isNullOrBlank()) return null
        val auth = "Bearer ${account.accessToken}"
        val localFolder = normalizeLocalFolder(folderId)
        val targetFolderForStorage = if (localFolder == "starred") "inbox" else localFolder
        val continuation = parseDeltaToken(syncToken)
        val labelId = resolveGmailLabelId(localFolder)

        val historyResponse = api.listHistory(
            auth = auth,
            accountEmail = account.email,
            startHistoryId = continuation.startHistoryId,
            labelId = labelId,
            maxResults = limit.coerceAtLeast(100),
            pageToken = continuation.pageToken
        )

        val changedIds = linkedSetOf<String>()
        val removedIds = linkedSetOf<String>()

        historyResponse.history.orEmpty().forEach { history ->
            history.messagesAdded.orEmpty()
                .mapNotNull { it.message?.id }
                .forEach { changedIds += it }

            history.labelsAdded.orEmpty()
                .mapNotNull { it.message?.id }
                .forEach { changedIds += it }

            history.labelsRemoved.orEmpty()
                .mapNotNull { it.message?.id }
                .forEach { changedIds += it }

            history.messages.orEmpty()
                .mapNotNull { it.id }
                .forEach { changedIds += it }

            history.messagesDeleted.orEmpty()
                .mapNotNull { it.message?.id }
                .forEach { removedIds += it }
        }

        val changedMessages = fetchMessagesForList(
            account = account,
            auth = auth,
            messageIds = changedIds.take(limit)
        )

        val inFolder = changedMessages.filter { message ->
            isMessageInFolder(localFolder, message.labelIds.orEmpty())
        }

        val notInFolderIds = if (localFolder == "archive") {
            emptySet()
        } else {
            changedMessages
                .asSequence()
                .filterNot { isMessageInFolder(localFolder, it.labelIds.orEmpty()) }
                .map { it.id }
                .toSet()
        }

        val nextSyncToken = when {
            !historyResponse.nextPageToken.isNullOrBlank() ->
                encodeDeltaToken(continuation.startHistoryId, historyResponse.nextPageToken)

            !historyResponse.historyId.isNullOrBlank() ->
                historyResponse.historyId

            else -> continuation.startHistoryId
        }

        return FetchResult(
            emails = inFolder.map { it.toDomain(account, targetFolderForStorage) },
            totalCount = 0,
            lastUid = 0,
            hasMore = false,
            nextPageToken = null,
            syncToken = nextSyncToken,
            removedEmailIds = (removedIds + notInFolderIds).distinct(),
            isDeltaSync = true
        )
    }

    override suspend fun getMessageDetail(
        account: EmailAccount,
        messageId: String,
        folderId: String
    ): Email? {
        return try {
            val auth = "Bearer ${account.accessToken}"
            val message = api.getMessage(id = messageId, auth = auth, accountEmail = account.email)
            val localFolder = normalizeLocalFolder(folderId)
            message.toDomain(account, if (localFolder == "starred") "inbox" else localFolder)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun downloadAttachment(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        attachment: Attachment
    ): Attachment? {
        if (!attachment.content.isNullOrBlank()) return attachment
        val attachmentId = attachment.id.trim()
        if (attachmentId.isBlank()) return null

        return runCatching {
            val auth = "Bearer ${account.accessToken}"
            val response = api.getAttachment(
                messageId = messageId,
                id = attachmentId,
                auth = auth,
                accountEmail = account.email
            )
            val resolvedContent = normalizeBase64(response.data) ?: return@runCatching null
            attachment.copy(
                content = resolvedContent,
                size = if (attachment.size == "Unknown") {
                    "${response.size ?: 0} B"
                } else {
                    attachment.size
                }
            )
        }.getOrNull()
    }

    override suspend fun sendEmail(account: EmailAccount, outgoingMail: OutgoingMail) {
        val auth = "Bearer ${account.accessToken}"
        val rawMessage = createRawMimeMessage(account, outgoingMail)
        try {
            api.sendMessage(auth = auth, accountEmail = account.email, body = GmailMessageRequest(rawMessage))
        } catch (e: HttpException) {
            throw IllegalStateException(mapSendError(e), e)
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: (e::class.simpleName ?: "Bilinmeyen hata")
            throw IllegalStateException("Gmail gönderimi başarısız: $detail", e)
        }
    }

    override suspend fun deleteEmail(account: EmailAccount, messageId: String, folderId: String) {
        val auth = "Bearer ${account.accessToken}"
        val localFolder = normalizeLocalFolder(folderId)
        if (localFolder == "trash") {
            api.deleteMessage(
                id = messageId,
                auth = auth,
                accountEmail = account.email
            )
            return
        }

        val removeLabels = mutableSetOf("INBOX")
        resolveGmailLabelId(localFolder)?.let { removeLabels.add(it) }

        api.modifyMessage(
            id = messageId,
            auth = auth,
            accountEmail = account.email,
            body = GmailModifyRequest(
                addLabelIds = listOf("TRASH"),
                removeLabelIds = removeLabels.toList()
            )
        )
    }

    override suspend fun moveEmail(
        account: EmailAccount,
        messageId: String,
        sourceFolderId: String,
        destFolderId: String
    ) {
        val auth = "Bearer ${account.accessToken}"
        val sourceLabel = resolveGmailLabelId(normalizeLocalFolder(sourceFolderId))
        val destLocal = normalizeLocalFolder(destFolderId)

        val request = when (destLocal) {
            "archive" -> GmailModifyRequest(
                removeLabelIds = listOfNotNull("INBOX", sourceLabel).distinct()
            )
            "spam" -> GmailModifyRequest(
                addLabelIds = listOf("SPAM"),
                removeLabelIds = listOfNotNull("INBOX", sourceLabel).distinct()
            )
            "trash" -> GmailModifyRequest(
                addLabelIds = listOf("TRASH"),
                removeLabelIds = listOfNotNull("INBOX", sourceLabel).distinct()
            )
            "inbox" -> GmailModifyRequest(
                addLabelIds = listOf("INBOX"),
                removeLabelIds = listOfNotNull(sourceLabel).distinct()
            )
            else -> GmailModifyRequest(
                addLabelIds = listOf(resolveGmailLabelId(destLocal) ?: destFolderId),
                removeLabelIds = listOfNotNull(sourceLabel).distinct()
            )
        }

        api.modifyMessage(id = messageId, auth = auth, accountEmail = account.email, body = request)
    }

    override suspend fun markAsRead(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        isRead: Boolean
    ) {
        val auth = "Bearer ${account.accessToken}"
        val request = if (isRead) {
            GmailModifyRequest(removeLabelIds = listOf("UNREAD"))
        } else {
            GmailModifyRequest(addLabelIds = listOf("UNREAD"))
        }
        api.modifyMessage(id = messageId, auth = auth, accountEmail = account.email, body = request)
    }

    override suspend fun setStarred(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        isStarred: Boolean
    ) {
        val auth = "Bearer ${account.accessToken}"
        val request = if (isStarred) {
            GmailModifyRequest(addLabelIds = listOf("STARRED"))
        } else {
            GmailModifyRequest(removeLabelIds = listOf("STARRED"))
        }
        api.modifyMessage(id = messageId, auth = auth, accountEmail = account.email, body = request)
    }

    private fun GmailLabel.toDomain(): MailFolder {
        val localId = normalizeLocalFolder(id)
        val type = when (localId) {
            "inbox" -> FolderType.INBOX
            "sent" -> FolderType.SENT
            "drafts" -> FolderType.DRAFTS
            "trash" -> FolderType.TRASH
            "spam" -> FolderType.SPAM
            "archive" -> FolderType.ARCHIVE
            else -> FolderType.USER_CREATED
        }
        return MailFolder(id = localId, name = name, type = type)
    }

    private fun GmailMessage.toDomain(account: EmailAccount, localFolder: String): Email {
        val headers = payload?.headers?.associate { it.name.lowercase(Locale.ROOT) to it.value } ?: emptyMap()
        val subject = headers["subject"] ?: "(No Subject)"
        val fromStr = headers["from"] ?: ""
        val toStr = headers["to"] ?: ""
        val dateStr = internalDate ?: System.currentTimeMillis().toString()
        val (textBody, htmlBody) = extractBody(payload)
        val fallbackSnippet = snippet?.trim()?.takeIf { it.isNotBlank() }
        val attachments = extractAttachments(payload)

        return Email(
            id = id,
            uid = 0,
            subject = subject,
            messageId = headers["message-id"],
            inReplyTo = headers["in-reply-to"],
            referencesHeader = headers["references"],
            threadId = threadId ?: "",
            from = parseAddress(fromStr),
            to = parseAddressList(toStr),
            date = Date(dateStr.toLongOrNull() ?: System.currentTimeMillis()),
            text = textBody?.takeIf { it.isNotBlank() } ?: fallbackSnippet,
            html = htmlBody,
            folder = localFolder,
            read = !((labelIds ?: emptyList()).contains("UNREAD")),
            starred = (labelIds ?: emptyList()).contains("STARRED"),
            hasAttachments = attachments.isNotEmpty(),
            attachments = attachments,
            accountEmail = account.email
        )
    }

    private fun extractBody(payload: GmailMessagePart?): Pair<String?, String?> {
        if (payload == null) return null to null

        var text: String? = null
        var html: String? = null

        if (payload.mimeType?.startsWith("text/plain") == true) {
            text = decodeBase64(payload.body?.data)
        } else if (payload.mimeType?.startsWith("text/html") == true) {
            html = decodeBase64(payload.body?.data)
        } else if (payload.mimeType?.startsWith("multipart/") == true) {
            payload.parts?.forEach { part ->
                val (t, h) = extractBody(part)
                if (text == null) text = t
                if (html == null) html = h
            }
        }

        return text to html
    }

    private fun extractAttachments(part: GmailMessagePart?): List<Attachment> {
        if (part == null) return emptyList()

        val current = if (!part.filename.isNullOrBlank()) {
            listOf(
                Attachment(
                    id = part.body?.attachmentId ?: part.partId ?: UUID.randomUUID().toString(),
                    name = part.filename,
                    type = part.mimeType ?: "application/octet-stream",
                    size = "${part.body?.size ?: 0} B",
                    content = normalizeBase64(part.body?.data)
                )
            )
        } else {
            emptyList()
        }

        return current + (part.parts?.flatMap { extractAttachments(it) } ?: emptyList())
    }

    private fun decodeBase64(data: String?): String? {
        if (data == null) return null
        return try {
            val normalized = normalizeBase64(data) ?: return null
            val bytes = Base64.decode(normalized, Base64.DEFAULT)
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeBase64(data: String?): String? {
        if (data.isNullOrBlank()) return null
        return data.replace('-', '+').replace('_', '/')
    }

    private suspend fun fetchMessagesForList(
        account: EmailAccount,
        auth: String,
        messageIds: List<String>
    ): List<GmailMessage> = coroutineScope {
        if (messageIds.isEmpty()) return@coroutineScope emptyList()

        messageIds
            .chunked(LIST_FETCH_CONCURRENCY)
            .flatMap { chunk ->
                chunk.map { id ->
                    async {
                        runCatching {
                            api.getMessage(
                                id = id,
                                auth = auth,
                                accountEmail = account.email,
                                format = LIST_MESSAGE_FORMAT
                            )
                        }.getOrNull()
                    }
                }.awaitAll()
            }
            .filterNotNull()
    }

    private fun parseAddress(value: String): EmailAddress {
        return try {
            val ia = InternetAddress(value)
            EmailAddress(ia.personal ?: ia.address, ia.address)
        } catch (_: Exception) {
            EmailAddress(value, value)
        }
    }

    private fun parseAddressList(value: String): List<EmailAddress> {
        return try {
            InternetAddress.parse(value).map { EmailAddress(it.personal ?: it.address, it.address) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun createRawMimeMessage(account: EmailAccount, mail: OutgoingMail): String {
        val session = Session.getDefaultInstance(Properties(), null)
        val mimeMessage = MimeMessage(session)

        val fromAddress = try {
            val personal = account.displayName.trim()
            if (personal.isBlank()) {
                InternetAddress(account.email)
            } else {
                InternetAddress(account.email, personal, "UTF-8")
            }
        } catch (_: Exception) {
            InternetAddress(account.email)
        }
        mimeMessage.setFrom(fromAddress)
        mail.to.forEach { recipient ->
            mimeMessage.addRecipient(Message.RecipientType.TO, InternetAddress(recipient))
        }
        mail.cc.forEach { recipient ->
            mimeMessage.addRecipient(Message.RecipientType.CC, InternetAddress(recipient))
        }
        mail.bcc.forEach { recipient ->
            mimeMessage.addRecipient(Message.RecipientType.BCC, InternetAddress(recipient))
        }
        mimeMessage.setSubject(mail.subject, "UTF-8")

        mail.inReplyTo?.takeIf { it.isNotBlank() }?.let {
            mimeMessage.setHeader("In-Reply-To", it)
        }
        mail.references?.takeIf { it.isNotBlank() }?.let {
            mimeMessage.setHeader("References", it)
        }

        if (mail.attachments.isEmpty()) {
            if (!mail.bodyHtml.isNullOrBlank()) {
                val alternative = MimeMultipart("alternative")
                val textPart = MimeBodyPart().apply { setText(mail.bodyText ?: "", "UTF-8") }
                val htmlPart = MimeBodyPart().apply { setContent(mail.bodyHtml, "text/html; charset=UTF-8") }
                alternative.addBodyPart(textPart)
                alternative.addBodyPart(htmlPart)
                mimeMessage.setContent(alternative)
            } else {
                mimeMessage.setText(mail.bodyText ?: "", "UTF-8")
            }
        } else {
            val mixed = MimeMultipart("mixed")
            val contentPart = MimeBodyPart()

            if (!mail.bodyHtml.isNullOrBlank()) {
                val alternative = MimeMultipart("alternative")
                val textPart = MimeBodyPart().apply { setText(mail.bodyText ?: "", "UTF-8") }
                val htmlPart = MimeBodyPart().apply { setContent(mail.bodyHtml, "text/html; charset=UTF-8") }
                alternative.addBodyPart(textPart)
                alternative.addBodyPart(htmlPart)
                contentPart.setContent(alternative)
            } else {
                contentPart.setText(mail.bodyText ?: "", "UTF-8")
            }

            mixed.addBodyPart(contentPart)

            mail.attachments.forEach { attachment ->
                val raw = attachment.content ?: return@forEach
                val bytes = Base64.decode(raw, Base64.DEFAULT)
                val part = MimeBodyPart()
                part.dataHandler = DataHandler(
                    ByteArrayDataSource(
                        bytes,
                        attachment.type.ifBlank { "application/octet-stream" }
                    )
                )
                part.fileName = MimeUtility.encodeText(attachment.name, "UTF-8", null)
                part.disposition = Part.ATTACHMENT
                mixed.addBodyPart(part)
            }

            mimeMessage.setContent(mixed)
        }

        mimeMessage.saveChanges()

        val output = ByteArrayOutputStream()
        mimeMessage.writeTo(output)

        return Base64.encodeToString(
            output.toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    private fun normalizeLocalFolder(folderId: String): String {
        return when (folderId.trim().lowercase(Locale.ROOT)) {
            "inbox" -> "inbox"
            "sent", "sentitems", "sent items", "sent messages", "gönderilenler", "gönderilmiş öğeler" -> "sent"
            "draft", "drafts", "taslaklar" -> "drafts"
            "trash", "deleteditems", "deleted items", "bin", "çöp kutusu", "silinmiş öğeler" -> "trash"
            "spam", "junk", "junkemail", "junk email", "gereksiz e-posta" -> "spam"
            "archive", "all", "allmail", "all mail", "arşiv", "[gmail]/all mail" -> "archive"
            "starred" -> "starred"
            else -> when (folderId.trim().uppercase(Locale.ROOT)) {
                "INBOX" -> "inbox"
                "SENT" -> "sent"
                "DRAFT" -> "drafts"
                "TRASH" -> "trash"
                "SPAM" -> "spam"
                "STARRED" -> "starred"
                else -> folderId.trim().lowercase(Locale.ROOT)
            }
        }
    }

    private fun resolveGmailLabelId(localFolder: String): String? {
        return when (localFolder) {
            "inbox" -> "INBOX"
            "sent" -> "SENT"
            "drafts" -> "DRAFT"
            "trash" -> "TRASH"
            "spam" -> "SPAM"
            "starred" -> "STARRED"
            "archive" -> null
            else -> localFolder
        }
    }

    private fun mergeQueries(query: String?, extra: String?): String? {
        val left = query?.trim().orEmpty()
        val right = extra?.trim().orEmpty()
        return when {
            left.isBlank() && right.isBlank() -> null
            left.isBlank() -> right
            right.isBlank() -> left
            else -> "$left $right"
        }
    }

    private fun mapSendError(error: HttpException): String {
        val fallback = "Gmail gönderimi başarısız (HTTP ${error.code()})"
        val bodyText = runCatching { error.response()?.errorBody()?.string() }.getOrNull()
        if (bodyText.isNullOrBlank()) return fallback

        val apiMessage = runCatching {
            val root = JSONObject(bodyText)
            val errorObj = root.optJSONObject("error")
            errorObj?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: root.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull() ?: return fallback

        val normalized = apiMessage.lowercase(Locale.ROOT)
        return when {
            normalized.contains("insufficient authentication scopes") ||
                normalized.contains("insufficientpermission") ||
                normalized.contains("insufficient permission") ->
                "Google gönderim izni eksik (gmail.send). Gmail hesabını kaldırıp yeniden bağlayın."

            normalized.contains("api has not been used") ||
                normalized.contains("access not configured") ||
                normalized.contains("disabled") ->
                "Gmail API bu proje için etkin değil. Google Cloud'da Gmail API'yi açın."

            normalized.contains("from") && normalized.contains("header") ->
                "Gönderen bilgisi Gmail tarafından reddedildi. Hesabı yeniden bağlayıp tekrar deneyin."

            else -> "Gmail gönderimi başarısız: $apiMessage"
        }
    }

    private data class GmailDeltaCursor(
        val startHistoryId: String,
        val pageToken: String?
    )

    private fun parseDeltaToken(raw: String): GmailDeltaCursor {
        if (!raw.startsWith(DELTA_TOKEN_PREFIX)) {
            return GmailDeltaCursor(startHistoryId = raw, pageToken = null)
        }

        val body = raw.removePrefix(DELTA_TOKEN_PREFIX)
        val separatorIndex = body.indexOf('|')
        if (separatorIndex == -1) {
            return GmailDeltaCursor(startHistoryId = body, pageToken = null)
        }
        val start = body.substring(0, separatorIndex)
        val token = body.substring(separatorIndex + 1).ifBlank { null }
        return GmailDeltaCursor(startHistoryId = start, pageToken = token)
    }

    private fun encodeDeltaToken(startHistoryId: String, pageToken: String?): String {
        val safePageToken = pageToken?.trim().orEmpty()
        return if (safePageToken.isBlank()) {
            startHistoryId
        } else {
            "$DELTA_TOKEN_PREFIX$startHistoryId|$safePageToken"
        }
    }

    private fun isMessageInFolder(localFolder: String, labels: List<String>): Boolean {
        val labelSet = labels.map { it.uppercase(Locale.ROOT) }.toSet()
        return when (localFolder) {
            "inbox" -> labelSet.contains("INBOX")
            "sent" -> labelSet.contains("SENT")
            "drafts" -> labelSet.contains("DRAFT")
            "trash" -> labelSet.contains("TRASH")
            "spam" -> labelSet.contains("SPAM")
            "starred" -> labelSet.contains("STARRED")
            "archive" -> {
                !labelSet.contains("INBOX") &&
                    !labelSet.contains("TRASH") &&
                    !labelSet.contains("SPAM") &&
                    !labelSet.contains("SENT") &&
                    !labelSet.contains("DRAFT")
            }
            else -> labelSet.contains(localFolder.uppercase(Locale.ROOT))
        }
    }
}
