package com.zarf.mail.data.local.dao

import androidx.room.*
import com.zarf.mail.data.local.entity.EmailEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface EmailDao {

    @Query(
        """
        SELECT 
            id, uid, subject, messageId, inReplyTo, referencesHeader, threadId,
            fromName, fromEmail, toJson, date,
            CASE WHEN text IS NULL THEN NULL ELSE substr(text, 1, 4000) END AS text,
            NULL AS html,
            folder, read, starred, hasAttachments,
            '[]' AS attachmentsJson,
            accountEmail, syncedAt
        FROM emails
        WHERE accountEmail = :accountEmail AND lower(folder) = lower(:folder)
        ORDER BY date DESC
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun getEmails(accountEmail: String, folder: String, limit: Int = 1000, offset: Int = 0): List<EmailEntity>

    @Query(
        """
        SELECT 
            id, uid, subject, messageId, inReplyTo, referencesHeader, threadId,
            fromName, fromEmail, toJson, date,
            CASE WHEN text IS NULL THEN NULL ELSE substr(text, 1, 4000) END AS text,
            NULL AS html,
            folder, read, starred, hasAttachments,
            '[]' AS attachmentsJson,
            accountEmail, syncedAt
        FROM emails
        WHERE accountEmail = :accountEmail
        ORDER BY date DESC
        LIMIT :limit
        """
    )
    suspend fun getAllEmails(accountEmail: String, limit: Int = 1000): List<EmailEntity>

    @Query(
        """
        SELECT 
            id, uid, subject, messageId, inReplyTo, referencesHeader, threadId,
            fromName, fromEmail, toJson, date,
            CASE WHEN text IS NULL THEN NULL ELSE substr(text, 1, 4000) END AS text,
            NULL AS html,
            folder, read, starred, hasAttachments,
            '[]' AS attachmentsJson,
            accountEmail, syncedAt
        FROM emails
        WHERE accountEmail = :accountEmail AND lower(folder) = lower(:folder)
        ORDER BY date DESC
        """
    )
    fun observeEmails(accountEmail: String, folder: String): Flow<List<EmailEntity>>

    @Query("SELECT * FROM emails WHERE id = :id")
    suspend fun getEmailById(id: String): EmailEntity?

    @Query("SELECT COUNT(*) FROM emails WHERE accountEmail = :accountEmail AND lower(folder) = lower(:folder)")
    suspend fun getEmailCount(accountEmail: String, folder: String): Int

    @Query("SELECT COUNT(*) FROM emails WHERE accountEmail = :accountEmail AND starred = 1")
    suspend fun getStarredCount(accountEmail: String): Int

    @Query("SELECT COUNT(*) FROM emails WHERE accountEmail = :accountEmail AND lower(folder) = lower(:folder) AND read = 0")
    suspend fun getUnreadCount(accountEmail: String, folder: String): Int

    @Query("SELECT COUNT(*) FROM emails WHERE accountEmail = :accountEmail AND read = 0")
    fun observeUnreadCount(accountEmail: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEmails(emails: List<EmailEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEmail(email: EmailEntity)

    @Update
    suspend fun updateEmail(email: EmailEntity)

    @Query("UPDATE emails SET read = :read WHERE id = :id")
    suspend fun setRead(id: String, read: Boolean)

    @Query("UPDATE emails SET read = :read WHERE accountEmail = :accountEmail AND threadId = :threadId")
    suspend fun setReadByThread(accountEmail: String, threadId: String, read: Boolean)

    @Query("UPDATE emails SET starred = :starred WHERE id = :id")
    suspend fun setStarred(id: String, starred: Boolean)

    @Query("UPDATE emails SET folder = :folder WHERE id = :id")
    suspend fun moveToFolder(id: String, folder: String)

    @Query("DELETE FROM emails WHERE id = :id")
    suspend fun deleteEmail(id: String)

    @Query("DELETE FROM emails WHERE id IN (:ids)")
    suspend fun deleteEmails(ids: List<String>)

    @Query("DELETE FROM emails WHERE accountEmail = :accountEmail")
    suspend fun deleteAllForAccount(accountEmail: String)

    @Query(
        """
        SELECT 
            id, uid, subject, messageId, inReplyTo, referencesHeader, threadId,
            fromName, fromEmail, toJson, date,
            CASE WHEN text IS NULL THEN NULL ELSE substr(text, 1, 4000) END AS text,
            NULL AS html,
            folder, read, starred, hasAttachments,
            '[]' AS attachmentsJson,
            accountEmail, syncedAt
        FROM emails
        WHERE accountEmail = :accountEmail
          AND (
            subject LIKE '%' || :query || '%'
            OR fromName LIKE '%' || :query || '%'
            OR fromEmail LIKE '%' || :query || '%'
            OR text LIKE '%' || :query || '%'
          )
        ORDER BY date DESC
        LIMIT :limit
        """
    )
    suspend fun searchEmails(accountEmail: String, query: String, limit: Int = 50): List<EmailEntity>

    @Query(
        """
        SELECT 
            id, uid, subject, messageId, inReplyTo, referencesHeader, threadId,
            fromName, fromEmail, toJson, date,
            CASE WHEN text IS NULL THEN NULL ELSE substr(text, 1, 4000) END AS text,
            NULL AS html,
            folder, read, starred, hasAttachments,
            '[]' AS attachmentsJson,
            accountEmail, syncedAt
        FROM emails
        WHERE accountEmail = :accountEmail AND starred = 1
        ORDER BY date DESC
        LIMIT :limit
        """
    )
    suspend fun getStarredEmails(accountEmail: String, limit: Int = 1000): List<EmailEntity>

    @Query("SELECT * FROM emails WHERE accountEmail = :accountEmail AND threadId = :threadId ORDER BY date ASC")
    suspend fun getEmailsByThread(accountEmail: String, threadId: String): List<EmailEntity>

    @Query("SELECT * FROM emails WHERE accountEmail = :accountEmail AND threadId = :threadId ORDER BY date DESC LIMIT 1")
    suspend fun getLatestEmailByThread(accountEmail: String, threadId: String): EmailEntity?

    @Query("SELECT MAX(uid) FROM emails WHERE accountEmail = :accountEmail AND lower(folder) = lower(:folder)")
    suspend fun getMaxUid(accountEmail: String, folder: String): Int?
}
