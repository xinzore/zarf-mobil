package com.zarf.mail.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey
    val id: String,
    val email: String,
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
    val receiveProtocol: String = "imap",
    val name: String? = null,
    val avatar: String? = null,
    val color: String? = null,
    val isActive: Boolean = false,
    val type: String = "imap", // imap, google, microsoft, yahoo
    val createdAt: Long = System.currentTimeMillis()
)
