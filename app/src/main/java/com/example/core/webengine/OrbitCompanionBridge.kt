package com.example.core.webengine

import com.example.core.common.UrlUtils
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.passwords.model.WebFormType
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.WebExtension
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Coordinates Orbit's built-in Companion WebExtension (`assets/orbit_companion/`).
 * Handles:
 *  - Installing/caching the built-in [WebExtension] in [GeckoRuntime.getWebExtensionController]
 *  - Bidirectional JSON messages for background `webRequest` Shield blocking + per-session DOM tasks
 *  - Pure JSON encode/decode helpers testable on JVM without loading GeckoView native libs
 */
object OrbitCompanionBridge {

    const val EXTENSION_URI = "resource://android/assets/orbit_companion/"
    const val EXTENSION_ID = "companion@orbitbrowser.internal"
    const val NATIVE_APP_NAME = "orbitCompanion"

    @Volatile
    private var installedExtension: WebExtension? = null

    @Volatile
    private var backgroundPort: WebExtension.Port? = null

    @Volatile
    private var latestShieldConfig: CompanionShieldConfig = CompanionShieldConfig()

    @Volatile
    private var cachedShieldConfigJson: JSONObject? = null

    @Volatile
    private var isInstalling: Boolean = false

    private val extensionListeners = mutableListOf<(WebExtension) -> Unit>()
    private val trackerBlockedListeners = CopyOnWriteArrayList<(pageUrl: String, count: Int) -> Unit>()
    private val pendingSiteDataCallbacks = ConcurrentHashMap<String, (String?) -> Unit>()
    private val pendingMediaDetectCallbacks = ConcurrentHashMap<String, (String?) -> Unit>()
    private val pendingReaderExtractCallbacks = ConcurrentHashMap<String, (String?) -> Unit>()
    private val lock = Any()
    private val shieldConfigLock = Any()

    data class CompanionShieldConfig(
        val enabled: Boolean = true,
        val blockDomains: List<String> = emptyList(),
        val exceptionDomains: List<String> = emptyList(),
        val pathPatterns: List<String> = emptyList(),
        val thirdPartyBlockDomains: List<String> = emptyList(),
        val nonImageBlockDomains: List<String> = emptyList(),
        val thirdPartyNonImageBlockDomains: List<String> = emptyList(),
        val nonImagePathPatterns: List<String> = emptyList()
    )

    data class ParsedPasswordFocus(
        val pageUrl: String,
        val formType: WebFormType,
        val hasUser: Boolean,
        val hasPass: Boolean
    )

    data class ParsedPasswordSubmit(
        val pageUrl: String,
        val formType: WebFormType,
        val username: String,
        val password: String
    )

    data class ParsedBlobChunk(
        val transferId: String,
        val fileName: String,
        val mimeType: String,
        val chunkIndex: Int,
        val base64Chunk: String,
        val isLastChunk: Boolean
    )

    data class ParsedAnchorDownload(
        val url: String,
        val suggestedName: String?,
        val mimeType: String?,
        val refererUrl: String?,
        val userAgent: String?
    )

    fun getInstalledExtensionOrNull(): WebExtension? = installedExtension

    fun ensureInstalled(
        runtime: GeckoRuntime,
        onReady: (WebExtension) -> Unit = {}
    ) {
        installedExtension?.let {
            onReady(it)
            return
        }
        val shouldStartInstall = synchronized(lock) {
            installedExtension?.let { ext ->
                onReady(ext)
                return
            }
            extensionListeners.add(onReady)
            if (isInstalling) {
                false
            } else {
                isInstalling = true
                true
            }
        }
        if (!shouldStartInstall) return

        runtime.webExtensionController
            .ensureBuiltIn(EXTENSION_URI, EXTENSION_ID)
            .accept(
                { ext ->
                    if (ext != null) {
                        attachBackgroundDelegate(ext)
                    }
                    val listeners = drainInstallListeners(ext)
                    if (ext != null) {
                        listeners.forEach { listener -> runCatching { listener(ext) } }
                    }
                },
                { _err ->
                    drainInstallListeners(null)
                }
            )
    }

    private fun drainInstallListeners(ext: WebExtension?): List<(WebExtension) -> Unit> = synchronized(lock) {
        isInstalling = false
        if (ext != null) {
            installedExtension = ext
        }
        val snapshot = extensionListeners.toList()
        extensionListeners.clear()
        snapshot
    }

    fun addTrackerBlockedListener(listener: (pageUrl: String) -> Unit): () -> Unit =
        addTrackerBlockedBatchListener { pageUrl, count ->
            repeat(count) { listener(pageUrl) }
        }

    fun addTrackerBlockedBatchListener(listener: (pageUrl: String, count: Int) -> Unit): () -> Unit {
        trackerBlockedListeners.add(listener)
        return { trackerBlockedListeners.remove(listener) }
    }

    fun updateShieldConfig(config: CompanionShieldConfig) {
        val encoded = synchronized(shieldConfigLock) {
            if (cachedShieldConfigJson != null && latestShieldConfig == config) {
                return
            }
            val json = encodeShieldConfig(config)
            latestShieldConfig = config
            cachedShieldConfigJson = json
            json
        }
        val port = backgroundPort ?: return
        runCatching { port.postMessage(encoded) }
    }

    private fun getOrEncodeLatestShieldConfig(): JSONObject = synchronized(shieldConfigLock) {
        cachedShieldConfigJson ?: encodeShieldConfig(latestShieldConfig).also {
            cachedShieldConfigJson = it
        }
    }

    fun registerSiteDataCallback(onResult: (String?) -> Unit): String {
        val requestId = UUID.randomUUID().toString()
        pendingSiteDataCallbacks[requestId] = onResult
        return requestId
    }

    fun cancelSiteDataRequest(requestId: String) {
        pendingSiteDataCallbacks.remove(requestId)?.invoke(null)
    }

    fun completeSiteDataRequest(requestId: String, payloadJson: String) {
        pendingSiteDataCallbacks.remove(requestId)?.invoke(payloadJson)
    }

    fun registerMediaDetectCallback(onResult: (String?) -> Unit): String {
        val requestId = UUID.randomUUID().toString()
        pendingMediaDetectCallbacks[requestId] = onResult
        return requestId
    }

    fun cancelMediaDetectRequest(requestId: String) {
        pendingMediaDetectCallbacks.remove(requestId)?.invoke(null)
    }

    fun completeMediaDetectRequest(requestId: String, payloadJson: String?) {
        pendingMediaDetectCallbacks.remove(requestId)?.invoke(payloadJson?.takeIf { it.isNotBlank() })
    }

    fun registerReaderExtractCallback(onResult: (String?) -> Unit): String {
        val requestId = UUID.randomUUID().toString()
        pendingReaderExtractCallbacks[requestId] = onResult
        return requestId
    }

    fun cancelReaderExtractRequest(requestId: String) {
        pendingReaderExtractCallbacks.remove(requestId)?.invoke(null)
    }

    fun completeReaderExtractRequest(requestId: String, payloadJson: String?) {
        pendingReaderExtractCallbacks.remove(requestId)?.invoke(payloadJson?.takeIf { it.isNotBlank() })
    }

    private fun attachBackgroundDelegate(extension: WebExtension) {
        extension.setMessageDelegate(
            object : WebExtension.MessageDelegate {
                override fun onConnect(port: WebExtension.Port) {
                    backgroundPort = port
                    port.setDelegate(
                        object : WebExtension.PortDelegate {
                            override fun onPortMessage(message: Any, p: WebExtension.Port) {
                                val json = message as? JSONObject ?: return
                                when (json.optString("type")) {
                                    "background_ready" -> {
                                        runCatching { p.postMessage(getOrEncodeLatestShieldConfig()) }
                                    }
                                    "tracker_blocked" -> {
                                        val pageUrl = json.optString("documentUrl")
                                            .ifBlank { json.optString("url") }
                                        val count = json.optInt("count", 1).coerceAtLeast(1)
                                        trackerBlockedListeners.forEach { it(pageUrl, count) }
                                    }
                                }
                            }

                            override fun onDisconnect(p: WebExtension.Port) {
                                if (backgroundPort === p) {
                                    backgroundPort = null
                                }
                            }
                        }
                    )
                    runCatching { port.postMessage(getOrEncodeLatestShieldConfig()) }
                }
            },
            NATIVE_APP_NAME
        )
    }

    fun encodeShieldConfig(config: CompanionShieldConfig): JSONObject {
        return JSONObject().apply {
            put("type", "shield_config")
            put("enabled", config.enabled)
            put("blockDomains", JSONArray(config.blockDomains))
            put("exceptionDomains", JSONArray(config.exceptionDomains))
            put("pathPatterns", JSONArray(config.pathPatterns))
            put("thirdPartyBlockDomains", JSONArray(config.thirdPartyBlockDomains))
            put("nonImageBlockDomains", JSONArray(config.nonImageBlockDomains))
            put("thirdPartyNonImageBlockDomains", JSONArray(config.thirdPartyNonImageBlockDomains))
            put("nonImagePathPatterns", JSONArray(config.nonImagePathPatterns))
        }
    }

    fun encodeSessionConfig(
        isIncognito: Boolean,
        javaScriptEnabled: Boolean,
        keepMobileSitesInBrowser: Boolean,
        cosmeticCss: String?,
        mobileCompatCss: String?
    ): JSONObject {
        return JSONObject().apply {
            put("type", "session_config")
            put("isIncognito", isIncognito)
            put("javaScriptEnabled", javaScriptEnabled)
            put("keepMobileSitesInBrowser", keepMobileSitesInBrowser)
            put("cosmeticCss", cosmeticCss.orEmpty())
            put("mobileCompatCss", mobileCompatCss.orEmpty())
        }
    }

    fun encodeFillCredentials(
        expectedOrigin: String,
        username: String,
        password: String,
        allowPendingStorage: Boolean
    ): JSONObject {
        return JSONObject().apply {
            put("type", "fill_credentials")
            put("expectedOrigin", expectedOrigin)
            put("username", username)
            put("password", password)
            put("allowPendingStorage", allowPendingStorage)
        }
    }

    fun encodeFillGeneratedPassword(
        expectedOrigin: String,
        password: String
    ): JSONObject {
        return JSONObject().apply {
            put("type", "fill_generated_password")
            put("expectedOrigin", expectedOrigin)
            put("password", password)
        }
    }

    fun encodeSiteDataInspect(requestId: String): JSONObject {
        return JSONObject().apply {
            put("type", "site_data_inspect")
            put("requestId", requestId)
        }
    }

    fun encodeSiteDataClear(
        requestId: String,
        categoryName: String,
        keyOrName: String?,
        unregisterSw: Boolean
    ): JSONObject {
        return JSONObject().apply {
            put("type", "site_data_clear")
            put("requestId", requestId)
            put("category", categoryName)
            put("keyOrName", keyOrName ?: JSONObject.NULL)
            put("unregisterSw", unregisterSw)
        }
    }

    fun encodeDetectMedia(requestId: String): JSONObject {
        return JSONObject().apply {
            put("type", "detect_media")
            put("requestId", requestId)
        }
    }

    fun encodeExtractReader(requestId: String): JSONObject {
        return JSONObject().apply {
            put("type", "extract_reader")
            put("requestId", requestId)
        }
    }

    fun encodeFetchBlob(
        blobUrl: String,
        fileName: String?,
        mimeType: String?
    ): JSONObject {
        return JSONObject().apply {
            put("type", "fetch_blob")
            put("blobUrl", blobUrl)
            put("fileName", fileName.orEmpty())
            put("mimeType", mimeType.orEmpty())
        }
    }

    fun parseDirectImageMessage(json: JSONObject): DirectImageInfo? {
        if (!json.optBoolean("isImage", false)) return null
        val pageUrl = json.optString("pageUrl").trim()
        val src = json.optString("src").trim().ifBlank { pageUrl }
        if (src.isBlank() || UrlUtils.isStartPage(src)) return null
        val sizeBytes = json.optLong("sizeBytes", 0L).takeIf { it > 0L }
        return DirectImageInfo(
            url = src,
            width = json.optInt("width", 0),
            height = json.optInt("height", 0),
            mimeType = json.optString("mimeType").ifBlank { "image/*" },
            fileSizeBytes = sizeBytes
        )
    }

    fun parseFaviconUrls(json: JSONObject): Pair<String, List<String>> {
        val pageUrl = json.optString("pageUrl").trim()
        val arr = json.optJSONArray("urls") ?: return pageUrl to emptyList()
        val urls = (0 until arr.length())
            .mapNotNull { idx -> arr.optString(idx).trim().takeIf { it.isNotBlank() } }
        return pageUrl to urls
    }

    fun parsePasswordFocus(json: JSONObject): ParsedPasswordFocus? {
        val url = json.optString("pageUrl").trim()
        if (url.isBlank()) return null
        return ParsedPasswordFocus(
            pageUrl = url,
            formType = parseFormType(json.optString("formType")),
            hasUser = json.optBoolean("hasUser", false),
            hasPass = json.optBoolean("hasPass", false)
        )
    }

    fun parsePasswordSubmit(json: JSONObject): ParsedPasswordSubmit? {
        val url = json.optString("pageUrl").trim()
        val password = json.optString("password")
        if (url.isBlank() || password.isEmpty()) return null
        return ParsedPasswordSubmit(
            pageUrl = url,
            formType = parseFormType(json.optString("formType")),
            username = json.optString("username").trim(),
            password = password
        )
    }

    fun parseBlobChunk(json: JSONObject): ParsedBlobChunk? {
        val transferId = json.optString("transferId")
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (transferId.isBlank()) return null
        return ParsedBlobChunk(
            transferId = transferId,
            fileName = json.optString("fileName"),
            mimeType = json.optString("mimeType"),
            chunkIndex = json.optInt("chunkIndex", 0),
            base64Chunk = json.optString("base64Chunk"),
            isLastChunk = json.optBoolean("isLastChunk", false)
        )
    }

    fun parseAnchorDownload(json: JSONObject): ParsedAnchorDownload? {
        val url = json.optString("url").trim()
        if (url.isBlank()) return null
        return ParsedAnchorDownload(
            url = url,
            suggestedName = json.optString("suggestedName").trim().takeIf { it.isNotBlank() },
            mimeType = json.optString("mimeType").trim().takeIf { it.isNotBlank() },
            refererUrl = json.optString("refererUrl").trim().takeIf { it.isNotBlank() },
            userAgent = json.optString("userAgent").trim().takeIf { it.isNotBlank() }
        )
    }

    private fun parseFormType(raw: String?): WebFormType = when (raw?.lowercase()) {
        "registration" -> WebFormType.REGISTRATION
        "password_change" -> WebFormType.PASSWORD_CHANGE
        else -> WebFormType.LOGIN
    }
}
