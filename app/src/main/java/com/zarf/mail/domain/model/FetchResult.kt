package com.zarf.mail.domain.model

data class FetchResult(
    val emails: List<Email>,
    val totalCount: Int,
    val lastUid: Int,
    val hasMore: Boolean,
    val nextPageToken: String? = null,
    val syncToken: String? = null,
    val uidValidity: Long? = null,
    val highestModSeq: Long? = null,
    val removedEmailIds: List<String> = emptyList(),
    val isDeltaSync: Boolean = false
)
