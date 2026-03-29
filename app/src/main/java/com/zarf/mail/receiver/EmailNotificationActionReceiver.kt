package com.zarf.mail.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.zarf.mail.data.repository.EmailRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class EmailNotificationActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var emailRepository: EmailRepository

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleAction(context, intent)
            } catch (e: Exception) {
                Log.e(TAG, "Notification action failed: ${intent.action}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleAction(context: Context, intent: Intent) {
        val emailId = intent.getStringExtra(EXTRA_EMAIL_ID).orEmpty()
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, Int.MIN_VALUE)

        when (intent.action) {
            ACTION_MARK_READ -> {
                if (emailId.isNotBlank()) {
                    emailRepository.setRead(emailId, true)
                }
            }

            ACTION_DELETE -> {
                if (emailId.isNotBlank()) {
                    emailRepository.deleteEmail(emailId)
                }
            }

            ACTION_REPLY -> {
                if (emailId.isNotBlank()) {
                    val remoteInput = RemoteInput.getResultsFromIntent(intent)
                    val replyText = remoteInput
                        ?.getCharSequence(KEY_REPLY_TEXT)
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                    if (replyText.isNotBlank()) {
                        emailRepository.replyToEmail(emailId, replyText)
                        emailRepository.setRead(emailId, true)
                    }
                }
            }
        }

        if (notificationId != Int.MIN_VALUE) {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }

    companion object {
        private const val TAG = "NotifActionReceiver"

        const val ACTION_MARK_READ = "com.zarf.mail.notification.MARK_READ"
        const val ACTION_DELETE = "com.zarf.mail.notification.DELETE"
        const val ACTION_REPLY = "com.zarf.mail.notification.REPLY"

        const val EXTRA_EMAIL_ID = "extra_email_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val KEY_REPLY_TEXT = "key_reply_text"
    }
}

