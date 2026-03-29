package com.zarf.mail.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.zarf.mail.data.config.FeatureFlags
import com.zarf.mail.data.local.dao.AccountDao
import com.zarf.mail.data.local.entity.AccountEntity
import com.zarf.mail.data.local.entity.SyncStateEntity
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.domain.model.SyncInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepository @Inject constructor(
    private val accountDao: AccountDao,
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "AccountRepository"
        private const val SECURE_PREFS_NAME = "zarf_secure_prefs"
    }

    private val securePrefs: SharedPreferences by lazy {
        createSecurePrefsWithRecovery()
    }

    fun observeAccounts(): Flow<List<EmailAccount>> {
        return accountDao.observeAccounts().map { entities ->
            entities
                .filter { isSupportedProviderType(it.type) }
                .map { it.toDomain() }
        }
    }

    fun observeActiveAccount(): Flow<EmailAccount?> {
        return accountDao.observeActiveAccount().map { entity ->
            entity
                ?.takeIf { isSupportedProviderType(it.type) }
                ?.toDomain()
        }
    }

    suspend fun getAllAccounts(): List<EmailAccount> {
        return accountDao
            .getAllAccounts()
            .filter { isSupportedProviderType(it.type) }
            .map { it.toDomain() }
    }

    suspend fun getActiveAccount(): EmailAccount? {
        return accountDao
            .getActiveAccount()
            ?.takeIf { isSupportedProviderType(it.type) }
            ?.toDomain()
    }

    suspend fun getAccountById(id: String): EmailAccount? {
        return accountDao
            .getAccountById(id)
            ?.takeIf { isSupportedProviderType(it.type) }
            ?.toDomain()
    }

    suspend fun getAccountByEmail(email: String): EmailAccount? {
        return accountDao
            .getAccountByEmail(email)
            ?.takeIf { isSupportedProviderType(it.type) }
            ?.toDomain()
    }

    suspend fun addAccount(account: EmailAccount): EmailAccount {
        require(isSupportedProviderType(account.type)) {
            "Desteklenmeyen hesap türü: ${account.type}"
        }
        val id = "account_${System.currentTimeMillis()}_${(1000..9999).random()}"
        val newAccount = account.copy(id = id)

        // Store secrets in encrypted preferences
        saveSecrets(id, newAccount.password, newAccount.accessToken, newAccount.refreshToken)

        // Deactivate all, then set this as active
        accountDao.deactivateAll()
        accountDao.insertAccount(newAccount.toEntity().copy(isActive = true))

        return newAccount.copy(isActive = true)
    }

    suspend fun updateAccount(account: EmailAccount) {
        require(isSupportedProviderType(account.type)) {
            "Desteklenmeyen hesap türü: ${account.type}"
        }
        saveSecrets(account.id, account.password, account.accessToken, account.refreshToken)
        accountDao.updateAccount(account.toEntity())
    }

    suspend fun setActiveAccount(id: String) {
        val target = accountDao.getAccountById(id) ?: return
        if (!isSupportedProviderType(target.type)) return
        accountDao.deactivateAll()
        accountDao.setActive(id)
    }

    suspend fun deleteAccount(id: String) {
        removeSecrets(id)
        accountDao.deleteAccount(id)

        // If deleted was active, activate the first remaining account
        val remaining = accountDao
            .getAllAccounts()
            .filter { isSupportedProviderType(it.type) }
        if (remaining.isNotEmpty() && remaining.none { it.isActive }) {
            accountDao.setActive(remaining.first().id)
        }
    }

    // --- Sync State ---

    suspend fun getSyncState(accountEmail: String, folderName: String): SyncInfo? {
        return accountDao.getSyncState(accountEmail, folderName)?.let {
            SyncInfo(
                lastSyncUid = it.lastSyncUid,
                totalCount = it.totalEmails,
                lastSyncDate = if (it.lastSyncDate > 0) Date(it.lastSyncDate) else null,
                syncToken = it.syncToken,
                uidValidity = it.uidValidity,
                highestModSeq = it.highestModSeq,
                visibleLimit = it.visibleLimit,
                hasMoreMessages = it.hasMoreMessages
            )
        }
    }

    suspend fun updateSyncState(
        accountEmail: String,
        folderName: String,
        lastSyncUid: Int,
        totalEmails: Int,
        syncToken: String? = null,
        uidValidity: Long? = null,
        highestModSeq: Long? = null,
        visibleLimit: Int? = null,
        hasMoreMessages: Boolean? = null
    ) {
        val existing = accountDao.getSyncState(accountEmail, folderName)
        val uidValidityChanged = existing?.uidValidity != null &&
            uidValidity != null &&
            existing.uidValidity != uidValidity

        val resolvedLastUid = when {
            uidValidityChanged -> 0
            lastSyncUid > 0 -> lastSyncUid
            else -> existing?.lastSyncUid ?: 0
        }

        val resolvedTotalEmails = if (totalEmails >= 0) totalEmails else existing?.totalEmails ?: 0

        val resolvedSyncToken = when {
            uidValidityChanged -> null
            syncToken != null -> syncToken
            else -> existing?.syncToken
        }

        val resolvedUidValidity = uidValidity ?: existing?.uidValidity
        val resolvedHighestModSeq = when {
            uidValidityChanged -> highestModSeq
            highestModSeq != null -> highestModSeq
            else -> existing?.highestModSeq
        }
        val resolvedVisibleLimit = visibleLimit?.coerceAtLeast(1) ?: existing?.visibleLimit ?: 100
        val resolvedHasMoreMessages = hasMoreMessages ?: existing?.hasMoreMessages ?: false

        accountDao.upsertSyncState(
            SyncStateEntity(
                accountEmail = accountEmail,
                folderName = folderName,
                lastSyncUid = resolvedLastUid,
                totalEmails = resolvedTotalEmails,
                lastSyncDate = System.currentTimeMillis(),
                syncToken = resolvedSyncToken,
                uidValidity = resolvedUidValidity,
                highestModSeq = resolvedHighestModSeq,
                visibleLimit = resolvedVisibleLimit,
                hasMoreMessages = resolvedHasMoreMessages
            )
        )
    }

    suspend fun updateFolderPaginationState(
        accountEmail: String,
        folderName: String,
        visibleLimit: Int,
        hasMoreMessages: Boolean? = null
    ) {
        val existing = accountDao.getSyncState(accountEmail, folderName)
        accountDao.upsertSyncState(
            SyncStateEntity(
                accountEmail = accountEmail,
                folderName = folderName,
                lastSyncUid = existing?.lastSyncUid ?: 0,
                totalEmails = existing?.totalEmails ?: 0,
                lastSyncDate = existing?.lastSyncDate ?: 0L,
                syncToken = existing?.syncToken,
                uidValidity = existing?.uidValidity,
                highestModSeq = existing?.highestModSeq,
                visibleLimit = visibleLimit.coerceAtLeast(1),
                hasMoreMessages = hasMoreMessages ?: existing?.hasMoreMessages ?: false
            )
        )
    }

    // --- Secure Storage ---

    private fun createSecurePrefsWithRecovery(): SharedPreferences {
        return try {
            createEncryptedPrefs()
        } catch (e: Exception) {
            // Auto-backup can restore encrypted prefs without the original keystore key.
            // In that case, delete the broken prefs file and recreate it with a fresh key.
            Log.w(TAG, "Encrypted prefs init failed, resetting secure prefs", e)
            context.deleteSharedPreferences(SECURE_PREFS_NAME)
            createEncryptedPrefs()
        }
    }

    private fun createEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        return EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun saveSecrets(accountId: String, password: String?, accessToken: String?, refreshToken: String?) {
        securePrefs.edit().apply {
            putOrRemove("${accountId}_password", password)
            putOrRemove("${accountId}_access_token", accessToken)
            putOrRemove("${accountId}_refresh_token", refreshToken)
            apply()
        }
    }

    private fun removeSecrets(accountId: String) {
        securePrefs.edit().apply {
            remove("${accountId}_password")
            remove("${accountId}_access_token")
            remove("${accountId}_refresh_token")
            apply()
        }
    }

    private fun getPassword(accountId: String): String? = securePrefs.getString("${accountId}_password", null)
    private fun getAccessToken(accountId: String): String? = securePrefs.getString("${accountId}_access_token", null)
    private fun getRefreshToken(accountId: String): String? = securePrefs.getString("${accountId}_refresh_token", null)

    private fun SharedPreferences.Editor.putOrRemove(key: String, value: String?) {
        if (value != null) putString(key, value) else remove(key)
    }

    private fun isSupportedProviderType(type: String): Boolean {
        return FeatureFlags.isProviderEnabled(type)
    }

    // --- Mappers ---

    private fun AccountEntity.toDomain(): EmailAccount {
        return EmailAccount(
            id = id,
            email = email,
            password = getPassword(id),
            host = host,
            port = port,
            tls = tls,
            imapHost = imapHost,
            imapPort = imapPort,
            imapTls = imapTls,
            imapUsername = imapUsername,
            smtpHost = smtpHost,
            smtpPort = smtpPort,
            smtpSecure = smtpSecure,
            smtpUsername = smtpUsername,
            popHost = popHost,
            popPort = popPort,
            popTls = popTls,
            receiveProtocol = receiveProtocol,
            name = name,
            avatar = avatar,
            color = color,
            isActive = isActive,
            type = type,
            accessToken = getAccessToken(id),
            refreshToken = getRefreshToken(id)
        )
    }

    private fun EmailAccount.toEntity(): AccountEntity {
        return AccountEntity(
            id = id,
            email = email,
            host = host,
            port = port,
            tls = tls,
            imapHost = imapHost,
            imapPort = imapPort,
            imapTls = imapTls,
            imapUsername = imapUsername,
            smtpHost = smtpHost,
            smtpPort = smtpPort,
            smtpSecure = smtpSecure,
            smtpUsername = smtpUsername,
            popHost = popHost,
            popPort = popPort,
            popTls = popTls,
            receiveProtocol = receiveProtocol,
            name = name,
            avatar = avatar,
            color = color,
            isActive = isActive,
            type = type
        )
    }
}
