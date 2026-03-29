package com.zarf.mail.ui.screens.connect

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zarf.mail.R
import com.zarf.mail.auth.GoogleAuthManager
import com.zarf.mail.auth.MicrosoftAuthManager
import com.zarf.mail.data.repository.AccountRepository
import com.zarf.mail.domain.model.EmailAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ConnectUiState(
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ConnectAccountViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    val googleAuthManager: GoogleAuthManager,
    val microsoftAuthManager: MicrosoftAuthManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConnectUiState())
    val uiState: StateFlow<ConnectUiState> = _uiState.asStateFlow()

    fun handleGoogleAuthCode(code: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isConnecting = true, error = null) }
            try {
                val result = googleAuthManager.handleAuthCode(code)
                val account = EmailAccount(
                    email = result.email,
                    accessToken = result.accessToken,
                    refreshToken = result.refreshToken,
                    name = result.name,
                    avatar = result.picture,
                    receiveProtocol = "api",
                    type = "google"
                )
                accountRepository.addAccount(account)
                _uiState.update { it.copy(isConnecting = false, isConnected = true) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        error = context.getString(
                            R.string.connect_google_signin_failed,
                            e.message.orEmpty().ifBlank { "-" }
                        )
                    )
                }
            }
        }
    }

    fun handleMicrosoftAuthCode(code: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isConnecting = true, error = null) }
            try {
                val result = microsoftAuthManager.handleAuthCode(code)
                val account = EmailAccount(
                    email = result.email,
                    accessToken = result.accessToken,
                    refreshToken = result.refreshToken,
                    name = result.name,
                    avatar = result.picture,
                    receiveProtocol = "api",
                    type = "microsoft"
                )
                accountRepository.addAccount(account)
                _uiState.update { it.copy(isConnecting = false, isConnected = true) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        error = context.getString(
                            R.string.connect_microsoft_signin_failed,
                            e.message.orEmpty().ifBlank { "-" }
                        )
                    )
                }
            }
        }
    }

    fun clearError() = _uiState.update { it.copy(error = null) }
}
