package com.example.feature.extensions.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoRuntimeManager
import com.example.core.webengine.GeckoSessionDelegates
import com.example.feature.downloads.repository.DownloadRepository
import com.example.feature.history.repository.HistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebResponse

/**
 * Firefox-parity WebExtension `browser.downloads` and `browser.browsingData` delegates bridging
 * GeckoView extension API calls to Orbit's real [DownloadRepository] and [HistoryRepository].
 */
internal object ExtensionBrowsingDataAndDownloadHelper {

    fun buildDownloadDelegate(
        onEnqueueDownload: (EngineDownloadRequest) -> GeckoResult<Long>
    ): WebExtension.DownloadDelegate = object : WebExtension.DownloadDelegate {
        override fun onDownload(
            source: WebExtension,
            downloadRequest: WebExtension.DownloadRequest
        ): GeckoResult<WebExtension.DownloadInitData> {
            val webReq = downloadRequest.request
            val uri = webReq.uri.trim()
            if (uri.isEmpty()) {
                return GeckoResult.fromException(IllegalArgumentException("Empty extension download URL"))
            }
            val headers = webReq.headers
            val referer = GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "Referer")
            val userAgent = GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "User-Agent")
            val mimeType = GeckoSessionDelegates.extractHeaderCaseInsensitive(headers, "Content-Type")
                ?.substringBefore(';')?.trim()
            val engineRequest = EngineDownloadRequest(
                url = uri,
                contentDisposition = null,
                mimeType = mimeType,
                suggestedFileName = downloadRequest.filename?.takeIf { it.isNotBlank() },
                contentLength = -1L,
                refererUrl = referer,
                userAgent = userAgent
            )
            val result = GeckoResult<WebExtension.DownloadInitData>()
            val controller = GeckoRuntimeManager.webExtensionControllerOrNull()
            if (controller == null) {
                result.completeExceptionally(IllegalStateException("Web engine unavailable"))
                return result
            }
            val mainHandler = Handler(Looper.getMainLooper())
            onEnqueueDownload(engineRequest).accept(
                { downloadId ->
                    val safeId = (downloadId ?: 0L).coerceAtLeast(1L).toInt()
                    mainHandler.post {
                        runCatching {
                            val gvDownload = controller.createDownload(safeId)
                            val startMs = System.currentTimeMillis()
                            val info = object : WebExtension.Download.Info {
                                override fun filename(): String = engineRequest.suggestedFileName.orEmpty()
                                override fun mime(): String = engineRequest.mimeType ?: "application/octet-stream"
                                override fun referrer(): String = engineRequest.refererUrl.orEmpty()
                                override fun startTime(): Long = startMs
                                override fun state(): Int = WebExtension.Download.STATE_IN_PROGRESS
                            }
                            WebExtension.DownloadInitData(gvDownload, info)
                        }.onSuccess { initData ->
                            result.complete(initData)
                        }.onFailure { err ->
                            result.completeExceptionally(err)
                        }
                    }
                },
                { err ->
                    result.completeExceptionally(err ?: RuntimeException("Download failed"))
                }
            )
            return result
        }
    }

    fun buildBrowsingDataDelegate(
        scope: CoroutineScope,
        historyRepositoryProvider: () -> HistoryRepository?,
        downloadRepositoryProvider: () -> DownloadRepository?
    ): WebExtension.BrowsingDataDelegate = object : WebExtension.BrowsingDataDelegate {
        override fun onGetSettings(): GeckoResult<WebExtension.BrowsingDataDelegate.Settings> {
            val supportedTypes =
                WebExtension.BrowsingDataDelegate.Type.CACHE or
                    WebExtension.BrowsingDataDelegate.Type.COOKIES or
                    WebExtension.BrowsingDataDelegate.Type.LOCAL_STORAGE or
                    WebExtension.BrowsingDataDelegate.Type.HISTORY or
                    WebExtension.BrowsingDataDelegate.Type.DOWNLOADS
            return GeckoResult.fromValue(
                WebExtension.BrowsingDataDelegate.Settings(
                    /* sinceUnixTimestamp = */ 0,
                    /* toggleableTypes = */ supportedTypes,
                    /* selectedTypes = */ supportedTypes
                )
            )
        }

        override fun onClearHistory(sinceUnixTimestamp: Long): GeckoResult<Void> {
            val repo = historyRepositoryProvider() ?: return GeckoResult.fromValue(null)
            val result = GeckoResult<Void>()
            scope.launch {
                runCatching { repo.clearAll() }
                    .onSuccess { result.complete(null) }
                    .onFailure { result.completeExceptionally(it) }
            }
            return result
        }

        override fun onClearDownloads(sinceUnixTimestamp: Long): GeckoResult<Void> {
            val repo = downloadRepositoryProvider() ?: return GeckoResult.fromValue(null)
            val result = GeckoResult<Void>()
            scope.launch {
                runCatching { repo.clearFinished() }
                    .onSuccess { result.complete(null) }
                    .onFailure { result.completeExceptionally(it) }
            }
            return result
        }
    }

    fun handlePopupExternalResponse(
        appContext: Context,
        response: WebResponse,
        refererUrl: String?,
        executeIo: (() -> Unit) -> Unit,
        onInstallExtension: (String) -> Unit,
        onDownloadRequest: (EngineDownloadRequest) -> Unit
    ) {
        GeckoSessionDelegates.handleExternalResponse(
            appContext = appContext,
            response = response,
            refererUrl = refererUrl,
            executeIo = executeIo,
            onInstallExtension = onInstallExtension,
            onDownloadRequest = onDownloadRequest
        )
    }

    fun attachPopupPermissionDelegate(
        popupSession: GeckoSession,
        appContext: Context,
        extensionId: String,
        urlProvider: () -> String,
        chromeHandlersProvider: () -> com.example.core.webengine.EngineChromeUiHandlers?
    ) {
        popupSession.permissionDelegate =
            com.example.core.webengine.GeckoSessionRuntimeSupport.buildPermissionDelegate(
                appContext = appContext,
                isIncognito = false,
                preferencesProvider = { com.example.core.datastore.BrowserPreferences() },
                tabId = "ext_popup_$extensionId",
                currentUrlProvider = urlProvider,
                chromeHandlersProvider = chromeHandlersProvider
            )
    }

    fun runEnqueueDownloadOnScope(
        scope: CoroutineScope,
        mainHandler: Handler,
        request: EngineDownloadRequest,
        downloadRepository: DownloadRepository
    ): GeckoResult<Long> {
        val result = GeckoResult<Long>()
        scope.launch {
            runCatching {
                downloadRepository.enqueueDownload(
                    url = request.url,
                    suggestedFileName = request.suggestedFileName,
                    mimeType = request.mimeType,
                    stagedFilePath = request.stagedFilePath,
                    userAgent = request.userAgent,
                    refererUrl = request.refererUrl
                )
            }.onSuccess { id ->
                mainHandler.post { result.complete(id) }
            }.onFailure { err ->
                mainHandler.post { result.completeExceptionally(err) }
            }
        }
        return result
    }
}
