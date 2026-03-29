package com.zarf.mail.ui.screens.emaillist

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.R
import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.ui.components.EmailDetailBottomSheet
import com.zarf.mail.ui.components.EmailListItem
import com.zarf.mail.ui.components.EmptyState
import com.zarf.mail.ui.components.FolderSidebar
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun EmailListScreen(
    onComposeClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onConnectAccountClick: () -> Unit,
    onReplyClick: ((String) -> Unit)? = null,
    onForwardClick: ((String) -> Unit)? = null,
    initialEmailId: String? = null,
    shouldSync: Boolean = false,
    onSyncHandled: () -> Unit = {},
    viewModel: EmailListViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val openLabel = stringResource(R.string.common_open)
    val fileSavedText = stringResource(R.string.email_list_file_saved)
    val fileSaveFailedText = stringResource(R.string.email_list_file_save_failed)
    val noAppToOpenAttachmentText = stringResource(R.string.email_list_open_attachment_no_app)
    val listState = rememberLazyListState()
    var pendingSaveSource by remember { mutableStateOf<android.net.Uri?>(null) }
    var previousTopEmailId by remember { mutableStateOf<String?>(null) }
    var wasSyncing by remember { mutableStateOf(false) }
    val accountAvatarByEmail = remember(state.accounts) {
        state.accounts
            .mapNotNull { account ->
                val key = normalizeEmailForLookup(account.email) ?: return@mapNotNull null
                val avatar = account.avatar?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                key to avatar
            }
            .toMap()
    }
    
    // Handle opening email from deep link
    LaunchedEffect(initialEmailId) {
        if (!initialEmailId.isNullOrBlank()) {
            viewModel.openConversationById(initialEmailId)
        }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var isSearchExpanded by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }

    // Pull-to-refresh state
    // Pull-to-refresh state (M3 handled by PullToRefreshBox directly)

    // Notification Permission for Android 13+
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        onResult = { /* No-op */ }
    )
    val saveAttachmentLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.CreateDocument("*/*")
    ) { destinationUri ->
        val sourceUri = pendingSaveSource
        pendingSaveSource = null
        if (destinationUri == null || sourceUri == null) return@rememberLauncherForActivityResult

        val saved = runCatching {
            context.contentResolver.openInputStream(sourceUri).use { input ->
                context.contentResolver.openOutputStream(destinationUri, "w").use { output ->
                    if (input == null || output == null) return@runCatching false
                    input.copyTo(output)
                    true
                } ?: false
            } ?: false
        }.getOrDefault(false)

        android.widget.Toast.makeText(
            context,
            if (saved) fileSavedText else fileSaveFailedText,
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Auto-focus the search field when expanded
    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            searchFocusRequester.requestFocus()
        }
    }

    // Auto-sync after sending email
    LaunchedEffect(shouldSync) {
        if (shouldSync) {
            viewModel.syncEmails()
            onSyncHandled()
        }
    }

    LaunchedEffect(state.isSyncing, state.emails) {
        val currentTopEmailId = state.emails.firstOrNull()?.id

        if (state.isSyncing && !wasSyncing) {
            previousTopEmailId = currentTopEmailId
        }

        if (!state.isSyncing && wasSyncing) {
            val previousTop = previousTopEmailId
            if (
                previousTop != null &&
                currentTopEmailId != null &&
                currentTopEmailId != previousTop
            ) {
                val previousTopIndexNow = state.emails.indexOfFirst { it.id == previousTop }
                if (previousTopIndexNow > 0 || previousTopIndexNow == -1) {
                    listState.animateScrollToItem(0)
                }
            }
            previousTopEmailId = null
        }

        wasSyncing = state.isSyncing
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EmailListEvent.OpenAttachment -> {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                        setDataAndType(event.uri, event.mimeType)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(android.content.Intent.createChooser(intent, openLabel))
                    } catch (_: Exception) {
                        android.widget.Toast.makeText(
                            context,
                            noAppToOpenAttachmentText,
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is EmailListEvent.SaveAttachment -> {
                    pendingSaveSource = event.sourceUri
                    saveAttachmentLauncher.launch(event.fileName)
                }
            }
        }
    }

    LaunchedEffect(listState, state.canLoadMore, state.isLoadingMore, state.isSyncing, state.isSearchActive) {
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1

            FeatureFlags.isAutoPrefetchEnabled &&
                !state.isSearchActive &&
                (state.hasMoreLocal || state.hasMoreRemote) &&
                !state.isLoadingMore &&
                !state.isSyncing &&
                totalItems > 0 &&
                lastVisibleIndex >= (totalItems - AUTO_PREFETCH_THRESHOLD_ITEMS)
        }
            .distinctUntilChanged()
            .collect { shouldLoadMore ->
                if (shouldLoadMore) {
                    viewModel.loadMoreEmails()
                }
            }
    }

    if (state.isConversationLoading || state.selectedConversation.isNotEmpty()) {
        EmailDetailBottomSheet(
            conversation = state.selectedConversation,
            accountAvatarsByEmail = accountAvatarByEmail,
            isLoading = state.isConversationLoading,
            onDismiss = { viewModel.closeConversation() },
            onStarClick = { emailId -> viewModel.toggleConversationEmailStar(emailId) },
            onDeleteClick = { emailId -> viewModel.deleteConversationEmail(emailId) },
            onAttachmentClick = { emailId, attachment -> viewModel.openAttachment(emailId, attachment) },
            onAttachmentDownloadClick = { emailId, attachment ->
                viewModel.downloadAttachment(emailId, attachment)
            },
            onReplyClick = { replyTo ->
                viewModel.closeConversation()
                onReplyClick?.invoke(replyTo)
            },
            onForwardClick = { emailId ->
                viewModel.closeConversation()
                onForwardClick?.invoke(emailId)
            },
            onQuickReply = { text ->
                val latestEmail = state.selectedConversation.maxByOrNull { it.date.time }
                if (latestEmail != null) {
                    viewModel.sendQuickReply(latestEmail.id, text) {
                        // Optional: Refresh or close? 
                        // For now, keep it open so they see context.
                        // Sync might happen in background and update the list eventually.
                    }
                }
            }
        )
    }

    val folderLabels = mapOf(
        "inbox" to stringResource(R.string.inbox),
        "sent" to stringResource(R.string.sent),
        "drafts" to stringResource(R.string.drafts),
        "starred" to stringResource(R.string.starred),
        "trash" to stringResource(R.string.trash),
        "spam" to stringResource(R.string.spam),
        "archive" to stringResource(R.string.archive)
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f),
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                FolderSidebar(
                    currentFolder = state.currentFolder,
                    currentAccount = state.currentAccount,
                    accounts = state.accounts,
                    unreadCount = state.unreadCount,
                    onFolderClick = { folder ->
                        viewModel.setFolder(folder)
                        scope.launch { drawerState.close() }
                    },
                    onAccountClick = { id ->
                        viewModel.switchAccount(id)
                        scope.launch { drawerState.close() }
                    },
                    onAddAccountClick = {
                        scope.launch { drawerState.close() }
                        onConnectAccountClick()
                    },
                    onSettingsClick = {
                        scope.launch { drawerState.close() }
                        onSettingsClick()
                    }
                )
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            topBar = {
                if (state.isSelectionMode) {
                    // ── Selection Mode Top Bar ──
                    var showMoreMenu by remember { mutableStateOf(false) }
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.email_list_selected_count, state.selectedCount),
                                fontWeight = FontWeight.Bold
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { viewModel.clearSelection() }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.email_list_close_selection)
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.deleteSelected() }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete))
                            }
                            IconButton(onClick = { viewModel.markSelectedAsRead() }) {
                                Icon(
                                    Icons.Default.MarkEmailRead,
                                    contentDescription = stringResource(R.string.mark_read)
                                )
                            }
                            IconButton(onClick = { viewModel.archiveSelected() }) {
                                Icon(Icons.Default.Archive, contentDescription = stringResource(R.string.archive))
                            }
                            Box {
                                IconButton(onClick = { showMoreMenu = true }) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = stringResource(R.string.email_list_more_options)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showMoreMenu,
                                    onDismissRequest = { showMoreMenu = false }
                                ) {
                                    val isSpamFolder = state.currentFolder.equals("spam", ignoreCase = true)
                                    val isTrashFolder = state.currentFolder.equals("trash", ignoreCase = true)
                                    if (isTrashFolder) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.email_list_restore_from_trash)) },
                                            onClick = {
                                                showMoreMenu = false
                                                viewModel.restoreSelectedFromTrash()
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Undo,
                                                    contentDescription = null
                                                )
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (isSpamFolder) {
                                                    stringResource(R.string.email_list_mark_not_spam)
                                                } else {
                                                    stringResource(R.string.email_list_mark_spam)
                                                }
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.spamSelected()
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isSpamFolder) Icons.Default.ReportOff else Icons.Default.Report,
                                                contentDescription = null
                                            )
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.email_list_add_star)) },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.starSelected()
                                        },
                                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.email_list_select_all)) },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.selectAll()
                                        },
                                        leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) }
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                } else {
                    // ── Normal / Search Top Bar ──
                    TopAppBar(
                        title = {
                            AnimatedContent(
                                targetState = isSearchExpanded,
                                transitionSpec = { fadeIn() togetherWith fadeOut() },
                                label = "search_anim"
                            ) { expanded ->
                                if (expanded) {
                                    BasicTextField(
                                        value = state.searchQuery,
                                        onValueChange = { viewModel.searchEmails(it) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(searchFocusRequester),
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = MaterialTheme.typography.bodyLarge.fontSize
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        decorationBox = { innerTextField ->
                                            if (state.searchQuery.isEmpty()) {
                                                Text(
                                                    text = stringResource(R.string.search_emails),
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                                )
                                            }
                                            innerTextField()
                                        }
                                    )
                                } else {
                                    Text(
                                        text = folderLabels[state.currentFolder] ?: state.currentFolder,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            if (isSearchExpanded) {
                                IconButton(onClick = {
                                    isSearchExpanded = false
                                    viewModel.searchEmails("")
                                }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.email_list_close_search)
                                    )
                                }
                            } else {
                                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                    Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.email_list_menu))
                                }
                            }
                        },
                        actions = {
                            if (!isSearchExpanded) {
                                IconButton(onClick = { isSearchExpanded = true }) {
                                    Icon(Icons.Default.Search, contentDescription = stringResource(R.string.email_list_search))
                                }
                            } else if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.searchEmails("") }) {
                                    Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.email_list_clear))
                                }
                            }

                        },
                        scrollBehavior = scrollBehavior,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            },
            floatingActionButton = {
                if (state.currentAccount != null) {
                    FloatingActionButton(
                        onClick = onComposeClick,
                        containerColor = MaterialTheme.colorScheme.primary
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = stringResource(R.string.compose),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            },
            // snackbarHost = { } // Removed to prevent double notifications (using Toast instead)
        ) { paddingValues ->
            PullToRefreshBox(
                isRefreshing = state.isSyncing,
                onRefresh = { viewModel.syncEmails() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize()
                ) {
                    // Content — no more standalone search bar
                    when {
                        state.currentAccount == null -> {
                            EmptyState(
                                title = stringResource(R.string.email_list_welcome_title),
                                description = stringResource(R.string.email_list_welcome_desc),
                                actionButton = {
                                    Button(onClick = onConnectAccountClick) {
                                        Icon(Icons.Default.Add, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(stringResource(R.string.connect_account))
                                    }
                                }
                            )
                        }
                        state.isLoading && !state.isSyncing -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                        state.emails.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.Center
                            ) {
                                EmptyState(
                                    title = stringResource(R.string.no_emails),
                                    description = stringResource(R.string.no_emails_desc)
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(
                                    items = state.emails,
                                    key = { it.id }
                                ) { email ->
                                    val primaryLabel = if (state.currentFolder == "sent") {
                                        val firstRecipient = email.to.firstOrNull()
                                        firstRecipient?.name?.takeIf { it.isNotBlank() }
                                            ?: firstRecipient?.email?.takeIf { it.isNotBlank() }
                                            ?: stringResource(R.string.email_list_no_recipient)
                                    } else {
                                        null
                                    }
                                    val avatarSourceEmail = email.avatarSenderEmail ?: email.from.email
                                    val avatarUrl = normalizeEmailForLookup(avatarSourceEmail)
                                        ?.let(accountAvatarByEmail::get)
                                    Column(
                                        modifier = Modifier.animateItem()
                                    ) {
                                        EmailListItem(
                                            email = email,
                                            onClick = {
                                                viewModel.openConversation(email)
                                            },
                                            onStarClick = { viewModel.toggleStar(email.id) },
                                            primaryContactLabel = primaryLabel,
                                            avatarUrl = avatarUrl,
                                            isSelected = email.id in state.selectedEmailIds,
                                            isSelectionMode = state.isSelectionMode,
                                            onAvatarClick = { viewModel.toggleSelection(email.id) },
                                            swipeEnabled = state.swipeEnabled,
                                            leftSwipeAction = state.leftSwipeAction,
                                            rightSwipeAction = state.rightSwipeAction,
                                            isInSpamFolder = state.currentFolder.equals("spam", ignoreCase = true),
                                            onSwipeLeft = { viewModel.onEmailSwiped(email, isSwipeLeft = true) },
                                            onSwipeRight = { viewModel.onEmailSwiped(email, isSwipeLeft = false) }
                                        )
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                        )
                                    }
                                }

                                if (!state.isSearchActive && state.canLoadMore) {
                                    item(key = "load_more_footer") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 20.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            OutlinedButton(
                                                onClick = { viewModel.loadMoreEmails() },
                                                enabled = !state.isLoadingMore && !state.isSyncing
                                            ) {
                                                if (state.isLoadingMore || state.isSyncing) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(18.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(stringResource(R.string.loading))
                                                } else {
                                                    Text(stringResource(R.string.email_list_show_more_100))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun normalizeEmailForLookup(value: String?): String? {
    if (value.isNullOrBlank()) return null
    return value.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
}

private const val AUTO_PREFETCH_THRESHOLD_ITEMS = 8
