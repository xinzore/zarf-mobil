package com.zarf.mail.domain.model

data class EmailAccount(
    val id: String = "",
    val email: String = "",
    val password: String? = null,
    val host: String = "",
    val port: Int = 993,
    val tls: Boolean = true,
    val imapHost: String? = null,
    val imapPort: Int? = null,
    val imapTls: Boolean? = null,
    val imapUsername: String? = null,
    val smtpHost: String? = null,
    val smtpPort: Int? = null,
    val smtpSecure: Boolean? = null,
    val smtpUsername: String? = null,
    val popHost: String? = null,
    val popPort: Int? = null,
    val popTls: Boolean? = null,
    val receiveProtocol: String = "imap", // "imap" or "pop"
    val name: String? = null,
    val avatar: String? = null,
    val color: String? = null,
    val isActive: Boolean = false,
    val type: String = "imap", // "imap", "google", "microsoft", "yahoo"
    val accessToken: String? = null,
    val refreshToken: String? = null
) {
    val displayName: String
        get() = name ?: email.substringBefore("@")

    val imapHostResolved: String
        get() = imapHost ?: host

    val imapPortResolved: Int
        get() = imapPort ?: port

    val imapTlsResolved: Boolean
        get() = imapTls ?: tls

    val smtpHostResolved: String
        get() = smtpHost ?: host.replace("imap", "smtp")

    val smtpPortResolved: Int
        get() = smtpPort ?: if (smtpSecure == true) 465 else 587

    val smtpSecureResolved: Boolean
        get() = smtpSecure ?: false

    val imapUsernameResolved: String
        get() = imapUsername?.takeIf { it.isNotBlank() } ?: email

    val smtpUsernameResolved: String
        get() = smtpUsername?.takeIf { it.isNotBlank() } ?: email
}
