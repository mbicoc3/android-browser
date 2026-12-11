package com.example.feature.tabs.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import com.example.core.common.UrlUtils
import com.example.core.webengine.WebEngineSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private data class TabPreviewEntry(
    val bitmap: Bitmap,
    val url: String
)

/**
 * Memory-bounded, URL-verified thumbnail cache for Tab Card View previews.
 * Uses downscaled RGB_565 bitmaps inside a capped LruCache (max 12 MB) and pairs
 * each bitmap with the exact URL it was captured from so URL changes never show
 * stale screenshots from a previous page.
 */
class TabPreviewStore {

    private val maxCacheKb = minOf(
        12 * 1024,
        (Runtime.getRuntime().maxMemory() / 1024L / 16L).toInt().coerceAtLeast(2 * 1024)
    )

    private val cache = object : LruCache<String, TabPreviewEntry>(maxCacheKb) {
        override fun sizeOf(key: String, value: TabPreviewEntry): Int {
            return (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val lastCapturedMs = ConcurrentHashMap<String, Long>()
    private val lastCapturedUrl = ConcurrentHashMap<String, String>()

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _tabVersions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val tabVersions: StateFlow<Map<String, Long>> = _tabVersions.asStateFlow()

    fun getPreview(tabId: String, expectedUrl: String? = null): Bitmap? {
        val entry = cache.get(tabId) ?: return null
        if (!expectedUrl.isNullOrBlank()) {
            if (UrlUtils.isStartPage(expectedUrl)) return null
            if (!urlsMatch(entry.url, expectedUrl)) return null
        }
        return entry.bitmap
    }

    fun invalidateIfUrlChanged(tabId: String, newUrl: String) {
        if (UrlUtils.isStartPage(newUrl)) {
            remove(tabId)
            return
        }
        val cachedUrl = cache.get(tabId)?.url ?: lastCapturedUrl[tabId] ?: return
        if (!urlsMatch(cachedUrl, newUrl)) {
            cache.remove(tabId)
            lastCapturedMs.remove(tabId)
            lastCapturedUrl.remove(tabId)
            bumpRevision(tabId)
        }
    }

    fun captureFromSession(
        tabId: String,
        session: WebEngineSession,
        force: Boolean = false,
        minIntervalMs: Long = 1000L,
        expectedUrl: String? = null,
        onCompleted: (() -> Unit)? = null
    ) {
        val currentUrl = session.currentUrl?.trim().orEmpty()
        if (currentUrl.isBlank() || UrlUtils.isStartPage(currentUrl)) return
        if (!expectedUrl.isNullOrBlank() &&
            !UrlUtils.isStartPage(expectedUrl) &&
            !urlsMatch(currentUrl, expectedUrl)
        ) {
            return
        }

        val now = System.currentTimeMillis()
        val prev = lastCapturedMs[tabId] ?: 0L
        val urlChanged = !urlsMatch(lastCapturedUrl[tabId], currentUrl)
        if (!force && !urlChanged && (now - prev) < minIntervalMs) return

        session.captureVisualPreview { rawBitmap ->
            if (rawBitmap == null || rawBitmap.width <= 0 || rawBitmap.height <= 0) {
                onCompleted?.invoke()
                return@captureVisualPreview
            }
            val latestUrl = session.currentUrl?.trim().orEmpty()
            if (latestUrl.isNotBlank() && !urlsMatch(latestUrl, currentUrl)) {
                onCompleted?.invoke()
                return@captureVisualPreview
            }
            storeScaledBitmap(
                tabId = tabId,
                pageUrl = currentUrl,
                sourceBitmap = rawBitmap,
                capturedAtMs = now
            )
            onCompleted?.invoke()
        }
    }

    internal fun storeScaledBitmap(
        tabId: String,
        pageUrl: String,
        sourceBitmap: Bitmap,
        capturedAtMs: Long = System.currentTimeMillis()
    ) {
        val targetWidth = minOf(MAX_PREVIEW_WIDTH_PX, sourceBitmap.width).coerceAtLeast(1)
        val scale = targetWidth.toFloat() / sourceBitmap.width.toFloat()
        val scaledHeightFromSource = (sourceBitmap.height * scale).roundToInt()
        val aspectHeight = (targetWidth * PREVIEW_ASPECT_HEIGHT_OVER_WIDTH).roundToInt()
        val targetHeight = minOf(scaledHeightFromSource.coerceAtLeast(140), aspectHeight)
            .coerceIn(140, MAX_PREVIEW_HEIGHT_PX)

        val previewBitmap = runCatching {
            val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            canvas.drawBitmap(sourceBitmap, 0f, 0f, null)
            bmp
        }.getOrNull() ?: return

        cache.put(tabId, TabPreviewEntry(bitmap = previewBitmap, url = pageUrl))
        lastCapturedMs[tabId] = capturedAtMs
        lastCapturedUrl[tabId] = pageUrl
        bumpRevision(tabId)
    }

    fun remove(tabId: String) {
        val hadEntry = cache.remove(tabId) != null ||
            lastCapturedMs.remove(tabId) != null ||
            lastCapturedUrl.remove(tabId) != null
        if (hadEntry) {
            bumpRevision(tabId, removed = true)
        }
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            clear()
        } else {
            cache.trimToSize(maxCacheKb / 2)
            _revision.update { it + 1L }
        }
    }

    fun approximateSizeKb(): Int = cache.size()

    fun clear() {
        cache.evictAll()
        lastCapturedMs.clear()
        lastCapturedUrl.clear()
        _tabVersions.value = emptyMap()
        _revision.update { it + 1L }
    }

    private fun bumpRevision(tabId: String, removed: Boolean = false) {
        val nextRev = _revision.updateAndGet { it + 1L }
        _tabVersions.update { currentMap ->
            if (removed) {
                currentMap - tabId
            } else {
                currentMap + (tabId to nextRev)
            }
        }
    }

    private fun urlsMatch(first: String?, second: String?): Boolean {
        if (first.isNullOrBlank() || second.isNullOrBlank()) return false
        return first.trim() == second.trim()
    }

    companion object {
        private const val MAX_PREVIEW_WIDTH_PX = 340
        private const val MAX_PREVIEW_HEIGHT_PX = 420
        private const val PREVIEW_ASPECT_HEIGHT_OVER_WIDTH = 1.18f
    }
}
