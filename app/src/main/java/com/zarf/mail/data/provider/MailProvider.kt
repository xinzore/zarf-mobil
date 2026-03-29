package com.zarf.mail.data.provider

import com.zarf.mail.domain.model.Attachment
import com.zarf.mail.domain.model.Email
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.FetchResult
import com.zarf.mail.domain.model.MailFolder
import com.zarf.mail.domain.model.OutgoingMail

interface MailProvider {
    suspend fun getFolders(account: EmailAccount): List<MailFolder>
    
    suspend fun getMessages(
        account: EmailAccount,
        folderId: String,
        limit: Int = 20,
        pageToken: String? = null,
        query: String? = null
    ): FetchResult
    
    suspend fun getMessageDetail(
        account: EmailAccount,
        messageId: String,
        folderId: String
    ): Email?

    suspend fun downloadAttachment(
        account: EmailAccount,
        messageId: String,
        folderId: String,
        attachment: Attachment
    ): Attachment? = null

    suspend fun getDeltaMessages(
        account: EmailAccount,
        folderId: String,
        syncToken: String?,
        limit: Int = 100
    ): FetchResult? = null
    
    
    suspend fun sendEmail(
        account: EmailAccount,
        outgoingMail: OutgoingMail
    )

    suspend fun deleteEmail(account: EmailAccount, messageId: String, folderId: String)
    suspend fun moveEmail(account: EmailAccount, messageId: String, sourceFolderId: String, destFolderId: String)
    suspend fun markAsRead(account: EmailAccount, messageId: String, folderId: String, isRead: Boolean)
    suspend fun setStarred(account: EmailAccount, messageId: String, folderId: String, isStarred: Boolean)
}
