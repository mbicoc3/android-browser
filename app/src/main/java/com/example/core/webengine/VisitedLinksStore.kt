package com.example.core.webengine

import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks visited URLs for native GeckoView CSS `:visited` link styling with strict privacy isolation:
 * - Normal tabs read/write [normalVisitedUrls] (seeded from Room History on startup).
 * - Private/Incognito tabs read/write ONLY ephemeral [privateVisitedUrls], never seeing normal
 *   history and never persisting to disk. Call [clearPrivate] when the last Private tab closes.
 */
object VisitedLinksStore {

    private const val MAX_NORMAL_CACHE = 4_000
    private const val MAX_PRIVATE_CACHE = 1_000

    private val normalVisitedUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val privateVisitedUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun normalizeUrl(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim()
        val lowerPrefix = trimmed.lowercase()
        if (!lowerPrefix.startsWith("http://") && !lowerPrefix.startsWith("https://")) {
            return null
        }
        val withoutFragment = trimmed.substringBefore('#')
        return runCatching {
            val uri = URI(withoutFragment)
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = uri.port
            val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
            val portSuffix = if (port > 0 && !defaultPort) ":$port" else ""
            val rawPath = uri.rawPath.orEmpty()
            val path = if (rawPath.isEmpty()) "/" else rawPath
            val querySuffix = uri.rawQuery?.let { "?$it" }.orEmpty()
            "$scheme://$host$portSuffix$path$querySuffix"
        }.getOrElse {
            withoutFragment
        }
    }

    fun markVisited(url: String?, isIncognito: Boolean) {
        val normalized = normalizeUrl(url) ?: return
        val target = if (isIncognito) privateVisitedUrls else normalVisitedUrls
        val maxSize = if (isIncognito) MAX_PRIVATE_CACHE else MAX_NORMAL_CACHE
        if (target.size >= maxSize && normalized !in target) {
            target.iterator().let { iter ->
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
        }
        target.add(normalized)
    }

    fun isVisited(url: String?, isIncognito: Boolean): Boolean {
        val normalized = normalizeUrl(url) ?: return false
        val target = if (isIncognito) privateVisitedUrls else normalVisitedUrls
        return normalized in target
    }

    fun getVisitedFlags(urls: Array<out String>, isIncognito: Boolean): BooleanArray {
        val target = if (isIncognito) privateVisitedUrls else normalVisitedUrls
        return BooleanArray(urls.size) { idx ->
            val normalized = normalizeUrl(urls[idx])
            normalized != null && normalized in target
        }
    }

    fun seedNormalUrls(urls: Collection<String>) {
        urls.asSequence()
            .take(MAX_NORMAL_CACHE)
            .mapNotNull(::normalizeUrl)
            .forEach(normalVisitedUrls::add)
    }

    fun replaceNormalUrls(urls: Collection<String>) {
        normalVisitedUrls.clear()
        seedNormalUrls(urls)
    }

    fun clearNormal() {
        normalVisitedUrls.clear()
    }

    fun clearPrivate() {
        privateVisitedUrls.clear()
    }
}
