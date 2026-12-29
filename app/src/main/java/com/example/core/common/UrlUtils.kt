package com.example.core.common

import android.net.Uri
import android.util.Patterns
import java.net.IDN
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class SearchEngine(
    val id: String,
    val displayName: String,
    val searchTemplate: String,
    val homeUrl: String
) {
    DUCKDUCKGO(
        id = "duckduckgo",
        displayName = "DuckDuckGo",
        searchTemplate = "https://duckduckgo.com/?q=%s",
        homeUrl = "https://duckduckgo.com"
    ),
    GOOGLE(
        id = "google",
        displayName = "Google",
        searchTemplate = "https://www.google.com/search?q=%s",
        homeUrl = "https://www.google.com"
    ),
    BRAVE(
        id = "brave",
        displayName = "Brave Search",
        searchTemplate = "https://search.brave.com/search?q=%s",
        homeUrl = "https://search.brave.com"
    ),
    STARTPAGE(
        id = "startpage",
        displayName = "Startpage",
        searchTemplate = "https://www.startpage.com/do/search?query=%s",
        homeUrl = "https://www.startpage.com"
    ),
    BING(
        id = "bing",
        displayName = "Bing",
        searchTemplate = "https://www.bing.com/search?q=%s",
        homeUrl = "https://www.bing.com"
    );

    companion object {
        fun fromId(id: String?): SearchEngine =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DUCKDUCKGO
    }
}

object UrlUtils {
    const val START_PAGE_URL = "orbit://start"
    const val POPUP_BLANK_URL = "about:blank#orbit-popup"

    fun isStartPage(url: String?): Boolean =
        url.isNullOrBlank() || url == START_PAGE_URL || url == "about:blank"

    fun resolveInputToUrl(rawInput: String, searchEngine: SearchEngine): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return START_PAGE_URL
        if (trimmed.equals(START_PAGE_URL, ignoreCase = true)) return START_PAGE_URL

        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true) ||
            trimmed.startsWith("moz-extension://", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true)
        ) {
            return normalizeIdnSchemeUrl(trimmed)
        }

        return if (looksLikeDirectUrl(trimmed)) {
            val hostPart = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
                .let { authority ->
                    if (authority.startsWith("[")) authority.substringBefore(']').removePrefix("[")
                    else authority.substringBefore(':')
                }
            val scheme = if (isLocalOrPrivateHost(hostPart)) "http://" else "https://"
            normalizeIdnSchemeUrl("$scheme$trimmed")
        } else {
            val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
            searchEngine.searchTemplate.replace("%s", encoded)
        }
    }

    private fun normalizeIdnSchemeUrl(url: String): String {
        val schemeSep = url.indexOf("://")
        if (schemeSep < 0) return url
        val prefix = url.substring(0, schemeSep + 3)
        val rest = url.substring(schemeSep + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        val suffix = rest.substring(authorityEnd)
        if (authority.all { it.code <= 127 }) return url

        val userInfoSep = authority.lastIndexOf('@')
        val userInfo = if (userInfoSep >= 0) authority.substring(0, userInfoSep + 1) else ""
        val hostAndPort = if (userInfoSep >= 0) authority.substring(userInfoSep + 1) else authority
        if (hostAndPort.startsWith("[")) return url

        val colonIdx = hostAndPort.indexOf(':')
        val host = if (colonIdx >= 0) hostAndPort.substring(0, colonIdx) else hostAndPort
        val portPart = if (colonIdx >= 0) hostAndPort.substring(colonIdx) else ""
        val asciiHost = runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
        return "$prefix$userInfo$asciiHost$portPart$suffix"
    }

    /**
     * Validates and normalizes a user-entered shortcut destination into an HTTP(S) URL.
     * Returns null when the input is blank, contains spaces, uses unsupported schemes,
     * or looks like plain search text / numeric decimals rather than a valid host.
     */
    fun normalizeShortcutUrl(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.equals(START_PAGE_URL, ignoreCase = true) ||
            trimmed.equals("about:blank", ignoreCase = true)
        ) {
            return null
        }
        if (trimmed.any { it.isWhitespace() }) return null

        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val schemeLen = if (lower.startsWith("http://")) 7 else 8
            val normalizedScheme = if (lower.startsWith("http://")) "http://" else "https://"
            val rest = trimmed.substring(schemeLen)
            return if (isValidWebHostAndPath(rest)) normalizedScheme + rest else null
        }
        if (trimmed.contains("://") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("about:")
        ) {
            return null
        }
        return if (isValidWebHostAndPath(trimmed)) "https://$trimmed" else null
    }

    fun extractHost(url: String?): String {
        if (isStartPage(url)) return "Start Page"
        if (url == POPUP_BLANK_URL) return "Popup"
        if (isOfflineArchiveUrl(url)) return "Offline Page"
        if (url?.startsWith("moz-extension://", ignoreCase = true) == true) return "Extension"
        val trimmed = url?.trim().orEmpty()
        val javaHost = runCatching { java.net.URI(trimmed).host }.getOrNull()
        if (!javaHost.isNullOrBlank()) {
            return javaHost.removePrefix("www.")
        }
        return runCatching {
            val uri = Uri.parse(trimmed)
            uri?.host?.removePrefix("www.") ?: trimmed
        }.getOrDefault(trimmed)
    }

    fun isOfflineArchiveUrl(url: String?): Boolean =
        url?.startsWith("file://", ignoreCase = true) == true && url.contains("orbit_offline_pages")

    fun extractOrigin(url: String?): String? {
        if (isStartPage(url)) return null
        return runCatching {
            val uri = java.net.URI(url?.trim().orEmpty())
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            val port = uri.port
            val includePort = port != -1 && !((scheme == "https" && port == 443) || (scheme == "http" && port == 80))
            if (includePort) "$scheme://$host:$port" else "$scheme://$host"
        }.getOrNull()
    }

    fun normalizeOrigin(rawOrigin: String): String? {
        val trimmed = rawOrigin.trim().trimEnd('/')
        extractOrigin(trimmed)?.let { return it }
        if (!trimmed.contains("://") && trimmed.contains(".")) {
            return extractOrigin("https://$trimmed")
        }
        return null
    }

    fun cookieCandidateUrls(origin: String): List<String> {
        val uri = runCatching { java.net.URI(origin) }.getOrNull() ?: return listOf(origin)
        val scheme = uri.scheme?.lowercase() ?: "https"
        val host = uri.host?.lowercase() ?: return listOf(origin)
        val results = linkedSetOf(origin)
        results.add("$scheme://$host/")
        if (!host.startsWith("www.")) {
            results.add("$scheme://www.$host/")
        } else {
            results.add("$scheme://${host.removePrefix("www.")}/")
        }
        val parts = host.split('.')
        if (parts.size >= 3) {
            val parent = parts.takeLast(2).joinToString(".")
            results.add("$scheme://$parent/")
        }
        return results.toList()
    }

    fun isSecureHttps(url: String?): Boolean =
        url?.startsWith("https://", ignoreCase = true) == true

    fun looksLikeDirectUrl(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            val schemeLen = if (lower.startsWith("http://")) 7 else 8
            return isValidWebHostAndPath(trimmed.substring(schemeLen), allowAnyUnicodeTld = true)
        }
        if (lower.startsWith("file://") || lower.startsWith("orbit://")) {
            return true
        }
        return isValidWebHostAndPath(trimmed, allowAnyUnicodeTld = false)
    }

    private fun isValidWebHostAndPath(
        hostAndPath: String,
        allowAnyUnicodeTld: Boolean = false
    ): Boolean {
        if (hostAndPath.isBlank()) return false
        val authority = hostAndPath.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isBlank()) return false

        if (authority.startsWith("[")) {
            val endBracket = authority.indexOf(']')
            if (endBracket <= 1) return false
            val ipv6 = authority.substring(1, endBracket)
            if (!ipv6.contains(':')) return false
            val portPart = authority.substring(endBracket + 1)
            return portPart.isEmpty() ||
                (portPart.startsWith(':') && portPart.substring(1).toIntOrNull() in 1..65535)
        }

        val colonCount = authority.count { it == ':' }
        if (colonCount > 1) return false
        val host = if (colonCount == 1) authority.substringBefore(':') else authority
        if (colonCount == 1) {
            val port = authority.substringAfter(':').toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }

        if (host.equals("localhost", ignoreCase = true)) return true
        if (isIpv4Host(host)) return true

        if (!host.contains('.') || host.startsWith('.') || host.endsWith('.')) return false
        val labels = host.split('.')
        if (labels.any { !isValidDomainLabel(it) }) {
            return false
        }
        val tld = labels.last()
        val isAsciiTld = tld.length >= 2 &&
            tld.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' } &&
            tld.any { it in 'a'..'z' || it in 'A'..'Z' }
        if (isAsciiTld) return true

        val isKnownBengaliIdnTld = tld in KNOWN_BANGLA_IDN_TLDS
        return isKnownBengaliIdnTld || (allowAnyUnicodeTld && tld.length >= 2 && tld.any { it.isLetter() })
    }

    private fun isValidDomainLabel(label: String): Boolean {
        if (label.isEmpty() || label.length > 63 || label.startsWith('-') || label.endsWith('-')) {
            return false
        }
        return label.all { ch ->
            ch in 'a'..'z' ||
                ch in 'A'..'Z' ||
                ch in '0'..'9' ||
                ch == '-' ||
                ch.isLetter() ||
                Character.getType(ch).let {
                    it == Character.NON_SPACING_MARK.toInt() ||
                        it == Character.COMBINING_SPACING_MARK.toInt()
                }
        }
    }

    private val KNOWN_BANGLA_IDN_TLDS = setOf("বাংলা", "ভারত", "ভাৰত")

    private fun isIpv4Host(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.all { it.isDigit() } && (part.toIntOrNull() in 0..255)
        }
    }

    internal fun isLocalOrPrivateHost(rawHost: String?): Boolean {
        val h = rawHost?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.trimEnd('.')
            ?.lowercase()
            ?: return false
        if (h.isEmpty()) return false
        if (h == "localhost" ||
            h.endsWith(".localhost") ||
            h.endsWith(".local") ||
            h.endsWith(".home.arpa") ||
            h == "::1" ||
            h == "::" ||
            h == "0.0.0.0" ||
            h.startsWith("fe80:") ||
            (h.startsWith("fc") && h.contains(':')) ||
            (h.startsWith("fd") && h.contains(':'))
        ) {
            return true
        }
        val parts = h.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.isEmpty() || !part.all { it.isDigit() }) return false
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        val a = octets[0]
        val b = octets[1]
        return a == 127 || a == 10 || a == 0 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254)
    }

    fun isLikelyDirectImageUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        return IMAGE_EXTENSIONS.any { cleanPath.endsWith(it) }
    }

    private val IMAGE_EXTENSIONS = listOf(
        ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".svg", ".ico"
    )
}
