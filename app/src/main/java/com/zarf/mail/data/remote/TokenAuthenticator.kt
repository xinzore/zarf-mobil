package com.zarf.mail.data.remote

import android.util.Log
import com.zarf.mail.auth.GoogleAuthManager
import com.zarf.mail.auth.MicrosoftAuthManager
import com.zarf.mail.auth.YahooAuthManager
import com.zarf.mail.data.repository.AccountRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TokenAuthenticator @Inject constructor(
    private val accountRepository: AccountRepository,
    private val googleAuthManager: GoogleAuthManager,
    private val microsoftAuthManager: MicrosoftAuthManager,
    private val yahooAuthManager: YahooAuthManager
) : Authenticator {

    companion object {
        private const val TAG = "TokenAuthenticator"
        private const val HEADER_ACCOUNT_EMAIL = "X-Account-Email"
    }

    override fun authenticate(route: Route?, response: Response): Request? {
        val email = response.request.header(HEADER_ACCOUNT_EMAIL)
        if (email.isNullOrBlank()) {
            return null // Can't refresh without knowing the account
        }

        if (responseCount(response) >= 2) {
            Log.e(TAG, "Failed to refresh token after 2 attempts for $email")
            return null // Give up
        }

        return runBlocking {
            try {
                val account = accountRepository.getAccountByEmail(email) ?: return@runBlocking null
                val refreshToken = account.refreshToken ?: return@runBlocking null

                val (newAccessToken, _) = when (account.type.lowercase()) {
                    "google", "gmail" -> googleAuthManager.refreshToken(refreshToken)
                    "microsoft", "office365", "outlook", "hotmail", "live" ->
                        microsoftAuthManager.refreshToken(refreshToken)
                    "yahoo" -> yahooAuthManager.refreshToken(refreshToken)
                    else -> return@runBlocking null
                }

                // Update account with new token
                val updatedAccount = account.copy(accessToken = newAccessToken)
                accountRepository.updateAccount(updatedAccount)

                Log.d(TAG, "Token refreshed successfully for $email")

                // Retry request with new token
                response.request.newBuilder()
                    .header("Authorization", "Bearer $newAccessToken")
                    .build()
            } catch (e: Exception) {
                Log.e(TAG, "Error refreshing token for $email", e)
                null
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var result = 1
        var prior = response.priorResponse
        while (prior != null) {
            result++
            prior = prior.priorResponse
        }
        return result
    }
}
