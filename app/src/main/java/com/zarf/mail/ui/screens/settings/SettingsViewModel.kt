package com.zarf.mail.ui.screens.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.data.repository.EmailRepository
import com.zarf.mail.domain.model.EmailAccount
import com.zarf.mail.ui.i18n.LocaleManager
import com.zarf.mail.ui.model.AppLanguage
import com.zarf.mail.ui.model.SwipeActionType
import com.zarf.mail.ui.model.SwipePrefsKeys
import com.zarf.mail.ui.theme.ThemeManager
import com.zarf.mail.ui.theme.ThemeMode
import com.zarf.mail.worker.EmailSyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val accounts: List<EmailAccount> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val autoSyncEnabled: Boolean = true,
    val syncIntervalMinutes: Int = 15,
    val notificationsEnabled: Boolean = true,
    val swipeEnabled: Boolean = false,
    val leftSwipeAction: SwipeActionType = SwipeActionType.ARCHIVE,
    val rightSwipeAction: SwipeActionType = SwipeActionType.TOGGLE_READ
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val emailRepository: EmailRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("zarf_settings", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadSettings()
        observeAccounts()
        observeTheme()
    }

    private fun loadSettings() {
        _uiState.update {
            it.copy(
                themeMode = ThemeManager.themeMode.value,
                appLanguage = LocaleManager.getSavedLanguage(context),
                autoSyncEnabled = prefs.getBoolean("auto_sync", true),
                syncIntervalMinutes = prefs.getInt("sync_interval", 15),
                notificationsEnabled = prefs.getBoolean("notifications", true),
                swipeEnabled = prefs.getBoolean(SwipePrefsKeys.SWIPE_ENABLED, false),
                leftSwipeAction = SwipeActionType.fromPref(
                    prefs.getString(SwipePrefsKeys.SWIPE_LEFT_ACTION, SwipeActionType.ARCHIVE.prefValue)
                ),
                rightSwipeAction = SwipeActionType.fromPref(
                    prefs.getString(SwipePrefsKeys.SWIPE_RIGHT_ACTION, SwipeActionType.TOGGLE_READ.prefValue)
                )
            )
        }
    }

    private fun observeAccounts() {
        viewModelScope.launch {
            accountRepository.observeAccounts().collect { accounts ->
                _uiState.update { it.copy(accounts = accounts) }
            }
        }
    }

    private fun observeTheme() {
        viewModelScope.launch {
            ThemeManager.themeMode.collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        ThemeManager.setTheme(mode)
    }

    fun setAppLanguage(language: AppLanguage) {
        _uiState.update { it.copy(appLanguage = language) }
        LocaleManager.setAppLanguage(context, language)
    }

    fun setAutoSync(enabled: Boolean) {
        _uiState.update { it.copy(autoSyncEnabled = enabled) }
        prefs.edit().putBoolean("auto_sync", enabled).apply()
        if (enabled) {
            EmailSyncWorker.enqueuePeriodicSync(context, _uiState.value.syncIntervalMinutes.toLong())
        }
    }

    fun setNotifications(enabled: Boolean) {
        _uiState.update { it.copy(notificationsEnabled = enabled) }
        prefs.edit().putBoolean("notifications", enabled).apply()
    }

    fun setSyncInterval(minutes: Int) {
        _uiState.update { it.copy(syncIntervalMinutes = minutes) }
        prefs.edit().putInt("sync_interval", minutes).apply()
        if (_uiState.value.autoSyncEnabled) {
            EmailSyncWorker.enqueuePeriodicSync(context, minutes.toLong())
        }
    }

    fun setSwipeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(swipeEnabled = enabled) }
        prefs.edit().putBoolean(SwipePrefsKeys.SWIPE_ENABLED, enabled).apply()
    }

    fun setLeftSwipeAction(action: SwipeActionType) {
        _uiState.update { it.copy(leftSwipeAction = action) }
        prefs.edit().putString(SwipePrefsKeys.SWIPE_LEFT_ACTION, action.prefValue).apply()
    }

    fun setRightSwipeAction(action: SwipeActionType) {
        _uiState.update { it.copy(rightSwipeAction = action) }
        prefs.edit().putString(SwipePrefsKeys.SWIPE_RIGHT_ACTION, action.prefValue).apply()
    }

    fun removeAccount(accountEmail: String) {
        viewModelScope.launch {
            val account = _uiState.value.accounts.find { it.email == accountEmail }
            if (account != null) {
                emailRepository.deleteAllForAccount(accountEmail)
                accountRepository.deleteAccount(account.id)
            }
        }
    }
}
