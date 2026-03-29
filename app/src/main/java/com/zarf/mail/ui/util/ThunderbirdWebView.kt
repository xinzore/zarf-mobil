package com.zarf.mail.ui.util

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Browser
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

fun WebView.configureThunderbirdMessageView(
    autoFitWidth: Boolean = true,
    textZoomPercent: Int = 100,
    onLinkOpenFailed: (() -> Unit)? = null
) {
    isVerticalScrollBarEnabled = true
    scrollBarStyle = WebView.SCROLLBARS_INSIDE_OVERLAY
    isLongClickable = true
    setLayerType(WebView.LAYER_TYPE_HARDWARE, null)

    settings.apply {
        setSupportZoom(true)
        builtInZoomControls = true
        useWideViewPort = true
        if (autoFitWidth) {
            loadWithOverviewMode = true
        }
        displayZoomControls = false
        javaScriptEnabled = false
        loadsImagesAutomatically = true
        textZoom = textZoomPercent
        defaultTextEncodingName = "utf-8"
    }

    setInitialScale(0)
    isHorizontalScrollBarEnabled = false
    overScrollMode = WebView.OVER_SCROLL_NEVER

    webViewClient = object : WebViewClient() {
        @Deprecated("Deprecated in parent class")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            return handleUri(view, Uri.parse(url), onLinkOpenFailed)
        }

        @RequiresApi(Build.VERSION_CODES.N)
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            return handleUri(view, request.url, onLinkOpenFailed)
        }
    }
}

fun WebView.applyThunderbirdThemeMode(isDarkMode: Boolean) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, isDarkMode)
    }
}

private fun handleUri(
    webView: WebView,
    uri: Uri,
    onLinkOpenFailed: (() -> Unit)?
): Boolean {
    val scheme = uri.scheme?.lowercase()
    if (scheme == "cid") return false
    if (scheme == "file") return true

    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        putExtra(Browser.EXTRA_APPLICATION_ID, webView.context.packageName)
        putExtra(Browser.EXTRA_CREATE_NEW_TAB, true)
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
    }

    return try {
        webView.context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        onLinkOpenFailed?.invoke()
        true
    }
}
