package com.example.feature.browser.webview

import android.content.ComponentCallbacks2
import android.os.Bundle
import android.os.Parcel
import android.util.LruCache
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
    private val bundleCache = object : LruCache<String, Bundle>(maxBundleKb.coerceAtLeast(512)) {
        override fun sizeOf(key: String, value: Bundle): Int = measureBundleKb(value)
    }
    private val bundleKeys: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val justRestoredTabIds: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    fun saveBundle(tabId: String, bundle: Bundle) {
        if (bundle.isEmpty) return
        bundleCache.put(tabId, bundle)
        bundleKeys.add(tabId)
    }

    fun consumeBundle(tabId: String): Bundle? {
        bundleKeys.remove(tabId)
        return bundleCache.remove(tabId)
    }

    fun hasSavedBundle(tabId: String): Boolean = bundleCache.get(tabId) != null

    fun markJustRestored(tabId: String) {
        justRestoredTabIds.add(tabId)
    }

    fun consumeJustRestored(tabId: String): Boolean = justRestoredTabIds.remove(tabId)

    fun remove(tabId: String) {
        bundleCache.remove(tabId)
        bundleKeys.remove(tabId)
        justRestoredTabIds.remove(tabId)
    }

    fun trimHalf() {
        bundleCache.trimToSize(bundleCache.maxSize() / 2)
        pruneMissingKeys()
    }

    fun clear() {
        bundleCache.evictAll()
        bundleKeys.clear()
        justRestoredTabIds.clear()
    }

    fun savedCount(): Int {
        pruneMissingKeys()
        return bundleKeys.size
    }

    fun approximateSizeKb(): Int = bundleCache.size()

    private fun pruneMissingKeys() {
        val iterator = bundleKeys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (bundleCache.get(key) == null) {
                iterator.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_BUNDLE_CACHE_KB = 8 * 1024
        const val UNSAVED_POOL_SOFT_CAP = 14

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
