package com.zarf.mail.data.config

import com.zarf.mail.BuildConfig
import java.util.Locale

object FeatureFlags {
    val isImapRolloutEnabled: Boolean
        get() = BuildConfig.FEATURE_IMAP_ROLLOUT

    val isImapUiEnabled: Boolean
        get() = BuildConfig.FEATURE_IMAP_UI && isImapRolloutEnabled

    val isAutoPrefetchEnabled: Boolean
        get() = BuildConfig.FEATURE_IMAP_AUTO_PREFETCH

    private val coreProviderTypes = setOf(
        "google",
        "gmail",
        "microsoft",
        "office365",
        "outlook",
        "hotmail",
        "live"
    )

    private val imapProviderTypes = setOf(
        "imap",
        "custom_imap",
        "yahoo",
        "yandex",
        "icloud",
        "aol",
        "mynet",
        "mailru",
        "yaanimail"
    )

    fun isImapProviderType(type: String): Boolean {
        return imapProviderTypes.contains(type.lowercase(Locale.ROOT))
    }

    fun isProviderEnabled(type: String): Boolean {
        val normalized = type.lowercase(Locale.ROOT)
        if (coreProviderTypes.contains(normalized)) return true
        if (imapProviderTypes.contains(normalized)) return isImapRolloutEnabled
        return false
    }
}
