package com.zarf.mail.data.repository

import com.zarf.mail.data.local.dao.EmailDao
import com.zarf.mail.data.local.entity.EmailEntity
import com.zarf.mail.auth.GoogleAuthManager
import com.zarf.mail.auth.MicrosoftAuthManager
import com.zarf.mail.data.provider.MailProviderFactory
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.EmailAddress
import com.zarf.mail.domain.model.FetchResult
import com.zarf.mail.domain.model.OutgoingMail
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import android.content.Context
import android.net.Uri
import android.util.Log
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@Singleton
class EmailRepository @Inject constructor(
    private val emailDao: EmailDao,
    private val mailProviderFactory: MailProviderFactory,
    private val accountRepository: AccountRepository,
    private val googleAuthManager: GoogleAuthManager,
    private val microsoftAuthManager: MicrosoftAuthManager,
    @ApplicationContext private val context: Context
) {
    fun observeEmails(accountEmail: String, folder: String): Flow<List<Email>> {
        return emailDao.observeEmails(accountEmail, folder).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    fun observeUnreadCount(accountEmail: String): Flow<Int> {
        return emailDao.observeUnreadCount(accountEmail)
    }

    suspend fun getEmails(accountEmail: String, folder: String, limit: Int = 1000, offset: Int = 0): List<Email> {
        return emailDao.getEmails(accountEmail, folder, limit, offset).map { it.toDomain() }
    }

    suspend fun getLocalFolderCount(accountEmail: String, folder: String): Int {
        return if (folder.equals("starred", ignoreCase = true)) {
            emailDao.getStarredCount(accountEmail)
        } else {
            emailDao.getEmailCount(accountEmail, folder)
        }
    }

    suspend fun hasLocalEmails(accountEmail: String, folder: String): Boolean {
        return getLocalFolderCount(accountEmail, folder) > 0
    }

    suspend fun getStarredEmails(accountEmail: String, limit: Int = 1000): List<Email> {
        return emailDao.getStarredEmails(accountEmail, limit).map { it.toDomain() }
    }

    suspend fun getEmailById(id: String): Email? {
        return emailDao.getEmailById(id)?.toDomain()
    }

    suspend fun getLatestEmailByThread(accountEmail: String, threadId: String): Email? {
        if (threadId.isBlank()) return null
        return emailDao.getLatestEmailByThread(accountEmail, threadId)?.toDomain()
    }

    suspend fun saveEmails(emails: List<Email>) {
        emailDao.insertEmails(emails.map { it.toEntity() })
    }

    suspend fun applySyncResult(result: FetchResult) {
        if (result.removedEmailIds.isNotEmpty()) {
            emailDao.deleteEmails(result.removedEmailIds)
        }
        if (result.emails.isNotEmpty()) {
            emailDao.insertEmails(result.emails.map { it.toEntity() })
        }
    }

    private val repositoryScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val avatarBackfillAttemptedIds = Collections.synchronizedSet(mutableSetOf<String>())


    private suspend fun getAccountAndProvider(accountEmail: String): Pair<EmailAccount, com.zarf.mail.data.provider.MailProvider>? {
        val account = accountRepository.getAccountByEmail(accountEmail) ?: return null
        return account to mailProviderFactory.getProvider(account)
    }

    suspend fun setRead(id: String, read: Boolean) {
        emailDao.setRead(id, read)
        repositoryScope.launch {
            val email = getEmailById(id) ?: return@launch
            syncReadStatusToServer(email, read)
        }
    }

    suspend fun setReadByThread(accountEmail: String, threadId: String, read: Boolean) {
        emailDao.setReadByThread(accountEmail, threadId, read)
        repositoryScope.launch {
            val emails = emailDao.getEmailsByThread(accountEmail, threadId)
            emails.forEach { entity ->
                syncReadStatusToServer(entity.toDomain(), read)
            }
        }
    }

    private suspend fun syncReadStatusToServer(email: Email, read: Boolean) {
        try {
            val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
            provider.markAsRead(account, email.id, email.folder, read)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun setStarred(id: String, starred: Boolean) {
        emailDao.setStarred(id, starred)
        repositoryScope.launch {
            val email = getEmailById(id) ?: return@launch
             try {
                val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return@launch
                provider.setStarred(account, email.id, email.folder, starred)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    suspend fun moveToFolder(id: String, folder: String) {
        emailDao.moveToFolder(id, folder)
        // Optionally sync move? For now keeping local behavior as per original
    }

    suspend fun deleteEmail(id: String) {
        val email = getEmailById(id) ?: return
        try {
            val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
            provider.deleteEmail(account, email.id, email.folder)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        if (email.folder.equals("trash", ignoreCase = true)) {
            emailDao.deleteEmail(id)
        } else {
            emailDao.moveToFolder(id, "trash")
        }
    }

    suspend fun archiveEmail(id: String) {
        val email = getEmailById(id) ?: return
        try {
             val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
             provider.moveEmail(account, email.id, email.folder, "Archive")
        } catch (e: Exception) {
            e.printStackTrace()
        }
        emailDao.moveToFolder(id, "archive")
    }

    suspend fun markAsSpam(id: String) {
        val email = getEmailById(id) ?: return
        try {
             val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
             provider.moveEmail(account, email.id, email.folder, "Spam")
        } catch (e: Exception) {
            e.printStackTrace()
        }
        emailDao.moveToFolder(id, "spam")
    }

    suspend fun markAsNotSpam(id: String) {
        val email = getEmailById(id) ?: return
        try {
            val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
            provider.moveEmail(account, email.id, email.folder, "Inbox")
        } catch (e: Exception) {
            e.printStackTrace()
        }
        emailDao.moveToFolder(id, "inbox")
    }

    suspend fun restoreFromTrash(id: String) {
        val email = getEmailById(id) ?: return
        try {
            val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return
            provider.moveEmail(account, email.id, email.folder, "Inbox")
        } catch (e: Exception) {
            e.printStackTrace()
        }
        emailDao.moveToFolder(id, "inbox")
    }

    suspend fun permanentlyDelete(id: String) {
        emailDao.deleteEmail(id)
    }

    private fun saveAttachment(attachment: Attachment): Uri? {
        val content = attachment.content ?: return null
        return try {
            val bytes = Base64.decode(content, Base64.DEFAULT)
            // Sanitize filename
            val safeName = attachment.name.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
            val file = File(context.cacheDir, safeName)
            file.writeBytes(bytes)
            FileProvider.getUriForFile(context, "com.zarf.mail.provider", file)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun saveAttachmentForEmail(
        emailId: String,
        attachment: Attachment
    ): Uri? {
        val email = getEmailById(emailId) ?: return null
        var resolved = attachment

        if (resolved.content.isNullOrBlank()) {
            val (account, provider) = getAccountAndProvider(email.accountEmail) ?: return null
            val downloaded = runCatching {
                provider.downloadAttachment(
                    account = account,
                    messageId = email.id,
                    folderId = email.folder,
                    attachment = attachment
                )
            }.getOrNull()

            if (downloaded != null && !downloaded.content.isNullOrBlank()) {
                resolved = downloaded
                val updatedAttachments = email.attachments.map { existing ->
                    if (existing.id == attachment.id && existing.name == attachment.name) {
                        downloaded
                    } else {
                        existing
                    }
                }
                emailDao.insertEmail(
                    email.copy(
                        hasAttachments = updatedAttachments.isNotEmpty(),
                        attachments = updatedAttachments
                    ).toEntity()
                )
            }
        }

        return saveAttachment(resolved)
    }

    suspend fun searchEmails(accountEmail: String, query: String, limit: Int = 50): List<Email> {
        return emailDao.searchEmails(accountEmail, query, limit).map { it.toDomain() }
    }

    suspend fun searchRemoteEmails(accountEmail: String, folder: String, query: String): List<Email> {
        return try {
            val (account, provider) = getAccountAndProvider(accountEmail) ?: return emptyList()
            val result = provider.getMessages(account = account, folderId = folder, limit = 50, query = query)
            if (result.emails.isNotEmpty()) {
                saveEmails(result.emails)
            }
            result.emails
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    suspend fun hydrateConversationDetails(emails: List<Email>): List<Email> {
        if (emails.isEmpty()) return emails
        val accountEmail = emails.first().accountEmail
        val (account, provider) = getAccountAndProvider(accountEmail) ?: return emails

        val hydrated = emails.map { email ->
            val hasUnresolvedCid = email.html?.contains("cid:", ignoreCase = true) == true
            val needsBody = (email.text.isNullOrBlank() && email.html.isNullOrBlank()) || hasUnresolvedCid
            val needsAttachments = email.hasAttachments && email.attachments.isEmpty()
            if (!needsBody && !needsAttachments) return@map email
            val detailed = try {
                provider.getMessageDetail(account, email.id, email.folder)
            } catch (e: Exception) {
                Log.w(TAG, "hydrateConversationDetails failed for message=${email.id}", e)
                null
            }

            if (detailed != null) {
                emailDao.insertEmail(detailed.toEntity())
                detailed
            } else {
                email
            }
        }

        return hydrated.sortedBy { it.date.time }
    }

    suspend fun getConversationEmails(seed: Email, fallbackScanLimit: Int = 1000): List<Email> {
        if (seed.threadId.isNotBlank()) {
            val threaded = emailDao.getEmailsByThread(seed.accountEmail, seed.threadId).map { it.toDomain() }
            if (threaded.isNotEmpty()) return threaded
        }

        val allEmails = emailDao
            .getAllEmails(seed.accountEmail, fallbackScanLimit)
            .map { it.toDomain() }

        // Header-based fallback (Message-ID / In-Reply-To / References)
        val headerRootId = buildHeaderThreadRootId(seed)
        if (headerRootId != null) {
            val byHeaders = allEmails
                .filter { buildHeaderThreadRootId(it) == headerRootId }
                .sortedBy { it.date.time }
            if (byHeaders.isNotEmpty()) return byHeaders
        }

        // Final fallback for older records without usable headers.
        val targetSubjectKey = normalizeSubject(seed.subject)
        return allEmails
            .filter { normalizeSubject(it.subject) == targetSubjectKey }
            .sortedBy { it.date.time }
    }

    suspend fun getMaxUid(accountEmail: String, folder: String): Int {
        return emailDao.getMaxUid(accountEmail, folder) ?: 0
    }

    suspend fun deleteAllForAccount(accountEmail: String) {
        emailDao.deleteAllForAccount(accountEmail)
    }

    suspend fun syncFolder(
        account: EmailAccount,
        folder: String,
        limit: Int = 100,
        pageToken: String? = null,
        fetchAllPages: Boolean = false,
        allowDelta: Boolean = true,
        targetVisibleLimit: Int? = null
    ): FetchResult {
        val syncAccount = ensureAvatarForSync(account)
        val provider = mailProviderFactory.getProvider(syncAccount)
        val folderKey = folder.lowercase(Locale.ROOT)
        val syncState = accountRepository.getSyncState(syncAccount.email, folderKey)
        val currentSyncToken = syncState?.syncToken
        val deltaEligible = allowDelta && !fetchAllPages && pageToken.isNullOrBlank()
        val effectiveVisibleLimit = targetVisibleLimit?.coerceAtLeast(limit)

        Log.i(
            TAG,
            "syncFolder start: account=${syncAccount.email}, type=${syncAccount.type}, folder=$folder, limit=$limit, targetVisibleLimit=$effectiveVisibleLimit, pageTokenPresent=${!pageToken.isNullOrBlank()}, fetchAllPages=$fetchAllPages, allowDelta=$allowDelta, deltaEligible=$deltaEligible, hasSyncToken=${!currentSyncToken.isNullOrBlank()}"
        )
        return try {
            val result = if (
                deltaEligible &&
                !currentSyncToken.isNullOrBlank()
            ) {
                val deltaResult = try {
                    provider.getDeltaMessages(
                        account = syncAccount,
                        folderId = folder,
                        syncToken = currentSyncToken,
                        limit = limit
                    )
                } catch (deltaError: Exception) {
                    Log.w(
                        TAG,
                        "syncFolder delta failed, falling back to full fetch: account=${syncAccount.email}, folder=$folder",
                        deltaError
                    )
                    null
                }
                if (deltaResult != null) {
                    Log.i(
                        TAG,
                        "syncFolder delta success: account=${syncAccount.email}, folder=$folder, changed=${deltaResult.emails.size}, removed=${deltaResult.removedEmailIds.size}"
                    )
                    deltaResult
                } else if (effectiveVisibleLimit != null) {
                    fetchFolderWindow(
                        provider = provider,
                        account = syncAccount,
                        folder = folder,
                        pageSize = limit,
                        targetVisibleLimit = effectiveVisibleLimit
                    )
                } else {
                    provider.getMessages(
                        account = syncAccount,
                        folderId = folder,
                        limit = limit,
                        pageToken = pageToken
                    )
                }
            } else if (fetchAllPages) {
                fetchFolderWithPagination(provider, syncAccount, folder, limit, initialPageToken = pageToken)
            } else if (effectiveVisibleLimit != null && pageToken.isNullOrBlank()) {
                fetchFolderWindow(
                    provider = provider,
                    account = syncAccount,
                    folder = folder,
                    pageSize = limit,
                    targetVisibleLimit = effectiveVisibleLimit
                )
            } else {
                provider.getMessages(
                    account = syncAccount,
                    folderId = folder,
                    limit = limit,
                    pageToken = pageToken
                )
            }
            val finalResult = if (
                deltaEligible &&
                result.syncToken.isNullOrBlank()
            ) {
                val bootstrapDelta = runCatching {
                    provider.getDeltaMessages(
                        account = syncAccount,
                        folderId = folder,
                        syncToken = null,
                        limit = 1
                    )
                }.getOrNull()

                if (!bootstrapDelta?.syncToken.isNullOrBlank()) {
                    result.copy(syncToken = bootstrapDelta.syncToken)
                } else {
                    result
                }
            } else {
                result
            }

            Log.i(
                TAG,
                "syncFolder success: account=${syncAccount.email}, folder=$folder, emails=${finalResult.emails.size}, total=${finalResult.totalCount}, hasMore=${finalResult.hasMore}, hasSyncToken=${!finalResult.syncToken.isNullOrBlank()}"
            )
            finalResult
        } catch (e: Exception) {
            Log.e(TAG, "syncFolder initial failure: account=${syncAccount.email}, folder=$folder", e)
            if (isAuthFailure(e)) {
                val refreshed = refreshOAuthToken(syncAccount)
                if (refreshed != null) {
                    Log.i(TAG, "syncFolder retrying after token refresh: account=${syncAccount.email}, folder=$folder")
                    if (
                        deltaEligible &&
                        !currentSyncToken.isNullOrBlank()
                    ) {
                        val deltaResult = try {
                            provider.getDeltaMessages(
                                account = refreshed,
                                folderId = folder,
                                syncToken = currentSyncToken,
                                limit = limit
                            )
                        } catch (deltaError: Exception) {
                            Log.w(
                                TAG,
                                "syncFolder delta failed after refresh, falling back: account=${syncAccount.email}, folder=$folder",
                                deltaError
                            )
                            null
                        }

                        when {
                            deltaResult != null -> deltaResult
                            effectiveVisibleLimit != null -> fetchFolderWindow(
                                provider = provider,
                                account = refreshed,
                                folder = folder,
                                pageSize = limit,
                                targetVisibleLimit = effectiveVisibleLimit
                            )
                            else -> provider.getMessages(
                                account = refreshed,
                                folderId = folder,
                                limit = limit,
                                pageToken = pageToken
                            )
                        }
                    } else if (fetchAllPages) {
                        fetchFolderWithPagination(provider, refreshed, folder, limit, initialPageToken = pageToken)
                    } else if (effectiveVisibleLimit != null && pageToken.isNullOrBlank()) {
                        fetchFolderWindow(
                            provider = provider,
                            account = refreshed,
                            folder = folder,
                            pageSize = limit,
                            targetVisibleLimit = effectiveVisibleLimit
                        )
                    } else {
                        provider.getMessages(
                            account = refreshed,
                            folderId = folder,
                            limit = limit,
                            pageToken = pageToken
                        )
                    }
                } else {
                    Log.e(TAG, "syncFolder refresh failed: account=${syncAccount.email}, folder=$folder")
                    throw e
                }
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchFolderWindow(
        provider: com.zarf.mail.data.provider.MailProvider,
        account: EmailAccount,
        folder: String,
        pageSize: Int,
        targetVisibleLimit: Int
    ): FetchResult {
        val safePageSize = pageSize.coerceAtLeast(10)
        val safeVisibleLimit = targetVisibleLimit.coerceAtLeast(safePageSize)
        val maxPages = 50
        val maxEmailsPerSync = 5000
        var pageToken: String? = null
        var page = 0
        var hasMore = false
        var totalCount = 0
        var lastUid = 0
        val allEmails = mutableListOf<Email>()
        val removedIds = mutableSetOf<String>()
        var latestSyncToken: String? = null
        var latestUidValidity: Long? = null
        var latestHighestModSeq: Long? = null
        var displayGroupCount = 0

        do {
            Log.d(
                TAG,
                "fetchFolderWindow page request: account=${account.email}, folder=$folder, page=${page + 1}, targetVisibleLimit=$safeVisibleLimit"
            )
            val result = provider.getMessages(
                account = account,
                folderId = folder,
                limit = safePageSize,
                pageToken = pageToken
            )

            allEmails += result.emails
            removedIds += result.removedEmailIds
            totalCount = maxOf(totalCount, result.totalCount)
            lastUid = maxOf(lastUid, result.lastUid)
            hasMore = result.hasMore
            pageToken = result.nextPageToken
            if (!result.syncToken.isNullOrBlank()) {
                latestSyncToken = result.syncToken
            }
            if (result.uidValidity != null) {
                latestUidValidity = result.uidValidity
            }
            if (result.highestModSeq != null) {
                latestHighestModSeq = result.highestModSeq
            }
            page++

            displayGroupCount = countDisplayGroups(allEmails)

            Log.d(
                TAG,
                "fetchFolderWindow page result: account=${account.email}, folder=$folder, page=$page, received=${result.emails.size}, displayGroups=$displayGroupCount, hasMore=$hasMore"
            )
        } while (
            hasMore &&
            !pageToken.isNullOrBlank() &&
            page < maxPages &&
            allEmails.size < maxEmailsPerSync &&
            displayGroupCount < safeVisibleLimit
        )

        val deduped = allEmails
            .distinctBy { it.id }
            .sortedByDescending { it.date.time }

        val effectiveHasMore = hasMore && !pageToken.isNullOrBlank()
        val resolvedTotalCount = when {
            totalCount > 0 -> maxOf(totalCount, deduped.size)
            effectiveHasMore -> deduped.size + 1
            else -> deduped.size
        }

        return FetchResult(
            emails = deduped,
            totalCount = resolvedTotalCount,
            lastUid = lastUid,
            hasMore = effectiveHasMore,
            nextPageToken = pageToken,
            syncToken = latestSyncToken,
            uidValidity = latestUidValidity,
            highestModSeq = latestHighestModSeq,
            removedEmailIds = removedIds.toList()
        )
    }

    private fun countDisplayGroups(emails: List<Email>): Int {
        return emails
            .asSequence()
            .distinctBy { it.id }
            .map(::buildDisplayThreadKey)
            .distinct()
            .count()
    }

    private fun buildDisplayThreadKey(email: Email): String {
        if (email.threadId.isNotBlank()) return "tid:${email.threadId}"
        buildHeaderThreadRootId(email)?.let { return "hdr:$it" }
        return "sub:${normalizeSubject(email.subject)}"
    }

    private suspend fun fetchFolderWithPagination(
        provider: com.zarf.mail.data.provider.MailProvider,
        account: EmailAccount,
        folder: String,
        pageSize: Int,
        initialPageToken: String? = null
    ): FetchResult {
        val maxPages = 50
        val maxEmailsPerSync = 5000
        var pageToken: String? = initialPageToken
        var page = 0
        var hasMore = false
        var totalCount = 0
        var lastUid = 0
        val allEmails = mutableListOf<Email>()
        val removedIds = mutableSetOf<String>()
        var latestSyncToken: String? = null

        do {
            Log.d(
                TAG,
                "fetchFolder page request: account=${account.email}, folder=$folder, page=${page + 1}, tokenPresent=${!pageToken.isNullOrBlank()}"
            )
            val result = provider.getMessages(
                account = account,
                folderId = folder,
                limit = pageSize,
                pageToken = pageToken
            )

            allEmails += result.emails
            removedIds += result.removedEmailIds
            totalCount = maxOf(totalCount, result.totalCount, allEmails.size)
            lastUid = maxOf(lastUid, result.lastUid)
            hasMore = result.hasMore
            pageToken = result.nextPageToken
            if (!result.syncToken.isNullOrBlank()) {
                latestSyncToken = result.syncToken
            }
            page++
            Log.d(
                TAG,
                "fetchFolder page result: account=${account.email}, folder=$folder, page=$page, received=${result.emails.size}, totalSoFar=${allEmails.size}, hasMore=$hasMore"
            )
        } while (
            hasMore &&
            !pageToken.isNullOrBlank() &&
            page < maxPages &&
            allEmails.size < maxEmailsPerSync
        )

        val deduped = allEmails
            .distinctBy { it.id }
            .sortedByDescending { it.date.time }

        return FetchResult(
            emails = deduped,
            totalCount = totalCount,
            lastUid = lastUid,
            hasMore = hasMore && !pageToken.isNullOrBlank(),
            nextPageToken = pageToken,
            syncToken = latestSyncToken,
            removedEmailIds = removedIds.toList()
        )
    }

    suspend fun sendEmail(account: EmailAccount, outgoingMail: OutgoingMail) {
        withContext(Dispatchers.IO) {
            val provider = mailProviderFactory.getProvider(account)
            try {
                provider.sendEmail(account, outgoingMail)
            } catch (e: Exception) {
                if (isAuthFailure(e)) {
                    val refreshed = refreshOAuthToken(account)
                    if (refreshed != null) {
                        provider.sendEmail(refreshed, outgoingMail)
                    } else {
                        throw e
                    }
                } else {
                    throw e
                }
            }
        }
    }

    private suspend fun ensureAvatarForSync(account: EmailAccount): EmailAccount {
        if (!supportsAvatarBackfill(account.type)) return account
        if (!shouldBackfillAvatar(account)) {
            return account
        }
        if (!avatarBackfillAttemptedIds.add(account.id)) return account

        Log.i(TAG, "Avatar backfill start: account=${account.email}, type=${account.type}")

        val accessToken = account.accessToken
        if (accessToken.isNullOrBlank()) {
            Log.i(TAG, "Skipping avatar backfill (no access token): account=${account.email}")
            return account
        }

        return try {
            val avatarData = when {
                isMicrosoftAccountType(account.type) -> microsoftAuthManager.fetchProfilePhoto(accessToken)
                isGoogleAccountType(account.type) -> googleAuthManager.fetchProfilePhoto(accessToken)
                else -> null
            }
            if (avatarData.isNullOrBlank()) {
                Log.i(TAG, "Avatar backfill returned empty: account=${account.email}")
                account
            } else {
                val updated = account.copy(avatar = avatarData)
                accountRepository.updateAccount(updated)
                Log.i(TAG, "Avatar backfilled: account=${account.email}")
                updated
            }
        } catch (e: Exception) {
            Log.w(TAG, "Avatar backfill failed: account=${account.email}", e)
            account
        }
    }

    private suspend fun refreshOAuthToken(account: EmailAccount): EmailAccount? {
        val refreshToken = account.refreshToken ?: return null
        val type = account.type.lowercase()

        return try {
            val (newAccessToken, _) = when (type) {
                "google", "gmail" -> googleAuthManager.refreshToken(refreshToken)
                "microsoft", "office365", "outlook", "hotmail", "live" ->
                    microsoftAuthManager.refreshToken(refreshToken)
                else -> return null
            }
            val updated = account.copy(accessToken = newAccessToken)
            accountRepository.updateAccount(updated)
            Log.i(TAG, "OAuth token refreshed: account=${account.email}, type=$type")
            updated
        } catch (e: Exception) {
            Log.e(TAG, "OAuth token refresh failed: account=${account.email}, type=$type", e)
            null
        }
    }

    private fun supportsAvatarBackfill(type: String): Boolean {
        return isMicrosoftAccountType(type) || isGoogleAccountType(type)
    }

    private fun shouldBackfillAvatar(account: EmailAccount): Boolean {
        val avatar = account.avatar?.trim()
        if (avatar.isNullOrBlank()) return true
        if (avatar.equals("null", ignoreCase = true)) return true
        if (isGoogleAccountType(account.type) && !avatar.startsWith("data:", ignoreCase = true)) {
            return true
        }
        return false
    }

    private fun isMicrosoftAccountType(type: String): Boolean {
        return when (type.lowercase(Locale.ROOT)) {
            "microsoft", "office365", "outlook", "hotmail", "live" -> true
            else -> false
        }
    }

    private fun isGoogleAccountType(type: String): Boolean {
        return when (type.lowercase(Locale.ROOT)) {
            "google", "gmail" -> true
            else -> false
        }
    }

    private fun isAuthFailure(error: Throwable): Boolean {
        val message = error.message?.lowercase() ?: return false
        return message.contains("authentication") ||
            message.contains("authenticate") ||
            message.contains("sasl") ||
            message.contains("unauthorized")
    }

    // --- Mappers ---

    private fun EmailEntity.toDomain(): Email {
        return Email(
            id = id,
            uid = uid,
            subject = subject,
            messageId = messageId,
            inReplyTo = inReplyTo,
            referencesHeader = referencesHeader,
            threadId = threadId,
            from = EmailAddress(fromName, fromEmail),
            to = parseToList(toJson),
            date = Date(date),
            text = text,
            html = html,
            folder = folder,
            read = read,
            starred = starred,
            hasAttachments = hasAttachments,
            attachments = parseAttachments(attachmentsJson),
            accountEmail = accountEmail
        )
    }

    private fun Email.toEntity(): EmailEntity {
        return EmailEntity(
            id = id,
            uid = uid,
            subject = subject,
            messageId = messageId,
            inReplyTo = inReplyTo,
            referencesHeader = referencesHeader,
            threadId = threadId,
            fromName = from.name,
            fromEmail = from.email,
            toJson = toListToJson(to),
            date = date.time,
            text = text,
            html = html,
            folder = folder.lowercase(Locale.ROOT),
            read = read,
            starred = starred,
            hasAttachments = hasAttachments,
            attachmentsJson = attachmentsToJson(attachments),
            accountEmail = accountEmail,
            syncedAt = System.currentTimeMillis()
        )
    }

    private fun parseToList(json: String): List<EmailAddress> {
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                EmailAddress(
                    name = obj.optString("name", ""),
                    email = obj.optString("email", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun toListToJson(list: List<EmailAddress>): String {
        val arr = JSONArray()
        list.forEach { addr ->
            arr.put(JSONObject().apply {
                put("name", addr.name)
                put("email", addr.email)
            })
        }
        return arr.toString()
    }

    private fun parseAttachments(json: String): List<Attachment> {
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val content = if (obj.has("content") && !obj.isNull("content")) {
                    obj.optString("content")
                } else {
                    null
                }
                Attachment(
                    id = obj.optString("id", ""),
                    name = obj.optString("name", "unnamed"),
                    type = obj.optString("type", "application/octet-stream"),
                    size = obj.optString("size", "Unknown"),
                    content = content
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun attachmentsToJson(list: List<Attachment>): String {
        val arr = JSONArray()
        list.forEach { att ->
            arr.put(JSONObject().apply {
                put("id", att.id)
                put("name", att.name)
                put("type", att.type)
                put("size", att.size)
            })
        }
        return arr.toString()
    }

    private fun normalizeSubject(subject: String): String {
        val withoutPrefixes = SUBJECT_PREFIX_REGEX.replace(subject.trim(), "")
        val normalizedSpaces = withoutPrefixes.replace(WHITESPACE_REGEX, " ").trim()
        if (normalizedSpaces.isBlank()) return "(konu yok)"
        return normalizedSpaces.lowercase(Locale.ROOT)
    }

    private fun buildHeaderThreadRootId(email: Email): String? {
        val references = parseMessageIds(email.referencesHeader)
        if (references.isNotEmpty()) return references.first()
        normalizeMessageId(email.inReplyTo)?.let { return it }
        return normalizeMessageId(email.messageId)
    }

    private fun parseMessageIds(header: String?): List<String> {
        if (header.isNullOrBlank()) return emptyList()
        val angleBracketMatches = MESSAGE_ID_REGEX
            .findAll(header)
            .mapNotNull { normalizeMessageId(it.value) }
            .toList()
        if (angleBracketMatches.isNotEmpty()) return angleBracketMatches

        return header
            .split(" ", "\t", "\n", ",")
            .mapNotNull { normalizeMessageId(it) }
    }

    private fun normalizeMessageId(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val trimmed = value.trim().removePrefix("<").removeSuffix(">").trim()
        if (trimmed.isBlank()) return null
        return trimmed.lowercase(Locale.ROOT)
    }

    suspend fun replyToEmail(originalEmailId: String, text: String) {
        val originalEmail = getEmailById(originalEmailId) ?: return
        val account = accountRepository.getAccountByEmail(originalEmail.accountEmail) ?: return

        // Construct reply subject
        val subject = if (originalEmail.subject.startsWith("Re:", ignoreCase = true) ||
            originalEmail.subject.startsWith("Ynt:", ignoreCase = true)
        ) {
            originalEmail.subject
        } else {
            "Re: ${originalEmail.subject}"
        }

        // Construct References header
        // Current References + original Message-ID
        val originalMessageId = originalEmail.messageId
        val references = if (originalEmail.referencesHeader.isNullOrBlank()) {
            originalMessageId ?: ""
        } else {
            "${originalEmail.referencesHeader} ${originalMessageId ?: ""}".trim()
        }

        val outgoing = OutgoingMail(
            to = listOf(originalEmail.from.email),
            subject = subject,
            bodyText = text,
            bodyHtml = null,
            attachments = emptyList(),
            inReplyTo = originalMessageId,
            references = references.takeIf { it.isNotBlank() }
        )

        sendEmail(account, outgoing)
    }

    companion object {
        private const val TAG = "EmailRepositorySync"
        private val SUBJECT_PREFIX_REGEX =
            Regex("""^\s*((re|fw|fwd|aw|sv)\s*:\s*)+""", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val MESSAGE_ID_REGEX = Regex("""<[^>\s]+>""")
    }
}
