package com.zarf.mail.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.zarf.mail.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

data class YahooOAuthResult(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Int = 3600
)

@Singleton
class YahooAuthManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val PREFS_NAME = "oauth_session_store"
        private const val KEY_PKCE_VERIFIER = "yahoo_pkce_verifier"
        private const val KEY_OAUTH_STATE = "yahoo_oauth_state"
        private const val AUTH_URL = "https://api.login.yahoo.com/oauth2/request_auth"
        private const val TOKEN_URL = "https://api.login.yahoo.com/oauth2/get_token"
        private const val REDIRECT_URI = "com.zarf.mail:/oauth2callback"
        private val SCOPES = listOf("mail-w")
    }

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private var codeVerifier: String?
        get() = prefs.getString(KEY_PKCE_VERIFIER, null)
        set(value) {
            prefs.edit().putString(KEY_PKCE_VERIFIER, value).apply()
        }
    private var oauthState: String?
        get() = prefs.getString(KEY_OAUTH_STATE, null)
        set(value) {
            prefs.edit().putString(KEY_OAUTH_STATE, value).apply()
        }

    fun createAuthIntent(loginHint: String? = null): Intent {
        val clientId = BuildConfig.YAHOO_CLIENT_ID.trim()
        require(clientId.isNotBlank()) { "Yahoo OAuth Client ID tanımlı değil" }

        val verifier = generateCodeVerifier()
        val state = generateCodeVerifier().take(24)
        codeVerifier = verifier
        oauthState = state
        val challenge = generateCodeChallenge(verifier)

        val uriBuilder = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)

        loginHint?.trim()?.takeIf { it.isNotBlank() }?.let {
            uriBuilder.appendQueryParameter("login_hint", it)
        }

        return Intent(Intent.ACTION_VIEW, uriBuilder.build())
    }

    suspend fun createAuthIntentWithPreflight(loginHint: String? = null): Intent = withContext(Dispatchers.IO) {
        val intent = createAuthIntent(loginHint)
        val uri = intent.data ?: return@withContext intent

        val conn = URL(uri.toString()).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000

        try {
            val code = conn.responseCode
            val location = conn.getHeaderField("Location")
            if (code in 300..399 && !location.isNullOrBlank()) {
                val redirected = Uri.parse(location)
                val error = redirected.getQueryParameter("error")
                if (!error.isNullOrBlank()) {
                    val description = redirected.getQueryParameter("error_description")
                        ?.takeIf { it.isNotBlank() }
                        ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8.name()) }
                    clearPendingOAuthSession()
                    if (error.equals("invalid_request", ignoreCase = true) &&
                        description?.contains("redirect", ignoreCase = true) == true
                    ) {
                        throw IllegalStateException("YAHOO_REDIRECT_URI_MISMATCH::$REDIRECT_URI")
                    }
                    if (error.equals("invalid_scope", ignoreCase = true)) {
                        throw IllegalStateException("YAHOO_SCOPE_NOT_ALLOWED::${SCOPES.joinToString(" ")}")
                    }
                    val message = if (!description.isNullOrBlank()) {
                        "Yahoo OAuth precheck failed: $error ($description)"
                    } else {
                        "Yahoo OAuth precheck failed: $error"
                    }
                    throw IllegalStateException(message)
                }
            }
        } finally {
            conn.disconnect()
        }

        intent
    }

    suspend fun handleAuthCode(code: String, state: String? = null): YahooOAuthResult = withContext(Dispatchers.IO) {
        val verifier = codeVerifier ?: throw IllegalStateException("No PKCE verifier found")
        val expectedState = oauthState
        if (!state.isNullOrBlank() && !expectedState.isNullOrBlank() && state != expectedState) {
            throw IllegalStateException("OAuth state mismatch")
        }
        val clientId = BuildConfig.YAHOO_CLIENT_ID.trim()
        val clientSecret = BuildConfig.YAHOO_CLIENT_SECRET.trim()
        require(clientId.isNotBlank()) { "Yahoo OAuth Client ID tanımlı değil" }

        val params = mutableMapOf(
            "client_id" to clientId,
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "code_verifier" to verifier
        )
        if (clientSecret.isNotBlank()) {
            params["client_secret"] = clientSecret
        }

        val tokenJson = postForm(TOKEN_URL, params)
        codeVerifier = null
        oauthState = null

        YahooOAuthResult(
            accessToken = tokenJson.getString("access_token"),
            refreshToken = tokenJson.optStringOrNull("refresh_token"),
            expiresIn = tokenJson.optInt("expires_in", 3600)
        )
    }

    private fun clearPendingOAuthSession() {
        codeVerifier = null
        oauthState = null
    }

    fun requiredRedirectUri(): String = REDIRECT_URI

    fun requiredScopes(): String = SCOPES.joinToString(" ")

    suspend fun refreshToken(refreshToken: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val clientId = BuildConfig.YAHOO_CLIENT_ID.trim()
        val clientSecret = BuildConfig.YAHOO_CLIENT_SECRET.trim()
        require(clientId.isNotBlank()) { "Yahoo OAuth Client ID tanımlı değil" }

        val params = mutableMapOf(
            "client_id" to clientId,
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken
        )
        if (clientSecret.isNotBlank()) {
            params["client_secret"] = clientSecret
        }

        val tokenJson = postForm(TOKEN_URL, params)
        val accessToken = tokenJson.getString("access_token")
        val expiresIn = tokenJson.optInt("expires_in", 3600)
        Pair(accessToken, expiresIn)
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")

        val body = params.entries.joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" }
        conn.outputStream.write(body.toByteArray())

        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Yahoo token HTTP $code${if (response.isNotBlank()) ": $response" else ""}")
            }
            JSONObject(response)
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        return optString(key, "").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }
}
