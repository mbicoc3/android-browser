package com.example.feature.browser.webview

import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Parcel
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.BrowserTabModel
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

data class PoolMemoryStats(
    val liveWebViewCount: Int = 0,
    val savedStateCount: Int = 0,
    val savedStateApproxKb: Int = 0,
    val previewCacheKb: Int = 0,
    val totalHibernatedCount: Int = 0
)

/**
 * Memory-bounded in-RAM hibernation bundle store & pure eviction policy selector.
 * Bundles stay strictly volatile in RAM (zero disk writes, preserving Incognito isolation)
 * so sleeping tabs wake instantaneously with their full back/forward stack and scroll offset.
 */
class WebTabHibernationStore(
    maxBundleKb: Int = DEFAULT_MAX_BUNDLE_CACHE_KB
) {
    private data class CachedBundle(
        val bundle: Bundle,
        val sizeKb: Int
    )

    private val maxCacheKb = maxBundleKb.coerceAtLeast(512)
    private val cacheLock = Any()
    private val bundleEntries = LinkedHashMap<String, CachedBundle>(16, 0.75f, true)
    private var totalSizeKb = 0
    private val justRestoredTabIds: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    fun saveBundle(tabId: String, bundle: Bundle) {
        if (bundle.isEmpty) return
        val sizeKb = measureBundleKb(bundle)
        synchronized(cacheLock) {
            val previous = bundleEntries.remove(tabId)
            if (previous != null) {
                totalSizeKb = (totalSizeKb - previous.sizeKb).coerceAtLeast(0)
            }
            if (sizeKb > maxCacheKb) return
            bundleEntries[tabId] = CachedBundle(bundle = bundle, sizeKb = sizeKb)
            totalSizeKb += sizeKb
            trimToSizeLocked(maxCacheKb)
        }
    }

    fun consumeBundle(tabId: String): Bundle? = synchronized(cacheLock) {
        val removed = bundleEntries.remove(tabId) ?: return@synchronized null
        totalSizeKb = (totalSizeKb - removed.sizeKb).coerceAtLeast(0)
        removed.bundle
    }

    fun hasSavedBundle(tabId: String): Boolean = synchronized(cacheLock) {
        bundleEntries.containsKey(tabId)
    }

    fun markJustRestored(tabId: String) {
        justRestoredTabIds.add(tabId)
    }

    fun consumeJustRestored(tabId: String): Boolean = justRestoredTabIds.remove(tabId)

    fun remove(tabId: String) {
        synchronized(cacheLock) {
            val removed = bundleEntries.remove(tabId)
            if (removed != null) {
                totalSizeKb = (totalSizeKb - removed.sizeKb).coerceAtLeast(0)
            }
        }
        justRestoredTabIds.remove(tabId)
    }

    fun trimHalf() {
        synchronized(cacheLock) {
            trimToSizeLocked(maxCacheKb / 2)
        }
    }

    fun clear() {
        synchronized(cacheLock) {
            bundleEntries.clear()
            totalSizeKb = 0
        }
        justRestoredTabIds.clear()
    }

    fun savedCount(): Int = synchronized(cacheLock) { bundleEntries.size }

    fun approximateSizeKb(): Int = synchronized(cacheLock) { totalSizeKb }

    private fun trimToSizeLocked(targetKb: Int) {
        val iterator = bundleEntries.entries.iterator()
        while (totalSizeKb > targetKb && iterator.hasNext()) {
            val oldest = iterator.next()
            totalSizeKb = (totalSizeKb - oldest.value.sizeKb).coerceAtLeast(0)
            iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_BUNDLE_CACHE_KB = 8 * 1024
        const val UNSAVED_POOL_SOFT_CAP = 10

        fun measureBundleKb(bundle: Bundle): Int {
            if (bundle.isEmpty) return 1
            val parcel = Parcel.obtain()
            return try {
                parcel.writeBundle(bundle)
                (parcel.dataSize() / 1024).coerceAtLeast(1)
            } catch (_: Throwable) {
                16
            } finally {
                parcel.recycle()
            }
        }

        /**
         * Selects live background tabs to hibernate based on LRU order, idle timeout, and max live cap.
         * Never selects [activeTabId] or tabs currently loading.
         */
        fun selectPoolEvictionCandidates(
            liveOrderOldestFirst: List<String>,
            tabsById: Map<String, BrowserTabModel>,
            activeTabId: String?,
            preferences: BrowserPreferences,
            nowMs: Long = System.currentTimeMillis(),
            protectedTabIds: Set<String> = emptySet()
        ): List<String> {
            val candidates = linkedSetOf<String>()
            val eligiblePool = liveOrderOldestFirst.filter { tabId ->
                if (tabId == activeTabId || tabId in protectedTabIds) return@filter false
                val tab = tabsById[tabId]
                tab == null || (!tab.isLoading && !UrlUtils.isStartPage(tab.url))
            }

            if (preferences.ramSaverEnabled) {
                val timeoutMs = preferences.ramSaverLevel.autoSleepTimeoutMs
                eligiblePool.forEach { tabId ->
                    val tab = tabsById[tabId]
                    if (tab != null && (nowMs - tab.lastActiveAt) >= timeoutMs) {
                        candidates.add(tabId)
                    }
                }
            }

            val maxLiveTabs = if (preferences.ramSaverEnabled) {
                preferences.ramSaverLevel.maxLiveTabs
            } else {
                UNSAVED_POOL_SOFT_CAP
            }

            var remainingLive = liveOrderOldestFirst.size - candidates.size
            if (remainingLive > maxLiveTabs) {
                for (tabId in eligiblePool) {
                    if (remainingLive <= maxLiveTabs) break
                    if (candidates.add(tabId)) {
                        remainingLive--
                    }
                }
            }
            return candidates.toList()
        }

        @Suppress("DEPRECATION")
        fun shouldHibernateBackgroundOnTrim(level: Int): Boolean =
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

        @Suppress("DEPRECATION")
        fun shouldAggressivelyTrimPreviews(level: Int): Boolean =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
    }
}
