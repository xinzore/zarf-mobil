package com.zarf.mail.domain.model

import java.util.Date

data class Email(
    val id: String,
    val uid: Int = 0,
    val subject: String = "(Konu Yok)",
    val messageId: String? = null,
    val inReplyTo: String? = null,
    val referencesHeader: String? = null,
    val threadId: String = "",
    val from: EmailAddress = EmailAddress("", ""),
    val to: List<EmailAddress> = emptyList(),
    val date: Date = Date(),
    val text: String? = null,
    val html: String? = null,
    val folder: String = "inbox",
    val read: Boolean = false,
    val starred: Boolean = false,
    val threadCount: Int = 1,
    val avatarSenderEmail: String? = null,
    val hasAttachments: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
    val accountEmail: String = ""
)

data class EmailAddress(
    val name: String,
    val email: String
)

data class Attachment(
    val id: String,
    val name: String,
    val type: String = "application/octet-stream",
    val size: String = "Unknown",
    val content: String? = null // base64
)
