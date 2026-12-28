package com.example.feature.tabs.preview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.util.LruCache
import com.example.core.common.UrlUtils
import com.example.core.webengine.WebEngineSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private data class TabPreviewEntry(
    val bitmap: Bitmap,
    val url: String
)

/**
 * Memory-bounded, URL-verified thumbnail cache for Tab Card View previews.
 * Downscales captured frames off the main thread into RGB_565 bitmaps inside a capped
 * LruCache (max 12 MB), recycles temporary full-resolution source bitmaps safely, and pairs
 * each cached preview with its exact URL so navigation never shows stale screenshots.
 */
class TabPreviewStore(
    processingDispatcher: CoroutineDispatcher = Dispatchers.Default
) {

    private val processingScope = CoroutineScope(SupervisorJob() + processingDispatcher)
    private val commitLock = Any()
    private val nextToken = AtomicLong(0L)
    private val minValidToken = AtomicLong(0L)
    private val latestTokenByTab = ConcurrentHashMap<String, Long>()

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
            synchronized(commitLock) {
                latestTokenByTab[tabId] = nextToken.incrementAndGet()
                cache.remove(tabId)
                lastCapturedMs.remove(tabId)
                lastCapturedUrl.remove(tabId)
            }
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
            if (rawBitmap == null || rawBitmap.isRecycled || rawBitmap.width <= 0 || rawBitmap.height <= 0) {
                recycleSafely(rawBitmap)
                onCompleted?.invoke()
                return@captureVisualPreview
            }
            val latestUrl = session.currentUrl?.trim().orEmpty()
            if (latestUrl.isNotBlank() && !urlsMatch(latestUrl, currentUrl)) {
                recycleSafely(rawBitmap)
                onCompleted?.invoke()
                return@captureVisualPreview
            }
            val captureToken = synchronized(commitLock) {
                nextToken.incrementAndGet().also { latestTokenByTab[tabId] = it }
            }
            processingScope.launch {
                val previewBitmap = try {
                    scaleToPreviewBitmap(rawBitmap)
                } finally {
                    recycleSafely(rawBitmap)
                }
                if (previewBitmap == null) {
                    onCompleted?.invoke()
                    return@launch
                }
                val committed = commitPreviewIfCurrent(
                    tabId = tabId,
                    pageUrl = currentUrl,
                    previewBitmap = previewBitmap,
                    capturedAtMs = now,
                    captureToken = captureToken,
                    sessionUrlCheck = { session.currentUrl?.trim().orEmpty() }
                )
                if (!committed) {
                    recycleSafely(previewBitmap)
                }
                onCompleted?.invoke()
            }
        }
    }

    internal fun storeScaledBitmap(
        tabId: String,
        pageUrl: String,
        sourceBitmap: Bitmap,
        capturedAtMs: Long = System.currentTimeMillis(),
        recycleSource: Boolean = false
    ) {
        val previewBitmap = try {
            scaleToPreviewBitmap(sourceBitmap)
        } finally {
            if (recycleSource) recycleSafely(sourceBitmap)
        } ?: return

        val captureToken = synchronized(commitLock) {
            nextToken.incrementAndGet().also { latestTokenByTab[tabId] = it }
        }
        val committed = commitPreviewIfCurrent(
            tabId = tabId,
            pageUrl = pageUrl,
            previewBitmap = previewBitmap,
            capturedAtMs = capturedAtMs,
            captureToken = captureToken
        )
        if (!committed) {
            recycleSafely(previewBitmap)
        }
    }

    private fun commitPreviewIfCurrent(
        tabId: String,
        pageUrl: String,
        previewBitmap: Bitmap,
        capturedAtMs: Long,
        captureToken: Long,
        sessionUrlCheck: (() -> String)? = null
    ): Boolean {
        val latestUrl = sessionUrlCheck?.invoke()
        if (!latestUrl.isNullOrBlank() && !urlsMatch(latestUrl, pageUrl)) {
            return false
        }
        return synchronized(commitLock) {
            if (captureToken <= minValidToken.get() || latestTokenByTab[tabId] != captureToken) {
                return@synchronized false
            }
            cache.put(tabId, TabPreviewEntry(bitmap = previewBitmap, url = pageUrl))
            lastCapturedMs[tabId] = capturedAtMs
            lastCapturedUrl[tabId] = pageUrl
            bumpRevision(tabId)
            true
        }
    }

    private fun scaleToPreviewBitmap(sourceBitmap: Bitmap): Bitmap? {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) return null
        val targetWidth = minOf(MAX_PREVIEW_WIDTH_PX, sourceBitmap.width).coerceAtLeast(1)
        val scale = targetWidth.toFloat() / sourceBitmap.width.toFloat()
        val scaledHeightFromSource = (sourceBitmap.height * scale).roundToInt()
        val aspectHeight = (targetWidth * PREVIEW_ASPECT_HEIGHT_OVER_WIDTH).roundToInt()
        val targetHeight = minOf(scaledHeightFromSource.coerceAtLeast(140), aspectHeight)
            .coerceIn(140, MAX_PREVIEW_HEIGHT_PX)

        var softwareCopy: Bitmap? = null
        return try {
            val drawSource = if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                sourceBitmap.config == Bitmap.Config.HARDWARE
            ) {
                sourceBitmap.copy(Bitmap.Config.ARGB_8888, false).also { softwareCopy = it }
            } else {
                sourceBitmap
            }
            if (drawSource == null || drawSource.isRecycled) return null
            val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            canvas.drawBitmap(drawSource, 0f, 0f, null)
            bmp
        } catch (_: Throwable) {
            null
        } finally {
            if (softwareCopy != null && softwareCopy !== sourceBitmap) {
                recycleSafely(softwareCopy)
            }
        }
    }

    fun remove(tabId: String) {
        val hadEntry = synchronized(commitLock) {
            latestTokenByTab.remove(tabId)
            cache.remove(tabId) != null ||
                lastCapturedMs.remove(tabId) != null ||
                lastCapturedUrl.remove(tabId) != null
        }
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
        synchronized(commitLock) {
            minValidToken.set(nextToken.incrementAndGet())
            latestTokenByTab.clear()
            cache.evictAll()
            lastCapturedMs.clear()
            lastCapturedUrl.clear()
        }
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

    private fun recycleSafely(bitmap: Bitmap?) {
        if (bitmap == null) return
        runCatching {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    companion object {
        private const val MAX_PREVIEW_WIDTH_PX = 340
        private const val MAX_PREVIEW_HEIGHT_PX = 420
        private const val PREVIEW_ASPECT_HEIGHT_OVER_WIDTH = 1.18f
    }
}
