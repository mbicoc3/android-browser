package com.example.feature.media.resolver

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * gallery-dl inspired pure Kotlin URL normalizer, highest-resolution upgrader,
 * canonical deduplicator, and Play-policy / DRM blocklist helper.
 */
object MediaUrlUpgrader {

    private val UNSUPPORTED_VIDEO_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "gaming.youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "www.youtube-nocookie.com",
        "googlevideo.com"
    )

    private val DRM_PLATFORM_HOSTS = setOf(
        "netflix.com",
        "www.netflix.com",
        "disneyplus.com",
        "www.disneyplus.com",
        "primevideo.com",
        "www.primevideo.com",
        "hulu.com",
        "www.hulu.com",
        "max.com",
        "www.max.com",
        "open.spotify.com"
    )

    private val LOW_VALUE_IMAGE_PATTERNS = listOf(
        "/emoji/",
        "twemoji",
        "abs-0.twimg.com/emoji",
        "static.xx.fbcdn.net/images/emoji",
        "static.cdninstagram.com/rsrc.php",
        "/favicon",
        "sprite",
        "spacer.gif",
        "blank.gif",
        "1x1.",
        "tracking",
        "pixel."
    )

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
    private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "m4v", "mov", "mkv")
    private val MANIFEST_EXTENSIONS = setOf("m3u8", "mpd")

    fun extractHost(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return runCatching { URI(url.trim()).host.orEmpty().lowercase() }.getOrDefault("")
    }

    fun isHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    fun isUnsupportedSite(url: String?): String? {
        val host = extractHost(url)
        if (host.isBlank()) return null
        if (matchesDomain(host, UNSUPPORTED_VIDEO_HOSTS)) {
            return "YouTube downloads are not supported in Orbit Browser to respect platform and Play policies."
        }
        if (matchesDomain(host, DRM_PLATFORM_HOSTS)) {
            return "DRM-protected streaming sites cannot be downloaded."
        }
        return null
    }

    fun isUnsupportedMediaUrl(url: String?): Boolean = isUnsupportedSite(url) != null

    fun detectPlatformLabel(url: String?): String {
        val host = extractHost(url)
        return when {
            host.isBlank() -> "Web"
            matchesDomain(host, setOf("reddit.com", "old.reddit.com", "new.reddit.com", "redd.it", "i.redd.it", "v.redd.it")) -> "Reddit"
            matchesDomain(host, setOf("x.com", "twitter.com", "mobile.twitter.com", "pbs.twimg.com", "video.twimg.com")) -> "X"
            matchesDomain(host, setOf("instagram.com", "cdninstagram.com", "fbcdn.net")) && host.contains("instagram") -> "Instagram"
            matchesDomain(host, setOf("facebook.com", "m.facebook.com", "web.facebook.com", "fb.watch", "fbcdn.net")) -> "Facebook"
            else -> host.removePrefix("www.").removePrefix("m.").substringBefore('.').replaceFirstChar { it.uppercase() }.ifBlank { "Web" }
        }
    }

    /**
     * Upgrades known CDN thumbnail / resized image URLs to their highest-resolution variant.
     */
    fun upgradeImageUrl(rawUrl: String): String {
        val cleaned = unescapeJsonUrl(rawUrl).trim()
        if (!isHttpUrl(cleaned)) return cleaned
        return runCatching {
            val uri = URI(cleaned)
            val host = uri.host.orEmpty().lowercase()
            when {
                host == "pbs.twimg.com" && uri.path.orEmpty().startsWith("/media/") -> {
                    val params = parseQueryParams(uri.rawQuery)
                    params["name"] = "orig"
                    if (params["format"].isNullOrBlank()) {
                        val ext = extractExtensionFromPath(uri.path.orEmpty())
                        if (ext in IMAGE_EXTENSIONS) params["format"] = ext
                    }
                    rebuildUrl(uri, params)
                }
                host == "pbs.twimg.com" && uri.path.orEmpty().contains("profile_images") -> {
                    cleaned.replace(Regex("_(normal|bigger|mini|200x200|400x400)(\\.[a-zA-Z0-9]+)$"), "$2")
                }
                host == "preview.redd.it" -> {
                    val rawQuery = uri.rawQuery.orEmpty()
                    // Signed preview.redd.it URLs validate an HMAC (`s=`) against the exact query string;
                    // stripping params breaks the signature and returns HTTP 403.
                    if (rawQuery.contains("s=")) {
                        cleaned
                    } else {
                        val params = parseQueryParams(rawQuery)
                        params.remove("width")
                        params.remove("height")
                        params.remove("crop")
                        params.remove("auto")
                        rebuildUrl(uri, params)
                    }
                }
                host == "external-preview.redd.it" -> cleaned
                host.endsWith("imgur.com") -> {
                    cleaned.replace(Regex("([a-zA-Z0-9]{5,})([sbmthl])(\\.(?:jpe?g|png|webp|gif))$"), "$1$3")
                }
                else -> cleaned
            }
        }.getOrDefault(cleaned)
    }

    /**
     * Picks the highest-width or highest-density URL from an HTML srcset attribute.
     */
    fun pickBestFromSrcset(srcset: String?): Pair<String, Int>? {
        if (srcset.isNullOrBlank()) return null
        var bestUrl: String? = null
        var bestScore = -1.0
        var bestWidth = 0

        val entries = splitSrcsetEntries(srcset)
        for (entry in entries) {
            val parts = entry.trim().split(Regex("\\s+"))
            if (parts.isEmpty()) continue
            val candidateUrl = parts[0].trim()
            if (!isHttpUrl(candidateUrl)) continue
            val descriptor = parts.getOrNull(1).orEmpty().lowercase()
            val score: Double
            var width = 0
            when {
                descriptor.endsWith("w") -> {
                    width = descriptor.removeSuffix("w").toIntOrNull() ?: 0
                    score = width.toDouble()
                }
                descriptor.endsWith("x") -> {
                    val mult = descriptor.removeSuffix("x").toDoubleOrNull() ?: 1.0
                    score = mult * 1000.0
                    width = (mult * 800).toInt()
                }
                else -> score = 1.0
            }
            if (score > bestScore) {
                bestScore = score
                bestUrl = candidateUrl
                bestWidth = width
            }
        }
        return bestUrl?.let { it to bestWidth }
    }

    /**
     * Canonical key used to collapse duplicate resized variants of the same media asset.
     */
    fun canonicalKey(rawUrl: String): String {
        val cleaned = unescapeJsonUrl(rawUrl).trim()
        return runCatching {
            val uri = URI(cleaned)
            val host = uri.host.orEmpty().lowercase()
            val path = uri.path.orEmpty()
            when {
                host == "pbs.twimg.com" -> "$host$path"
                host.endsWith("redd.it") -> "redd.it${path}"
                host.contains("fbcdn.net") || host.contains("cdninstagram.com") -> "$host$path"
                else -> "$host$path"
            }
        }.getOrDefault(cleaned.substringBefore('?').substringBefore('#').lowercase())
    }

    fun isLowValueImage(url: String, width: Int = 0, height: Int = 0): Boolean {
        if (!isHttpUrl(url)) return true
        if (url.startsWith("data:", ignoreCase = true)) return true
        val lower = url.lowercase()
        if (LOW_VALUE_IMAGE_PATTERNS.any { lower.contains(it) }) return true
        if (lower.endsWith(".svg") || lower.contains(".svg?")) return true
        if (width in 1..119 && height in 1..119) return true
        return false
    }

    fun isVideoFileUrl(url: String): Boolean {
        if (!isHttpUrl(url)) return false
        val ext = extractExtension(url)
        return ext in VIDEO_EXTENSIONS
    }

    fun isManifestUrl(url: String): Boolean {
        if (!isHttpUrl(url)) return false
        val ext = extractExtension(url)
        return ext in MANIFEST_EXTENSIONS || url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
    }

    fun isHlsUrl(url: String): Boolean =
        extractExtension(url) == "m3u8" || url.contains(".m3u8", ignoreCase = true)

    fun isDashUrl(url: String): Boolean =
        extractExtension(url) == "mpd" || url.contains(".mpd", ignoreCase = true)

    fun isImageFileUrl(url: String): Boolean {
        if (!isHttpUrl(url)) return false
        val ext = extractExtension(url)
        return ext in IMAGE_EXTENSIONS ||
            url.contains("pbs.twimg.com/media/", ignoreCase = true) ||
            url.contains("format=jpg", ignoreCase = true) ||
            url.contains("format=png", ignoreCase = true) ||
            url.contains("format=webp", ignoreCase = true)
    }

    fun isLikelyAudioUrl(url: String): Boolean {
        val lower = url.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        return pathOnly.endsWith(".m4a") ||
            pathOnly.endsWith(".mp3") ||
            pathOnly.endsWith(".aac") ||
            pathOnly.endsWith(".opus") ||
            (lower.contains("audio") && (
                pathOnly.endsWith(".mp4") ||
                    pathOnly.endsWith(".webm") ||
                    pathOnly.endsWith(".m3u8") ||
                    pathOnly.endsWith(".mpd")
                )) ||
            lower.contains("mp4a")
    }

    fun guessMimeType(url: String, fallback: String): String {
        val ext = extractExtension(url)
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "m3u8" -> "application/vnd.apple.mpegurl"
            "mpd" -> "application/dash+xml"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "avif" -> "image/avif"
            else -> when {
                url.contains("format=png", ignoreCase = true) -> "image/png"
                url.contains("format=webp", ignoreCase = true) -> "image/webp"
                url.contains("format=jpg", ignoreCase = true) || url.contains("format=jpeg", ignoreCase = true) -> "image/jpeg"
                else -> fallback
            }
        }
    }

    fun extractExtension(url: String): String {
        val clean = url.substringBefore('#').substringBefore('?')
        return extractExtensionFromPath(clean)
    }

    fun unescapeJsonUrl(raw: String): String {
        return raw
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\u003d", "=")
            .replace("\\u003D", "=")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("&amp;", "&")
            .trim()
            .trim('"')
    }

    fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
        val cleaned = unescapeJsonUrl(candidate).trim()
        if (cleaned.isBlank()) return ""
        if (isHttpUrl(cleaned)) return cleaned
        return runCatching {
            URI(baseUrl).resolve(cleaned).toString()
        }.getOrDefault(cleaned)
    }

    fun buildSafeFileStem(title: String, platformLabel: String, suffix: String): String {
        val base = title
            .ifBlank { platformLabel }
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(48)
            .trim('_', '.')
            .ifBlank { "orbit_media" }
        return if (suffix.isNotBlank()) "${base}_$suffix" else base
    }

    private fun extractExtensionFromPath(path: String): String {
        val dot = path.lastIndexOf('.')
        val slash = path.lastIndexOf('/')
        if (dot <= slash || dot >= path.length - 1) return ""
        return path.substring(dot + 1).lowercase()
    }

    private fun matchesDomain(host: String, targets: Set<String>): Boolean {
        return targets.any { domain -> host == domain || host.endsWith(".$domain") }
    }

    private fun parseQueryParams(rawQuery: String?): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (rawQuery.isNullOrBlank()) return map
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            val value = if (eq >= 0) pair.substring(eq + 1) else ""
            val decodedKey = runCatching { URLDecoder.decode(key, StandardCharsets.UTF_8.name()) }.getOrDefault(key)
            val decodedVal = runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
            map[decodedKey] = decodedVal
        }
        return map
    }

    private fun rebuildUrl(uri: URI, params: Map<String, String>): String {
        val query = if (params.isEmpty()) {
            null
        } else {
            params.entries.joinToString("&") { (k, v) ->
                val ek = URLEncoder.encode(k, StandardCharsets.UTF_8.name())
                val ev = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
                "$ek=$ev"
            }
        }
        return URI(uri.scheme, uri.authority, uri.path, query, null).toString()
    }

    /**
     * Splits srcset safely even when image URLs themselves contain commas (e.g. CDN transform params).
     */
    private fun splitSrcsetEntries(srcset: String): List<String> {
        val result = mutableListOf<String>()
        var current = StringBuilder()
        val len = srcset.length
        var i = 0
        while (i < len) {
            val ch = srcset[i]
            if (ch == ',') {
                val token = current.toString().trim()
                val looksComplete = token.contains(' ') &&
                    Regex("\\d+(?:\\.\\d+)?[wxWX]$").containsMatchIn(token)
                val nextLooksLikeUrl = srcset.substring(i + 1).trimStart()
                    .let { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("/") }
                if (looksComplete || nextLooksLikeUrl) {
                    if (token.isNotBlank()) result.add(token)
                    current = StringBuilder()
                    i++
                    continue
                }
            }
            current.append(ch)
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotBlank()) result.add(tail)
        return result
    }
}
