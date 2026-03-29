package com.zarf.mail.ui.screens.connect


import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.zarf.mail.MainActivity
import com.zarf.mail.R
import com.zarf.mail.data.autodiscovery.DiscoveredImapConfig
import java.util.Locale
import kotlinx.coroutines.launch

private const val YANDEX_IMAP_HELP_URL = "https://mail.yandex.com/#settings/clients"
private const val YAHOO_IMAP_HELP_URL = "https://help.yahoo.com/kb/generate-manage-third-party-passwords-sln15241.html"

private fun isYandexAddress(address: String): Boolean {
    val normalized = address.trim().lowercase(Locale.ROOT)
    return normalized.endsWith("@yandex.com") ||
        normalized.endsWith("@yandex.ru") ||
        normalized.endsWith("@ya.ru") ||
        normalized.endsWith("@yandex.com.tr")
}

private fun isYaaniAddress(address: String): Boolean {
    val normalized = address.trim().lowercase(Locale.ROOT)
    return normalized.endsWith("@yaani.com") ||
        normalized.endsWith("@superonline.com")
}

private fun isYahooAddress(address: String): Boolean {
    val normalized = address.trim().lowercase(Locale.ROOT)
    return normalized.endsWith("@yahoo.com") ||
        normalized.endsWith("@ymail.com")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImapSetupScreen(
    onBack: () -> Unit,
    onConnected: () -> Unit,
    viewModel: ImapSetupViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val oauthCallback by MainActivity.oauthCallback.collectAsState()
    val openYandexHelpPage: () -> Unit = {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(YANDEX_IMAP_HELP_URL))
            context.startActivity(intent)
        }.onFailure {
            viewModel.setError(
                context.getString(R.string.connect_imap_open_help_failed)
            )
        }
    }
    val openYahooHelpPage: () -> Unit = {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(YAHOO_IMAP_HELP_URL))
            context.startActivity(intent)
        }.onFailure {
            viewModel.setError(
                context.getString(R.string.connect_imap_open_help_failed)
            )
        }
    }

    var email by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    // Manual setup fields
    var imapHost by rememberSaveable { mutableStateOf("") }
    var imapPort by rememberSaveable { mutableStateOf("993") }
    var imapTls by rememberSaveable { mutableStateOf(true) }
    var imapUsername by rememberSaveable { mutableStateOf("") }
    var smtpHost by rememberSaveable { mutableStateOf("") }
    var smtpPort by rememberSaveable { mutableStateOf("587") }
    var smtpSecure by rememberSaveable { mutableStateOf(false) }
    var smtpUsername by rememberSaveable { mutableStateOf("") }

    // Track if we already applied discovered config to form fields
    var appliedDiscoverySignature by rememberSaveable { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(state.isConnected) {
        if (state.isConnected) onConnected()
    }

    // Handle Yahoo OAuth callback
    LaunchedEffect(oauthCallback) {
        val callback = oauthCallback ?: return@LaunchedEffect
        val isYahooFlow = callback.provider == "yahoo" ||
            (state.configStep == ImapConfigStep.OAUTH && viewModel.isYahooEmail(email))
        if (!isYahooFlow) return@LaunchedEffect
        MainActivity.consumeCallback()

        if (!callback.error.isNullOrBlank()) {
            viewModel.setError(
                context.getString(
                    R.string.connect_yahoo_signin_failed,
                    callback.error
                )
            )
            return@LaunchedEffect
        }
        if (callback.code.isBlank()) {
            viewModel.setError(
                context.getString(
                    R.string.connect_yahoo_signin_failed,
                    context.getString(R.string.connect_oauth_callback_invalid)
                )
            )
            return@LaunchedEffect
        }

        viewModel.connectYahooWithOauth(
            displayName = displayName,
            email = email,
            oauthCode = callback.code,
            oauthState = callback.state
        )
    }

    // Apply discovered config to manual form fields (for "edit configuration" transition)
    LaunchedEffect(state.discoveredConfig) {
        val config = state.discoveredConfig ?: return@LaunchedEffect
        val signature = listOf(
            config.imapHost,
            config.imapPort.toString(),
            config.imapUsername,
            config.smtpHost,
            config.smtpPort.toString(),
            config.smtpUsername,
            config.source
        ).joinToString("|")

        if (signature == appliedDiscoverySignature) return@LaunchedEffect

        imapHost = config.imapHost
        imapPort = config.imapPort.toString()
        imapTls = config.imapTls
        imapUsername = if (config.imapUsername.equals(email.trim(), ignoreCase = true)) {
            ""
        } else {
            config.imapUsername
        }
        smtpHost = config.smtpHost
        smtpPort = config.smtpPort.toString()
        smtpSecure = config.smtpSecure
        smtpUsername = if (config.smtpUsername.equals(email.trim(), ignoreCase = true)) {
            ""
        } else {
            config.smtpUsername
        }
        if (displayName.isBlank()) {
            displayName = email.substringBefore("@")
        }

        appliedDiscoverySignature = signature
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.connect_imap_setup_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (state.configStep == ImapConfigStep.EMAIL_ADDRESS) {
                            onBack()
                        } else {
                            viewModel.onBack()
                            // Reset form fields when going back
                            password = ""
                            appliedDiscoverySignature = ""
                        }
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            )
        },
        snackbarHost = {
            state.error?.let { error ->
                Snackbar(
                    action = {
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text(stringResource(R.string.common_ok))
                        }
                    }
                ) {
                    Text(error)
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(paddingValues)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (state.configStep) {
                ImapConfigStep.EMAIL_ADDRESS -> {
                    EmailAddressStep(
                        email = email,
                        onEmailChange = { email = it },
                        isDiscovering = state.isDiscovering,
                        discoveryState = state.discoveryState,
                        discoveryMessage = state.discoveryMessage,
                        onNext = { viewModel.submitEmail(email) },
                        onContinueManually = { viewModel.switchToManualSetup() }
                    )
                }

                ImapConfigStep.PASSWORD -> {
                    PasswordStep(
                        email = email,
                        password = password,
                        displayName = displayName,
                        onPasswordChange = { password = it },
                        onDisplayNameChange = { displayName = it },
                        discoveredConfig = state.discoveredConfig,
                        isConnecting = state.isConnecting,
                        onConnect = {
                            val config = state.discoveredConfig
                            viewModel.connectWithImap(
                                displayName = displayName,
                                email = email,
                                password = password,
                                imapHost = config?.imapHost ?: "",
                                imapPortInput = config?.imapPort?.toString() ?: "993",
                                imapTls = config?.imapTls ?: true,
                                imapUsername = if (config != null && !config.imapUsername.equals(email.trim(), ignoreCase = true)) {
                                    config.imapUsername
                                } else { "" },
                                smtpHost = config?.smtpHost ?: "",
                                smtpPortInput = config?.smtpPort?.toString() ?: "587",
                                smtpSecure = config?.smtpSecure ?: false,
                                smtpUsername = if (config != null && !config.smtpUsername.equals(email.trim(), ignoreCase = true)) {
                                    config.smtpUsername
                                } else { "" },
                                accountType = config?.providerType ?: "imap"
                            )
                        },
                        onEditConfiguration = { viewModel.switchToManualSetup() },
                        onOpenYandexHelpPage = openYandexHelpPage,
                        onOpenYahooHelpPage = openYahooHelpPage
                    )
                }

                ImapConfigStep.OAUTH -> {
                    OAuthStep(
                        email = email,
                        discoveredConfig = state.discoveredConfig,
                        isConnecting = state.isConnecting,
                        onSignIn = {
                            coroutineScope.launch {
                                runCatching {
                                    viewModel.yahooAuthManager.createAuthIntentWithPreflight(email.trim())
                                }.onSuccess { intent ->
                                    context.startActivity(intent)
                                }.onFailure {
                                    val rawMessage = it.message.orEmpty()
                                    val friendlyMessage = when {
                                        rawMessage.startsWith("YAHOO_REDIRECT_URI_MISMATCH::") -> {
                                            val expected = rawMessage.substringAfter("::", "")
                                            context.getString(
                                                R.string.connect_yahoo_redirect_mismatch,
                                                expected
                                            )
                                        }
                                        rawMessage.startsWith("YAHOO_SCOPE_NOT_ALLOWED::") -> {
                                            val requiredScope = rawMessage.substringAfter("::", "")
                                            context.getString(
                                                R.string.connect_yahoo_scope_not_allowed,
                                                requiredScope
                                            )
                                        }
                                        else -> rawMessage
                                    }
                                    viewModel.setError(
                                        friendlyMessage.ifBlank {
                                            context.getString(R.string.connect_yahoo_client_id_missing)
                                        }
                                    )
                                }
                            }
                        },
                        onEditConfiguration = { viewModel.switchToManualSetup() }
                    )
                }

                ImapConfigStep.MANUAL_SETUP -> {
                    ManualSetupStep(
                        email = email,
                        password = password,
                        displayName = displayName,
                        imapHost = imapHost,
                        imapPort = imapPort,
                        imapTls = imapTls,
                        imapUsername = imapUsername,
                        smtpHost = smtpHost,
                        smtpPort = smtpPort,
                        smtpSecure = smtpSecure,
                        smtpUsername = smtpUsername,
                        discoveredConfig = state.discoveredConfig,
                        isConnecting = state.isConnecting,
                        onEmailChange = { email = it },
                        onPasswordChange = { password = it },
                        onDisplayNameChange = { displayName = it },
                        onImapHostChange = { imapHost = it },
                        onImapPortChange = { imapPort = it.filter { ch -> ch.isDigit() } },
                        onImapTlsChange = {
                            imapTls = it
                            if (imapPort.isBlank() || imapPort == "993" || imapPort == "143") {
                                imapPort = if (it) "993" else "143"
                            }
                        },
                        onImapUsernameChange = { imapUsername = it },
                        onSmtpHostChange = { smtpHost = it },
                        onSmtpPortChange = { smtpPort = it.filter { ch -> ch.isDigit() } },
                        onSmtpSecureChange = {
                            smtpSecure = it
                            if (smtpPort.isBlank() || smtpPort == "465" || smtpPort == "587") {
                                smtpPort = if (it) "465" else "587"
                            }
                        },
                        onSmtpUsernameChange = { smtpUsername = it },
                        onConnect = {
                            viewModel.connectWithImap(
                                displayName = displayName,
                                email = email,
                                password = password,
                                imapHost = imapHost,
                                imapPortInput = imapPort,
                                imapTls = imapTls,
                                imapUsername = imapUsername,
                                smtpHost = smtpHost,
                                smtpPortInput = smtpPort,
                                smtpSecure = smtpSecure,
                                smtpUsername = smtpUsername,
                                accountType = state.discoveredConfig?.providerType ?: "imap"
                            )
                        },
                        onOpenYandexHelpPage = openYandexHelpPage,
                        onOpenYahooHelpPage = openYahooHelpPage
                    )
                }
            }
        }
    }
}

// ─── Step 1: Email Address ──────────────────────────────────────────

@Composable
private fun EmailAddressStep(
    email: String,
    onEmailChange: (String) -> Unit,
    isDiscovering: Boolean,
    discoveryState: ImapDiscoveryState,
    discoveryMessage: String?,
    onNext: () -> Unit,
    onContinueManually: () -> Unit
) {
    Text(
        text = stringResource(R.string.connect_imap_step_email_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(8.dp))

    // Show error card if discovery failed
    if (discoveryState == ImapDiscoveryState.ERROR) {
        DiscoveryErrorCard(
            message = discoveryMessage.orEmpty(),
            onRetry = onNext,
            onContinueManually = onContinueManually
        )
    }

    OutlinedTextField(
        value = email,
        onValueChange = onEmailChange,
        label = { Text(stringResource(R.string.email_address)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        singleLine = true,
        enabled = !isDiscovering
    )

    Spacer(modifier = Modifier.height(8.dp))

    if (isDiscovering) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp
            )
            Text(
                text = stringResource(R.string.connect_imap_discovery_searching),
                modifier = Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Button(
            onClick = onNext,
            modifier = Modifier.fillMaxWidth(),
            enabled = email.trim().isNotBlank()
        ) {
            Text(stringResource(R.string.connect_imap_next))
        }
    }
}

// ─── Step 2a: Password (config found) ──────────────────────────────

@Composable
private fun PasswordStep(
    email: String,
    password: String,
    displayName: String,
    onPasswordChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    discoveredConfig: DiscoveredImapConfig?,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onEditConfiguration: () -> Unit,
    onOpenYandexHelpPage: () -> Unit,
    onOpenYahooHelpPage: () -> Unit
) {
    val isYandexProvider = discoveredConfig?.providerType.equals("yandex", ignoreCase = true) ||
        isYandexAddress(email)
    val isYaaniProvider = discoveredConfig?.providerType.equals("yaanimail", ignoreCase = true) ||
        isYaaniAddress(email)
    val isYahooProvider = discoveredConfig?.providerType.equals("yahoo", ignoreCase = true) ||
        isYahooAddress(email)

    // Config result card
    if (discoveredConfig != null) {
        AutoDiscoveryConfigCard(
            config = discoveredConfig,
            onEditConfiguration = onEditConfiguration
        )
    }

    Spacer(modifier = Modifier.height(4.dp))

    OutlinedTextField(
        value = email,
        onValueChange = {},
        label = { Text(stringResource(R.string.email_address)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = false
    )

    OutlinedTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = { Text(stringResource(R.string.password)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true
    )
    if (isYandexProvider) {
        YandexAppPasswordNotice(
            onOpenYandexHelpPage = onOpenYandexHelpPage
        )
    }
    if (isYahooProvider) {
        YahooAppPasswordNotice(
            onOpenYahooHelpPage = onOpenYahooHelpPage
        )
    }
    if (isYaaniProvider) {
        YaaniMailNotice()
    }

    OutlinedTextField(
        value = displayName,
        onValueChange = onDisplayNameChange,
        label = { Text(stringResource(R.string.connect_imap_display_name)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = onConnect,
        enabled = !isConnecting && password.isNotBlank(),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isConnecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
        } else {
            Text(stringResource(R.string.connect_imap_connect_button))
        }
    }
}

// ─── Step 2b: OAuth (e.g. Yahoo) ────────────────────────────────────

@Composable
private fun OAuthStep(
    email: String,
    discoveredConfig: DiscoveredImapConfig?,
    isConnecting: Boolean,
    onSignIn: () -> Unit,
    onEditConfiguration: () -> Unit
) {
    if (discoveredConfig != null) {
        AutoDiscoveryConfigCard(
            config = discoveredConfig,
            onEditConfiguration = onEditConfiguration
        )
    }

    Spacer(modifier = Modifier.height(4.dp))

    OutlinedTextField(
        value = email,
        onValueChange = {},
        label = { Text(stringResource(R.string.email_address)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = false
    )

    Text(
        text = stringResource(R.string.connect_imap_oauth_redirect_message),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = onSignIn,
        enabled = !isConnecting,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error
        )
    ) {
        Text(stringResource(R.string.connect_imap_sign_in))
    }
}

// ─── Step 2c: Manual Setup ──────────────────────────────────────────

@Composable
private fun ManualSetupStep(
    email: String,
    password: String,
    displayName: String,
    imapHost: String,
    imapPort: String,
    imapTls: Boolean,
    imapUsername: String,
    smtpHost: String,
    smtpPort: String,
    smtpSecure: Boolean,
    smtpUsername: String,
    discoveredConfig: DiscoveredImapConfig?,
    isConnecting: Boolean,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onImapHostChange: (String) -> Unit,
    onImapPortChange: (String) -> Unit,
    onImapTlsChange: (Boolean) -> Unit,
    onImapUsernameChange: (String) -> Unit,
    onSmtpHostChange: (String) -> Unit,
    onSmtpPortChange: (String) -> Unit,
    onSmtpSecureChange: (Boolean) -> Unit,
    onSmtpUsernameChange: (String) -> Unit,
    onConnect: () -> Unit,
    onOpenYandexHelpPage: () -> Unit,
    onOpenYahooHelpPage: () -> Unit
) {
    val isYandexProvider = discoveredConfig?.providerType.equals("yandex", ignoreCase = true) ||
        isYandexAddress(email)
    val isYaaniProvider = discoveredConfig?.providerType.equals("yaanimail", ignoreCase = true) ||
        isYaaniAddress(email)
    val isYahooProvider = discoveredConfig?.providerType.equals("yahoo", ignoreCase = true) ||
        isYahooAddress(email)

    // Show "not found" or "edit" card
    if (discoveredConfig == null) {
        ConfigNotFoundCard()
    }

    OutlinedTextField(
        value = email,
        onValueChange = onEmailChange,
        label = { Text(stringResource(R.string.email_address)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        singleLine = true
    )

    OutlinedTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = { Text(stringResource(R.string.password)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true
    )
    if (isYandexProvider) {
        YandexAppPasswordNotice(
            onOpenYandexHelpPage = onOpenYandexHelpPage
        )
    }
    if (isYahooProvider) {
        YahooAppPasswordNotice(
            onOpenYahooHelpPage = onOpenYahooHelpPage
        )
    }
    if (isYaaniProvider) {
        YaaniMailNotice()
    }

    OutlinedTextField(
        value = displayName,
        onValueChange = onDisplayNameChange,
        label = { Text(stringResource(R.string.connect_imap_display_name)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    HorizontalDivider()

    // IMAP settings
    Text(
        text = stringResource(R.string.connect_imap_config_incoming),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )

    OutlinedTextField(
        value = imapHost,
        onValueChange = onImapHostChange,
        label = { Text(stringResource(R.string.imap_host)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    OutlinedTextField(
        value = imapPort,
        onValueChange = onImapPortChange,
        label = { Text(stringResource(R.string.connect_imap_imap_port)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true
    )

    OutlinedTextField(
        value = imapUsername,
        onValueChange = onImapUsernameChange,
        label = { Text(stringResource(R.string.connect_imap_imap_username)) },
        placeholder = { Text(stringResource(R.string.connect_imap_username_optional_placeholder)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.connect_imap_use_tls),
            style = MaterialTheme.typography.bodyLarge
        )
        Switch(checked = imapTls, onCheckedChange = onImapTlsChange)
    }

    HorizontalDivider()

    // SMTP settings
    Text(
        text = stringResource(R.string.connect_imap_config_outgoing),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )

    OutlinedTextField(
        value = smtpHost,
        onValueChange = onSmtpHostChange,
        label = { Text(stringResource(R.string.smtp_host)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    OutlinedTextField(
        value = smtpPort,
        onValueChange = onSmtpPortChange,
        label = { Text(stringResource(R.string.connect_imap_smtp_port)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true
    )

    OutlinedTextField(
        value = smtpUsername,
        onValueChange = onSmtpUsernameChange,
        label = { Text(stringResource(R.string.connect_imap_smtp_username)) },
        placeholder = { Text(stringResource(R.string.connect_imap_username_optional_placeholder)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.connect_imap_use_ssl),
            style = MaterialTheme.typography.bodyLarge
        )
        Switch(checked = smtpSecure, onCheckedChange = onSmtpSecureChange)
    }

    Spacer(modifier = Modifier.height(8.dp))

    Button(
        onClick = onConnect,
        enabled = !isConnecting,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isConnecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
        } else {
            Text(stringResource(R.string.connect_imap_connect_button))
        }
    }
}

@Composable
private fun YandexAppPasswordNotice(
    onOpenYandexHelpPage: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.connect_imap_yandex_app_password_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = onOpenYandexHelpPage,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(stringResource(R.string.connect_imap_yandex_open_help))
        }
    }
}

@Composable
private fun YahooAppPasswordNotice(
    onOpenYahooHelpPage: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.connect_imap_yahoo_app_password_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = onOpenYahooHelpPage,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(stringResource(R.string.connect_imap_yahoo_open_help))
        }
    }
}

@Composable
private fun YaaniMailNotice() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)
    ) {
        Text(
            text = stringResource(R.string.connect_imap_yaani_app_password_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ─── Config Result Cards ────────────────────────────────────────────

/**
 * Thunderbird-style collapsible card showing discovered IMAP/SMTP settings.
 * "Configuration found / Configure automatically" header with expandable details.
 */
@Composable
private fun AutoDiscoveryConfigCard(
    config: DiscoveredImapConfig,
    onEditConfiguration: () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(!config.isTrusted) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable { expanded = !expanded },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.connect_imap_config_found_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.connect_imap_config_found_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Expandable body with server details
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Incoming IMAP
                    ServerSettingsSection(
                        title = stringResource(R.string.connect_imap_config_incoming),
                        host = config.imapHost,
                        port = config.imapPort,
                        security = if (config.imapTls) "SSL/TLS" else "None",
                        username = config.imapUsername
                    )

                    // Outgoing SMTP
                    ServerSettingsSection(
                        title = stringResource(R.string.connect_imap_config_outgoing),
                        host = config.smtpHost,
                        port = config.smtpPort,
                        security = if (config.smtpSecure) "SSL/TLS" else "STARTTLS",
                        username = config.smtpUsername
                    )

                    // "Edit configuration" button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onEditConfiguration) {
                            Text(
                                text = stringResource(R.string.connect_imap_edit_configuration),
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A section showing server host, port, security and username.
 * Used inside the collapsible config card.
 */
@Composable
private fun ServerSettingsSection(
    title: String,
    host: String,
    port: Int,
    security: String,
    username: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = buildAnnotatedString {
                val parts = title.split(" ")
                if (parts.size >= 2) {
                    append(parts[0])
                    append(" ")
                    withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(parts.drop(1).joinToString(" "))
                    }
                    append(" ")
                    append(stringResource(R.string.connect_imap_config_label_configuration))
                } else {
                    withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(title)
                    }
                }
            },
            style = MaterialTheme.typography.bodyMedium
        )

        Text(
            text = buildAnnotatedString {
                append(stringResource(R.string.connect_imap_config_label_server))
                append(": ")
                // Bold the domain part after the first dot
                val dotIndex = host.indexOf('.')
                if (dotIndex > 0) {
                    append(host.substring(0, dotIndex + 1))
                    withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(host.substring(dotIndex + 1))
                    }
                } else {
                    append(host)
                }
                append(":$port")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text(
            text = "${stringResource(R.string.connect_imap_config_label_security)}: $security",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (username.isNotBlank()) {
            Text(
                text = "${stringResource(R.string.connect_imap_config_label_username)}: $username",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * "Configuration not found / Configure manually" card — non-expandable.
 */
@Composable
private fun ConfigNotFoundCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Column(
                modifier = Modifier.padding(start = 12.dp)
            ) {
                Text(
                    text = stringResource(R.string.connect_imap_config_not_found_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.connect_imap_config_not_found_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Error card shown when auto-discovery fails on the email step.
 */
@Composable
private fun DiscoveryErrorCard(
    message: String,
    onRetry: () -> Unit,
    onContinueManually: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = message,
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onContinueManually) {
                    Text(stringResource(R.string.connect_imap_continue_manually))
                }
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.connect_imap_discovery_retry))
                }
            }
        }
    }
}
