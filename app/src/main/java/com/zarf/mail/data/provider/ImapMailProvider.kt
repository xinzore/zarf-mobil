package com.zarf.mail.data.provider

import android.util.Base64
import android.util.Log
import com.sun.mail.imap.IMAPFolder
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.EmailAddress
import com.zarf.mail.domain.model.FetchResult
import com.zarf.mail.domain.model.FolderType
import com.zarf.mail.domain.model.MailFolder
import com.zarf.mail.domain.model.OutgoingMail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.activation.DataHandler
import javax.inject.Inject
import javax.mail.Address
import javax.mail.AuthenticationFailedException
import javax.mail.Authenticator
import javax.mail.BodyPart
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimeUtility
import javax.mail.search.FromStringTerm
import javax.mail.search.HeaderTerm
import javax.mail.search.OrTerm
import javax.mail.search.SubjectTerm
import javax.mail.util.ByteArrayDataSource

class ImapMailProvider @Inject constructor() : MailProvider {

    companion object {
        private const val TAG = "ImapMailProvider"
        private const val PAGE_TOKEN_UID_PREFIX = "uid:"
        private const val IMAP_DELTA_TOKEN_PREFIX = "imap-delta:"

        private val SUBJECT_PREFIX_REGEX =
            Regex("""^\s*((re|fw|fwd|aw|sv)\s*:\s*)+""", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("""\s+""")
    }

    override suspend fun getFolders(account: EmailAccount): List<MailFolder> = withContext(Dispatchers.IO) {
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)
            val folders = runCatching { store.defaultFolder.list("*") }.getOrNull().orEmpty()

            if (folders.isEmpty()) {
                return@withContext defaultFolders()
            }

            folders
                .map { folder ->
                    MailFolder(
                        id = folder.fullName,
                        name = folder.name,
                        type = resolveFolderType(folder.fullName)
                    )
                }
                .sortedBy { it.type.ordinal }
        } catch (e: Exception) {
            Log.e(TAG, "Error listing folders for ${account.email}", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    override suspend fun getMessages(
        account: EmailAccount,
        folderId: String,
        limit: Int,
        pageToken: String?,
        query: String?
    ): FetchResult = withContext(Dispatchers.IO) {
        val localFolder = normalizeFolderName(folderId)
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val remoteFolderName = resolveRemoteFolderName(folderId, store)
            val folder = store.getFolder(remoteFolderName)
            if (!folder.exists()) {
                Log.w(TAG, "Folder not found: requested=$folderId resolved=$remoteFolderName")
                return@withContext FetchResult(emptyList(), 0, 0, false)
            }

            folder.open(Folder.READ_ONLY)
            val uidValidity = runCatching {
                (folder as? IMAPFolder)?.getUIDValidity()
            }.getOrNull()?.takeIf { it > 0 }
            val highestModSeq = runCatching {
                (folder as? IMAPFolder)?.getHighestModSeq()
            }.getOrNull()?.takeIf { it > 0 }
            val totalCount = folder.messageCount
            if (totalCount <= 0) {
                folder.close(false)
                return@withContext FetchResult(
                    emails = emptyList(),
                    totalCount = 0,
                    lastUid = 0,
                    hasMore = false,
                    uidValidity = uidValidity,
                    highestModSeq = highestModSeq
                )
            }

            val pageSize = limit.coerceAtLeast(1)
            var hasMoreFromUidPaging = false
            val messagesWithUid: List<Pair<Long, Message>> = if (!query.isNullOrBlank()) {
                val term = OrTerm(SubjectTerm(query), FromStringTerm(query))
                val results = runCatching { folder.search(term) }.getOrDefault(emptyArray())

                if (folder is IMAPFolder) {
                    results
                        .mapNotNull { msg ->
                            val uid = runCatching { folder.getUID(msg) }.getOrNull() ?: -1L
                            if (uid > 0) uid to msg else null
                        }
                        .sortedByDescending { it.first }
                        .take(pageSize)
                } else {
                    results
                        .map { it.messageNumber.toLong() to it }
                        .sortedByDescending { it.first }
                        .take(pageSize)
                }
            } else {
                if (folder is IMAPFolder) {
                    val page = loadPagedByUid(folder = folder, limit = pageSize, pageToken = pageToken)
                    hasMoreFromUidPaging = page.hasMore
                    page.items
                } else {
                    if (!pageToken.isNullOrBlank()) {
                        emptyList()
                    } else {
                        val start = maxOf(1, totalCount - pageSize + 1)
                        folder.getMessages(start, totalCount)
                            .toList()
                            .map { it.messageNumber.toLong() to it }
                            .sortedByDescending { it.first }
                    }
                }
            }

            val selectedMessages = messagesWithUid.map { it.second }.toTypedArray()
            if (selectedMessages.isNotEmpty()) {
                val fp = FetchProfile().apply {
                    add(FetchProfile.Item.ENVELOPE)
                    add(FetchProfile.Item.FLAGS)
                    add(FetchProfile.Item.CONTENT_INFO)
                }
                runCatching { folder.fetch(selectedMessages, fp) }
            }

            val emails = messagesWithUid.mapNotNull { (uid, message) ->
                runCatching {
                    mapMessageToEmail(
                        message = message,
                        account = account,
                        folder = localFolder,
                        uid = uid.toInt()
                    )
                }.getOrNull()
            }

            val maxUid = messagesWithUid.maxOfOrNull { it.first }?.toInt() ?: 0
            val oldestUidOnPage = messagesWithUid.minOfOrNull { it.first }
            val hasMore = if (query.isNullOrBlank()) {
                if (folder is IMAPFolder) {
                    hasMoreFromUidPaging
                } else {
                    false
                }
            } else {
                false
            }

            val nextToken = if (query.isNullOrBlank() && hasMore && oldestUidOnPage != null) {
                encodePageToken(oldestUidOnPage)
            } else {
                null
            }

            folder.close(false)

            FetchResult(
                emails = emails,
                totalCount = if (query.isNullOrBlank()) totalCount else emails.size,
                lastUid = maxUid,
                hasMore = hasMore,
                nextPageToken = nextToken,
                uidValidity = uidValidity,
                highestModSeq = highestModSeq
            )
        } catch (e: Exception) {
            Log.e(TAG, "getMessages failed for ${account.email} folder=$folderId", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    override suspend fun getDeltaMessages(
        account: EmailAccount,
        folderId: String,
        syncToken: String?,
        limit: Int
    ): FetchResult? = withContext(Dispatchers.IO) {
        val localFolder = normalizeFolderName(folderId)
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val remoteFolderName = resolveRemoteFolderName(folderId, store)
            val folder = store.getFolder(remoteFolderName)
            if (!folder.exists()) {
                Log.w(TAG, "Delta folder not found: requested=$folderId resolved=$remoteFolderName")
                return@withContext FetchResult(
                    emails = emptyList(),
                    totalCount = 0,
                    lastUid = 0,
                    hasMore = false,
                    syncToken = syncToken,
                    isDeltaSync = true
                )
            }

            val imapFolder = folder as? IMAPFolder ?: return@withContext null
            folder.open(Folder.READ_ONLY)

            val uidValidity = runCatching { imapFolder.getUIDValidity() }.getOrNull()?.takeIf { it > 0 }
            val highestModSeq = runCatching { imapFolder.getHighestModSeq() }.getOrNull()?.takeIf { it > 0 }
            val totalCount = folder.messageCount
            val currentHighestUid = resolveCurrentHighestUid(imapFolder, totalCount)

            // First run: bootstrap sync token without downloading all messages again.
            if (syncToken.isNullOrBlank()) {
                val bootstrapToken = encodeImapDeltaToken(
                    uidValidity = uidValidity,
                    lastSeenUid = currentHighestUid,
                    highestModSeq = highestModSeq
                )
                Log.i(
                    TAG,
                    "IMAP delta bootstrap token created for ${account.email} folder=$localFolder, lastUid=$currentHighestUid"
                )
                folder.close(false)
                return@withContext FetchResult(
                    emails = emptyList(),
                    totalCount = totalCount,
                    lastUid = currentHighestUid.toInt(),
                    hasMore = false,
                    syncToken = bootstrapToken,
                    uidValidity = uidValidity,
                    highestModSeq = highestModSeq,
                    isDeltaSync = true
                )
            }

            val cursor = parseImapDeltaToken(syncToken) ?: return@withContext null
            if (
                cursor.uidValidity != null &&
                uidValidity != null &&
                cursor.uidValidity != uidValidity
            ) {
                // Mailbox changed; force caller to full sync.
                folder.close(false)
                return@withContext null
            }

            if (currentHighestUid <= cursor.lastSeenUid) {
                val nextToken = encodeImapDeltaToken(
                    uidValidity = uidValidity ?: cursor.uidValidity,
                    lastSeenUid = maxOf(currentHighestUid, cursor.lastSeenUid),
                    highestModSeq = highestModSeq ?: cursor.highestModSeq
                )
                Log.i(
                    TAG,
                    "IMAP delta no changes for ${account.email} folder=$localFolder, lastUid=$currentHighestUid"
                )
                folder.close(false)
                return@withContext FetchResult(
                    emails = emptyList(),
                    totalCount = totalCount,
                    lastUid = currentHighestUid.toInt(),
                    hasMore = false,
                    syncToken = nextToken,
                    uidValidity = uidValidity,
                    highestModSeq = highestModSeq,
                    isDeltaSync = true
                )
            }

            val changedCandidates = imapFolder.getMessagesByUID(cursor.lastSeenUid + 1, UIDFolder.LASTUID)
            val changedWithUid = changedCandidates
                .mapNotNull { message ->
                    val uid = runCatching { imapFolder.getUID(message) }.getOrNull() ?: -1L
                    if (uid > cursor.lastSeenUid) uid to message else null
                }
                .sortedByDescending { it.first }

            val selectedMessages = changedWithUid.map { it.second }.toTypedArray()
            if (selectedMessages.isNotEmpty()) {
                val fp = FetchProfile().apply {
                    add(FetchProfile.Item.ENVELOPE)
                    add(FetchProfile.Item.FLAGS)
                    add(FetchProfile.Item.CONTENT_INFO)
                }
                runCatching { folder.fetch(selectedMessages, fp) }
            }

            val changedEmails = changedWithUid.mapNotNull { (uid, message) ->
                runCatching {
                    mapMessageToEmail(
                        message = message,
                        account = account,
                        folder = localFolder,
                        uid = uid.toInt()
                    )
                }.getOrNull()
            }

            val nextToken = encodeImapDeltaToken(
                uidValidity = uidValidity ?: cursor.uidValidity,
                lastSeenUid = currentHighestUid,
                highestModSeq = highestModSeq ?: cursor.highestModSeq
            )
            Log.i(
                TAG,
                "IMAP delta changed for ${account.email} folder=$localFolder, changed=${changedEmails.size}, lastUid=$currentHighestUid"
            )

            folder.close(false)
            FetchResult(
                emails = changedEmails,
                totalCount = totalCount,
                lastUid = currentHighestUid.toInt(),
                hasMore = false,
                nextPageToken = null,
                syncToken = nextToken,
                uidValidity = uidValidity,
                highestModSeq = highestModSeq,
                removedEmailIds = emptyList(),
                isDeltaSync = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "getDeltaMessages failed for ${account.email} folder=$folderId", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    override suspend fun getMessageDetail(
        account: EmailAccount,
        messageId: String,
        folderId: String
    ): Email? = withContext(Dispatchers.IO) {
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val remoteFolderName = resolveRemoteFolderName(folderId, store)
            val folder = store.getFolder(remoteFolderName)
            if (!folder.exists()) return@withContext null
            folder.open(Folder.READ_ONLY)

            val message = findMessageInFolder(folder, messageId) ?: run {
                folder.close(false)
                return@withContext null
            }

            val uid = if (folder is IMAPFolder) {
                runCatching { folder.getUID(message) }.getOrDefault(message.messageNumber.toLong())
            } else {
                message.messageNumber.toLong()
            }

            val fp = FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.FLAGS)
                add(FetchProfile.Item.CONTENT_INFO)
            }
            runCatching { folder.fetch(arrayOf(message), fp) }

            val email = mapMessageToEmail(
                message = message,
                account = account,
                folder = normalizeFolderName(folderId),
                uid = uid.toInt()
            )

            folder.close(false)
            email
        } catch (e: Exception) {
            Log.w(TAG, "getMessageDetail failed for message=$messageId", e)
            null
        } finally {
            runCatching { store.close() }
        }
    }

    override suspend fun downloadAttachment(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        attachment: Attachment
    ): Attachment? = withContext(Dispatchers.IO) {
        if (!attachment.content.isNullOrBlank()) return@withContext attachment

        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val remoteFolderName = resolveRemoteFolderName(folderId, store)
            val folder = store.getFolder(remoteFolderName)
            if (!folder.exists()) return@withContext null
            folder.open(Folder.READ_ONLY)

            val message = findMessageInFolder(folder, messageId) ?: run {
                folder.close(false)
                return@withContext null
            }

            val parts = collectAttachmentParts(message)
            val matched = parts.firstOrNull { it.attachment.id == attachment.id }
                ?: parts.firstOrNull { it.attachment.name.equals(attachment.name, ignoreCase = true) }
                ?: run {
                    folder.close(false)
                    return@withContext null
                }

            val bytes = runCatching {
                matched.bodyPart.inputStream.use { it.readBytes() }
            }.getOrNull() ?: run {
                folder.close(false)
                return@withContext null
            }

            if (bytes.isEmpty()) {
                folder.close(false)
                return@withContext null
            }

            val resolved = attachment.copy(
                content = Base64.encodeToString(bytes, Base64.NO_WRAP),
                type = matched.attachment.type.ifBlank { attachment.type },
                size = if (attachment.size == "Unknown") {
                    formatSize(bytes.size.toLong())
                } else {
                    attachment.size
                }
            )

            folder.close(false)
            resolved
        } catch (e: Exception) {
            Log.w(TAG, "downloadAttachment failed for message=$messageId, att=${attachment.id}", e)
            null
        } finally {
            runCatching { store.close() }
        }
    }

    override suspend fun sendEmail(account: EmailAccount, outgoingMail: OutgoingMail) = withContext(Dispatchers.IO) {
        val props = createSmtpProperties(account)
        val passwordOrToken = account.accessToken ?: account.password
            ?: throw IllegalStateException("SMTP authentication secret is missing")

        val session = Session.getInstance(
            props,
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication {
                    return PasswordAuthentication(account.smtpUsernameResolved, passwordOrToken)
                }
            }
        )

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(account.email))
            outgoingMail.to.forEach { recipient ->
                addRecipient(Message.RecipientType.TO, InternetAddress(recipient))
            }
            outgoingMail.cc.forEach { recipient ->
                addRecipient(Message.RecipientType.CC, InternetAddress(recipient))
            }
            outgoingMail.bcc.forEach { recipient ->
                addRecipient(Message.RecipientType.BCC, InternetAddress(recipient))
            }
            subject = outgoingMail.subject
            sentDate = Date()

            outgoingMail.inReplyTo
                ?.takeIf { it.isNotBlank() }
                ?.let { setHeader("In-Reply-To", it) }
            outgoingMail.references
                ?.takeIf { it.isNotBlank() }
                ?.let { setHeader("References", it) }
        }

        val bodyPart = MimeBodyPart().apply {
            if (!outgoingMail.bodyHtml.isNullOrBlank() && !outgoingMail.bodyText.isNullOrBlank()) {
                val alternative = MimeMultipart("alternative")
                alternative.addBodyPart(MimeBodyPart().apply {
                    setText(outgoingMail.bodyText, "UTF-8")
                })
                alternative.addBodyPart(MimeBodyPart().apply {
                    setContent(outgoingMail.bodyHtml, "text/html; charset=UTF-8")
                })
                setContent(alternative)
            } else if (!outgoingMail.bodyHtml.isNullOrBlank()) {
                setContent(outgoingMail.bodyHtml, "text/html; charset=UTF-8")
            } else {
                setText(outgoingMail.bodyText.orEmpty(), "UTF-8")
            }
        }

        val content = if (outgoingMail.attachments.isEmpty()) {
            MimeMultipart().apply {
                addBodyPart(bodyPart)
            }
        } else {
            MimeMultipart("mixed").apply {
                addBodyPart(bodyPart)
                outgoingMail.attachments.forEach { attachment ->
                    val base64 = attachment.content?.trim().orEmpty()
                    if (base64.isBlank()) return@forEach
                    val bytes = runCatching {
                        Base64.decode(base64, Base64.DEFAULT)
                    }.getOrNull() ?: return@forEach

                    val attPart = MimeBodyPart().apply {
                        val mimeType = attachment.type.ifBlank { "application/octet-stream" }
                        dataHandler = DataHandler(ByteArrayDataSource(bytes, mimeType))
                        fileName = attachment.name
                        disposition = Part.ATTACHMENT
                    }
                    addBodyPart(attPart)
                }
            }
        }

        message.setContent(content)
        message.saveChanges()

        val transport = session.getTransport("smtp")
        try {
            transport.connect(
                account.smtpHostResolved,
                account.smtpPortResolved,
                account.smtpUsernameResolved,
                passwordOrToken
            )
            transport.sendMessage(message, message.allRecipients)
        } finally {
            runCatching { transport.close() }
        }
    }

    override suspend fun deleteEmail(account: EmailAccount, messageId: String, folderId: String) = withContext(Dispatchers.IO) {
        val uid = extractUid(messageId) ?: return@withContext
        deleteEmailInternal(account, uid, folderId)
    }

    override suspend fun moveEmail(account: EmailAccount, messageId: String, sourceFolderId: String, destFolderId: String) =
        withContext(Dispatchers.IO) {
            val uid = extractUid(messageId) ?: return@withContext
            moveEmailInternal(account, uid, sourceFolderId, destFolderId)
        }

    override suspend fun markAsRead(account: EmailAccount, messageId: String, folderId: String, isRead: Boolean) =
        withContext(Dispatchers.IO) {
            val uid = extractUid(messageId) ?: return@withContext
            setFlagsInternal(account, uid, folderId, Flags.Flag.SEEN, isRead)
        }

    override suspend fun setStarred(account: EmailAccount, messageId: String, folderId: String, isStarred: Boolean) =
        withContext(Dispatchers.IO) {
            val uid = extractUid(messageId) ?: return@withContext
            setFlagsInternal(account, uid, folderId, Flags.Flag.FLAGGED, isStarred)
        }

    private suspend fun deleteEmailInternal(account: EmailAccount, uid: Int, sourceFolder: String) {
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val sourceName = resolveRemoteFolderName(sourceFolder, store)
            val source = store.getFolder(sourceName) as? IMAPFolder ?: return
            if (!source.exists()) return

            source.open(Folder.READ_WRITE)
            val message = source.getMessageByUID(uid.toLong())
            if (message == null) {
                source.close(false)
                return
            }

            val sourceLocal = normalizeFolderName(sourceFolder)
            var expungeOnClose = false

            if (sourceLocal == "trash") {
                message.setFlag(Flags.Flag.DELETED, true)
                expungeOnClose = true
            } else {
                val trashName = resolveRemoteFolderName("trash", store)
                val trash = store.getFolder(trashName)
                if (trash.exists() && !trash.fullName.equals(source.fullName, ignoreCase = true)) {
                    expungeOnClose = moveMessage(source, message, trash)
                } else {
                    message.setFlag(Flags.Flag.DELETED, true)
                    expungeOnClose = true
                }
            }

            source.close(expungeOnClose)
        } catch (e: Exception) {
            Log.w(TAG, "deleteEmailInternal failed uid=$uid folder=$sourceFolder", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    private suspend fun moveEmailInternal(account: EmailAccount, uid: Int, sourceFolder: String, destFolder: String) {
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val sourceName = resolveRemoteFolderName(sourceFolder, store)
            val destName = resolveRemoteFolderName(destFolder, store)
            val source = store.getFolder(sourceName) as? IMAPFolder ?: return
            val dest = store.getFolder(destName)

            if (!source.exists() || !dest.exists()) return
            if (source.fullName.equals(dest.fullName, ignoreCase = true)) return

            source.open(Folder.READ_WRITE)
            val message = source.getMessageByUID(uid.toLong())
            if (message == null) {
                source.close(false)
                return
            }

            val expungeOnClose = moveMessage(source, message, dest)
            source.close(expungeOnClose)
        } catch (e: Exception) {
            Log.w(TAG, "moveEmailInternal failed uid=$uid source=$sourceFolder dest=$destFolder", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    private suspend fun setFlagsInternal(
        account: EmailAccount,
        uid: Int,
        folderName: String,
        flag: Flags.Flag,
        set: Boolean
    ) {
        val session = Session.getInstance(createImapProperties(account))
        val store = session.getStore(imapProtocol(account))

        try {
            connectStore(store, account)

            val remoteFolder = resolveRemoteFolderName(folderName, store)
            val folder = store.getFolder(remoteFolder) as? IMAPFolder ?: return
            if (!folder.exists()) return

            folder.open(Folder.READ_WRITE)
            val message = folder.getMessageByUID(uid.toLong())
            message?.setFlag(flag, set)
            folder.close(false)
        } catch (e: Exception) {
            Log.w(TAG, "setFlagsInternal failed uid=$uid folder=$folderName", e)
            throw e
        } finally {
            runCatching { store.close() }
        }
    }

    private fun moveMessage(source: IMAPFolder, message: Message, destination: Folder): Boolean {
        return try {
            source.moveMessages(arrayOf(message), destination)
            false
        } catch (_: MessagingException) {
            source.copyMessages(arrayOf(message), destination)
            message.setFlag(Flags.Flag.DELETED, true)
            true
        }
    }

    private fun findMessageInFolder(folder: Folder, messageId: String): Message? {
        val uid = extractUid(messageId)
        if (uid != null && folder is IMAPFolder) {
            val byUid = runCatching { folder.getMessageByUID(uid.toLong()) }.getOrNull()
            if (byUid != null) return byUid
        }

        val headerCandidates = buildList {
            val raw = messageId.trim()
            if (raw.contains("@")) {
                add(raw)
                add(raw.removePrefix("<").removeSuffix(">"))
                val normalized = raw.removePrefix("<").removeSuffix(">")
                add("<$normalized>")
            }
        }.distinct().filter { it.isNotBlank() }

        for (candidate in headerCandidates) {
            val found = runCatching {
                folder.search(HeaderTerm("Message-ID", candidate))
            }.getOrNull().orEmpty()

            if (found.isNotEmpty()) {
                return found.lastOrNull()
            }
        }

        return null
    }

    private fun loadPagedByUid(folder: IMAPFolder, limit: Int, pageToken: String?): UidPage {
        val candidates = if (pageToken.isNullOrBlank()) {
            val total = folder.messageCount
            if (total <= 0) {
                emptyArray()
            } else {
                val start = maxOf(1, total - limit + 1)
                folder.getMessages(start, total)
            }
        } else {
            val upperExclusive = parsePageToken(pageToken) ?: return UidPage(emptyList(), false)
            if (upperExclusive <= 1L) return UidPage(emptyList(), false)
            folder.getMessagesByUID(1, upperExclusive - 1)
        }

        val sorted = candidates
            .mapNotNull { message ->
                val uid = runCatching { folder.getUID(message) }.getOrNull() ?: -1L
                if (uid > 0) uid to message else null
            }
            .sortedByDescending { it.first }

        val hasMore = if (pageToken.isNullOrBlank()) {
            folder.messageCount > sorted.size
        } else {
            sorted.size > limit
        }

        return UidPage(
            items = sorted.take(limit),
            hasMore = hasMore
        )
    }

    private fun mapMessageToEmail(
        message: Message,
        account: EmailAccount,
        folder: String,
        uid: Int
    ): Email {
        val normalizedFolder = normalizeFolderName(folder)
        val mimeMessage = message as? MimeMessage

        val internetMessageId = runCatching { mimeMessage?.messageID }.getOrNull()
        val references = runCatching { mimeMessage?.getHeader("References", null) }.getOrNull()
        val inReplyTo = runCatching { mimeMessage?.getHeader("In-Reply-To", null) }.getOrNull()

        val subject = message.subject?.takeIf { it.isNotBlank() } ?: "(No Subject)"
        val threadId = internetMessageId ?: normalizeSubject(subject)

        val from = message.from
            ?.firstOrNull()
            ?.let { addressToEmailAddress(it) }
            ?: EmailAddress("Unknown", "unknown@domain.com")

        val to = message.getRecipients(Message.RecipientType.TO)
            ?.map { addressToEmailAddress(it) }
            ?: emptyList()

        val date = message.receivedDate ?: message.sentDate ?: Date()
        val (textBody, htmlBody) = getBodyParts(message)
        val attachments = collectAttachmentParts(message).map { it.attachment }

        return Email(
            id = "${account.email}:$normalizedFolder:$uid",
            uid = uid,
            subject = subject,
            messageId = internetMessageId,
            inReplyTo = inReplyTo,
            referencesHeader = references,
            threadId = threadId,
            from = from,
            to = to,
            date = date,
            text = textBody,
            html = htmlBody,
            folder = normalizedFolder,
            read = message.isSet(Flags.Flag.SEEN),
            starred = message.isSet(Flags.Flag.FLAGGED),
            hasAttachments = attachments.isNotEmpty(),
            attachments = attachments,
            accountEmail = account.email
        )
    }

    private fun collectAttachmentParts(part: Part, path: String = "0"): List<AttachmentWithPart> {
        val result = mutableListOf<AttachmentWithPart>()
        collectAttachmentPartsRecursive(part = part, path = path, sink = result)
        return result
    }

    private fun collectAttachmentPartsRecursive(part: Part, path: String, sink: MutableList<AttachmentWithPart>) {
        if (!part.isMimeType("multipart/*")) return

        val multipart = runCatching { part.content as Multipart }.getOrNull() ?: return
        for (i in 0 until multipart.count) {
            val bodyPart = multipart.getBodyPart(i)
            val childPath = "$path.$i"

            if (isRegularAttachment(bodyPart)) {
                val decodedName = decodeFileName(bodyPart.fileName) ?: "attachment"
                val mimeType = bodyPart.contentType.substringBefore(";").ifBlank { "application/octet-stream" }
                val sizeBytes = bodyPart.size.takeIf { it >= 0 }?.toLong() ?: -1L
                val attachment = Attachment(
                    id = "part:$childPath",
                    name = decodedName,
                    type = mimeType,
                    size = formatSize(sizeBytes),
                    content = null
                )
                sink.add(AttachmentWithPart(attachment = attachment, bodyPart = bodyPart))
            }

            if (bodyPart.isMimeType("multipart/*")) {
                collectAttachmentPartsRecursive(bodyPart, childPath, sink)
            }
        }
    }

    private fun isRegularAttachment(bodyPart: BodyPart): Boolean {
        val disposition = bodyPart.disposition.orEmpty()
        val hasName = !bodyPart.fileName.isNullOrBlank()
        val isInline = Part.INLINE.equals(disposition, ignoreCase = true)
        val isAttachment = Part.ATTACHMENT.equals(disposition, ignoreCase = true)
        return isAttachment || (hasName && !isInline)
    }

    private fun getBodyParts(part: Part): Pair<String?, String?> {
        var text: String? = null
        var html: String? = null

        runCatching {
            when {
                part.isMimeType("text/plain") -> {
                    text = part.content?.toString()
                }

                part.isMimeType("text/html") -> {
                    html = part.content?.toString()
                }

                part.isMimeType("multipart/*") -> {
                    val multipart = part.content as Multipart
                    for (i in 0 until multipart.count) {
                        val bodyPart = multipart.getBodyPart(i)
                        val (nestedText, nestedHtml) = getBodyParts(bodyPart)
                        if (text == null && !nestedText.isNullOrBlank()) text = nestedText
                        if (html == null && !nestedHtml.isNullOrBlank()) html = nestedHtml
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, "Body parsing failed", it)
        }

        return text to html
    }

    private fun addressToEmailAddress(address: Address): EmailAddress {
        val internetAddress = address as? InternetAddress
        return EmailAddress(
            name = internetAddress?.personal ?: internetAddress?.address.orEmpty(),
            email = internetAddress?.address.orEmpty()
        )
    }

    private fun resolveFolderType(name: String): FolderType {
        return when (normalizeFolderName(name)) {
            "inbox" -> FolderType.INBOX
            "sent" -> FolderType.SENT
            "drafts" -> FolderType.DRAFTS
            "trash" -> FolderType.TRASH
            "spam" -> FolderType.SPAM
            "archive" -> FolderType.ARCHIVE
            else -> FolderType.USER_CREATED
        }
    }

    private fun resolveRemoteFolderName(folder: String, store: Store): String {
        val requested = folder.trim().ifBlank { "INBOX" }

        runCatching {
            val direct = store.getFolder(requested)
            if (direct.exists()) return direct.fullName
        }

        val allFolders = runCatching { store.defaultFolder.list("*").toList() }.getOrDefault(emptyList())
        if (allFolders.isEmpty()) return requested

        val localKey = normalizeFolderName(requested)
        if (localKey == "inbox") {
            val inbox = runCatching { store.getFolder("INBOX") }.getOrNull()
            if (inbox?.exists() == true) return inbox.fullName
        }

        val exact = allFolders.firstOrNull { candidate ->
            normalizeFolderName(candidate.fullName) == localKey ||
                normalizeFolderName(candidate.name) == localKey ||
                normalizeTextForMatch(candidate.fullName) == normalizeTextForMatch(requested)
        }
        if (exact != null) return exact.fullName

        val keywords = folderKeywords(localKey)
        if (keywords.isNotEmpty()) {
            val byKeyword = allFolders.firstOrNull { candidate ->
                val normalizedFullName = normalizeTextForMatch(candidate.fullName)
                val normalizedName = normalizeTextForMatch(candidate.name)
                keywords.any { key ->
                    normalizedFullName.contains(key) || normalizedName.contains(key)
                }
            }
            if (byKeyword != null) return byKeyword.fullName
        }

        return requested
    }

    private fun folderKeywords(localKey: String): List<String> {
        return when (localKey) {
            "inbox" -> listOf("inbox")
            "sent" -> listOf("sent", "gonder", "giden")
            "drafts" -> listOf("draft", "taslak")
            "trash" -> listOf("trash", "deleted", "bin", "cop", "silin")
            "spam" -> listOf("spam", "junk", "gereksiz")
            "archive" -> listOf("archive", "allmail", "all mail", "tumposta", "arsiv")
            else -> emptyList()
        }
    }

    private fun normalizeFolderName(folder: String): String {
        val normalized = normalizeTextForMatch(folder)
        return when {
            normalized.contains("inbox") -> "inbox"
            normalized.contains("sent") || normalized.contains("gonder") || normalized.contains("giden") -> "sent"
            normalized.contains("draft") || normalized.contains("taslak") -> "drafts"
            normalized.contains("trash") || normalized.contains("deleted") || normalized.contains("bin") ||
                normalized.contains("cop") || normalized.contains("silin") -> "trash"
            normalized.contains("spam") || normalized.contains("junk") || normalized.contains("gereksiz") -> "spam"
            normalized.contains("archive") || normalized.contains("allmail") || normalized.contains("tumposta") ||
                normalized.contains("arsiv") -> "archive"
            else -> folder.lowercase(Locale.ROOT).trim()
        }
    }

    private fun normalizeTextForMatch(value: String): String {
        return value
            .trim()
            .lowercase(Locale.ROOT)
            .replace('ı', 'i')
            .replace('ğ', 'g')
            .replace('ü', 'u')
            .replace('ş', 's')
            .replace('ö', 'o')
            .replace('ç', 'c')
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(" ", "")
    }

    private fun imapProtocol(account: EmailAccount): String {
        val implicitTls = account.imapTlsResolved && account.imapPortResolved == 993
        return if (implicitTls) "imaps" else "imap"
    }

    private fun createImapProperties(account: EmailAccount): Properties {
        val protocol = imapProtocol(account)
        val prefix = "mail.$protocol"

        return Properties().apply {
            put("mail.store.protocol", protocol)
            put("$prefix.host", account.imapHostResolved)
            put("$prefix.port", account.imapPortResolved.toString())

            if (protocol == "imaps") {
                put("$prefix.ssl.enable", "true")
                put("$prefix.starttls.enable", "false")
            } else {
                put("$prefix.starttls.enable", if (account.imapTlsResolved) "true" else "false")
                put("$prefix.ssl.enable", "false")
            }

            if (!account.accessToken.isNullOrBlank()) {
                put("$prefix.auth.mechanisms", "XOAUTH2")
                put("$prefix.auth.login.disable", "true")
                put("$prefix.auth.plain.disable", "true")
            }

            put("$prefix.timeout", "20000")
            put("$prefix.connectiontimeout", "20000")
        }
    }

    private fun createSmtpProperties(account: EmailAccount): Properties {
        return Properties().apply {
            put("mail.transport.protocol", "smtp")
            put("mail.smtp.host", account.smtpHostResolved)
            put("mail.smtp.port", account.smtpPortResolved.toString())
            put("mail.smtp.auth", "true")

            if (account.smtpSecureResolved) {
                put("mail.smtp.ssl.enable", "true")
                put("mail.smtp.starttls.enable", "false")
            } else {
                put("mail.smtp.ssl.enable", "false")
                put("mail.smtp.starttls.enable", "true")
            }

            if (!account.accessToken.isNullOrBlank()) {
                put("mail.smtp.auth.mechanisms", "XOAUTH2")
                put("mail.smtp.auth.login.disable", "true")
                put("mail.smtp.auth.plain.disable", "true")
            }

            put("mail.smtp.timeout", "20000")
            put("mail.smtp.connectiontimeout", "20000")
        }
    }

    private fun connectStore(store: Store, account: EmailAccount) {
        val secret = account.accessToken ?: account.password
            ?: throw IllegalStateException("IMAP authentication secret is missing")
        val providerType = account.type.lowercase(Locale.ROOT)
        val primaryUsername = account.imapUsernameResolved
        val fallbackSecret = secret
            .replace(" ", "")
            .replace("-", "")
            .takeIf {
                providerType == "yandex" &&
                    it.isNotBlank() &&
                    !it.equals(secret, ignoreCase = false)
            }
        val fallbackUsername = primaryUsername.substringBefore("@").takeIf {
            (providerType == "yandex" || providerType == "yahoo") &&
                primaryUsername.contains("@") &&
                it.isNotBlank() &&
                !it.equals(primaryUsername, ignoreCase = true)
        }
        val usernameCandidates = buildList<String> {
            add(primaryUsername)
            fallbackUsername?.let { add(it) }
        }
        val secretCandidates = buildList<String> {
            add(secret)
            fallbackSecret?.let { add(it) }
        }
        val totalAttempts = usernameCandidates.size * secretCandidates.size

        var lastAuthError: AuthenticationFailedException? = null
        var attempt = 0
        usernameCandidates.forEach { username ->
            secretCandidates.forEach { candidateSecret ->
                attempt++
                try {
                    store.connect(
                        account.imapHostResolved,
                        account.imapPortResolved,
                        username,
                        candidateSecret
                    )
                    return
                } catch (e: AuthenticationFailedException) {
                    lastAuthError = e
                    val hasNext = attempt < totalAttempts
                    if (hasNext) {
                        val usingFallbackUsername =
                            !username.equals(primaryUsername, ignoreCase = true)
                        val usingFallbackSecret =
                            candidateSecret.length == fallbackSecret?.length &&
                                candidateSecret == fallbackSecret
                        val retryReason = when {
                            !usingFallbackUsername && fallbackUsername != null ->
                                "retrying fallback username"
                            !usingFallbackSecret && fallbackSecret != null ->
                                "retrying normalized app password"
                            else ->
                                "retrying next fallback"
                        }
                        Log.w(
                            TAG,
                            "IMAP auth failed for ${account.email} with username=$username, $retryReason"
                        )
                    }
                }
            }
        }

        throw (lastAuthError ?: AuthenticationFailedException("IMAP authentication failed"))
    }

    private fun extractUid(messageId: String): Int? {
        return messageId.substringAfterLast(":").toIntOrNull()
    }

    private fun resolveCurrentHighestUid(folder: IMAPFolder, totalCount: Int): Long {
        val fromUidNext = runCatching { folder.getUIDNext() }.getOrNull()
            ?.takeIf { it > 1L }
            ?.minus(1)
            ?: 0L
        if (fromUidNext > 0) return fromUidNext

        if (totalCount <= 0) return 0L
        return runCatching {
            folder.getUID(folder.getMessage(totalCount))
        }.getOrNull()?.takeIf { it > 0L } ?: 0L
    }

    private fun parseImapDeltaToken(syncToken: String): ImapDeltaCursor? {
        val token = syncToken.trim()
        if (token.isBlank()) return null

        if (!token.startsWith(IMAP_DELTA_TOKEN_PREFIX)) {
            val lastSeenUid = token.toLongOrNull() ?: return null
            return ImapDeltaCursor(uidValidity = null, lastSeenUid = lastSeenUid, highestModSeq = null)
        }

        val payload = token.removePrefix(IMAP_DELTA_TOKEN_PREFIX)
        val parts = payload.split(":")
        if (parts.size < 3) return null

        val uidValidity = parts[0].toLongOrNull()?.takeIf { it > 0L }
        val lastSeenUid = parts[1].toLongOrNull() ?: return null
        val highestModSeq = parts[2].toLongOrNull()?.takeIf { it > 0L }

        return ImapDeltaCursor(
            uidValidity = uidValidity,
            lastSeenUid = lastSeenUid,
            highestModSeq = highestModSeq
        )
    }

    private fun encodeImapDeltaToken(
        uidValidity: Long?,
        lastSeenUid: Long,
        highestModSeq: Long?
    ): String {
        val safeUidValidity = uidValidity?.takeIf { it > 0L } ?: 0L
        val safeLastSeenUid = lastSeenUid.coerceAtLeast(0L)
        val safeHighestModSeq = highestModSeq?.takeIf { it > 0L } ?: 0L
        return "$IMAP_DELTA_TOKEN_PREFIX$safeUidValidity:$safeLastSeenUid:$safeHighestModSeq"
    }

    private fun parsePageToken(pageToken: String?): Long? {
        if (pageToken.isNullOrBlank()) return null
        val token = pageToken.trim()
        return if (token.startsWith(PAGE_TOKEN_UID_PREFIX)) {
            token.removePrefix(PAGE_TOKEN_UID_PREFIX).toLongOrNull()
        } else {
            token.toLongOrNull()
        }
    }

    private fun encodePageToken(uidExclusiveUpperBound: Long): String {
        return "$PAGE_TOKEN_UID_PREFIX$uidExclusiveUpperBound"
    }

    private fun decodeFileName(fileName: String?): String? {
        if (fileName.isNullOrBlank()) return null
        return runCatching { MimeUtility.decodeText(fileName) }.getOrDefault(fileName)
    }

    private fun formatSize(size: Long): String {
        if (size <= 0L) return "Unknown"
        if (size < 1024) return "$size B"
        val kb = size / 1024
        if (kb < 1024) return "$kb KB"
        return "${kb / 1024} MB"
    }

    private fun normalizeSubject(subject: String): String {
        val withoutPrefixes = SUBJECT_PREFIX_REGEX.replace(subject.trim(), "")
        val normalizedSpaces = withoutPrefixes.replace(WHITESPACE_REGEX, " ").trim()
        return if (normalizedSpaces.isBlank()) "(konu yok)" else normalizedSpaces.lowercase(Locale.ROOT)
    }

    private fun defaultFolders(): List<MailFolder> {
        return listOf(
            MailFolder("INBOX", "Inbox", FolderType.INBOX),
            MailFolder("Sent", "Sent", FolderType.SENT),
            MailFolder("Drafts", "Drafts", FolderType.DRAFTS),
            MailFolder("Trash", "Trash", FolderType.TRASH),
            MailFolder("Spam", "Spam", FolderType.SPAM),
            MailFolder("Archive", "Archive", FolderType.ARCHIVE)
        )
    }

    private data class AttachmentWithPart(
        val attachment: Attachment,
        val bodyPart: Part
    )

    private data class UidPage(
        val items: List<Pair<Long, Message>>,
        val hasMore: Boolean
    )

    private data class ImapDeltaCursor(
        val uidValidity: Long?,
        val lastSeenUid: Long,
        val highestModSeq: Long?
    )
}
