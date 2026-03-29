package com.zarf.mail.data.autodiscovery

enum class AutoConfigConnectionSecurity {
    SSL_TLS,
    STARTTLS,
    NONE
}

enum class AutoConfigAuthType {
    OAUTH2,
    PASSWORD_CLEAR,
    PASSWORD_ENCRYPTED,
    UNKNOWN
}

data class AutoConfigServerSettings(
    val host: String,
    val port: Int,
    val security: AutoConfigConnectionSecurity,
    val username: String,
    val authTypes: List<AutoConfigAuthType>
) {
    val supportsPassword: Boolean
        get() = authTypes.any {
            it == AutoConfigAuthType.PASSWORD_CLEAR || it == AutoConfigAuthType.PASSWORD_ENCRYPTED
        }

    val supportsOAuth2: Boolean
        get() = authTypes.any { it == AutoConfigAuthType.OAUTH2 }
}

data class DiscoveredImapConfig(
    val providerType: String,
    val imapHost: String,
    val imapPort: Int,
    val imapTls: Boolean,
    val imapUsername: String,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecure: Boolean,
    val smtpUsername: String,
    val source: String,
    val isTrusted: Boolean,
    val oauthOnly: Boolean
)

sealed interface ImapAutoDiscoveryResult {
    data class Found(val config: DiscoveredImapConfig) : ImapAutoDiscoveryResult
    object NotFound : ImapAutoDiscoveryResult
    data class Error(val message: String) : ImapAutoDiscoveryResult
}
