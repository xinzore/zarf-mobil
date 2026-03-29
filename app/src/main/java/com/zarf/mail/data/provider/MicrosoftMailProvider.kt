package com.zarf.mail.data.provider

import com.zarf.mail.data.remote.api.MicrosoftGraphApi
import com.zarf.mail.data.remote.model.graph.GraphBody
import com.zarf.mail.data.remote.model.graph.GraphAttachment
import com.zarf.mail.data.remote.model.graph.GraphEmailAddress
import com.zarf.mail.data.remote.model.graph.GraphFileAttachment
import com.zarf.mail.data.remote.model.graph.GraphFlag
import com.zarf.mail.data.remote.model.graph.GraphFolder
import com.zarf.mail.data.remote.model.graph.GraphInternetMessageHeader
import com.zarf.mail.data.remote.model.graph.GraphMessage
import com.zarf.mail.data.remote.model.graph.GraphMessageInput
import com.zarf.mail.data.remote.model.graph.GraphMoveRequest
import com.zarf.mail.data.remote.model.graph.GraphRecipient
import com.zarf.mail.data.remote.model.graph.GraphSendMailRequest
import com.zarf.mail.data.remote.model.graph.GraphUpdateRequest
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.EmailAddress
import com.zarf.mail.domain.model.FetchResult
import com.zarf.mail.domain.model.FolderType
import com.zarf.mail.domain.model.MailFolder
import com.zarf.mail.domain.model.OutgoingMail
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale
import javax.inject.Inject

class MicrosoftMailProvider @Inject constructor(
    private val api: MicrosoftGraphApi
) : MailProvider {

    override suspend fun getFolders(account: EmailAccount): List<MailFolder> {
        val auth = "Bearer ${account.accessToken}"
        val response = api.listFolders(auth = auth, accountEmail = account.email)
        return response.value?.map { it.toDomain() }?.sortedBy { it.type } ?: emptyList()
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
        val targetFolderForQuery = if (localFolder == "starred") "inbox" else localFolder
        val targetFolderForStorage = if (localFolder == "starred") "inbox" else localFolder

        val response = if (pageToken != null && pageToken.startsWith("http")) {
            api.listMessagesByUrl(url = pageToken, auth = auth, accountEmail = account.email)
        } else {
            val escapedQuery = query?.trim()?.takeIf { it.isNotBlank() }?.replace("'", "''")
            val filters = mutableListOf<String>()
            if (localFolder == "starred") {
                filters += "flag/flagStatus eq 'flagged'"
            }
            if (escapedQuery != null) {
                filters += "contains(subject,'$escapedQuery') or contains(from/emailAddress/name,'$escapedQuery') or contains(from/emailAddress/address,'$escapedQuery')"
            }
            val filter = filters.joinToString(" and ").takeIf { it.isNotBlank() }

            api.listMessages(
                folderId = resolveGraphFolderId(targetFolderForQuery),
                auth = auth,
                accountEmail = account.email,
                top = limit,
                filter = filter,
                select = "id,subject,body,bodyPreview,receivedDateTime,isRead,hasAttachments,from,toRecipients,internetMessageId,internetMessageHeaders,conversationId,flag"
            )
        }

        val messages = response.value?.map { it.toDomain(account, targetFolderForStorage) } ?: emptyList()

        return FetchResult(
            emails = messages,
            totalCount = 0,
            lastUid = 0,
            hasMore = response.nextLink != null,
            nextPageToken = response.nextLink,
            syncToken = response.deltaLink
        )
    }

    override suspend fun getDeltaMessages(
        account: EmailAccount,
        folderId: String,
        syncToken: String?,
        limit: Int
    ): FetchResult? {
        val localFolder = normalizeLocalFolder(folderId)
        if (localFolder == "starred") return null

        val auth = "Bearer ${account.accessToken}"
        val response = if (!syncToken.isNullOrBlank() && syncToken.startsWith("http")) {
            api.listMessagesByUrl(url = syncToken, auth = auth, accountEmail = account.email)
        } else {
            api.listMessagesDelta(
                folderId = resolveGraphFolderId(localFolder),
                auth = auth,
                accountEmail = account.email,
                top = limit
            )
        }

        val removedIds = response.value
            .orEmpty()
            .asSequence()
            .filter { it.removed != null }
            .map { it.id }
            .filter { it.isNotBlank() }
            .toList()

        val changedEmails = response.value
            .orEmpty()
            .filter { it.removed == null }
            .mapNotNull { message ->
                val completeMessage = if (message.needsDetailFetch()) {
                    fetchMessageForDelta(
                        account = account,
                        auth = auth,
                        messageId = message.id
                    ) ?: message
                } else {
                    message
                }

                val mapped = completeMessage.toDomain(account, localFolder)
                if (mapped.isGhostDeltaProjection()) null else mapped
            }

        return FetchResult(
            emails = changedEmails,
            totalCount = 0,
            lastUid = 0,
            hasMore = false,
            nextPageToken = null,
            syncToken = response.deltaLink ?: response.nextLink ?: syncToken,
            removedEmailIds = removedIds,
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
            val message = api.getMessage(
                id = messageId,
                auth = auth,
                accountEmail = account.email,
                select = "id,subject,body,from,toRecipients,receivedDateTime,isRead,hasAttachments,internetMessageId,internetMessageHeaders,conversationId,flag"
            )
            val attachmentsFetch = if (message.hasAttachments == true) {
                runCatching {
                    fetchGraphAttachmentsWithInlineContent(
                        auth = auth,
                        accountEmail = account.email,
                        messageId = messageId
                    )
                }
            } else {
                runCatching { emptyList() }
            }
            val graphAttachments = attachmentsFetch.getOrNull().orEmpty()
            val visibleAttachments = graphAttachments
                .filterNot { it.isInline == true }
                .mapNotNull { it.toDomain() }

            val localFolder = normalizeLocalFolder(folderId)
            val mapped = message.toDomain(
                account = account,
                localFolder = if (localFolder == "starred") "inbox" else localFolder,
                attachments = visibleAttachments
            )
            val resolvedHtml = resolveInlineCidHtml(
                html = mapped.html,
                graphAttachments = graphAttachments
            )
            mapped.copy(
                html = resolvedHtml,
                hasAttachments = if (attachmentsFetch.isSuccess) {
                    visibleAttachments.isNotEmpty()
                } else {
                    mapped.hasAttachments
                }
            )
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
            val remote = api.getAttachment(
                messageId = messageId,
                attachmentId = attachmentId,
                auth = auth,
                accountEmail = account.email
            )
            val content = remote.contentBytes?.takeIf { it.isNotBlank() } ?: return@runCatching null
            attachment.copy(
                content = content,
                type = remote.contentType?.ifBlank { attachment.type } ?: attachment.type,
                size = if (attachment.size == "Unknown") "${remote.size ?: 0} B" else attachment.size
            )
        }.getOrNull()
    }

    override suspend fun sendEmail(account: EmailAccount, outgoingMail: OutgoingMail) {
        val auth = "Bearer ${account.accessToken}"

        val headers = buildList {
            outgoingMail.inReplyTo?.takeIf { it.isNotBlank() }?.let {
                add(GraphInternetMessageHeader(name = "In-Reply-To", value = it))
            }
            outgoingMail.references?.takeIf { it.isNotBlank() }?.let {
                add(GraphInternetMessageHeader(name = "References", value = it))
            }
        }.ifEmpty { null }

        val attachments = outgoingMail.attachments.mapNotNull { attachment ->
            val content = attachment.content ?: return@mapNotNull null
            GraphFileAttachment(
                name = attachment.name,
                contentType = attachment.type.ifBlank { "application/octet-stream" },
                contentBytes = content
            )
        }.ifEmpty { null }

        val request = GraphSendMailRequest(
            message = GraphMessageInput(
                subject = outgoingMail.subject,
                body = GraphBody(
                    contentType = if (!outgoingMail.bodyHtml.isNullOrBlank()) "HTML" else "Text",
                    content = outgoingMail.bodyHtml ?: outgoingMail.bodyText ?: ""
                ),
                toRecipients = outgoingMail.to.map {
                    GraphRecipient(GraphEmailAddress(address = it, name = null))
                },
                ccRecipients = outgoingMail.cc
                    .takeIf { it.isNotEmpty() }
                    ?.map { GraphRecipient(GraphEmailAddress(address = it, name = null)) },
                bccRecipients = outgoingMail.bcc
                    .takeIf { it.isNotEmpty() }
                    ?.map { GraphRecipient(GraphEmailAddress(address = it, name = null)) },
                attachments = attachments,
                internetMessageHeaders = headers
            )
        )

        api.sendMail(auth = auth, accountEmail = account.email, body = request)
    }

    override suspend fun deleteEmail(account: EmailAccount, messageId: String, folderId: String) {
        val auth = "Bearer ${account.accessToken}"
        api.deleteMessage(id = messageId, auth = auth, accountEmail = account.email)
    }

    override suspend fun moveEmail(
        account: EmailAccount,
        messageId: String,
        sourceFolderId: String,
        destFolderId: String
    ) {
        val auth = "Bearer ${account.accessToken}"
        val request = GraphMoveRequest(destinationId = resolveGraphFolderId(normalizeLocalFolder(destFolderId)))
        api.moveMessage(id = messageId, auth = auth, accountEmail = account.email, body = request)
    }

    override suspend fun markAsRead(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        isRead: Boolean
    ) {
        val auth = "Bearer ${account.accessToken}"
        api.updateMessage(
            id = messageId,
            auth = auth,
            accountEmail = account.email,
            body = GraphUpdateRequest(isRead = isRead)
        )
    }

    override suspend fun setStarred(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        isStarred: Boolean
    ) {
        val auth = "Bearer ${account.accessToken}"
        val status = if (isStarred) "flagged" else "notFlagged"
        api.updateMessage(
            id = messageId,
            auth = auth,
            accountEmail = account.email,
            body = GraphUpdateRequest(flag = GraphFlag(flagStatus = status))
        )
    }

    private fun GraphFolder.toDomain(): MailFolder {
        val localId = normalizeLocalFolder(displayName)
        val type = when (localId) {
            "inbox" -> FolderType.INBOX
            "sent" -> FolderType.SENT
            "drafts" -> FolderType.DRAFTS
            "trash" -> FolderType.TRASH
            "spam" -> FolderType.SPAM
            "archive" -> FolderType.ARCHIVE
            else -> FolderType.USER_CREATED
        }
        return MailFolder(
            id = localId,
            name = displayName,
            type = type,
            unreadCount = unreadItemCount ?: 0,
            totalCount = totalItemCount ?: 0
        )
    }

    private suspend fun fetchMessageForDelta(
        account: EmailAccount,
        auth: String,
        messageId: String
    ): GraphMessage? {
        return runCatching {
            api.getMessage(
                id = messageId,
                auth = auth,
                accountEmail = account.email,
                select = "id,subject,body,bodyPreview,receivedDateTime,isRead,hasAttachments,from,toRecipients,internetMessageId,internetMessageHeaders,conversationId,flag"
            )
        }.getOrNull()
    }

    private fun GraphMessage.needsDetailFetch(): Boolean {
        val missingSubject = subject.isNullOrBlank()
        val missingDate = receivedDateTime.isNullOrBlank()
        val missingSender =
            from?.emailAddress?.address.isNullOrBlank() &&
                from?.emailAddress?.name.isNullOrBlank()
        val missingThreadIdentity = conversationId.isNullOrBlank() && internetMessageId.isNullOrBlank()
        return missingSubject || missingDate || missingSender || missingThreadIdentity
    }

    private fun GraphMessage.toDomain(
        account: EmailAccount,
        localFolder: String,
        attachments: List<Attachment> = emptyList()
    ): Email {
        val date = try {
            receivedDateTime?.let { Date.from(ZonedDateTime.parse(it).toInstant()) } ?: Date()
        } catch (_: Exception) {
            Date()
        }

        val headers = internetMessageHeaders
            ?.associate { it.name.lowercase(Locale.ROOT) to it.value }
            ?: emptyMap()

        val contentType = body?.contentType?.lowercase(Locale.ROOT)
        val bodyContent = body?.content?.takeIf { it.isNotBlank() }
        val looksLikeHtml = bodyContent?.let {
            it.contains("<html", ignoreCase = true) ||
                it.contains("<body", ignoreCase = true) ||
                it.contains("<div", ignoreCase = true) ||
                it.contains("<p", ignoreCase = true) ||
                it.contains("<img", ignoreCase = true)
        } == true
        val resolvedType = when {
            contentType == "html" -> "html"
            contentType == "text" -> "text"
            looksLikeHtml -> "html"
            else -> "text"
        }

        return Email(
            id = id,
            uid = 0,
            subject = subject ?: "(No Subject)",
            messageId = internetMessageId ?: headers["message-id"],
            inReplyTo = headers["in-reply-to"],
            referencesHeader = headers["references"],
            threadId = conversationId ?: "",
            from = EmailAddress(
                from?.emailAddress?.name ?: "",
                from?.emailAddress?.address ?: ""
            ),
            to = toRecipients?.map {
                EmailAddress(
                    it.emailAddress?.name ?: "",
                    it.emailAddress?.address ?: ""
                )
            } ?: emptyList(),
            date = date,
            text = if (resolvedType == "text") bodyContent ?: bodyPreview else bodyPreview,
            html = if (resolvedType == "html") bodyContent else null,
            folder = localFolder,
            read = isRead ?: false,
            starred = flag?.flagStatus == "flagged",
            hasAttachments = (hasAttachments == true) || attachments.isNotEmpty(),
            attachments = attachments,
            accountEmail = account.email
        )
    }

    private fun Email.isGhostDeltaProjection(): Boolean {
        val placeholderSubject = subject.equals("(No Subject)", ignoreCase = true) ||
            subject.equals("(Konu Yok)", ignoreCase = true) ||
            subject.isBlank()
        val missingSender = from.name.isBlank() && from.email.isBlank()
        val missingThreadIdentity = threadId.isBlank() && messageId.isNullOrBlank()
        val missingBody = text.isNullOrBlank() && html.isNullOrBlank()
        return placeholderSubject && missingSender && missingThreadIdentity && missingBody
    }

    private fun GraphAttachment.toDomain(): Attachment? {
        val isFileAttachment = odataType?.contains("fileAttachment", ignoreCase = true) != false
        if (!isFileAttachment) return null
        val idValue = id?.takeIf { it.isNotBlank() } ?: return null
        val fileName = name?.ifBlank { "attachment" } ?: "attachment"
        return Attachment(
            id = idValue,
            name = fileName,
            type = contentType?.ifBlank { "application/octet-stream" } ?: "application/octet-stream",
            size = "${size ?: 0} B",
            content = contentBytes?.takeIf { it.isNotBlank() }
        )
    }

    private suspend fun fetchGraphAttachmentsWithInlineContent(
        auth: String,
        accountEmail: String,
        messageId: String
    ): List<GraphAttachment> {
        val listed = api.listAttachments(
            id = messageId,
            auth = auth,
            accountEmail = accountEmail
        ).value.orEmpty()

        if (listed.isEmpty()) return emptyList()

        return listed.map { attachment ->
            val needsInlineContent = attachment.isInline == true &&
                !attachment.contentId.isNullOrBlank() &&
                attachment.contentBytes.isNullOrBlank() &&
                !attachment.id.isNullOrBlank()
            if (!needsInlineContent) {
                attachment
            } else {
                runCatching {
                    api.getAttachment(
                        messageId = messageId,
                        attachmentId = attachment.id!!,
                        auth = auth,
                        accountEmail = accountEmail
                    )
                }.getOrElse { attachment }
            }
        }
    }

    private fun resolveInlineCidHtml(
        html: String?,
        graphAttachments: List<GraphAttachment>
    ): String? {
        if (html.isNullOrBlank() || graphAttachments.isEmpty()) return html

        val inlineMap = graphAttachments
            .asSequence()
            .filter { it.isInline == true }
            .mapNotNull { attachment ->
                val cid = normalizeCid(attachment.contentId) ?: return@mapNotNull null
                val bytes = attachment.contentBytes?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val mime = attachment.contentType?.ifBlank { "application/octet-stream" }
                    ?: "application/octet-stream"
                cid to "data:$mime;base64,$bytes"
            }
            .toMap()

        if (inlineMap.isEmpty()) return html

        var resolvedHtml = html ?: return html
        inlineMap.forEach { (cid, dataUri) ->
            val regex = Regex("(?i)cid:\\s*<?${Regex.escape(cid)}>?(?=[\"'\\s>)])")
            resolvedHtml = resolvedHtml.replace(regex, dataUri)
            // Some templates close src value immediately without delimiters.
            val rawRegex = Regex("(?i)cid:\\s*<?${Regex.escape(cid)}>?")
            resolvedHtml = resolvedHtml.replace(rawRegex, dataUri)
        }
        return resolvedHtml
    }

    private fun normalizeCid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().removePrefix("<").removeSuffix(">").trim()
        return cleaned.takeIf { it.isNotBlank() }
    }

    private fun normalizeLocalFolder(folderId: String): String {
        return when (folderId.trim().lowercase(Locale.ROOT)) {
            "inbox" -> "inbox"
            "sent", "sent items", "sentitems", "gönderilenler", "gönderilmiş öğeler" -> "sent"
            "draft", "drafts", "taslaklar" -> "drafts"
            "deleted items", "deleteditems", "trash", "çöp kutusu", "silinmiş öğeler" -> "trash"
            "junk email", "junkemail", "junk", "spam", "gereksiz e-posta" -> "spam"
            "archive", "arşiv" -> "archive"
            "starred", "flagged" -> "starred"
            else -> folderId.trim().lowercase(Locale.ROOT)
        }
    }

    private fun resolveGraphFolderId(localFolder: String): String {
        return when (localFolder) {
            "inbox" -> "inbox"
            "sent" -> "sentitems"
            "drafts" -> "drafts"
            "trash" -> "deleteditems"
            "spam" -> "junkemail"
            "archive" -> "archive"
            else -> localFolder
        }
    }
}
