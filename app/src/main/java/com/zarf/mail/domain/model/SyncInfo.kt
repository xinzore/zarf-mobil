package com.zarf.mail.domain.model

import java.util.Date

data class SyncInfo(
    val lastSyncUid: Int = 0,
    val totalCount: Int = 0,
    val lastSyncDate: Date? = null,
    val syncToken: String? = null,
    val uidValidity: Long? = null,
    val highestModSeq: Long? = null,
    val visibleLimit: Int = 100,
    val hasMoreMessages: Boolean = false,
    val isSyncing: Boolean = false
)
