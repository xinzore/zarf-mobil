package com.zarf.mail.ui.screens.emaillist

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.zarf.mail.R
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.data.repository.EmailRepository
import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.ui.model.SwipeActionType
import com.zarf.mail.ui.model.SwipePrefsKeys
import com.zarf.mail.ui.components.toast.ToastManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.qualifiers.ApplicationContext

data class EmailListUiState(
    val emails: List<Email> = emptyList(),
    val selectedConversation: List<Email> = emptyList(),
    val selectedConversationThreadKey: String = "",
    val isConversationLoading: Boolean = false,
    val currentAccount: EmailAccount? = null,
    val accounts: List<EmailAccount> = emptyList(),
    val currentFolder: String = "inbox",
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val unreadCount: Int = 0,
    val error: String? = null,
    val selectedEmailIds: Set<String> = emptySet(),
    val visibleEmailLimit: Int = 100,
    val nextPageToken: String? = null,
    val hasMoreRemote: Boolean = false,
    val localEmailCount: Int = 0,
    val loadedRawEmailCount: Int = 0,
    val estimatedRemoteTotalCount: Int = 0,
    val isLoadingMore: Boolean = false,
    val swipeEnabled: Boolean = false,
    val leftSwipeAction: SwipeActionType = SwipeActionType.ARCHIVE,
    val rightSwipeAction: SwipeActionType = SwipeActionType.TOGGLE_READ
) {
    val isSelectionMode: Boolean get() = selectedEmailIds.isNotEmpty()
    val selectedCount: Int get() = selectedEmailIds.size
    val hasMoreLocal: Boolean get() = localEmailCount > loadedRawEmailCount
    val hasRemotePaginationToken: Boolean get() = !nextPageToken.isNullOrBlank()
    val hasPotentialRemoteGap: Boolean get() = estimatedRemoteTotalCount > localEmailCount
    val canLoadMore: Boolean get() = hasMoreLocal || hasMoreRemote || hasRemotePaginationToken
}

@HiltViewModel
class EmailListViewModel @Inject constructor(
    private val emailRepository: EmailRepository,
    private val accountRepository: AccountRepository,
    private val toastManager: ToastManager,
    @ApplicationContext context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(EmailListUiState())
    val uiState: StateFlow<EmailListUiState> = _uiState.asStateFlow()
    private val _events = MutableSharedFlow<EmailListEvent>()
    val events = _events.asSharedFlow()
    private val prefs: SharedPreferences =
        context.getSharedPreferences("zarf_settings", Context.MODE_PRIVATE)
    private val appContext = context
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (
            key == SwipePrefsKeys.SWIPE_ENABLED ||
            key == SwipePrefsKeys.SWIPE_LEFT_ACTION ||
            key == SwipePrefsKeys.SWIPE_RIGHT_ACTION
        ) {
            loadSwipeSettings()
        }
    }

    init {
        loadData()
        observeActiveAccount()
        loadSwipeSettings()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun observeActiveAccount() {
        viewModelScope.launch {
            accountRepository.observeActiveAccount().collect { account ->
                val folder = _uiState.value.currentFolder
                val syncInfo = account?.let {
                    accountRepository.getSyncState(it.email, folder.lowercase(Locale.ROOT))
                }
                val visibleLimit = syncInfo?.visibleLimit?.coerceAtLeast(PAGE_SIZE) ?: PAGE_SIZE
                _uiState.update { state ->
                    state.copy(
                        currentAccount = account,
                        visibleEmailLimit = visibleLimit,
                        nextPageToken = null,
                        hasMoreRemote = syncInfo?.hasMoreMessages ?: false,
                        localEmailCount = 0,
                        loadedRawEmailCount = 0,
                        estimatedRemoteTotalCount = syncInfo?.totalCount ?: 0,
                        isLoadingMore = false
                    )
                }
                if (account != null) {
                    loadEmails(account.email, folder, visibleLimit)
                    maybeAutoSync(account.email, folder)
                }
            }
        }
        viewModelScope.launch {
            accountRepository.observeAccounts().collect { accounts ->
                _uiState.update { it.copy(accounts = accounts) }
            }
        }
    }

    private fun loadData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val account = accountRepository.getActiveAccount()
            if (account != null) {
                val syncInfo = accountRepository.getSyncState(account.email, "inbox")
                val visibleLimit = syncInfo?.visibleLimit?.coerceAtLeast(PAGE_SIZE) ?: PAGE_SIZE
                loadEmails(account.email, "inbox", visibleLimit)
            }
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private suspend fun loadEmails(accountEmail: String, folder: String, limit: Int = _uiState.value.visibleEmailLimit) {
        val loadResult = if (folder == "starred") {
            LocalEmailLoadResult(
                emails = emailRepository.getStarredEmails(accountEmail, limit = limit),
                rawCount = minOf(limit, emailRepository.getLocalFolderCount(accountEmail, folder))
            )
        } else {
            loadThreadedEmailsForDisplay(
                accountEmail = accountEmail,
                folder = folder,
                desiredVisibleLimit = limit
            )
        }
        val grouped = if (folder == "starred") {
            loadResult.emails
        } else {
            groupEmailsByThread(loadResult.emails).take(limit)
        }
        val emails = if (folder.equals("sent", ignoreCase = true)) {
            enrichSentListAvatarSenders(accountEmail, grouped)
        } else {
            grouped
        }
        _uiState.update {
            it.copy(
                emails = emails,
                error = null,
                visibleEmailLimit = limit,
                loadedRawEmailCount = loadResult.rawCount
            )
        }
        updateFolderCounters(accountEmail, folder)
    }

    private suspend fun loadThreadedEmailsForDisplay(
        accountEmail: String,
        folder: String,
        desiredVisibleLimit: Int
    ): LocalEmailLoadResult {
        val pageSize = PAGE_SIZE
        var offset = 0
        val collected = mutableListOf<Email>()

        while (true) {
            val batch = emailRepository.getEmails(
                accountEmail = accountEmail,
                folder = folder,
                limit = pageSize,
                offset = offset
            )
            if (batch.isEmpty()) break

            collected += batch
            offset += batch.size

            val visibleCount = countDisplayThreads(collected)
            if (visibleCount >= desiredVisibleLimit || batch.size < pageSize) {
                break
            }
        }

        return LocalEmailLoadResult(
            emails = collected,
            rawCount = collected.size
        )
    }

    fun setFolder(folder: String) {
        viewModelScope.launch {
            val account = _uiState.value.currentAccount ?: return@launch
            val syncInfo = accountRepository.getSyncState(account.email, folder.lowercase(Locale.ROOT))
            val visibleLimit = syncInfo?.visibleLimit?.coerceAtLeast(PAGE_SIZE) ?: PAGE_SIZE
            _uiState.update {
                it.copy(
                    currentFolder = folder,
                    selectedConversation = emptyList(),
                    selectedConversationThreadKey = "",
                    isConversationLoading = false,
                    visibleEmailLimit = visibleLimit,
                    nextPageToken = null,
                    hasMoreRemote = syncInfo?.hasMoreMessages ?: false,
                    localEmailCount = 0,
                    loadedRawEmailCount = 0,
                    estimatedRemoteTotalCount = syncInfo?.totalCount ?: 0,
                    isLoadingMore = false
                )
            }
            loadEmails(account.email, folder, visibleLimit)
            maybeAutoSync(account.email, folder)
        }
    }

    fun switchAccount(accountId: String) {
        viewModelScope.launch {
            accountRepository.setActiveAccount(accountId)
            closeConversation()
        }
    }

    fun syncEmails(
        resetPagination: Boolean = true,
        reportErrorToUser: Boolean = true,
        limit: Int = PAGE_SIZE
    ) {
        viewModelScope.launch {
            if (_uiState.value.isSyncing) return@launch
            val account = _uiState.value.currentAccount ?: return@launch
            val currentFolder = _uiState.value.currentFolder
            val requestToken = if (resetPagination) null else _uiState.value.nextPageToken
            val targetLimit = _uiState.value.visibleEmailLimit.coerceAtLeast(PAGE_SIZE)
            val syncLimit = limit.coerceAtLeast(10).coerceAtMost(PAGE_SIZE)

            _uiState.update {
                it.copy(
                    isSyncing = true,
                    isLoadingMore = !resetPagination,
                    visibleEmailLimit = targetLimit,
                    nextPageToken = it.nextPageToken
                )
            }
            try {
                Log.i(
                    TAG,
                    "syncEmails started: account=${account.email}, folder=$currentFolder, reset=$resetPagination, tokenPresent=${!requestToken.isNullOrBlank()}"
                )
                val result = emailRepository.syncFolder(
                    account = account,
                    folder = currentFolder,
                    limit = syncLimit,
                    pageToken = requestToken,
                    fetchAllPages = false,
                    targetVisibleLimit = if (requestToken.isNullOrBlank() && targetLimit <= PAGE_SIZE) {
                        targetLimit
                    } else {
                        null
                    }
                )
                emailRepository.applySyncResult(result)
                accountRepository.updateSyncState(
                    account.email,
                    currentFolder.lowercase(),
                    result.lastUid,
                    if (result.isDeltaSync) -1 else result.totalCount,
                    result.syncToken,
                    result.uidValidity,
                    result.highestModSeq,
                    visibleLimit = targetLimit,
                    hasMoreMessages = if (result.isDeltaSync) {
                        null
                    } else {
                        result.hasMore || !result.nextPageToken.isNullOrBlank()
                    }
                )

                if (!result.isDeltaSync) {
                    _uiState.update {
                        it.copy(
                            hasMoreRemote = result.hasMore || !result.nextPageToken.isNullOrBlank(),
                            nextPageToken = result.nextPageToken,
                            estimatedRemoteTotalCount = result.totalCount.takeIf { total -> total > 0 }
                                ?: it.estimatedRemoteTotalCount
                        )
                    }
                }
                loadEmails(account.email, currentFolder, targetLimit)
                Log.i(
                    TAG,
                    "syncEmails success: account=${account.email}, folder=$currentFolder, emails=${result.emails.size}, total=${result.totalCount}, hasMore=${result.hasMore}, nextTokenPresent=${!result.nextPageToken.isNullOrBlank()}"
                )
            } catch (e: Exception) {
                val errorMsg = "Senkronizasyon hatası: ${buildSyncErrorMessage(e)}"
                Log.e(TAG, "syncEmails failed: account=${account.email}, folder=${_uiState.value.currentFolder}", e)
                if (reportErrorToUser) {
                    _uiState.update { it.copy(error = errorMsg) }
                    toastManager.showError(errorMsg)
                }
            } finally {
                _uiState.update { it.copy(isSyncing = false, isLoadingMore = false) }
            }
        }
    }

    fun loadMoreEmails() {
        viewModelScope.launch {
            val state = _uiState.value
            val account = state.currentAccount ?: return@launch
            if (state.isLoadingMore || state.isSyncing || state.isSearchActive) return@launch

            val currentFolder = state.currentFolder
            val localCount = emailRepository.getLocalFolderCount(account.email, currentFolder)
            val newLimit = state.visibleEmailLimit + PAGE_SIZE
            val canFetchRemoteByState =
                state.hasMoreRemote || state.hasRemotePaginationToken || state.hasPotentialRemoteGap
            var shouldFetchRemote = canFetchRemoteByState

            if (localCount > state.loadedRawEmailCount) {
                _uiState.update { it.copy(isLoadingMore = true) }
                accountRepository.updateFolderPaginationState(
                    accountEmail = account.email,
                    folderName = currentFolder.lowercase(Locale.ROOT),
                    visibleLimit = newLimit,
                    hasMoreMessages = state.hasMoreRemote
                )
                loadEmails(account.email, currentFolder, newLimit)

                val afterLocalLoad = _uiState.value
                val localExhausted = afterLocalLoad.loadedRawEmailCount >= localCount
                val reachedVisibleTarget = afterLocalLoad.emails.size >= newLimit
                shouldFetchRemote = canFetchRemoteByState && localExhausted && !reachedVisibleTarget

                if (!shouldFetchRemote) {
                    _uiState.update { it.copy(isLoadingMore = false) }
                    return@launch
                }
            }

            if (!shouldFetchRemote) return@launch

            _uiState.update { it.copy(isLoadingMore = true) }
            try {
                val baselineLocalCount = emailRepository.getLocalFolderCount(account.email, currentFolder)
                val requestToken = state.nextPageToken?.takeIf { it.isNotBlank() }
                var result = emailRepository.syncFolder(
                    account = account,
                    folder = currentFolder,
                    limit = PAGE_SIZE,
                    pageToken = requestToken,
                    fetchAllPages = false,
                    allowDelta = false,
                    targetVisibleLimit = null
                )
                emailRepository.applySyncResult(result)

                val afterFirstFetchCount = emailRepository.getLocalFolderCount(account.email, currentFolder)
                if (
                    requestToken.isNullOrBlank() &&
                    afterFirstFetchCount <= baselineLocalCount &&
                    !result.nextPageToken.isNullOrBlank()
                ) {
                    Log.i(
                        TAG,
                        "loadMoreEmails retrying with continuation token after duplicate first page: account=${account.email}, folder=$currentFolder"
                    )
                    val secondPage = emailRepository.syncFolder(
                        account = account,
                        folder = currentFolder,
                        limit = PAGE_SIZE,
                        pageToken = result.nextPageToken,
                        fetchAllPages = false,
                        allowDelta = false,
                        targetVisibleLimit = null
                    )
                    emailRepository.applySyncResult(secondPage)
                    result = secondPage
                }

                val hasRemoteContinuation = result.hasMore || !result.nextPageToken.isNullOrBlank()
                accountRepository.updateSyncState(
                    account.email,
                    currentFolder.lowercase(),
                    result.lastUid,
                    result.totalCount,
                    result.syncToken,
                    result.uidValidity,
                    result.highestModSeq,
                    visibleLimit = newLimit,
                    hasMoreMessages = hasRemoteContinuation
                )
                _uiState.update {
                    it.copy(
                        visibleEmailLimit = newLimit,
                        hasMoreRemote = hasRemoteContinuation,
                        nextPageToken = result.nextPageToken,
                        estimatedRemoteTotalCount = result.totalCount.takeIf { total -> total > 0 }
                            ?: it.estimatedRemoteTotalCount
                    )
                }
                loadEmails(account.email, currentFolder, newLimit)
            } catch (e: Exception) {
                val errorMsg = "Daha fazla e-posta yüklenemedi: ${buildSyncErrorMessage(e)}"
                Log.e(TAG, "loadMoreEmails failed: account=${account.email}, folder=$currentFolder", e)
                _uiState.update { it.copy(error = errorMsg) }
                toastManager.showError(errorMsg)
            } finally {
                _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }


    fun toggleStar(emailId: String) {
        viewModelScope.launch {
            val email = _uiState.value.emails.find { it.id == emailId } ?: return@launch
            emailRepository.setStarred(emailId, !email.starred)
            // Update local state immediately
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.map {
                        if (it.id == emailId) it.copy(starred = !it.starred) else it
                    }
                )
            }
        }
    }

    fun markAsRead(emailId: String) {
        viewModelScope.launch {
            emailRepository.setRead(emailId, true)
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.map {
                        if (it.id == emailId) it.copy(read = true) else it
                    }
                )
            }
        }
    }

    fun markThreadAsRead(email: Email) {
        viewModelScope.launch {
            if (email.threadId.isNotBlank()) {
                emailRepository.setReadByThread(email.accountEmail, email.threadId, true)
                val clickedKey = buildThreadKey(email)
                _uiState.update { state ->
                    state.copy(
                        emails = state.emails.map {
                            if (buildThreadKey(it) == clickedKey) it.copy(read = true) else it
                        }
                    )
                }
            } else {
                markAsRead(email.id)
            }
        }
    }

    fun openConversation(email: Email) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isConversationLoading = true,
                    selectedConversation = emptyList(),
                    selectedConversationThreadKey = buildThreadKey(email)
                )
            }
            try {
                val seed = emailRepository.getEmailById(email.id) ?: email
                val threadKey = buildThreadKey(seed)

                if (seed.threadId.isNotBlank()) {
                    emailRepository.setReadByThread(seed.accountEmail, seed.threadId, true)
                } else {
                    emailRepository.setRead(seed.id, true)
                }

                val baseConversation = emailRepository
                    .getConversationEmails(seed)
                    .ifEmpty { listOf(seed) }
                    .sortedBy { it.date.time }
                val hydratedConversation = runCatching {
                    emailRepository.hydrateConversationDetails(baseConversation)
                }.getOrDefault(baseConversation)
                val conversation = hydratedConversation.map { it.copy(read = true) }

                _uiState.update { state ->
                    state.copy(
                        selectedConversation = conversation,
                        selectedConversationThreadKey = threadKey,
                        isConversationLoading = false,
                        emails = state.emails.map {
                            if (buildThreadKey(it) == threadKey) it.copy(read = true) else it
                        }
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isConversationLoading = false, error = "Konuşma açılamadı: ${e.message}") }
            }
        }
    }

    fun openAttachment(emailId: String, attachment: Attachment) {
        viewModelScope.launch {
            val resolvedMime = attachment.type.takeIf { it.isNotBlank() } ?: "*/*"
            val uri = emailRepository.saveAttachmentForEmail(emailId, attachment)
            if (uri != null) {
                _events.emit(EmailListEvent.OpenAttachment(uri = uri, mimeType = resolvedMime))
            } else {
                toastManager.showError("Ek dosyası açılamadı")
            }
        }
    }

    fun downloadAttachment(emailId: String, attachment: Attachment) {
        viewModelScope.launch {
            val resolvedMime = attachment.type.takeIf { it.isNotBlank() } ?: "*/*"
            val uri = emailRepository.saveAttachmentForEmail(emailId, attachment)
            if (uri != null) {
                _events.emit(
                    EmailListEvent.SaveAttachment(
                        sourceUri = uri,
                        mimeType = resolvedMime,
                        fileName = attachment.name
                    )
                )
            } else {
                toastManager.showError("Ek dosyası indirilemedi")
            }
        }
    }

    fun onEmailSwiped(email: Email, isSwipeLeft: Boolean) {
        if (!_uiState.value.swipeEnabled) return
        val action = if (isSwipeLeft) _uiState.value.leftSwipeAction else _uiState.value.rightSwipeAction
        val currentEmail = _uiState.value.emails.firstOrNull { it.id == email.id } ?: email
        when (action) {
            SwipeActionType.DISABLED -> Unit
            SwipeActionType.DELETE -> deleteEmail(currentEmail.id)
            SwipeActionType.SPAM -> {
                if (isSpamFolder()) {
                    markAsNotSpamEmail(currentEmail.id)
                } else {
                    spamEmail(currentEmail.id)
                }
            }
            SwipeActionType.ARCHIVE -> archiveEmail(currentEmail.id)
            SwipeActionType.TOGGLE_READ -> toggleReadFromSwipe(currentEmail)
        }
    }

    fun openConversationById(emailId: String) {
        viewModelScope.launch {
            try {
                val email = emailRepository.getEmailById(emailId)
                if (email != null) {
                    openConversation(email)
                }
            } catch (_: Exception) {}
        }
    }

    fun closeConversation() {
        _uiState.update {
            it.copy(
                selectedConversation = emptyList(),
                selectedConversationThreadKey = "",
                isConversationLoading = false
            )
        }
    }

    fun toggleConversationEmailStar(emailId: String) {
        viewModelScope.launch {
            val target = _uiState.value.selectedConversation.find { it.id == emailId } ?: return@launch
            val starred = !target.starred
            emailRepository.setStarred(emailId, starred)

            _uiState.update { state ->
                state.copy(
                    selectedConversation = state.selectedConversation.map {
                        if (it.id == emailId) it.copy(starred = starred) else it
                    }
                )
            }

            refreshCurrentFolderEmails()
        }
    }

    fun deleteConversationEmail(emailId: String) {
        viewModelScope.launch {
            emailRepository.deleteEmail(emailId)
            val updatedConversation = _uiState.value.selectedConversation.filterNot { it.id == emailId }

            _uiState.update { state ->
                state.copy(
                    selectedConversation = updatedConversation
                )
            }

            if (updatedConversation.isEmpty()) {
                closeConversation()
            }

            refreshCurrentFolderEmails()
            toastManager.showSuccess("E-posta silindi")
        }
    }

    fun deleteEmail(emailId: String) {
        viewModelScope.launch {
            emailRepository.deleteEmail(emailId)
            _uiState.update { state ->
                state.copy(emails = state.emails.filter { it.id != emailId })
            }
            toastManager.showSuccess("E-posta silindi")
        }
    }

    private fun archiveEmail(emailId: String) {
        viewModelScope.launch {
            emailRepository.archiveEmail(emailId)
            if (_uiState.value.currentFolder != "archive") {
                _uiState.update { state ->
                    state.copy(emails = state.emails.filter { it.id != emailId })
                }
            } else {
                refreshCurrentFolderEmails()
            }
            toastManager.showSuccess("E-posta arşivlendi")
        }
    }

    private fun spamEmail(emailId: String) {
        viewModelScope.launch {
            emailRepository.markAsSpam(emailId)
            if (!isSpamFolder()) {
                _uiState.update { state ->
                    state.copy(emails = state.emails.filter { it.id != emailId })
                }
            } else {
                refreshCurrentFolderEmails()
            }
            toastManager.showSuccess("E-posta spam olarak işaretlendi")
        }
    }

    private fun markAsNotSpamEmail(emailId: String) {
        viewModelScope.launch {
            emailRepository.markAsNotSpam(emailId)
            if (isSpamFolder()) {
                _uiState.update { state ->
                    state.copy(emails = state.emails.filter { it.id != emailId })
                }
            } else {
                refreshCurrentFolderEmails()
            }
            toastManager.showSuccess("E-posta spamdan çıkarıldı")
        }
    }

    private fun toggleReadFromSwipe(email: Email) {
        viewModelScope.launch {
            val newRead = !email.read
            if (email.threadId.isNotBlank()) {
                emailRepository.setReadByThread(email.accountEmail, email.threadId, newRead)
                val threadKey = buildThreadKey(email)
                _uiState.update { state ->
                    state.copy(
                        emails = state.emails.map {
                            if (buildThreadKey(it) == threadKey) it.copy(read = newRead) else it
                        }
                    )
                }
            } else {
                emailRepository.setRead(email.id, newRead)
                _uiState.update { state ->
                    state.copy(
                        emails = state.emails.map {
                            if (it.id == email.id) it.copy(read = newRead) else it
                        }
                    )
                }
            }
            toastManager.showSuccess(
                if (newRead) "Okundu olarak işaretlendi" else "Okunmadı olarak işaretlendi"
            )
        }
    }

    fun searchEmails(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(searchQuery = query) }
            val account = _uiState.value.currentAccount ?: return@launch
            if (query.isBlank()) {
                loadEmails(account.email, _uiState.value.currentFolder)
                _uiState.update { it.copy(isSearchActive = false) }
            } else {
                _uiState.update { it.copy(isLoading = true, isSearchActive = true) }

                // 1. Local Search
                val localResults = emailRepository.searchEmails(account.email, query)
                _uiState.update { it.copy(emails = localResults) }

                // 2. Remote Search
                try {
                    val remoteResults = emailRepository.searchRemoteEmails(
                        account.email,
                        _uiState.value.currentFolder,
                        query
                    )
                    
                    val combined = (localResults + remoteResults)
                        .distinctBy { it.id }
                        .sortedByDescending { it.date }
                        
                    _uiState.update { it.copy(emails = combined, isLoading = false) }
                } catch (e: Exception) {
                    _uiState.update { it.copy(isLoading = false, error = "Arama tamamlanamadı: ${e.message}") }
                }
            }
        }
    }

    private fun groupEmailsByThread(emails: List<Email>): List<Email> {
        if (emails.isEmpty()) return emails

        return emails
            .groupBy { buildThreadKey(it) }
            .values
            .map { thread ->
                val latest = thread.maxByOrNull { it.date.time } ?: thread.first()
                latest.copy(
                    threadCount = thread.size,
                    read = thread.all { it.read },
                    starred = thread.any { it.starred },
                    hasAttachments = thread.any { it.hasAttachments }
                )
            }
            .sortedByDescending { it.date.time }
    }

    private fun countDisplayThreads(emails: List<Email>): Int {
        return emails
            .asSequence()
            .map(::buildThreadKey)
            .distinct()
            .count()
    }

    private fun buildThreadKey(email: Email): String {
        if (email.threadId.isNotBlank()) return "tid:${email.threadId}"
        buildHeaderThreadRootId(email)?.let { return "hdr:$it" }
        return "sub:${normalizeSubject(email.subject)}"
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

    private fun normalizeSubject(subject: String): String {
        val withoutPrefixes = SUBJECT_PREFIX_REGEX.replace(subject.trim(), "")
        val normalizedSpaces = withoutPrefixes.replace(WHITESPACE_REGEX, " ").trim()
        if (normalizedSpaces.isBlank()) return "(konu yok)"
        return normalizedSpaces.lowercase(Locale.ROOT)
    }

    private suspend fun enrichSentListAvatarSenders(
        accountEmail: String,
        emails: List<Email>
    ): List<Email> {
        if (emails.isEmpty()) return emails

        val latestSenderByThreadId = mutableMapOf<String, String?>()
        return emails.map { email ->
            val threadId = email.threadId
            if (threadId.isBlank()) return@map email

            val latestSender = if (latestSenderByThreadId.containsKey(threadId)) {
                latestSenderByThreadId[threadId]
            } else {
                val resolved = emailRepository
                    .getLatestEmailByThread(accountEmail, threadId)
                    ?.from
                    ?.email
                    ?.takeIf { it.isNotBlank() }
                latestSenderByThreadId[threadId] = resolved
                resolved
            }

            if (latestSender.isNullOrBlank()) {
                email
            } else {
                email.copy(avatarSenderEmail = latestSender)
            }
        }
    }

    companion object {
        private const val TAG = "EmailListSync"
        private const val PAGE_SIZE = 100
        private const val AUTO_SYNC_PAGE_SIZE = 40
        private const val AUTO_SYNC_MIN_INTERVAL_MS = 60_000L
        private val SUBJECT_PREFIX_REGEX =
            Regex("""^\s*((re|fw|fwd|aw|sv)\s*:\s*)+""", RegexOption.IGNORE_CASE)
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val MESSAGE_ID_REGEX = Regex("""<[^>\s]+>""")
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private suspend fun refreshCurrentFolderEmails() {
        val account = _uiState.value.currentAccount ?: return
        loadEmails(account.email, _uiState.value.currentFolder)
    }

    // ─── Selection Mode ─────────────────────────────────────────

    fun toggleSelection(emailId: String) {
        _uiState.update { state ->
            val newSet = state.selectedEmailIds.toMutableSet()
            if (newSet.contains(emailId)) newSet.remove(emailId) else newSet.add(emailId)
            state.copy(selectedEmailIds = newSet)
        }
    }

    fun selectAll() {
        _uiState.update { state ->
            state.copy(selectedEmailIds = state.emails.map { it.id }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedEmailIds = emptySet()) }
    }

    fun deleteSelected() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            ids.forEach { emailRepository.deleteEmail(it) }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.filter { it.id !in ids },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess("${ids.size} e-posta silindi")
        }
    }

    fun archiveSelected() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            ids.forEach { emailRepository.archiveEmail(it) }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.filter { it.id !in ids },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess("${ids.size} e-posta arşivlendi")
        }
    }

    fun markSelectedAsRead() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            ids.forEach { emailRepository.setRead(it, true) }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.map {
                        if (it.id in ids) it.copy(read = true) else it
                    },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess("${ids.size} e-posta okundu olarak işaretlendi")
        }
    }

    fun starSelected() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            ids.forEach { emailRepository.setStarred(it, true) }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.map {
                        if (it.id in ids) it.copy(starred = true) else it
                    },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess("${ids.size} e-posta yıldızlandı")
        }
    }

    fun spamSelected() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            val inSpam = isSpamFolder()
            if (inSpam) {
                ids.forEach { emailRepository.markAsNotSpam(it) }
            } else {
                ids.forEach { emailRepository.markAsSpam(it) }
            }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.filter { it.id !in ids },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess(
                if (inSpam) {
                    "${ids.size} e-posta spamdan çıkarıldı"
                } else {
                    "${ids.size} e-posta spam olarak işaretlendi"
                }
            )
        }
    }

    fun restoreSelectedFromTrash() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedEmailIds.toList()
            if (ids.isEmpty()) return@launch
            ids.forEach { emailRepository.restoreFromTrash(it) }
            _uiState.update { state ->
                state.copy(
                    emails = state.emails.filter { it.id !in ids },
                    selectedEmailIds = emptySet()
                )
            }
            toastManager.showSuccess(
                appContext.getString(R.string.email_list_restore_selected_success, ids.size)
            )
        }
    }

    private fun isSpamFolder(): Boolean {
        return _uiState.value.currentFolder.equals("spam", ignoreCase = true)
    }
    fun sendQuickReply(originalEmailId: String, text: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                emailRepository.replyToEmail(originalEmailId, text)
                toastManager.showSuccess("Yanıt gönderildi")
                onSuccess()
            } catch (e: Exception) {
                toastManager.showError("Yanıt gönderilemedi: ${e.message}")
            }
        }
    }

    private fun buildSyncErrorMessage(error: Throwable): String {
        val firstMeaningful = generateSequence(error) { it.cause }
            .mapNotNull { throwable ->
                val message = throwable.message?.trim().orEmpty()
                if (message.isNotBlank()) message else null
            }
            .firstOrNull()

        if (!firstMeaningful.isNullOrBlank()) return firstMeaningful
        return error::class.java.simpleName.ifBlank { "Bilinmeyen hata (detay logcat'te)" }
    }

    private suspend fun updateFolderCounters(accountEmail: String, folder: String) {
        val localCount = emailRepository.getLocalFolderCount(accountEmail, folder)
        val syncInfo = accountRepository.getSyncState(accountEmail, folder.lowercase(Locale.ROOT))
        val estimated = syncInfo?.totalCount ?: 0
        _uiState.update {
            val inferredHasMoreRemote = when {
                syncInfo?.hasMoreMessages == true -> true
                syncInfo?.hasMoreMessages == false -> false
                estimated > 0 && localCount < estimated -> true
                !it.nextPageToken.isNullOrBlank() -> true
                else -> it.hasMoreRemote
            }
            it.copy(
                localEmailCount = localCount,
                hasMoreRemote = inferredHasMoreRemote,
                estimatedRemoteTotalCount = estimated.takeIf { value -> value > 0 }
                    ?: it.estimatedRemoteTotalCount
            )
        }
    }

    private suspend fun maybeAutoSync(accountEmail: String, folder: String) {
        if (folder.equals("starred", ignoreCase = true)) return
        if (_uiState.value.isSearchActive || _uiState.value.isSyncing) return

        val hasLocal = emailRepository.hasLocalEmails(accountEmail, folder)
        val syncInfo = accountRepository.getSyncState(accountEmail, folder.lowercase(Locale.ROOT))
        val lastSyncAt = syncInfo?.lastSyncDate?.time ?: 0L
        val now = System.currentTimeMillis()
        val isStale = lastSyncAt <= 0L || (now - lastSyncAt) >= AUTO_SYNC_MIN_INTERVAL_MS

        if (!hasLocal || isStale) {
            val fastLimit = if (hasLocal) AUTO_SYNC_PAGE_SIZE else PAGE_SIZE
            syncEmails(
                resetPagination = true,
                reportErrorToUser = false,
                limit = fastLimit
            )
        }
    }

    private fun loadSwipeSettings() {
        _uiState.update {
            it.copy(
                swipeEnabled = prefs.getBoolean(SwipePrefsKeys.SWIPE_ENABLED, false),
                leftSwipeAction = SwipeActionType.fromPref(
                    prefs.getString(SwipePrefsKeys.SWIPE_LEFT_ACTION, SwipeActionType.ARCHIVE.prefValue)
                ),
                rightSwipeAction = SwipeActionType.fromPref(
                    prefs.getString(SwipePrefsKeys.SWIPE_RIGHT_ACTION, SwipeActionType.TOGGLE_READ.prefValue)
                )
            )
        }
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onCleared()
    }
}

private data class LocalEmailLoadResult(
    val emails: List<Email>,
    val rawCount: Int
)

sealed class EmailListEvent {
    data class OpenAttachment(val uri: Uri, val mimeType: String) : EmailListEvent()
    data class SaveAttachment(
        val sourceUri: Uri,
        val mimeType: String,
        val fileName: String
    ) : EmailListEvent()
}
