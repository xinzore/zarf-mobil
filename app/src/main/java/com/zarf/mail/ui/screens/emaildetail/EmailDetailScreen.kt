package com.zarf.mail.ui.screens.emaildetail

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.domain.model.Email
import com.zarf.mail.ui.theme.StarYellow
import com.zarf.mail.ui.util.applyThunderbirdThemeMode
import com.zarf.mail.ui.util.configureThunderbirdMessageView
import com.zarf.mail.ui.util.MailRenderEngine
import com.zarf.mail.ui.util.MailRenderStrategy
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmailDetailScreen(
    emailId: String,
    onBack: () -> Unit,
    onReply: (String) -> Unit,
    onForward: (String) -> Unit,
    viewModel: EmailDetailViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    var pendingSaveSource by remember { mutableStateOf<android.net.Uri?>(null) }
    val conversation = if (state.conversation.isNotEmpty()) {
        state.conversation
    } else {
        state.email?.let { listOf(it) } ?: emptyList()
    }
    val latestEmail = conversation.maxByOrNull { it.date.time } ?: state.email

    LaunchedEffect(emailId) {
        viewModel.loadEmail(emailId)
    }

    val context = androidx.compose.ui.platform.LocalContext.current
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
            if (saved) "Dosya indirildi" else "Dosya indirilemedi",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when(event) {
                is EmailDetailEvent.OpenFile -> {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                        setDataAndType(event.uri, event.mimeType)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(android.content.Intent.createChooser(intent, "Aç"))
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(context, "Dosyayı açacak uygulama bulunamadı", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                is EmailDetailEvent.SaveFile -> {
                    pendingSaveSource = event.sourceUri
                    saveAttachmentLauncher.launch(event.fileName)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
                    }
                },
                actions = {
                    latestEmail?.let { email ->
                        IconButton(onClick = { viewModel.toggleStar() }) {
                            Icon(
                                imageVector = if (email.starred) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = "Yıldız",
                                tint = if (email.starred) StarYellow else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = {
                            viewModel.deleteEmail()
                            onBack()
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Sil")
                        }
                    }
                }
            )
        },
        bottomBar = {
            latestEmail?.let { email ->
                BottomAppBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        TextButton(
                            onClick = { onReply(email.from.email) }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Yanıtla")
                        }
                        TextButton(
                            onClick = { onForward(email.id) }
                        ) {
                            Icon(Icons.Default.Forward, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("İlet")
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        when {
            state.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            state.email == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "E-posta bulunamadı",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(rememberScrollState())
                ) {
                    // Subject
                    Text(
                        text = latestEmail?.subject ?: state.email?.subject ?: "(Konu Yok)",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )

                    if (conversation.size > 1) {
                        Text(
                            text = "${conversation.size} mesajlık konuşma",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

                    conversation.forEachIndexed { index, email ->
                        ConversationMessageCard(
                            email = email,
                            onAttachmentClick = { attachment ->
                                viewModel.openAttachment(email.id, attachment)
                            },
                            onAttachmentDownloadClick = { attachment ->
                                viewModel.downloadAttachment(email.id, attachment)
                            }
                        )
                        if (index < conversation.lastIndex) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun ConversationMessageCard(
    email: Email,
    onAttachmentClick: (com.zarf.mail.domain.model.Attachment) -> Unit,
    onAttachmentDownloadClick: (com.zarf.mail.domain.model.Attachment) -> Unit
) {
    val dateFormat = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale("tr"))
    val initial = (email.from.name.firstOrNull() ?: email.from.email.firstOrNull() ?: '?').uppercaseChar()
    val isDark = isSystemInDarkTheme()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = email.from.name.ifEmpty { email.from.email },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = email.from.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = dateFormat.format(email.date),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (email.to.isNotEmpty()) {
                    Text(
                        text = "Kime: ${email.to.joinToString(", ") { it.email }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (!email.html.isNullOrBlank()) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        configureThunderbirdMessageView(
                            autoFitWidth = true,
                            textZoomPercent = 100,
                            onLinkOpenFailed = {
                                android.widget.Toast.makeText(context, "Bağlantı açılamadı", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        )
                        applyThunderbirdThemeMode(isDarkMode = isDark)
                        setBackgroundColor(0)
                    }
                },
                update = { webView ->
                    val styledHtml = MailRenderEngine.render(
                        rawHtml = email.html.orEmpty(),
                        isDark = isDark,
                        strategy = MailRenderStrategy.THUNDERBIRD_STYLE
                    )
                    webView.applyThunderbirdThemeMode(isDarkMode = isDark)
                    webView.loadDataWithBaseURL("about:blank", styledHtml, "text/html", "UTF-8", null)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp)
                    .padding(horizontal = 8.dp)
            )
        } else if (!email.text.isNullOrBlank()) {
            Text(
                text = email.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (email.attachments.isNotEmpty()) {
            Text(
                text = "Ekler (${email.attachments.size})",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            email.attachments.forEach { att ->
                ListItem(
                    modifier = Modifier.clickable { onAttachmentClick(att) }, // Clickable
                    headlineContent = { Text(att.name, maxLines = 1) },
                    supportingContent = { Text("${att.type} • ${att.size}") },
                    leadingContent = {
                        Icon(Icons.Default.AttachFile, contentDescription = null)
                    },
                    trailingContent = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { onAttachmentClick(att) }) {
                                Icon(
                                    imageVector = Icons.Default.AttachFile,
                                    contentDescription = "Aç"
                                )
                            }
                            IconButton(onClick = { onAttachmentDownloadClick(att) }) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "İndir"
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}
