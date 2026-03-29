package com.zarf.mail.worker

import android.Manifest
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.zarf.mail.MainActivity
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.data.repository.EmailRepository
import com.zarf.mail.domain.model.Email
import com.zarf.mail.R
import com.zarf.mail.receiver.EmailNotificationActionReceiver
import com.zarf.mail.ui.i18n.LocaleManager
import org.jsoup.Jsoup
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.Locale
import java.util.concurrent.TimeUnit

@HiltWorker
class EmailSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val emailRepository: EmailRepository,
    private val accountRepository: AccountRepository
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME = "email_sync"
        const val CHANNEL_ID = "zarf_new_email"
        private const val TAG = "EmailSyncWorker"
        private const val MAX_INDIVIDUAL_NOTIFICATIONS = 5
        private const val NOTIFICATION_PREFS = "zarf_notification_state"
        private const val SETTINGS_PREFS = "zarf_settings"
        private val IMAGE_PLACEHOLDER_REGEX = Regex("""\[\s*image:[^\]]*]""", RegexOption.IGNORE_CASE)
        private val MARKDOWN_LINK_REGEX = Regex("""\[(.+?)]\((https?://[^)\s]+)\)""", setOf(RegexOption.IGNORE_CASE))
        private val MARKDOWN_IMAGE_REGEX = Regex("""!\[[^\]]*]\(([^)\s]+)\)""", setOf(RegexOption.IGNORE_CASE))
        private val URL_REGEX = Regex("""https?://\S+""", setOf(RegexOption.IGNORE_CASE))
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val CSS_PROPERTY_PREFIX_REGEX = Regex(
            """^(margin|padding|font|color|background|line-height|text-|display|width|height|max-|min-|border|letter-spacing|word-break|white-space|float|clear|position)\b""",
            RegexOption.IGNORE_CASE
        )
        private val CSS_NOISE_TOKENS = listOf(
            "a[href",
            "text-decoration",
            "padding:",
            "margin:",
            "font-family:",
            "line-height:",
            "@media",
            "@font-face",
            "body {",
            "table {",
            ".mail-address"
        )

        fun enqueuePeriodicSync(context: Context, intervalMinutes: Long = 15) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<EmailSyncWorker>(
                intervalMinutes, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.REPLACE,
                request
            )
        }

        fun enqueueOneTimeSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<EmailSyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueue(request)
        }

        fun createNotificationChannel(context: Context) {
            val localizedContext = LocaleManager.wrapContext(context)
            val channel = NotificationChannel(
                CHANNEL_ID,
                localizedContext.getString(R.string.notification_channel_new_email_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = localizedContext.getString(R.string.notification_channel_new_email_desc)
            }

            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private val notificationPrefs by lazy {
        applicationContext.getSharedPreferences(NOTIFICATION_PREFS, Context.MODE_PRIVATE)
    }
    private val localizedContext by lazy {
        LocaleManager.wrapContext(applicationContext)
    }

    override suspend fun doWork(): Result {
        return try {
            val accounts = accountRepository.getAllAccounts()

            val foldersToSync = listOf("inbox", "sent", "drafts", "archive", "trash", "spam")
            val notificationsEnabled = areNotificationsEnabled()

            for (account in accounts) {
                // Sync using local folder keys; each provider maps them to remote IDs.
                for (folderName in foldersToSync) {
                    try {
                        // Use normalized local names for storage key: "inbox", "sent", "archive"...
                        val normalizedKey = folderName
                        
                        // We pass "folderName" (e.g. "Sent") to repository.
                        // Repository uses provider which handles folder mapping/ID resolution.
                        
                        val fetchResult = emailRepository.syncFolder(
                            account = account,
                            folder = folderName,
                            limit = 50,
                            allowDelta = false
                        )

                        if (normalizedKey == "inbox" && notificationsEnabled) {
                            handleInboxNotifications(account.email, fetchResult.emails)
                        }

                        emailRepository.applySyncResult(fetchResult)
                        accountRepository.updateSyncState(
                            account.email,
                            normalizedKey,
                            fetchResult.lastUid,
                            fetchResult.totalCount,
                            fetchResult.syncToken,
                            fetchResult.uidValidity,
                            fetchResult.highestModSeq
                        )
                    } catch (e: Exception) {
                        // Log error but continue with next folder/account
                        Log.e(TAG, "Sync failed for account=${account.email}, folder=$folderName", e)
                    }
                }
            }

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Worker failed", e)
            Result.retry()
        }
    }


    private fun handleInboxNotifications(accountEmail: String, inboxEmails: List<Email>) {
        if (!canPostNotifications()) return

        val sortedInbox = inboxEmails
            .asSequence()
            .sortedByDescending { it.date.time }
            .toList()

        val unread = sortedInbox
            .asSequence()
            .filter { !it.read }
            .sortedByDescending { it.date.time }
            .toList()

        val newestInboxTimestamp = sortedInbox.firstOrNull()?.date?.time ?: 0L
        val newestInboxIds = if (newestInboxTimestamp > 0L) {
            sortedInbox
                .asSequence()
                .filter { it.date.time == newestInboxTimestamp }
                .map { it.id }
                .toSet()
        } else {
            emptySet()
        }

        if (!isNotificationStateInitialized(accountEmail)) {
            setNotificationStateInitialized(accountEmail, true)
            if (newestInboxTimestamp > 0L) {
                saveLastSeenBoundary(
                    accountEmail = accountEmail,
                    timestamp = newestInboxTimestamp,
                    idsAtBoundary = newestInboxIds
                )
            }
            return
        }

        val boundaryTimestamp = loadLastSeenTimestamp(accountEmail)
        val boundaryIds = loadLastSeenIds(accountEmail)

        // Migrate old notification state without firing historical notifications.
        if (boundaryTimestamp <= 0L) {
            if (newestInboxTimestamp > 0L) {
                saveLastSeenBoundary(
                    accountEmail = accountEmail,
                    timestamp = newestInboxTimestamp,
                    idsAtBoundary = newestInboxIds
                )
            }
            return
        }

        val newUnread = unread.filter { email ->
            val emailTs = email.date.time
            emailTs > boundaryTimestamp || (emailTs == boundaryTimestamp && !boundaryIds.contains(email.id))
        }

        when {
            newestInboxTimestamp > boundaryTimestamp -> {
                saveLastSeenBoundary(
                    accountEmail = accountEmail,
                    timestamp = newestInboxTimestamp,
                    idsAtBoundary = newestInboxIds
                )
            }
            newestInboxTimestamp == boundaryTimestamp && newestInboxIds.isNotEmpty() -> {
                saveLastSeenIds(accountEmail, boundaryIds + newestInboxIds)
            }
        }

        if (newUnread.isEmpty()) return
        postGroupedNotifications(accountEmail = accountEmail, newUnread = newUnread)
    }

    private fun postGroupedNotifications(accountEmail: String, newUnread: List<Email>) {
        val groupKey = buildGroupKey(accountEmail)
        val summaryId = buildSummaryNotificationId(accountEmail)
        val manager = NotificationManagerCompat.from(applicationContext)
        val sorted = newUnread.sortedByDescending { it.date.time }
        val displayEmails = sorted.take(MAX_INDIVIDUAL_NOTIFICATIONS)
        val unknownSender = localizedContext.getString(R.string.notification_unknown_sender)
        val unknownSenders = localizedContext.getString(R.string.notification_unknown_senders)
        val noSubject = localizedContext.getString(R.string.no_subject)
        val deleteActionLabel = localizedContext.getString(R.string.delete)
        val readActionLabel = localizedContext.getString(R.string.mark_read)
        val replyActionLabel = localizedContext.getString(R.string.reply)

        displayEmails.forEach { email ->
            val notificationId = email.id.hashCode()
            val sender = email.from.name.ifBlank { email.from.email.ifBlank { unknownSender } }
            val subject = email.subject.ifBlank { noSubject }
            val snippet = buildSnippet(email)
            val bigText = if (snippet.isBlank()) {
                subject
            } else {
                "$subject\n$snippet"
            }

            val openPendingIntent = PendingIntent.getActivity(
                applicationContext,
                notificationId,
                Intent(Intent.ACTION_VIEW, Uri.parse("zarf://email_detail/${email.id}")).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val markReadIntent = buildActionPendingIntent(
                action = EmailNotificationActionReceiver.ACTION_MARK_READ,
                emailId = email.id,
                notificationId = notificationId
            )
            val deleteIntent = buildActionPendingIntent(
                action = EmailNotificationActionReceiver.ACTION_DELETE,
                emailId = email.id,
                notificationId = notificationId
            )
            val replyIntent = buildActionPendingIntent(
                action = EmailNotificationActionReceiver.ACTION_REPLY,
                emailId = email.id,
                notificationId = notificationId,
                mutable = true
            )

            val replyRemoteInput = RemoteInput.Builder(EmailNotificationActionReceiver.KEY_REPLY_TEXT)
                .setLabel(replyActionLabel)
                .build()

            val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_small)
                .setContentTitle(sender)
                .setContentText(subject)
                .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                .setSubText(accountEmail)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setContentIntent(openPendingIntent)
                .setGroup(groupKey)
                .addAction(
                    NotificationCompat.Action.Builder(
                        android.R.drawable.ic_menu_delete,
                        deleteActionLabel,
                        deleteIntent
                    ).build()
                )
                .addAction(
                    NotificationCompat.Action.Builder(
                        android.R.drawable.ic_menu_view,
                        readActionLabel,
                        markReadIntent
                    ).build()
                )
                .addAction(
                    NotificationCompat.Action.Builder(
                        android.R.drawable.ic_menu_send,
                        replyActionLabel,
                        replyIntent
                    )
                        .addRemoteInput(replyRemoteInput)
                        .setAllowGeneratedReplies(true)
                        .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                        .build()
                )
                .build()

            manager.notify(notificationId, notification)
        }

        if (newUnread.size > 1) {
            val lines = displayEmails.map { email ->
                val sender = email.from.name.ifBlank { email.from.email.ifBlank { unknownSender } }
                val subject = email.subject.ifBlank { noSubject }
                "$sender: $subject"
            }
            val summarySender = displayEmails.firstOrNull()?.from?.name
                ?.ifBlank { displayEmails.firstOrNull()?.from?.email.orEmpty() }
                ?.ifBlank { unknownSenders }
                ?: unknownSenders

            val summaryIntent = PendingIntent.getActivity(
                applicationContext,
                summaryId,
                applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
                    ?: Intent(applicationContext, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val summaryNotification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_small)
                .setContentTitle(
                    localizedContext.resources.getQuantityString(
                        R.plurals.notification_new_emails_title,
                        newUnread.size,
                        newUnread.size
                    )
                )
                .setContentText(
                    localizedContext.getString(R.string.notification_summary_and_others, summarySender)
                )
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        lines.forEach(style::addLine)
                    }
                )
                .setGroup(groupKey)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(summaryIntent)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .build()

            manager.notify(summaryId, summaryNotification)
        }
    }

    private fun buildSnippet(email: Email): String {
        val plainText = email.text?.takeIf { it.isNotBlank() }
        val htmlText = email.html
            ?.takeIf { it.isNotBlank() }
            ?.let { extractTextFromHtml(it) }

        val sourceText = when {
            plainText.isNullOrBlank() -> htmlText.orEmpty()
            looksLikeMarkupNoise(plainText) && !htmlText.isNullOrBlank() -> htmlText
            else -> plainText
        }

        val cleaned = cleanPreviewText(sourceText)
        if (cleaned.length <= 180) return cleaned
        return cleaned.take(177) + "..."
    }

    private fun cleanPreviewText(text: String): String {
        return text
            .replace(IMAGE_PLACEHOLDER_REGEX, " ")
            .replace(MARKDOWN_IMAGE_REGEX, " ")
            .replace(MARKDOWN_LINK_REGEX, "$1")
            .replace(HTML_TAG_REGEX, " ")
            .replace('\u00A0', ' ')
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filterNot(::looksLikeCssLine)
            .joinToString(" ")
            .replace(URL_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun extractTextFromHtml(html: String): String {
        return runCatching {
            val document = Jsoup.parse(html)
            document.select("style, script, noscript, head, meta, link, title").remove()
            document.body()?.text().orEmpty()
        }.getOrElse {
            HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        }
    }

    private fun looksLikeMarkupNoise(text: String): Boolean {
        val sample = text.take(600)
        if (sample.count { it == '<' } >= 2 && sample.count { it == '>' } >= 2) return true
        val tokenHits = CSS_NOISE_TOKENS.count { sample.contains(it, ignoreCase = true) }
        val symbolHits = sample.count { it == '{' || it == '}' || it == ';' }
        return tokenHits >= 2 || symbolHits >= 4 || MARKDOWN_LINK_REGEX.containsMatchIn(sample)
    }

    private fun looksLikeCssLine(line: String): Boolean {
        if (line.startsWith(".") || line.startsWith("#")) return true
        if (line.contains('{') || line.contains('}')) return true
        if (line.contains(':') && CSS_PROPERTY_PREFIX_REGEX.containsMatchIn(line)) return true
        return CSS_NOISE_TOKENS.any { line.contains(it, ignoreCase = true) }
    }

    private fun buildActionPendingIntent(
        action: String,
        emailId: String,
        notificationId: Int,
        mutable: Boolean = false
    ): PendingIntent {
        val intent = Intent(applicationContext, EmailNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EmailNotificationActionReceiver.EXTRA_EMAIL_ID, emailId)
            putExtra(EmailNotificationActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(
            applicationContext,
            "$action:$emailId".hashCode(),
            intent,
            flags
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun areNotificationsEnabled(): Boolean {
        return applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            .getBoolean("notifications", true)
    }

    private fun buildGroupKey(accountEmail: String): String {
        return "zarf_group_${safeAccountKey(accountEmail)}"
    }

    private fun buildSummaryNotificationId(accountEmail: String): Int {
        return "zarf_summary_${safeAccountKey(accountEmail)}".hashCode()
    }

    private fun safeAccountKey(accountEmail: String): String {
        return accountEmail
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]"), "_")
    }

    private fun isNotificationStateInitialized(accountEmail: String): Boolean {
        return notificationPrefs.getBoolean("initialized_${safeAccountKey(accountEmail)}", false)
    }

    private fun setNotificationStateInitialized(accountEmail: String, value: Boolean) {
        notificationPrefs.edit()
            .putBoolean("initialized_${safeAccountKey(accountEmail)}", value)
            .apply()
    }

    private fun loadLastSeenTimestamp(accountEmail: String): Long {
        return notificationPrefs.getLong("last_seen_ts_${safeAccountKey(accountEmail)}", 0L)
    }

    private fun loadLastSeenIds(accountEmail: String): Set<String> {
        return notificationPrefs.getStringSet("last_seen_ids_${safeAccountKey(accountEmail)}", emptySet())
            ?.toSet()
            ?: emptySet()
    }

    private fun saveLastSeenBoundary(accountEmail: String, timestamp: Long, idsAtBoundary: Set<String>) {
        notificationPrefs.edit()
            .putLong("last_seen_ts_${safeAccountKey(accountEmail)}", timestamp)
            .putStringSet("last_seen_ids_${safeAccountKey(accountEmail)}", idsAtBoundary)
            .apply()
    }

    private fun saveLastSeenIds(accountEmail: String, ids: Set<String>) {
        notificationPrefs.edit()
            .putStringSet("last_seen_ids_${safeAccountKey(accountEmail)}", ids)
            .apply()
    }
}
