package com.zarf.mail.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "emails",
    indices = [
        Index(value = ["accountEmail", "folder"]),
        Index(value = ["accountEmail", "uid", "folder"]),
        Index(value = ["accountEmail", "threadId"]),
        Index(value = ["date"]),
        Index(value = ["read"])
    ]
)
data class EmailEntity(
    @PrimaryKey
    val id: String,
    val uid: Int = 0,
    val subject: String = "",
    val messageId: String? = null,
    val inReplyTo: String? = null,
    val referencesHeader: String? = null,
    val threadId: String = "",
    val fromName: String = "",
    val fromEmail: String = "",
    val toJson: String = "[]", // JSON array of {name, email}
    val date: Long = System.currentTimeMillis(),
    val text: String? = null,
    val html: String? = null,
    val folder: String = "inbox",
    val read: Boolean = false,
    val starred: Boolean = false,
    val hasAttachments: Boolean = false,
    val attachmentsJson: String = "[]", // JSON array
    val accountEmail: String = "",
    val syncedAt: Long = System.currentTimeMillis()
)
