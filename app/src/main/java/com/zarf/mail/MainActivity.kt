package com.zarf.mail

import android.content.Intent
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.zarf.mail.ui.navigation.ZarfNavigation
import com.zarf.mail.ui.theme.ZarfTheme
import com.zarf.mail.ui.components.toast.LocalToastManager
import com.zarf.mail.ui.components.toast.ToastManager
import com.zarf.mail.ui.components.toast.ZarfToastHost
import com.zarf.mail.ui.i18n.LocaleManager
import com.zarf.mail.ui.theme.ThemeManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box

data class OAuthCallback(
    val provider: String, // "google", "microsoft", "yahoo"
    val code: String,
    val state: String? = null,
    val error: String? = null
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var toastManager: ToastManager

    companion object {
        private const val TAG = "OAuthCallback"
        private val _oauthCallback = MutableStateFlow<OAuthCallback?>(null)
        val oauthCallback: StateFlow<OAuthCallback?> = _oauthCallback.asStateFlow()

        fun consumeCallback(): OAuthCallback? {
            val value = _oauthCallback.value
            _oauthCallback.value = null
            return value
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleOAuthIntent(intent)
        ThemeManager.init(this)
        setContent {
            ZarfTheme {
                CompositionLocalProvider(LocalToastManager provides toastManager) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            ZarfNavigation()
                            ZarfToastHost(toastManager = toastManager)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        val scheme = uri.scheme ?: return

        when {
            // Google: com.zarf.mail:/oauth2callback?code=xxx
            scheme == "com.zarf.mail" -> {
                val code = uri.getQueryParameter("code")
                val state = uri.getQueryParameter("state")?.lowercase()
                val host = uri.host?.lowercase()
                val path = uri.path?.lowercase()
                val error = uri.getQueryParameter("error")
                    ?: uri.fragment?.let { parseFragmentParameter(it, "error") }
                val errorDescription = uri.getQueryParameter("error_description")
                    ?: uri.fragment?.let { parseFragmentParameter(it, "error_description") }
                val provider = when {
                    state == "yahoo" -> "yahoo"
                    host == "oauth2callback" -> "yahoo"
                    else -> "google"
                }

                when {
                    !code.isNullOrBlank() -> {
                        Log.d(TAG, "OAuth callback success provider=$provider state=$state")
                        _oauthCallback.value = OAuthCallback(
                            provider = provider,
                            code = code,
                            state = state
                        )
                    }
                    !error.isNullOrBlank() -> {
                        val combinedError = listOf(error, errorDescription)
                            .filterNotNull()
                            .filter { it.isNotBlank() }
                            .joinToString(": ")
                        Log.w(TAG, "OAuth callback error provider=$provider state=$state error=$combinedError")
                        _oauthCallback.value = OAuthCallback(
                            provider = provider,
                            code = "",
                            state = state,
                            error = combinedError.ifBlank { error }
                        )
                    }
                    else -> {
                        Log.w(TAG, "OAuth callback missing code/error provider=$provider uri=$uri")
                    }
                }
            }
            // Microsoft: msauth://com.zarf.mail/callback?code=xxx
            scheme == "msauth" -> {
                val code = uri.getQueryParameter("code")
                if (code != null) {
                    _oauthCallback.value = OAuthCallback(provider = "microsoft", code = code)
                }
            }
        }
    }

    private fun parseFragmentParameter(fragment: String, key: String): String? {
        return fragment
            .split("&")
            .mapNotNull { part ->
                val idx = part.indexOf("=")
                if (idx <= 0) return@mapNotNull null
                val k = part.substring(0, idx)
                val v = part.substring(idx + 1)
                if (k == key) Uri.decode(v) else null
            }
            .firstOrNull()
    }
}
