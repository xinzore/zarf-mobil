package com.zarf.mail.ui.screens.connect

import android.content.Context
import android.util.Patterns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zarf.mail.R
import com.zarf.mail.data.autodiscovery.DiscoveredImapConfig
import com.zarf.mail.data.autodiscovery.ImapAutoConfigService
import com.zarf.mail.data.autodiscovery.ImapAutoDiscoveryResult
import com.zarf.mail.auth.YahooAuthManager
import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.data.provider.ImapMailProvider
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.domain.model.EmailAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.mail.AuthenticationFailedException

/**
 * Thunderbird-style step-based config flow.
 */
enum class ImapConfigStep {
    EMAIL_ADDRESS,   // Step 1: only email input
    PASSWORD,        // Auto-discovery found config, ask for password
    OAUTH,           // OAuth required (e.g. Yahoo)
    MANUAL_SETUP     // Config not found or user chose "edit configuration"
}

enum class ImapDiscoveryState {
    IDLE,
    SEARCHING,
    FOUND,
    NOT_FOUND,
    ERROR
}

data class ImapSetupUiState(
    val configStep: ImapConfigStep = ImapConfigStep.EMAIL_ADDRESS,
    val isConnecting: Boolean = false,
    val isDiscovering: Boolean = false,
    val isConnected: Boolean = false,
    val error: String? = null,
    val discoveryState: ImapDiscoveryState = ImapDiscoveryState.IDLE,
    val discoveryMessage: String? = null,
    val discoveredConfig: DiscoveredImapConfig? = null
)

@HiltViewModel
class ImapSetupViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val imapMailProvider: ImapMailProvider,
    private val autoConfigService: ImapAutoConfigService,
    val yahooAuthManager: YahooAuthManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImapSetupUiState())
    val uiState: StateFlow<ImapSetupUiState> = _uiState.asStateFlow()

    private var lastDiscoveryEmail: String? = null
    private var discoveryJob: Job? = null
    private var activeDiscoveryEmail: String? = null

    fun isYahooEmail(email: String): Boolean {
        val normalized = email.trim().lowercase(Locale.ROOT)
        return normalized.endsWith("@yahoo.com") || normalized.endsWith("@ymail.com")
    }

    /**
     * Called when user presses "Next" on the email-address step.
     * Validates email, then triggers auto-discovery.
     */
    fun submitEmail(email: String) {
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        if (!Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
            _uiState.update {
                it.copy(error = context.getString(R.string.connect_imap_error_invalid_email))
            }
            return
        }
        discoverConfiguration(normalizedEmail, force = false)
    }

    fun discoverConfiguration(email: String, force: Boolean = false) {
        if (!FeatureFlags.isImapRolloutEnabled) return

        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        if (!Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
            return
        }

        if (!force && lastDiscoveryEmail == normalizedEmail && _uiState.value.discoveryState == ImapDiscoveryState.FOUND) {
            return
        }

        discoveryJob?.cancel()
        activeDiscoveryEmail = normalizedEmail

        discoveryJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDiscovering = true,
                    discoveryState = ImapDiscoveryState.SEARCHING,
                    discoveryMessage = context.getString(R.string.connect_imap_discovery_searching),
                    error = null
                )
            }

            when (val result = autoConfigService.discover(normalizedEmail)) {
                is ImapAutoDiscoveryResult.Found -> {
                    if (activeDiscoveryEmail != normalizedEmail) return@launch
                    lastDiscoveryEmail = normalizedEmail
                    val config = result.config

                    // Temporary: Yahoo also uses IMAP + app password flow.
                    val nextStep = ImapConfigStep.PASSWORD

                    _uiState.update {
                        it.copy(
                            isDiscovering = false,
                            discoveryState = ImapDiscoveryState.FOUND,
                            discoveryMessage = buildDiscoveryMessage(config),
                            discoveredConfig = config,
                            configStep = nextStep
                        )
                    }
                }

                ImapAutoDiscoveryResult.NotFound -> {
                    if (activeDiscoveryEmail != normalizedEmail) return@launch
                    lastDiscoveryEmail = normalizedEmail
                    _uiState.update {
                        it.copy(
                            isDiscovering = false,
                            discoveryState = ImapDiscoveryState.NOT_FOUND,
                            discoveryMessage = context.getString(R.string.connect_imap_discovery_not_found),
                            discoveredConfig = null,
                            configStep = ImapConfigStep.MANUAL_SETUP
                        )
                    }
                }

                is ImapAutoDiscoveryResult.Error -> {
                    if (activeDiscoveryEmail != normalizedEmail) return@launch
                    lastDiscoveryEmail = normalizedEmail
                    _uiState.update {
                        it.copy(
                            isDiscovering = false,
                            discoveryState = ImapDiscoveryState.ERROR,
                            discoveryMessage = context.getString(
                                R.string.connect_imap_discovery_error,
                                result.message.ifBlank { "-" }
                            ),
                            discoveredConfig = null,
                            // Stay on EMAIL_ADDRESS step so user can retry or go manual
                            configStep = ImapConfigStep.EMAIL_ADDRESS
                        )
                    }
                }
            }
        }
    }

    /**
     * Navigate back within the step-based flow.
     */
    fun onBack() {
        val currentStep = _uiState.value.configStep
        when (currentStep) {
            ImapConfigStep.EMAIL_ADDRESS -> {
                // Will be handled by the screen's onBack callback
            }
            ImapConfigStep.PASSWORD,
            ImapConfigStep.OAUTH,
            ImapConfigStep.MANUAL_SETUP -> {
                // Go back to email address step, reset discovery
                resetDiscovery()
            }
        }
    }

    /**
     * Switch to manual setup — e.g. when user taps "Edit configuration" or
     * "Continue manually" after an error.
     */
    fun switchToManualSetup() {
        _uiState.update {
            it.copy(
                configStep = ImapConfigStep.MANUAL_SETUP,
                error = null
            )
        }
    }

    fun resetDiscovery() {
        discoveryJob?.cancel()
        activeDiscoveryEmail = null
        lastDiscoveryEmail = null
        _uiState.update {
            it.copy(
                configStep = ImapConfigStep.EMAIL_ADDRESS,
                isDiscovering = false,
                discoveryState = ImapDiscoveryState.IDLE,
                discoveryMessage = null,
                discoveredConfig = null,
                error = null
            )
        }
    }

    fun connectWithImap(
        displayName: String,
        email: String,
        password: String,
        imapHost: String,
        imapPortInput: String,
        imapTls: Boolean,
        imapUsername: String,
        smtpHost: String,
        smtpPortInput: String,
        smtpSecure: Boolean,
        smtpUsername: String,
        accountType: String
    ) {
        viewModelScope.launch {
            if (!FeatureFlags.isImapRolloutEnabled) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_rollout_disabled))
                }
                return@launch
            }

            val normalizedEmail = email.trim().lowercase(Locale.ROOT)
            val trimmedPassword = password.trim()
            val trimmedImapHost = imapHost.trim()
            val trimmedSmtpHost = smtpHost.trim()
            val normalizedImapUsername = imapUsername.trim().ifBlank { normalizedEmail }
            val normalizedSmtpUsername = smtpUsername.trim().ifBlank { normalizedEmail }
            val normalizedType = accountType.trim().ifBlank { "imap" }.lowercase(Locale.ROOT)

            if (
                normalizedEmail.isBlank() ||
                trimmedPassword.isBlank() ||
                trimmedImapHost.isBlank() ||
                trimmedSmtpHost.isBlank()
            ) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_error_required_fields))
                }
                return@launch
            }

            if (!Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_error_invalid_email))
                }
                return@launch
            }

            val imapPort = parsePort(imapPortInput, defaultValue = if (imapTls) 993 else 143)
            val smtpPort = parsePort(smtpPortInput, defaultValue = if (smtpSecure) 465 else 587)
            if (imapPort == null || smtpPort == null) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_error_invalid_port))
                }
                return@launch
            }

            _uiState.update { it.copy(isConnecting = true, error = null) }

            val account = EmailAccount(
                email = normalizedEmail,
                password = trimmedPassword,
                host = trimmedImapHost,
                port = imapPort,
                tls = imapTls,
                imapHost = trimmedImapHost,
                imapPort = imapPort,
                imapTls = imapTls,
                imapUsername = normalizedImapUsername,
                smtpHost = trimmedSmtpHost,
                smtpPort = smtpPort,
                smtpSecure = smtpSecure,
                smtpUsername = normalizedSmtpUsername,
                receiveProtocol = "imap",
                type = if (FeatureFlags.isImapProviderType(normalizedType)) normalizedType else "imap",
                name = displayName.trim().ifBlank { normalizedEmail.substringBefore("@") }
            )

            try {
                // Validate credentials/host before persisting account.
                imapMailProvider.getFolders(account)
                accountRepository.addAccount(account)
                _uiState.update { it.copy(isConnecting = false, isConnected = true) }
            } catch (e: Exception) {
                val detail = e.message.orEmpty().ifBlank { "-" }
                val isYandexType = normalizedType == "yandex" ||
                    normalizedEmail.endsWith("@yandex.com") ||
                    normalizedEmail.endsWith("@yandex.ru") ||
                    normalizedEmail.endsWith("@ya.ru") ||
                    normalizedEmail.endsWith("@yandex.com.tr")
                val isYaaniType = normalizedType == "yaanimail" ||
                    normalizedEmail.endsWith("@yaani.com") ||
                    normalizedEmail.endsWith("@superonline.com")
                val isYahooType = normalizedType == "yahoo" ||
                    normalizedEmail.endsWith("@yahoo.com") ||
                    normalizedEmail.endsWith("@ymail.com")
                val isAuthError = e is AuthenticationFailedException ||
                    detail.contains("AUTHENTICATIONFAILED", ignoreCase = true) ||
                    detail.contains("invalid credentials", ignoreCase = true) ||
                    detail.contains("IMAP is disabled", ignoreCase = true)
                val errorMessage = if (isYandexType && isAuthError) {
                    context.getString(R.string.connect_imap_yandex_signin_failed)
                } else if (isYahooType && isAuthError) {
                    context.getString(R.string.connect_imap_yahoo_signin_failed)
                } else if (isYaaniType && isAuthError) {
                    context.getString(R.string.connect_imap_yaani_signin_failed)
                } else {
                    context.getString(R.string.connect_imap_signin_failed, detail)
                }
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        error = errorMessage
                    )
                }
            }
        }
    }

    fun connectYahooWithOauth(
        displayName: String,
        email: String,
        oauthCode: String,
        oauthState: String? = null
    ) {
        viewModelScope.launch {
            if (!FeatureFlags.isImapRolloutEnabled) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_rollout_disabled))
                }
                return@launch
            }

            val normalizedEmail = email.trim().lowercase(Locale.ROOT)
            if (!Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
                _uiState.update {
                    it.copy(error = context.getString(R.string.connect_imap_error_invalid_email))
                }
                return@launch
            }

            _uiState.update { it.copy(isConnecting = true, error = null) }

            try {
                val oauth = yahooAuthManager.handleAuthCode(
                    code = oauthCode,
                    state = oauthState
                )

                val account = EmailAccount(
                    email = normalizedEmail,
                    password = null,
                    host = "imap.mail.yahoo.com",
                    port = 993,
                    tls = true,
                    imapHost = "imap.mail.yahoo.com",
                    imapPort = 993,
                    imapTls = true,
                    imapUsername = normalizedEmail,
                    smtpHost = "smtp.mail.yahoo.com",
                    smtpPort = 465,
                    smtpSecure = true,
                    smtpUsername = normalizedEmail,
                    receiveProtocol = "imap",
                    type = "yahoo",
                    accessToken = oauth.accessToken,
                    refreshToken = oauth.refreshToken,
                    name = displayName.trim().ifBlank { normalizedEmail.substringBefore("@") }
                )

                // Validate OAuth token against IMAP before persisting.
                imapMailProvider.getFolders(account)
                accountRepository.addAccount(account)
                _uiState.update { it.copy(isConnecting = false, isConnected = true) }
            } catch (e: Exception) {
                val detail = e.message.orEmpty().ifBlank { "-" }
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        error = context.getString(R.string.connect_yahoo_signin_failed, detail)
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun setError(message: String) {
        _uiState.update { it.copy(error = message) }
    }

    private fun buildDiscoveryMessage(config: DiscoveredImapConfig): String {
        return when {
            config.oauthOnly -> context.getString(R.string.connect_imap_discovery_oauth_only)
            !config.isTrusted -> context.getString(R.string.connect_imap_discovery_untrusted)
            else -> context.getString(R.string.connect_imap_discovery_found)
        }
    }

    private fun parsePort(input: String, defaultValue: Int): Int? {
        if (input.isBlank()) return defaultValue
        val parsed = input.toIntOrNull() ?: return null
        return parsed.takeIf { it in 1..65535 }
    }
}
