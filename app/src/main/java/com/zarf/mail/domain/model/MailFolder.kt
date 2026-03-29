package com.zarf.mail.domain.model

enum class FolderType {
    INBOX,
    SENT,
    DRAFTS,
    TRASH,
    SPAM,
    ARCHIVE,
    USER_CREATED
}

data class MailFolder(
    val id: String,
    val name: String,
    val type: FolderType,
    val unreadCount: Int = 0,
    val totalCount: Int = 0
)
