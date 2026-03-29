package com.zarf.mail.data.provider

import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.domain.model.EmailAccount
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MailProviderFactory @Inject constructor(
    private val gmailProvider: GmailMailProvider,
    private val microsoftProvider: MicrosoftMailProvider,
    private val imapProvider: ImapMailProvider
) {
    fun getProvider(account: EmailAccount): MailProvider {
        val type = account.type.lowercase()
        return when {
            type == "google" || type == "gmail" -> gmailProvider
            type == "microsoft" || type == "office365" || type == "outlook" || type == "hotmail" || type == "live" -> microsoftProvider
            FeatureFlags.isImapProviderType(type) && FeatureFlags.isImapRolloutEnabled -> imapProvider
            FeatureFlags.isImapProviderType(type) && !FeatureFlags.isImapRolloutEnabled -> throw UnsupportedOperationException(
                "IMAP rollout devre disi. Uygulama bayraklarini kontrol edin."
            )
            else -> throw UnsupportedOperationException(
                "Desteklenmeyen hesap türü: ${account.type}. " +
                    "Lütfen desteklenen bir sağlayıcı hesabı bağlayın."
            )
        }
    }
}
