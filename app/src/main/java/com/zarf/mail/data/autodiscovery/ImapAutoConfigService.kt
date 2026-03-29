package com.zarf.mail.data.autodiscovery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImapAutoConfigService @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    private val parser = ImapAutoConfigParser()

    suspend fun discover(email: String): ImapAutoDiscoveryResult = withContext(Dispatchers.IO) {
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        val domain = normalizedEmail.substringAfter("@", "")
        if (domain.isBlank()) return@withContext ImapAutoDiscoveryResult.NotFound

        if (domain == "yaani.com" || domain == "superonline.com" || domain.endsWith(".yaani.com") || domain.endsWith(".superonline.com")) {
            return@withContext ImapAutoDiscoveryResult.Found(
                DiscoveredImapConfig(
                    providerType = "yaanimail",
                    imapHost = "imap.yaanimail.com",
                    imapPort = 993,
                    imapTls = true,
                    imapUsername = normalizedEmail,
                    smtpHost = "smtp.yaanimail.com",
                    smtpPort = 587,
                    smtpSecure = false,
                    smtpUsername = normalizedEmail,
                    source = "YaaniMail",
                    isTrusted = true,
                    oauthOnly = false
                )
            )
        }

        val urls = buildAutoconfigUrls(domain, normalizedEmail)
        var lastIOException: IOException? = null

        for (url in urls) {
            try {
                val discovered = fetchAndParse(url, normalizedEmail, domain)
                if (discovered != null) {
                    return@withContext ImapAutoDiscoveryResult.Found(discovered)
                }
            } catch (e: IOException) {
                lastIOException = e
            } catch (_: Exception) {
                // Continue trying remaining URLs
            }
        }

        return@withContext if (lastIOException != null) {
            ImapAutoDiscoveryResult.Error(lastIOException.message.orEmpty().ifBlank { "Network error" })
        } else {
            ImapAutoDiscoveryResult.NotFound
        }
    }

    private fun fetchAndParse(url: HttpUrl, email: String, domain: String): DiscoveredImapConfig? {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null

            val body = response.body ?: return null
            val parsed = body.byteStream().use { inputStream ->
                parser.parse(inputStream, email)
            } ?: return null

            val incoming = parsed.incoming
            val outgoing = parsed.outgoing

            val supportsPassword = incoming.supportsPassword && outgoing.supportsPassword
            val oauthOnly = !supportsPassword && (incoming.supportsOAuth2 || outgoing.supportsOAuth2)

            return DiscoveredImapConfig(
                providerType = domainToProviderType(domain),
                imapHost = incoming.host,
                imapPort = incoming.port,
                imapTls = incoming.security != AutoConfigConnectionSecurity.NONE,
                imapUsername = incoming.username,
                smtpHost = outgoing.host,
                smtpPort = outgoing.port,
                smtpSecure = outgoing.security == AutoConfigConnectionSecurity.SSL_TLS,
                smtpUsername = outgoing.username,
                source = url.toString(),
                isTrusted = isTrustedResponse(response),
                oauthOnly = oauthOnly
            )
        }
    }

    private fun buildAutoconfigUrls(domain: String, email: String): List<HttpUrl> {
        val urls = mutableListOf<HttpUrl>()

        val httpsProvider = HttpUrl.Builder()
            .scheme("https")
            .host("autoconfig.$domain")
            .addEncodedPathSegments("mail/config-v1.1.xml")
            .addQueryParameter("emailaddress", email)
            .build()

        val httpsWellKnown = HttpUrl.Builder()
            .scheme("https")
            .host(domain)
            .addEncodedPathSegments(".well-known/autoconfig/mail/config-v1.1.xml")
            .addQueryParameter("emailaddress", email)
            .build()

        val httpProvider = HttpUrl.Builder()
            .scheme("http")
            .host("autoconfig.$domain")
            .addEncodedPathSegments("mail/config-v1.1.xml")
            .addQueryParameter("emailaddress", email)
            .build()

        val httpWellKnown = HttpUrl.Builder()
            .scheme("http")
            .host(domain)
            .addEncodedPathSegments(".well-known/autoconfig/mail/config-v1.1.xml")
            .addQueryParameter("emailaddress", email)
            .build()

        val ispDb = HttpUrl.Builder()
            .scheme("https")
            .host("autoconfig.thunderbird.net")
            .addEncodedPathSegments("v1.1")
            .addPathSegment(domain)
            .build()

        urls += httpsProvider
        urls += httpsWellKnown
        urls += httpProvider
        urls += httpWellKnown
        urls += ispDb
        return urls
    }

    private fun domainToProviderType(domain: String): String {
        val normalized = domain.lowercase(Locale.ROOT)
        return when {
            normalized == "yahoo.com" || normalized.endsWith(".yahoo.com") -> "yahoo"
            normalized == "yandex.com" || normalized.endsWith(".yandex.com") || normalized.endsWith(".yandex.ru") -> "yandex"
            normalized == "icloud.com" || normalized == "me.com" || normalized == "mac.com" -> "icloud"
            normalized == "aol.com" || normalized.endsWith(".aol.com") -> "aol"
            normalized == "mynet.com" || normalized.endsWith(".mynet.com") -> "mynet"
            normalized == "mail.ru" || normalized.endsWith(".mail.ru") ||
                normalized == "inbox.ru" || normalized == "list.ru" || normalized == "bk.ru" -> "mailru"
            normalized == "yaani.com" || normalized == "superonline.com" ||
                normalized.endsWith(".yaani.com") || normalized.endsWith(".superonline.com") -> "yaanimail"
            else -> "imap"
        }
    }

    private fun isTrustedResponse(response: Response): Boolean {
        var current: Response? = response
        while (current != null) {
            if (!current.request.url.isHttps) return false
            current = current.priorResponse
        }
        return true
    }
}
