package com.zarf.mail.data.autodiscovery

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Locale

internal data class ParsedAutoConfig(
    val incoming: AutoConfigServerSettings,
    val outgoing: AutoConfigServerSettings
)

/**
 * Adapted from Thunderbird for Android Autoconfig parser (Apache-2.0).
 */
internal class ImapAutoConfigParser {

    fun parse(inputStream: InputStream, emailAddress: String): ParsedAutoConfig? {
        val localPart = emailAddress.substringBefore("@")
        val domain = emailAddress.substringAfter("@")

        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setInput(InputStreamReader(inputStream))
        }

        var parsed: ParsedAutoConfig? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "clientConfig") {
                parsed = parseClientConfig(parser, emailAddress, localPart, domain)
                break
            }
        }

        return parsed
    }

    private fun parseClientConfig(
        parser: XmlPullParser,
        emailAddress: String,
        localPart: String,
        domain: String
    ): ParsedAutoConfig? {
        var incomingCandidates = mutableListOf<AutoConfigServerSettings>()
        var outgoingCandidates = mutableListOf<AutoConfigServerSettings>()

        loop@ while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "emailProvider" -> {
                            val (incoming, outgoing) = parseEmailProvider(parser, emailAddress, localPart, domain)
                            incomingCandidates = incoming.toMutableList()
                            outgoingCandidates = outgoing.toMutableList()
                        }
                        else -> skipElement(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "clientConfig") break@loop
                }
                XmlPullParser.END_DOCUMENT -> break@loop
            }
        }

        val incoming = selectBestCandidate(incomingCandidates) ?: return null
        val outgoing = selectBestCandidate(outgoingCandidates) ?: return null
        return ParsedAutoConfig(incoming = incoming, outgoing = outgoing)
    }

    private fun parseEmailProvider(
        parser: XmlPullParser,
        emailAddress: String,
        localPart: String,
        domain: String
    ): Pair<List<AutoConfigServerSettings>, List<AutoConfigServerSettings>> {
        val incoming = mutableListOf<AutoConfigServerSettings>()
        val outgoing = mutableListOf<AutoConfigServerSettings>()

        loop@ while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "incomingServer" -> {
                            val type = parser.getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                            val parsedServer = parseServer(parser, emailAddress, localPart, domain)
                            if (parsedServer != null && type == "imap") {
                                incoming += parsedServer
                            }
                        }
                        "outgoingServer" -> {
                            val type = parser.getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                            val parsedServer = parseServer(parser, emailAddress, localPart, domain)
                            if (parsedServer != null && type == "smtp") {
                                outgoing += parsedServer
                            }
                        }
                        else -> skipElement(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "emailProvider") break@loop
                }
                XmlPullParser.END_DOCUMENT -> break@loop
            }
        }

        return incoming to outgoing
    }

    private fun parseServer(
        parser: XmlPullParser,
        emailAddress: String,
        localPart: String,
        domain: String
    ): AutoConfigServerSettings? {
        var host: String? = null
        var port: Int? = null
        var username: String? = null
        var security = AutoConfigConnectionSecurity.NONE
        val authTypes = mutableListOf<AutoConfigAuthType>()

        val parentTag = parser.name
        loop@ while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "hostname" -> host = parser.nextText().replaceVariables(emailAddress, localPart, domain)
                        "port" -> port = parser.nextText().toIntOrNull()
                        "username" -> username = parser.nextText().replaceVariables(emailAddress, localPart, domain)
                        "socketType" -> security = parser.nextText().toSecurity()
                        "authentication" -> authTypes += parser.nextText().toAuthType()
                        else -> skipElement(parser)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == parentTag) break@loop
                }
                XmlPullParser.END_DOCUMENT -> break@loop
            }
        }

        val finalHost = host?.trim().orEmpty()
        val finalPort = port ?: return null
        val finalUsername = username?.trim().orEmpty()
        if (finalHost.isBlank() || finalPort !in 1..65535 || finalUsername.isBlank()) {
            return null
        }

        val finalAuthTypes = authTypes.ifEmpty { listOf(AutoConfigAuthType.UNKNOWN) }
        return AutoConfigServerSettings(
            host = finalHost,
            port = finalPort,
            security = security,
            username = finalUsername,
            authTypes = finalAuthTypes
        )
    }

    private fun selectBestCandidate(candidates: List<AutoConfigServerSettings>): AutoConfigServerSettings? {
        return candidates.maxByOrNull { candidate ->
            var score = 0
            if (candidate.supportsPassword) score += 100
            if (candidate.supportsOAuth2) score += 20
            score += when (candidate.security) {
                AutoConfigConnectionSecurity.SSL_TLS -> 20
                AutoConfigConnectionSecurity.STARTTLS -> 15
                AutoConfigConnectionSecurity.NONE -> 0
            }
            score += when (candidate.port) {
                993, 465 -> 5
                143, 587 -> 3
                else -> 1
            }
            score
        }
    }

    private fun String.toSecurity(): AutoConfigConnectionSecurity {
        return when (trim().uppercase(Locale.ROOT)) {
            "SSL", "TLS", "SSL/TLS" -> AutoConfigConnectionSecurity.SSL_TLS
            "STARTTLS" -> AutoConfigConnectionSecurity.STARTTLS
            else -> AutoConfigConnectionSecurity.NONE
        }
    }

    private fun String.toAuthType(): AutoConfigAuthType {
        return when (trim()) {
            "OAuth2" -> AutoConfigAuthType.OAUTH2
            "password-cleartext" -> AutoConfigAuthType.PASSWORD_CLEAR
            "password-encrypted" -> AutoConfigAuthType.PASSWORD_ENCRYPTED
            else -> AutoConfigAuthType.UNKNOWN
        }
    }

    private fun String.replaceVariables(emailAddress: String, localPart: String, domain: String): String {
        return replace("%EMAILADDRESS%", emailAddress)
            .replace("%EMAILLOCALPART%", localPart)
            .replace("%EMAILDOMAIN%", domain)
    }

    private fun skipElement(parser: XmlPullParser) {
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }
}
