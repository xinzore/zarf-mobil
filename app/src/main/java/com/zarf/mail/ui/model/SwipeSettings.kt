package com.zarf.mail.ui.model

import androidx.annotation.StringRes
import com.zarf.mail.R

enum class SwipeActionType(
    val prefValue: String,
    @StringRes val titleRes: Int
) {
    DISABLED("disabled", R.string.swipe_action_disabled),
    DELETE("delete", R.string.swipe_action_delete),
    SPAM("spam", R.string.swipe_action_spam),
    ARCHIVE("archive", R.string.swipe_action_archive),
    TOGGLE_READ("toggle_read", R.string.swipe_action_toggle_read);

    @StringRes
    fun runtimeLabelRes(isRead: Boolean, isInSpamFolder: Boolean = false): Int {
        return when (this) {
            DISABLED -> R.string.swipe_action_disabled
            DELETE -> R.string.swipe_action_delete
            SPAM -> if (isInSpamFolder) R.string.swipe_action_spam_not else R.string.swipe_action_spam
            ARCHIVE -> R.string.swipe_action_archive
            TOGGLE_READ -> if (isRead) R.string.swipe_action_mark_unread else R.string.swipe_action_mark_read
        }
    }

    companion object {
        fun fromPref(value: String?): SwipeActionType {
            return entries.firstOrNull { it.prefValue == value } ?: ARCHIVE
        }
    }
}

object SwipePrefsKeys {
    const val SWIPE_ENABLED = "swipe_enabled"
    const val SWIPE_LEFT_ACTION = "swipe_left_action"
    const val SWIPE_RIGHT_ACTION = "swipe_right_action"
}
