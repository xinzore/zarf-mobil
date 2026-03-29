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

data class OAuthResult(
    val accessToken: String,
    val refreshToken: String?,
    val email: String,
    val name: String?,
    val picture: String?,
    val expiresIn: Int = 3600
)

@Singleton
class GoogleAuthManager @Inject constructor() {

    companion object {
        private const val TAG = "GoogleAuth"
        private const val CLIENT_ID = "878050680088-9injl8frvepei01conbj3h746fig6i4h.apps.googleusercontent.com"
        private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val USER_INFO_URL = "https://www.googleapis.com/oauth2/v2/userinfo"
        private const val REDIRECT_URI = "com.zarf.mail:/oauth2callback"
        private val SCOPES = listOf(
            "https://mail.google.com/", // Full access (easy mode) or specific:
            "https://www.googleapis.com/auth/gmail.readonly",
            "https://www.googleapis.com/auth/gmail.modify",
            "https://www.googleapis.com/auth/gmail.send",
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/userinfo.profile"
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
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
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
            "code_verifier" to verifier
        )

        val tokenJson = postForm(TOKEN_URL, params)
        val accessToken = tokenJson.getString("access_token")
        val refreshToken = tokenJson.optString("refresh_token", null as String?)

        // Fetch user info
        val userInfo = fetchUserInfo(accessToken)
        val pictureUrl = userInfo.optStringOrNull("picture")
        val picture = fetchPhotoDataUri(pictureUrl, accessToken) ?: pictureUrl

        codeVerifier = null

        OAuthResult(
            accessToken = accessToken,
            refreshToken = refreshToken,
            email = userInfo.getString("email"),
            name = userInfo.optString("name", null as String?),
            picture = picture,
            expiresIn = tokenJson.optInt("expires_in", 3600)
        )
    }

    suspend fun refreshToken(refreshToken: String): Pair<String, Int> = withContext(Dispatchers.IO) {
        val params = mapOf(
            "client_id" to CLIENT_ID,
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken
        )

        val tokenJson = postForm(TOKEN_URL, params)
        val accessToken = tokenJson.getString("access_token")
        val expiresIn = tokenJson.optInt("expires_in", 3600)

        Pair(accessToken, expiresIn)
    }

    suspend fun fetchProfilePhoto(accessToken: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val userInfo = fetchUserInfo(accessToken)
            val pictureUrl = userInfo.optStringOrNull("picture")
            fetchPhotoDataUri(pictureUrl, accessToken) ?: pictureUrl
        }.onFailure { error ->
            Log.w(TAG, "Google profile photo fetch failed", error)
        }.getOrNull()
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

    private fun getJson(url: String, token: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000

        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException(
                    "Google userinfo HTTP $code${if (response.isNotBlank()) ": ${response.take(180)}" else ""}"
                )
            }
            JSONObject(response)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchUserInfo(accessToken: String): JSONObject {
        return getJson(USER_INFO_URL, accessToken)
    }

    private fun fetchPhotoDataUri(photoUrl: String?, accessToken: String): String? {
        if (photoUrl.isNullOrBlank()) return null
        if (photoUrl.startsWith("data:", ignoreCase = true)) return photoUrl

        val conn = URL(photoUrl).openConnection() as HttpURLConnection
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
                    "Google avatar HTTP $code on $photoUrl${if (!errorBody.isNullOrBlank()) ", body=${errorBody.take(140)}" else ""}"
                )
                return null
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val mimeType = conn.contentType
                ?.substringBefore(";")
                ?.takeIf { it.startsWith("image/") }
                ?: "image/jpeg"
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            Log.i(TAG, "Google avatar fetched, bytes=${bytes.size}, mime=$mimeType")
            "data:$mimeType;base64,$base64"
        } catch (e: Exception) {
            Log.w(TAG, "Google avatar request failed", e)
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        return optString(key, "").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    }
}
