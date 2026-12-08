package com.example.feature.browser.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.sandbox.engine.SandboxProfileEngine
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class WebDownloadRequest(
    val url: String,
    val contentDisposition: String? = null,
    val mimeType: String? = null,
    val suggestedFileName: String? = null,
    val stagedFilePath: String? = null,
    val contentLength: Long = -1L,
    val userAgent: String? = null,
    val refererUrl: String? = null,
    val cookieHeader: String? = null
)

/**
 * Handles in-page `<a download>`, `data:`, and `blob:` downloads via a non-blocking
 * JS chunk-streaming bridge into app cache staging files so page download buttons
 * work reliably without freezing the UI or failing when pages revoke blob URLs.
 */
internal class WebDownloadBridge(
    private val appContext: Context,
    private val isIncognito: Boolean,
    private val sandboxProfileName: String?,
    private val onDownloadRequest: (WebDownloadRequest) -> Unit,
    private val onBlobCaptureFailed: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val recentDispatches = ConcurrentHashMap<String, Long>()
    private val activeTransfers = ConcurrentHashMap<String, ActiveBlobTransfer>()

    private data class ActiveBlobTransfer(
        val file: File,
        val output: BufferedOutputStream,
        val fileName: String,
        val mimeType: String,
        var bytesWritten: Long = 0L
    )

    @JavascriptInterface
    fun onBlobDownloadChunk(
        transferId: String?,
        fileName: String?,
        mimeType: String?,
        chunkIndex: Int,
        base64Chunk: String?,
        isLastChunk: Boolean
    ) {
        val safeId = transferId?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            ?.takeIf { it.isNotBlank() } ?: return
        val payload = base64Chunk.orEmpty()
        val rawName = fileName.orEmpty()
        val rawMime = mimeType.orEmpty()

        ioExecutor.execute {
            runCatching {
                val transfer = if (chunkIndex == 0) {
                    activeTransfers.remove(safeId)?.let { old ->
                        runCatching { old.output.close() }
                        runCatching { old.file.delete() }
                    }
                    val stagingDir = File(appContext.cacheDir, "download_staging").apply { mkdirs() }
                    val file = File(stagingDir, "orbit_blob_${safeId}.part")
                    val created = ActiveBlobTransfer(
                        file = file,
                        output = BufferedOutputStream(FileOutputStream(file), 64 * 1024),
                        fileName = rawName,
                        mimeType = rawMime
                    )
                    activeTransfers[safeId] = created
                    created
                } else {
                    activeTransfers[safeId]
                } ?: return@execute

                if (payload.isNotEmpty()) {
                    val decoded = Base64.decode(payload, Base64.DEFAULT)
                    if (decoded.isNotEmpty()) {
                        transfer.output.write(decoded)
                        transfer.bytesWritten += decoded.size
                    }
                }

                if (isLastChunk) {
                    activeTransfers.remove(safeId)
                    transfer.output.flush()
                    transfer.output.close()
                    val resolvedName = DownloadUriHelper.safeGuessFileName(
                        url = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}$safeId",
                        contentDisposition = null,
                        mimeType = transfer.mimeType.ifBlank { null },
                        preferredName = transfer.fileName.takeIf { it.isNotBlank() }
                    )
                    val request = WebDownloadRequest(
                        url = "${DownloadUriHelper.STAGED_BLOB_URI_PREFIX}$safeId",
                        mimeType = transfer.mimeType.ifBlank { null },
                        suggestedFileName = resolvedName,
                        stagedFilePath = transfer.file.absolutePath,
                        contentLength = transfer.bytesWritten
                    )
                    mainHandler.post { onDownloadRequest(request) }
                }
            }.onFailure { err ->
                activeTransfers.remove(safeId)?.let { old ->
                    runCatching { old.output.close() }
                    runCatching { old.file.delete() }
                }
                mainHandler.post {
                    onBlobCaptureFailed(err.localizedMessage ?: "Failed to read file from page")
                }
            }
        }
    }

    @JavascriptInterface
    fun onBlobDownloadFailed(transferId: String?, reason: String?) {
        val safeId = transferId?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.orEmpty()
        if (safeId.isNotBlank()) {
            ioExecutor.execute {
                activeTransfers.remove(safeId)?.let { old ->
                    runCatching { old.output.close() }
                    runCatching { old.file.delete() }
                }
            }
        }
        mainHandler.post {
            onBlobCaptureFailed(reason?.takeIf { it.isNotBlank() } ?: "Unable to download page file")
        }
    }

    @JavascriptInterface
    fun onAnchorDownload(
        url: String?,
        suggestedName: String?,
        mimeType: String?,
        refererUrl: String?,
        userAgent: String?
    ) {
        val rawUrl = url?.trim().orEmpty()
        if (rawUrl.isBlank() || !DownloadUriHelper.isSupportedDownloadUrl(rawUrl)) return
        if (!markAndCheckDispatchAllowed(rawUrl)) return
        val cleanName = suggestedName?.trim()?.takeIf { it.isNotBlank() }
        val cleanMime = mimeType?.trim()?.takeIf { it.isNotBlank() }
        val cleanRef = refererUrl?.trim()?.takeIf { it.isNotBlank() }
        val cleanUa = userAgent?.trim()?.takeIf { it.isNotBlank() }
        mainHandler.post {
            val cookies = resolveCookiesSafely(rawUrl)
            onDownloadRequest(
                WebDownloadRequest(
                    url = rawUrl,
                    mimeType = cleanMime,
                    suggestedFileName = cleanName,
                    userAgent = cleanUa,
                    refererUrl = cleanRef,
                    cookieHeader = cookies
                )
            )
        }
    }

    fun markAndCheckDispatchAllowed(url: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val key = if (url.length > 256) "${url.take(256)}#${url.hashCode()}" else url
        val previous = recentDispatches.put(key, nowMs)
        if (recentDispatches.size > 32) {
            val cutoff = nowMs - 5_000L
            recentDispatches.entries.removeIf { it.value < cutoff }
        }
        return previous == null || (nowMs - previous) > DEDUP_WINDOW_MS
    }

    fun resolveCookiesSafely(targetUrl: String, webView: WebView? = null): String? {
        if (!DownloadUriHelper.isHttpUrl(targetUrl)) return null
        return runCatching {
            val manager = when {
                isIncognito -> CookieManager.getInstance()
                webView != null -> SandboxProfileEngine.resolveCookieManager(webView, sandboxProfileName)
                else -> CookieManager.getInstance()
            }
            manager?.getCookie(targetUrl)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun release() {
        ioExecutor.execute {
            activeTransfers.values.forEach { transfer ->
                runCatching { transfer.output.close() }
                runCatching { transfer.file.delete() }
            }
            activeTransfers.clear()
        }
        ioExecutor.shutdown()
    }

    companion object {
        const val BRIDGE_NAME = "__orbitDownload"
        private const val DEDUP_WINDOW_MS = 1_500L
        private const val POPUP_WATCHDOG_MS = 15_000L

        @SuppressLint("SetJavaScriptEnabled")
        fun attachPopupDownloadTransport(
            hostWebView: WebView,
            resultMsg: Message,
            downloadBridge: WebDownloadBridge,
            onOpenPopupPage: ((String) -> Unit)?,
            onDispatchDownload: (WebDownloadRequest) -> Unit
        ): Boolean {
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val mainHandler = Handler(Looper.getMainLooper())
            val popupWebView = WebView(hostWebView.context)
            var destroyed = false
            var handled = false
            val watchdog = object : Runnable {
                override fun run() {
                    if (destroyed) return
                    destroyed = true
                    runCatching { popupWebView.stopLoading() }
                    runCatching { popupWebView.destroy() }
                }
            }

            fun scheduleDestroy(delayMs: Long = 0L) {
                if (destroyed) return
                mainHandler.removeCallbacks(watchdog)
                if (delayMs <= 0L) {
                    watchdog.run()
                } else {
                    mainHandler.postDelayed(watchdog, delayMs)
                }
            }

            popupWebView.settings.apply {
                javaScriptEnabled = hostWebView.settings.javaScriptEnabled
                domStorageEnabled = hostWebView.settings.domStorageEnabled
                userAgentString = hostWebView.settings.userAgentString
                setSupportMultipleWindows(false)
            }
            if (!downloadBridge.isIncognito && !downloadBridge.sandboxProfileName.isNullOrBlank()) {
                SandboxProfileEngine.attachProfileToWebView(popupWebView, downloadBridge.sandboxProfileName)
            }
            popupWebView.addJavascriptInterface(downloadBridge, BRIDGE_NAME)

            popupWebView.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                if (destroyed || url.isNullOrBlank()) return@setDownloadListener
                handled = true
                if (!downloadBridge.markAndCheckDispatchAllowed(url)) {
                    scheduleDestroy()
                    return@setDownloadListener
                }
                if (DownloadUriHelper.isBlobUrl(url)) {
                    fetchBlobToBridge(
                        webView = popupWebView,
                        blobUrl = url,
                        suggestedName = DownloadUriHelper.extractFileNameFromContentDisposition(contentDisposition),
                        mimeType = mimeType
                    )
                    scheduleDestroy(delayMs = 10_000L)
                } else {
                    val req = WebDownloadRequest(
                        url = url,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        suggestedFileName = DownloadUriHelper.safeGuessFileName(url, contentDisposition, mimeType),
                        contentLength = contentLength,
                        userAgent = userAgent,
                        refererUrl = hostWebView.url,
                        cookieHeader = downloadBridge.resolveCookiesSafely(url, popupWebView)
                    )
                    mainHandler.post { onDispatchDownload(req) }
                    scheduleDestroy()
                }
            }

            popupWebView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val rawUrl = uri.toString()
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (DownloadUriHelper.isDataUrl(rawUrl)) {
                        handled = true
                        if (downloadBridge.markAndCheckDispatchAllowed(rawUrl)) {
                            val req = WebDownloadRequest(
                                url = rawUrl,
                                suggestedFileName = DownloadUriHelper.safeGuessFileName(rawUrl, null, null),
                                refererUrl = hostWebView.url
                            )
                            mainHandler.post { onDispatchDownload(req) }
                        }
                        scheduleDestroy()
                        return true
                    }
                    if (!DownloadUriHelper.isHttpUrl(rawUrl) && scheme != "about") {
                        handled = true
                        runCatching {
                            val intent = if (scheme == "intent") {
                                WebViewRequestHelper.parseAndSanitizeExternalIntent(rawUrl)
                            } else {
                                WebViewRequestHelper.sanitizeExternalIntent(Intent(Intent.ACTION_VIEW, uri))
                            }
                            if (intent != null) hostWebView.context.startActivity(intent)
                        }
                        scheduleDestroy()
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (destroyed || handled) return
                    val cleanUrl = url?.trim().orEmpty()
                    if (DownloadUriHelper.isHttpUrl(cleanUrl)) {
                        handled = true
                        mainHandler.post { onOpenPopupPage?.invoke(cleanUrl) }
                        scheduleDestroy()
                    }
                }
            }

            popupWebView.webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onCloseWindow(window: WebView?) {
                    scheduleDestroy()
                }
            }

            mainHandler.postDelayed(watchdog, POPUP_WATCHDOG_MS)
            transport.webView = popupWebView
            resultMsg.sendToTarget()
            return true
        }

        fun fetchBlobToBridge(
            webView: WebView,
            blobUrl: String,
            suggestedName: String?,
            mimeType: String?
        ) {
            val jsBlob = escapeJsString(blobUrl)
            val jsName = escapeJsString(suggestedName.orEmpty())
            val jsMime = escapeJsString(mimeType.orEmpty())
            val script = """
                (function(){
                  if (typeof window.__orbitFetchBlob === 'function') {
                    window.__orbitFetchBlob('$jsBlob', '$jsName', '$jsMime');
                  } else if (window.$BRIDGE_NAME) {
                    window.$BRIDGE_NAME.onBlobDownloadFailed('', 'Page download helper unavailable');
                  }
                })();
            """.trimIndent()
            if (Looper.myLooper() == Looper.getMainLooper()) {
                webView.evaluateJavascript(script, null)
            } else {
                webView.post { webView.evaluateJavascript(script, null) }
            }
        }

        fun buildAnchorDownloadHelperScript(): String = """
            (function(){
              try {
                if (window.__orbitDownloadCompat) return;
                window.__orbitDownloadCompat = true;
                var BRIDGE = window.$BRIDGE_NAME;
                if (!BRIDGE) return;

                var blobStore = new Map();
                var revokeTimers = new Map();
                if (typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
                  var origCreateObjectUrl = URL.createObjectURL.bind(URL);
                  URL.createObjectURL = function(obj) {
                    var res = origCreateObjectUrl(obj);
                    try {
                      if (res && typeof res === 'string' && typeof Blob !== 'undefined' && obj instanceof Blob) {
                        if (blobStore.size >= 12) {
                          var oldestKey = blobStore.keys().next().value;
                          if (oldestKey) blobStore.delete(oldestKey);
                        }
                        blobStore.set(res, obj);
                      }
                    } catch (e) {}
                    return res;
                  };
                  if (typeof URL.revokeObjectURL === 'function') {
                    var origRevokeObjectUrl = URL.revokeObjectURL.bind(URL);
                    URL.revokeObjectURL = function(url) {
                      try {
                        if (url && blobStore.has(url)) {
                          if (!revokeTimers.has(url)) {
                            var t = setTimeout(function() {
                              blobStore.delete(url);
                              revokeTimers.delete(url);
                            }, 15000);
                            revokeTimers.set(url, t);
                          }
                        }
                      } catch (e) {}
                      return origRevokeObjectUrl(url);
                    };
                  }
                }

                function readBlobViaXhr(url) {
                  return new Promise(function(resolve, reject) {
                    try {
                      var xhr = new XMLHttpRequest();
                      xhr.open('GET', url, true);
                      xhr.responseType = 'blob';
                      xhr.onload = function() {
                        if (xhr.status === 200 || xhr.status === 0) resolve(xhr.response);
                        else reject(new Error('HTTP ' + xhr.status));
                      };
                      xhr.onerror = function() { reject(new Error('Blob XHR error')); };
                      xhr.send();
                    } catch (e) { reject(e); }
                  });
                }

                window.__orbitFetchBlob = function(blobUrl, fileName, mimeHint) {
                  var tid = 'b_' + Date.now() + '_' + Math.floor(Math.random() * 100000);
                  var cachedBlob = blobStore.get(blobUrl);
                  var loader = cachedBlob
                    ? Promise.resolve(cachedBlob)
                    : ((typeof fetch === 'function')
                        ? fetch(blobUrl).then(function(r){ return r.blob(); }).catch(function(){ return readBlobViaXhr(blobUrl); })
                        : readBlobViaXhr(blobUrl));

                  loader.then(function(blob) {
                    if (!blob) {
                      BRIDGE.onBlobDownloadFailed(tid, 'Empty blob response');
                      return;
                    }
                    var mime = (blob.type || mimeHint || 'application/octet-stream');
                    var chunkSize = 196608;
                    var offset = 0;
                    var chunkIndex = 0;
                    function finishCache() {
                      blobStore.delete(blobUrl);
                      var timer = revokeTimers.get(blobUrl);
                      if (timer) {
                        clearTimeout(timer);
                        revokeTimers.delete(blobUrl);
                      }
                    }
                    function sendNext() {
                      if (offset >= blob.size) {
                        if (chunkIndex === 0) {
                          BRIDGE.onBlobDownloadChunk(tid, fileName || '', mime, 0, '', true);
                        }
                        finishCache();
                        return;
                      }
                      var end = Math.min(offset + chunkSize, blob.size);
                      var slice = blob.slice(offset, end);
                      var reader = new FileReader();
                      reader.onloadend = function() {
                        var res = reader.result || '';
                        var comma = res.indexOf(',');
                        var b64 = comma >= 0 ? res.slice(comma + 1) : res;
                        var isLast = end >= blob.size;
                        BRIDGE.onBlobDownloadChunk(tid, fileName || '', mime, chunkIndex, b64, isLast);
                        offset = end;
                        chunkIndex++;
                        if (!isLast) sendNext();
                        else finishCache();
                      };
                      reader.onerror = function() {
                        finishCache();
                        BRIDGE.onBlobDownloadFailed(tid, 'Failed reading blob chunk');
                      };
                      reader.readAsDataURL(slice);
                    }
                    sendNext();
                  }).catch(function(err) {
                    BRIDGE.onBlobDownloadFailed(tid, (err && err.message) ? err.message : 'Blob expired');
                  });
                };

                function handleAnchorElement(el) {
                  if (!el || !el.getAttribute) return false;
                  var rawHref = (el.getAttribute('href') || '').trim();
                  var resolvedHref = (el.href || rawHref).trim();
                  if (!resolvedHref) return false;
                  var hasDownload = el.hasAttribute('download');
                  var isBlob = /^blob:/i.test(resolvedHref);
                  var isData = /^data:/i.test(resolvedHref);
                  if (!hasDownload && !isBlob) return false;

                  var nameAttr = (el.getAttribute('download') || el.download || '').trim();
                  var typeAttr = (el.getAttribute('type') || el.type || '').trim();
                  if (isBlob) {
                    window.__orbitFetchBlob(resolvedHref, nameAttr, typeAttr);
                    return true;
                  }
                  if (isData || /^https?:/i.test(resolvedHref)) {
                    BRIDGE.onAnchorDownload(
                      resolvedHref,
                      nameAttr,
                      typeAttr,
                      window.location ? window.location.href : '',
                      navigator.userAgent || ''
                    );
                    return true;
                  }
                  return false;
                }

                var origClick = HTMLAnchorElement.prototype.click;
                HTMLAnchorElement.prototype.click = function() {
                  try {
                    if (handleAnchorElement(this)) {
                      return;
                    }
                  } catch (e) {}
                  return origClick.apply(this, arguments);
                };

                document.addEventListener('click', function(e) {
                  try {
                    if (e.defaultPrevented) return;
                    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
                    if (!a) return;
                    if (handleAnchorElement(a)) {
                      e.preventDefault();
                    }
                  } catch (err) {}
                }, false);
              } catch (e) {}
            })();
        """.trimIndent()

        private fun escapeJsString(input: String): String = buildString(input.length + 8) {
            for (c in input) {
                when (c) {
                    '\\' -> append("\\\\")
                    '\'' -> append("\\'")
                    '\n', '\r' -> append(' ')
                    else -> append(c)
                }
            }
        }
    }
}
