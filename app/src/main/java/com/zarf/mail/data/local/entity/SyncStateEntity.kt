package com.zarf.mail.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_states", primaryKeys = ["accountEmail", "folderName"])
data class SyncStateEntity(
    val accountEmail: String,
    val folderName: String = "INBOX",
    val lastSyncUid: Int = 0,
    val totalEmails: Int = 0,
    val lastSyncDate: Long = 0,
    val syncToken: String? = null,
    val uidValidity: Long? = null,
    val highestModSeq: Long? = null,
    val visibleLimit: Int = 100,
    val hasMoreMessages: Boolean = false
)
