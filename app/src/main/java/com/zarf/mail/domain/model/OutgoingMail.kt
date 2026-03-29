package com.zarf.mail.domain.model

data class OutgoingMail(
    val to: List<String>,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String,
    val bodyText: String?,
    val bodyHtml: String?,
    val attachments: List<Attachment> = emptyList(),
    val inReplyTo: String? = null,
    val references: String? = null
)
