package com.zarf.mail.auth

import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MicrosoftAuthManager @Inject constructor() {

    companion object {
        private const val TAG = "MicrosoftAuth"
        private const val CLIENT_ID = "c35ea0be-89de-4183-ac49-3e8dbc912d6a"
        private const val AUTH_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
        private const val TOKEN_URL = "https://login.microsoftonline.com/common/oauth2/v2.0/token"
        private val PHOTO_URLS = listOf(
            "https://graph.microsoft.com/v1.0/me/photos/120x120/\$value",
            "https://graph.microsoft.com/v1.0/me/photo/\$value"
        )
        private const val REDIRECT_URI = "msauth://com.zarf.mail/callback"
        private val SCOPES = listOf(
            "offline_access",
            "openid",
            "email",
            "profile",
            "User.Read",
            "Mail.Read",
            "Mail.ReadWrite",
            "Mail.Send"
        )
    }

    private var codeVerifier: String? = null

    fun createAuthIntent(): Intent {
        val verifier = generateCodeVerifier()
        codeVerifier = verifier
        val challenge = generateCodeChallenge(verifier)

        val uri = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()

        return Intent(Intent.ACTION_VIEW, uri)
    }

    suspend fun handleAuthCode(code: String): OAuthResult = withContext(Dispatchers.IO) {
        val verifier = codeVerifier ?: throw IllegalStateException("No PKCE verifier found")

        val params = mapOf(
            "client_id" to CLIENT_ID,
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to REDIRECT_URI,
            "scope" to SCOPES.joinToString(" "),
            "code_verifier" to verifier
        )

        val tokenJson = postForm(TOKEN_URL, params)
        val accessToken = tokenJson.getString("access_token")
        val refreshToken = tokenJson.optStringOrNull("refresh_token")
        val idToken = tokenJson.optStringOrNull("id_token")

        // Decode id_token for user info
        val payload = decodeJwtPayload(idToken)
        val email = listOf("preferred_username", "email", "upn")
            .asSequence()
            .map { claim -> payload.optString(claim, "") }
            .firstOrNull { value -> value.isNotBlank() }
            ?: throw IllegalStateException("Email not found in id_token")
        val photoDataUri = runCatching { fetchProfilePhotoDataUri(accessToken) }
            .onFailure { error ->
                Log.w(TAG, "Profile photo fetch failed", error)
            }
            .getOrNull()
        if (photoDataUri.isNullOrBlank()) {
            Log.i(TAG, "Profile photo not available for user=$email")
        }

        codeVerifier = null

        OAuthResult(
            accessToken = accessToken,
            refreshToken = refreshToken,
            email = email,
            name = payload.optStringOrNull("name"),
            picture = photoDataUri,
            expiresIn = tokenJson.optInt("expires_in", 3600)
        )
    }

    suspend fun refreshToken(refreshToken: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val params = mapOf(
            "client_id" to CLIENT_ID,
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "scope" to SCOPES.joinToString(" ")
        )

        val tokenJson = postForm(TOKEN_URL, params)
        val accessToken = tokenJson.getString("access_token")
        val expiresIn = tokenJson.optInt("expires_in", 3600)

        Pair(accessToken, expiresIn)
    }

    suspend fun fetchProfilePhoto(accessToken: String): String? = withContext(Dispatchers.IO) {
        fetchProfilePhotoDataUri(accessToken)
    }

    private fun decodeJwtPayload(token: String?): JSONObject {
        if (token.isNullOrEmpty()) return JSONObject()
        val parts = token.split(".")
        if (parts.size < 2) return JSONObject()

        val payload = parts[1]
            .replace("-", "+")
            .replace("_", "/")
            .let { it.padEnd((it.length + 3) / 4 * 4, '=') }

        val decoded = Base64.decode(payload, Base64.DEFAULT)
        return JSONObject(String(decoded))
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

        val response = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        return JSONObject(response)
    }

    private fun fetchProfilePhotoDataUri(accessToken: String): String? {
        PHOTO_URLS.forEach { url ->
            fetchProfilePhotoDataUriFromUrl(url, accessToken)?.let { return it }
        }
        return null
    }

    private fun fetchProfilePhotoDataUriFromUrl(url: String, accessToken: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.setRequestProperty("Accept", "image/*")
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000

        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val errorBody = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                Log.w(
                    TAG,
                    "Profile photo HTTP $code on $url${if (!errorBody.isNullOrBlank()) ", body=${errorBody.take(160)}" else ""}"
                )
                return null
            }

            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) {
                Log.w(TAG, "Profile photo empty response on $url")
                return null
            }

            val mimeType = conn.contentType
                ?.substringBefore(";")
                ?.takeIf { it.startsWith("image/") }
                ?: "image/jpeg"
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            Log.i(TAG, "Profile photo fetched from $url, bytes=${bytes.size}, mime=$mimeType")
            "data:$mimeType;base64,$base64"
        } catch (e: Exception) {
            Log.w(TAG, "Profile photo request failed on $url", e)
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        return optString(key, "").takeIf { it.isNotBlank() }
    }
}
