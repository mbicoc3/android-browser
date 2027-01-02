package com.example.core.webengine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.util.Locale

data class HttpsUpgradeFallbackOffer(
    val tabId: String,
    val failedHttpsUrl: String,
    val httpFallbackUrl: String
)

/**
 * Pure HTTPS-First URL upgrade rules plus bounded, thread-safe per-session tracking
 * for user-approved HTTP hosts, dismissed insecure warnings, and failed upgrade fallbacks.
 */
object HttpsFirstPolicy {

    const val MAX_TRACKED_HOSTS = 256
    const val MAX_TRACKED_UPGRADES = 128

    val defaultTracker = HttpsFirstSessionTracker()

    fun extractNormalizedHost(urlOrHost: String?): String? {
        val raw = urlOrHost?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val host = if (raw.contains("://")) {
            runCatching { URI(raw).host }.getOrNull()
        } else {
            runCatching { URI("http://$raw").host }.getOrNull()
        }?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.trimEnd('.')
            ?.lowercase(Locale.ROOT)
        return host?.takeIf { it.isNotEmpty() }
    }

    fun isLocalOrPrivateHost(host: String?): Boolean {
        val h = host?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.trimEnd('.')
            ?.lowercase(Locale.ROOT)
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
            h.startsWith("fc") && h.contains(':') ||
            h.startsWith("fd") && h.contains(':')
        ) {
            return true
        }
        return isPrivateOrLoopbackIpv4(h)
    }

    private fun isPrivateOrLoopbackIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.isEmpty() || !part.all { it.isDigit() }) return false
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
        }
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 127 -> true
            a == 10 -> true
            a == 192 && b == 168 -> true
            a == 172 && b in 16..31 -> true
            a == 169 && b == 254 -> true
            a == 0 -> true
            else -> false
        }
    }

    /**
     * Returns true when [url] is an unencrypted `http://` web page on a non-local public host.
     */
    fun isInsecureHttpPage(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (!trimmed.startsWith("http://", ignoreCase = true)) return false
        val host = extractNormalizedHost(trimmed) ?: return false
        return !isLocalOrPrivateHost(host)
    }

    /**
     * Rewrites an `http://` URL to `https://` while preserving host, path, query, fragment,
     * and non-default ports (dropping an explicit `:80` default HTTP port).
     */
    fun upgradeHttpToHttps(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true)) return trimmed
        val parsed = runCatching { URI(trimmed) }.getOrNull()
        if (parsed != null && !parsed.rawAuthority.isNullOrBlank()) {
            val port = parsed.port
            val rebuiltUri = runCatching {
                URI(
                    "https",
                    parsed.rawUserInfo,
                    parsed.host,
                    if (port == 80) -1 else port,
                    parsed.rawPath,
                    parsed.rawQuery,
                    parsed.rawFragment
                ).toASCIIString()
            }.getOrNull()
            if (!rebuiltUri.isNullOrBlank()) return rebuiltUri
        }
        return "https://" + trimmed.substring(7)
    }

    fun shouldUpgradeToHttps(
        rawUrl: String?,
        httpsFirstEnabled: Boolean,
        allowedHosts: Set<String> = emptySet()
    ): Boolean {
        if (!httpsFirstEnabled) return false
        val trimmed = rawUrl?.trim().orEmpty()
        if (!trimmed.startsWith("http://", ignoreCase = true)) return false
        val host = extractNormalizedHost(trimmed) ?: return false
        if (isLocalOrPrivateHost(host)) return false
        return host !in allowedHosts
    }

    /**
     * Evaluates whether a navigation should be upgraded to HTTPS, returning the upgraded
     * `https://` URL when applicable or `null` when it should proceed as-is.
     */
    fun resolveNavigationUpgrade(
        tabId: String,
        rawUrl: String?,
        httpsFirstEnabled: Boolean,
        isRedirect: Boolean,
        tracker: HttpsFirstSessionTracker = defaultTracker
    ): String? {
        val originalHttp = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!shouldUpgradeToHttps(originalHttp, httpsFirstEnabled, tracker.allowedHttpHostsSnapshot())) {
            return null
        }
        if (isRedirect && tracker.hasActiveUpgradeForHost(tabId, originalHttp)) {
            tracker.recordFailedUpgradeOffer(tabId, upgradeHttpToHttps(originalHttp), originalHttp)
            return null
        }
        val upgraded = upgradeHttpToHttps(originalHttp)
        tracker.recordUpgradeAttempt(tabId, upgraded, originalHttp)
        return upgraded
    }
}

class HttpsFirstSessionTracker(
    private val maxTrackedHosts: Int = HttpsFirstPolicy.MAX_TRACKED_HOSTS,
    private val maxTrackedUpgrades: Int = HttpsFirstPolicy.MAX_TRACKED_UPGRADES
) {
    private val lock = Any()
    private val allowedHosts = LinkedHashSet<String>()
    private val dismissedWarningHosts = LinkedHashSet<String>()
    private val pendingUpgradesByKey = LinkedHashMap<String, String>()
    private val pendingUpgradesByTabHost = LinkedHashMap<String, String>()

    private val _dismissedHostsFlow = MutableStateFlow<Set<String>>(emptySet())
    val dismissedWarningHostsFlow: StateFlow<Set<String>> = _dismissedHostsFlow.asStateFlow()

    private val _failedUpgradeOffers = MutableStateFlow<Map<String, HttpsUpgradeFallbackOffer>>(emptyMap())
    val failedUpgradeOffers: StateFlow<Map<String, HttpsUpgradeFallbackOffer>> = _failedUpgradeOffers.asStateFlow()

    fun allowedHttpHostsSnapshot(): Set<String> = synchronized(lock) { allowedHosts.toSet() }

    fun isHttpHostAllowed(urlOrHost: String?): Boolean {
        val host = HttpsFirstPolicy.extractNormalizedHost(urlOrHost) ?: return false
        return synchronized(lock) { host in allowedHosts }
    }

    fun allowHttpHost(urlOrHost: String) {
        val host = HttpsFirstPolicy.extractNormalizedHost(urlOrHost) ?: return
        synchronized(lock) {
            addBounded(allowedHosts, host, maxTrackedHosts)
        }
    }

    fun disallowHttpHost(urlOrHost: String) {
        val host = HttpsFirstPolicy.extractNormalizedHost(urlOrHost) ?: return
        synchronized(lock) {
            allowedHosts.remove(host)
            if (dismissedWarningHosts.remove(host)) {
                _dismissedHostsFlow.value = dismissedWarningHosts.toSet()
            }
        }
    }

    fun dismissWarningForHost(urlOrHost: String) {
        val host = HttpsFirstPolicy.extractNormalizedHost(urlOrHost) ?: return
        synchronized(lock) {
            addBounded(dismissedWarningHosts, host, maxTrackedHosts)
            _dismissedHostsFlow.value = dismissedWarningHosts.toSet()
        }
    }

    fun isWarningDismissedForHost(urlOrHost: String?): Boolean {
        val host = HttpsFirstPolicy.extractNormalizedHost(urlOrHost) ?: return false
        return synchronized(lock) { host in dismissedWarningHosts }
    }

    fun recordUpgradeAttempt(tabId: String, httpsUrl: String, originalHttpUrl: String) {
        val host = HttpsFirstPolicy.extractNormalizedHost(originalHttpUrl) ?: return
        synchronized(lock) {
            putBounded(pendingUpgradesByKey, upgradeKey(tabId, httpsUrl), originalHttpUrl, maxTrackedUpgrades)
            putBounded(pendingUpgradesByTabHost, hostKey(tabId, host), originalHttpUrl, maxTrackedUpgrades)
        }
    }

    fun hasActiveUpgradeForHost(tabId: String, url: String): Boolean {
        val host = HttpsFirstPolicy.extractNormalizedHost(url) ?: return false
        return synchronized(lock) { pendingUpgradesByTabHost.containsKey(hostKey(tabId, host)) }
    }

    fun consumeUpgradeFallback(tabId: String, failedUrl: String?): String? {
        if (failedUrl.isNullOrBlank()) return null
        val host = HttpsFirstPolicy.extractNormalizedHost(failedUrl) ?: return null
        return synchronized(lock) {
            val matched = pendingUpgradesByKey.remove(upgradeKey(tabId, failedUrl))
                ?: pendingUpgradesByTabHost.remove(hostKey(tabId, host))
            if (matched != null) {
                pendingUpgradesByTabHost.remove(hostKey(tabId, host))
            }
            matched
        }
    }

    fun recordFailedUpgradeOffer(tabId: String, failedHttpsUrl: String, originalHttpUrl: String) {
        synchronized(lock) {
            val next = _failedUpgradeOffers.value.toMutableMap()
            next[tabId] = HttpsUpgradeFallbackOffer(
                tabId = tabId,
                failedHttpsUrl = failedHttpsUrl,
                httpFallbackUrl = originalHttpUrl
            )
            _failedUpgradeOffers.value = next
        }
    }

    fun clearFailedUpgradeOffer(tabId: String) {
        synchronized(lock) {
            val current = _failedUpgradeOffers.value
            if (!current.containsKey(tabId)) return
            val next = current.toMutableMap()
            next.remove(tabId)
            _failedUpgradeOffers.value = next
        }
    }

    fun clearUpgradeStateForTab(tabId: String) {
        synchronized(lock) {
            val prefix = "$tabId|"
            pendingUpgradesByKey.keys.removeIf { it.startsWith(prefix) }
            pendingUpgradesByTabHost.keys.removeIf { it.startsWith(prefix) }
            val current = _failedUpgradeOffers.value
            if (current.containsKey(tabId)) {
                val next = current.toMutableMap()
                next.remove(tabId)
                _failedUpgradeOffers.value = next
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            allowedHosts.clear()
            dismissedWarningHosts.clear()
            pendingUpgradesByKey.clear()
            pendingUpgradesByTabHost.clear()
            _dismissedHostsFlow.value = emptySet()
            _failedUpgradeOffers.value = emptyMap()
        }
    }

    private fun upgradeKey(tabId: String, url: String): String = "$tabId|${url.trim()}"
    private fun hostKey(tabId: String, host: String): String = "$tabId|$host"

    private fun addBounded(set: LinkedHashSet<String>, value: String, maxSize: Int) {
        set.remove(value)
        set.add(value)
        while (set.size > maxSize) {
            val first = set.iterator().next()
            set.remove(first)
        }
    }

    private fun putBounded(map: LinkedHashMap<String, String>, key: String, value: String, maxSize: Int) {
        map.remove(key)
        map[key] = value
        while (map.size > maxSize) {
            val first = map.entries.iterator().next().key
            map.remove(first)
        }
    }
}
