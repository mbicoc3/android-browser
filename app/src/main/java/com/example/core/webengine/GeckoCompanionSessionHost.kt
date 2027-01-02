package com.example.core.webengine

import android.os.Handler
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.webview.MobileWebCompatHelper
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/**
 * Owns per-session native messaging port and message dispatch for the built-in
 * Orbit Companion WebExtension, keeping [GeckoWebEngineSession] concise (< 550 lines).
 */
internal class GeckoCompanionSessionHost(
    private val tabId: String,
    private val isIncognito: Boolean,
    private val mainHandler: Handler,
    private val preferencesProvider: () -> BrowserPreferences,
    private val contentBlocker: ContentBlockerEngine,
    private val callbacks: EngineSessionCallbacks,
    private val passwordCoordinator: BrowserPasswordCoordinator?,
    private val blobStaging: GeckoBlobStagingHelper,
    private val urlProvider: () -> String?,
    private val externalSystemAutofillProvider: () -> Boolean = { false },
    private val onDownloadRequested: (EngineDownloadRequest) -> Unit
) {

    @Volatile private var companionPort: WebExtension.Port? = null
    @Volatile private var released = false
    private val pendingPortMessages = mutableListOf<JSONObject>()
    private val pendingSiteDataRequestIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingMediaDetectRequestIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pendingReaderExtractRequestIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val portLock = Any()

    fun installOn(runtime: GeckoRuntime, geckoSession: GeckoSession) {
        if (released) return
        OrbitCompanionBridge.ensureInstalled(runtime) { ext ->
            if (released) return@ensureInstalled
            geckoSession.webExtensionController.setMessageDelegate(
                ext,
                object : WebExtension.MessageDelegate {
                    override fun onConnect(port: WebExtension.Port) {
                        val queuedToFlush: List<JSONObject>
                        synchronized(portLock) {
                            if (released) {
                                runCatching { port.disconnect() }
                                return
                            }
                            companionPort = port
                            port.setDelegate(portDelegate)
                            pendingPortMessages.removeAll { it.optString("type") == "session_config" }
                            queuedToFlush = pendingPortMessages.toList()
                            pendingPortMessages.clear()
                        }
                        pushSessionConfig(urlProvider())
                        queuedToFlush.forEach { queued -> runCatching { port.postMessage(queued) } }
                    }
                },
                OrbitCompanionBridge.NATIVE_APP_NAME
            )
        }
    }

    fun send(msg: JSONObject) {
        if (released) return
        synchronized(portLock) {
            if (released) return
            val port = companionPort
            if (port != null) {
                runCatching { port.postMessage(msg) }
            } else {
                if (msg.optString("type") == "session_config") {
                    pendingPortMessages.removeAll { it.optString("type") == "session_config" }
                } else if (pendingPortMessages.size >= 16) {
                    pendingPortMessages.removeAt(0)
                }
                pendingPortMessages.add(msg)
            }
        }
    }

    fun sendSiteDataRequest(
        action: String,
        keyOrName: String?,
        unregisterServiceWorker: Boolean,
        onResult: (String?) -> Unit
    ) {
        if (released) {
            onResult(null)
            return
        }
        lateinit var reqId: String
        reqId = OrbitCompanionBridge.registerSiteDataCallback { payload ->
            pendingSiteDataRequestIds.remove(reqId)
            onResult(payload)
        }
        pendingSiteDataRequestIds.add(reqId)
        val msg = if (action == "INSPECT") {
            OrbitCompanionBridge.encodeSiteDataInspect(reqId)
        } else {
            OrbitCompanionBridge.encodeSiteDataClear(reqId, action, keyOrName, unregisterServiceWorker)
        }
        send(msg)
    }

    fun sendMediaDetectRequest(onResult: (String?) -> Unit): () -> Unit {
        if (released) {
            onResult(null)
            return {}
        }
        lateinit var reqId: String
        reqId = OrbitCompanionBridge.registerMediaDetectCallback { payload ->
            pendingMediaDetectRequestIds.remove(reqId)
            onResult(payload)
        }
        pendingMediaDetectRequestIds.add(reqId)
        send(OrbitCompanionBridge.encodeDetectMedia(reqId))
        return {
            if (pendingMediaDetectRequestIds.remove(reqId)) {
                OrbitCompanionBridge.cancelMediaDetectRequest(reqId)
            }
        }
    }

    fun sendReaderExtractRequest(onResult: (String?) -> Unit): () -> Unit {
        if (released) {
            onResult(null)
            return {}
        }
        lateinit var reqId: String
        reqId = OrbitCompanionBridge.registerReaderExtractCallback { payload ->
            pendingReaderExtractRequestIds.remove(reqId)
            onResult(payload)
        }
        pendingReaderExtractRequestIds.add(reqId)
        send(OrbitCompanionBridge.encodeExtractReader(reqId))
        return {
            if (pendingReaderExtractRequestIds.remove(reqId)) {
                OrbitCompanionBridge.cancelReaderExtractRequest(reqId)
            }
        }
    }

    fun pushSessionConfig(url: String?) {
        val prefs = preferencesProvider()
        val host = UrlUtils.extractHost(url).lowercase().takeIf { it.isNotBlank() }
        val css = if (prefs.blockTrackers && prefs.cosmeticFilteringEnabled && !UrlUtils.isStartPage(url)) {
            contentBlocker.cosmeticCssForHost(host)
        } else null
        val compatCss = if (prefs.keepMobileSitesInBrowser) {
            MobileWebCompatHelper.buildMobileCompatCss(host)
        } else null
        send(
            OrbitCompanionBridge.encodeSessionConfig(
                isIncognito = isIncognito,
                javaScriptEnabled = prefs.javaScriptEnabled,
                keepMobileSitesInBrowser = prefs.keepMobileSitesInBrowser,
                cosmeticCss = css,
                mobileCompatCss = compatCss
            )
        )
    }

    fun release() {
        released = true
        val portToClose: WebExtension.Port?
        synchronized(portLock) {
            pendingPortMessages.clear()
            portToClose = companionPort
            companionPort = null
        }
        runCatching {
            portToClose?.setDelegate(null)
            portToClose?.disconnect()
        }
        val staleIds = pendingSiteDataRequestIds.toList()
        pendingSiteDataRequestIds.clear()
        staleIds.forEach { OrbitCompanionBridge.cancelSiteDataRequest(it) }
        val staleMediaIds = pendingMediaDetectRequestIds.toList()
        pendingMediaDetectRequestIds.clear()
        staleMediaIds.forEach { OrbitCompanionBridge.cancelMediaDetectRequest(it) }
        val staleReaderIds = pendingReaderExtractRequestIds.toList()
        pendingReaderExtractRequestIds.clear()
        staleReaderIds.forEach { OrbitCompanionBridge.cancelReaderExtractRequest(it) }
    }

    private val portDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            val json = message as? JSONObject ?: return
            when (json.optString("type")) {
                "content_ready" -> pushSessionConfig(json.optString("pageUrl"))
                "pwd_focus" -> OrbitCompanionBridge.parsePasswordFocus(json)?.let {
                    val prefs = preferencesProvider()
                    GeckoSessionDelegates.notifyPasswordCoordinatorFocus(
                        coordinator = passwordCoordinator,
                        tabId = tabId,
                        isIncognito = isIncognito,
                        parsed = it,
                        systemAutofillEnabled = prefs.systemAutofillEnabled,
                        autofillMode = prefs.browserAutofillMode,
                        externalSystemAutofillActive = externalSystemAutofillProvider()
                    )
                }
                "pwd_user" -> if (!isIncognito) {
                    val pageUrl = json.optString("pageUrl").trim()
                    val username = json.optString("username").trim()
                    if (pageUrl.isNotBlank() && username.isNotBlank()) {
                        passwordCoordinator?.onUsernameEntered(tabId, pageUrl, username, isIncognito = false)
                    }
                }
                "pwd_submit" -> if (!isIncognito) {
                    OrbitCompanionBridge.parsePasswordSubmit(json)?.let {
                        val prefs = preferencesProvider()
                        passwordCoordinator?.onCredentialFormSubmitted(
                            tabId = tabId,
                            pageUrl = it.pageUrl,
                            formType = it.formType,
                            username = it.username,
                            password = it.password,
                            isIncognito = false,
                            systemAutofillEnabled = prefs.systemAutofillEnabled,
                            autofillMode = prefs.browserAutofillMode
                        )
                    }
                }
                "direct_image" -> {
                    val parsed = OrbitCompanionBridge.parseDirectImageMessage(json)
                    mainHandler.post { callbacks.onDirectImageDetected(tabId, parsed) }
                }
                "favicons" -> {
                    val (pageUrl, urls) = OrbitCompanionBridge.parseFaviconUrls(json)
                    if (pageUrl.isNotBlank() && urls.isNotEmpty()) {
                        mainHandler.post { callbacks.onPageFaviconUrls(tabId, pageUrl, urls) }
                    }
                }
                "site_data_result" -> {
                    val reqId = json.optString("requestId")
                    if (reqId.isNotBlank()) {
                        OrbitCompanionBridge.completeSiteDataRequest(reqId, json.optString("payload", "{}"))
                    }
                }
                "media_detected" -> {
                    val reqId = json.optString("requestId")
                    if (reqId.isNotBlank()) {
                        OrbitCompanionBridge.completeMediaDetectRequest(reqId, json.optString("payload", ""))
                    }
                }
                "reader_extracted" -> {
                    val reqId = json.optString("requestId")
                    if (reqId.isNotBlank()) {
                        OrbitCompanionBridge.completeReaderExtractRequest(reqId, json.optString("payload", ""))
                    }
                }
                "blob_chunk" -> OrbitCompanionBridge.parseBlobChunk(json)?.let(blobStaging::handleChunk)
                "blob_failed" -> {
                    val reason = json.optString("reason").ifBlank { "Unable to download page file" }
                    mainHandler.post {
                        callbacks.onDownloadStartedClearLoading(tabId)
                        callbacks.onDownloadStatusMessage(tabId, reason)
                    }
                }
                "anchor_download" -> OrbitCompanionBridge.parseAnchorDownload(json)?.let { dl ->
                    onDownloadRequested(
                        EngineDownloadRequest(
                            url = dl.url,
                            mimeType = dl.mimeType,
                            suggestedFileName = dl.suggestedName,
                            userAgent = dl.userAgent,
                            refererUrl = dl.refererUrl
                        )
                    )
                }
            }
        }

        override fun onDisconnect(port: WebExtension.Port) {
            synchronized(portLock) { if (companionPort === port) companionPort = null }
        }
    }
}
