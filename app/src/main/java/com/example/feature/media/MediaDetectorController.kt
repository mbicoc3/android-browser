package com.example.feature.media

import com.example.core.webengine.WebEngineSession
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaFilterMode
import com.example.feature.media.model.MediaTransferState
import com.example.feature.media.model.PageMediaSnapshot
import com.example.feature.media.model.SnapshotImageEntry
import com.example.feature.media.model.SnapshotVideoEntry
import com.example.feature.media.resolver.MediaUrlUpgrader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Ephemeral in-memory controller scoped to a single Media Detector sheet invocation.
 * Automatically clears detected URLs and cancels active scans/transfers on dismiss.
 */
class MediaDetectorController(
    private val feature: MediaDownloaderFeature,
    private val scope: CoroutineScope,
    private val onNotify: (String) -> Unit = {}
) {
    private val _detectionState = MutableStateFlow<MediaDetectionState>(MediaDetectionState.Idle)
    val detectionState: StateFlow<MediaDetectionState> = _detectionState.asStateFlow()

    private val _filterMode = MutableStateFlow(MediaFilterMode.ALL)
    val filterMode: StateFlow<MediaFilterMode> = _filterMode.asStateFlow()

    private val _transferStates = MutableStateFlow<Map<String, MediaTransferState>>(emptyMap())
    val transferStates: StateFlow<Map<String, MediaTransferState>> = _transferStates.asStateFlow()

    private val _batchQueueing = MutableStateFlow(false)
    val batchQueueing: StateFlow<Boolean> = _batchQueueing.asStateFlow()

    private var activeScanJob: Job? = null
    private val activeTransferJobs = mutableMapOf<String, Job>()

    fun startScan(
        pageUrl: String,
        pageTitle: String,
        isPrivateTab: Boolean,
        session: WebEngineSession?
    ) {
        activeScanJob?.cancel()
        _transferStates.value = emptyMap()
        _filterMode.value = MediaFilterMode.ALL

        MediaUrlUpgrader.isUnsupportedSite(pageUrl)?.let { reason ->
            _detectionState.value = MediaDetectionState.Unsupported(pageUrl, reason)
            return
        }

        val platform = MediaUrlUpgrader.detectPlatformLabel(pageUrl)
        _detectionState.value = MediaDetectionState.Scanning(pageUrl, platform)

        activeScanJob = scope.launch {
            try {
                val rawSnapshot = if (session != null) {
                    withTimeoutOrNull(4_500L) {
                        suspendCancellableCoroutine<String?> { cont ->
                            val cancel = session.detectPageMedia { payload ->
                                if (cont.isActive) cont.resume(payload)
                            }
                            cont.invokeOnCancellation { cancel() }
                        }
                    }
                } else null

                val snapshot = parseSnapshotJson(rawSnapshot, pageUrl, pageTitle)
                val result = feature.detectMedia(
                    pageUrl = pageUrl,
                    pageTitle = pageTitle,
                    snapshot = snapshot,
                    isPrivateTab = isPrivateTab,
                    userAgent = snapshot?.userAgent
                )
                _detectionState.value = result
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _detectionState.value = MediaDetectionState.Error(
                    pageUrl = pageUrl,
                    message = t.message?.takeIf { it.isNotBlank() } ?: "Unable to scan this page for media."
                )
            }
        }
    }

    fun selectFilter(mode: MediaFilterMode) {
        _filterMode.value = mode
    }

    fun selectQuality(itemId: String, optionId: String) {
        _detectionState.update { current ->
            if (current is MediaDetectionState.Ready) {
                current.copy(
                    items = current.items.map { item ->
                        if (item.id == itemId) item.copy(selectedOptionId = optionId) else item
                    }
                )
            } else current
        }
    }

    fun startDownload(item: DetectedMediaItem, isPrivateTab: Boolean) {
        activeTransferJobs[item.id]?.cancel()
        val job = scope.launch {
            val request = MediaDownloadRequest(
                item = item,
                option = item.selectedOption,
                isPrivateTab = isPrivateTab
            )
            val res = feature.downloadMedia(request) { event ->
                val uiState = when (event) {
                    is MediaTransferEvent.Preparing -> MediaTransferState.Preparing(event.status)
                    is MediaTransferEvent.Downloading -> MediaTransferState.Downloading(event.progress, event.status)
                    is MediaTransferEvent.Muxing -> MediaTransferState.Muxing(event.progress, event.status)
                    is MediaTransferEvent.Queued -> MediaTransferState.Queued(event.fileName)
                    is MediaTransferEvent.Failed -> MediaTransferState.Failed(event.message)
                }
                _transferStates.update { it + (item.id to uiState) }
            }
            res.onSuccess { fileName ->
                onNotify("Download queued: $fileName")
            }.onFailure { err ->
                if (!MediaDownloaderRegistry.isCancellation(err)) {
                    _transferStates.update {
                        it + (item.id to MediaTransferState.Failed(err.message ?: "Download failed"))
                    }
                }
            }
        }
        activeTransferJobs[item.id] = job
    }

    fun cancelDownload(itemId: String) {
        activeTransferJobs.remove(itemId)?.cancel()
        _transferStates.update { it + (itemId to MediaTransferState.Idle) }
    }

    fun downloadAllImages(isPrivateTab: Boolean) {
        val ready = _detectionState.value as? MediaDetectionState.Ready ?: return
        if (_batchQueueing.value) return
        _batchQueueing.value = true
        scope.launch {
            try {
                feature.downloadAllImages(ready.items, isPrivateTab)
                    .onSuccess { count ->
                        if (count > 0) onNotify("Queued $count images for download")
                    }
                    .onFailure { err ->
                        onNotify(err.message ?: "Could not queue images")
                    }
            } finally {
                _batchQueueing.value = false
            }
        }
    }

    fun clear() {
        activeScanJob?.cancel()
        activeScanJob = null
        activeTransferJobs.values.forEach { it.cancel() }
        activeTransferJobs.clear()
        _transferStates.value = emptyMap()
        _detectionState.value = MediaDetectionState.Idle
        _batchQueueing.value = false
    }

    companion object {
        fun parseSnapshotJson(
            rawJson: String?,
            fallbackUrl: String,
            fallbackTitle: String
        ): PageMediaSnapshot? {
            if (rawJson.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(rawJson)
                val images = buildList {
                    val arr = obj.optJSONArray("images")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val img = arr.optJSONObject(i) ?: continue
                            add(
                                SnapshotImageEntry(
                                    src = img.optString("src"),
                                    currentSrc = img.optString("currentSrc"),
                                    srcset = img.optString("srcset"),
                                    alt = img.optString("alt"),
                                    naturalWidth = img.optInt("naturalWidth", 0),
                                    naturalHeight = img.optInt("naturalHeight", 0)
                                )
                            )
                        }
                    }
                }
                val videos = buildList {
                    val arr = obj.optJSONArray("videos")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val vid = arr.optJSONObject(i) ?: continue
                            val srcArr = vid.optJSONArray("sources")
                            val sources = buildList {
                                if (srcArr != null) {
                                    for (j in 0 until srcArr.length()) {
                                        val s = srcArr.optString(j)
                                        if (s.isNotBlank()) add(s)
                                    }
                                }
                            }
                            add(
                                SnapshotVideoEntry(
                                    src = vid.optString("src"),
                                    poster = vid.optString("poster"),
                                    sources = sources,
                                    width = vid.optInt("width", 0),
                                    height = vid.optInt("height", 0)
                                )
                            )
                        }
                    }
                }
                val ogTags = linkedMapOf<String, String>()
                val ogObj = obj.optJSONObject("ogTags")
                if (ogObj != null) {
                    val keys = ogObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = ogObj.optString(k)
                        if (v.isNotBlank()) ogTags[k.lowercase()] = v
                    }
                }
                val resourceUrls = buildList {
                    val arr = obj.optJSONArray("resourceUrls")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val u = arr.optString(i)
                            if (u.isNotBlank()) add(u)
                        }
                    }
                }
                val embeddedHints = buildList {
                    val arr = obj.optJSONArray("embeddedHints")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val h = arr.optString(i)
                            if (h.isNotBlank()) add(h)
                        }
                    }
                }
                PageMediaSnapshot(
                    pageUrl = obj.optString("pageUrl").ifBlank { fallbackUrl },
                    title = obj.optString("title").ifBlank { fallbackTitle },
                    userAgent = obj.optString("userAgent"),
                    images = images,
                    videos = videos,
                    ogTags = ogTags,
                    resourceUrls = resourceUrls,
                    embeddedHints = embeddedHints
                )
            }.getOrNull()
        }
    }
}
