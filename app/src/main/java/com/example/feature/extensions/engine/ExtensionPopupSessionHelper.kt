package com.example.feature.extensions.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import com.example.core.common.UrlUtils
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoSessionDelegates
import com.example.feature.extensions.model.ExtensionPermissionPromptUi
import com.example.feature.extensions.model.InstalledExtensionUi
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

internal object ExtensionPopupNavigationHelper {

    fun isPopupExternalWebUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val scheme = runCatching { Uri.parse(trimmed).scheme?.lowercase() }.getOrNull().orEmpty()
        return scheme == "http" || scheme == "https"
    }

    fun shouldOpenNavigationInBrowserTab(rawUrl: String?, target: Int): Boolean {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (isPopupExternalWebUrl(trimmed)) return true
        return target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
            !trimmed.startsWith("moz-extension:", ignoreCase = true) &&
            !trimmed.startsWith("about:", ignoreCase = true)
    }

    fun pruneStaleXpiTempFiles(cacheDir: File, nowMs: Long = System.currentTimeMillis()) {
        val dir = File(cacheDir, XPI_CACHE_DIR)
        if (!dir.exists() || !dir.isDirectory) return
        val cutoff = nowMs - STALE_XPI_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".xpi") && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    fun copyContentUriToTempXpi(
        context: Context,
        uri: Uri,
        maxBytes: Long = DEFAULT_MAX_XPI_BYTES
    ): Result<File> {
        val dir = File(context.cacheDir, XPI_CACHE_DIR).apply { mkdirs() }
        val tempFile = File(dir, "orbit_ext_${UUID.randomUUID()}.xpi")
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) {
                            error("Extension archive exceeds 100 MB limit")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: error("Cannot read selected .xpi file")
            tempFile
        }.onFailure {
            runCatching { tempFile.delete() }
        }
    }

    fun validateXpiFile(file: File): Result<Unit> = ExtensionInstallHelper.validateXpiArchive(file)

    private const val XPI_CACHE_DIR = "xpi_installs"
    private const val STALE_XPI_AGE_MS = 60L * 60L * 1000L
    private const val DEFAULT_MAX_XPI_BYTES = 100L * 1024L * 1024L
}

internal object ExtensionPopupSessionHelper {

    private val defaultPopupIoScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
    )

    fun createConfiguredPopupSession(
        appContext: Context,
        runtime: GeckoRuntime,
        extensionId: String,
        mainHandler: Handler,
        onCloseRequested: (GeckoSession) -> Unit,
        onOpenExternalUrl: (GeckoSession, String) -> Unit,
        onInstallExtensionUrl: (String) -> Unit = {},
        onDownloadRequest: (EngineDownloadRequest) -> Unit = {},
        executeIo: (() -> Unit) -> Unit = { task -> defaultPopupIoScope.launch { task() } },
        onTitleChanged: (GeckoSession, String) -> Unit = { _, _ -> },
        onProgressChanged: (GeckoSession, Boolean, Int) -> Unit = { _, _, _ -> },
        chromeHandlersProvider: () -> EngineChromeUiHandlers? = { null }
    ): GeckoSession {
        val currentUrlRef = AtomicReference("moz-extension://$extensionId/popup")
        val settings = GeckoSessionSettings.Builder()
            .allowJavascript(true)
            .build()
        val popupSession = GeckoSession(settings)
        popupSession.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: return
                mainHandler.post { onTitleChanged(session, cleanTitle) }
            }

            override fun onCloseRequest(session: GeckoSession) {
                mainHandler.post { onCloseRequested(session) }
            }

            override fun onCrash(session: GeckoSession) {
                mainHandler.post { onCloseRequested(session) }
            }

            override fun onKill(session: GeckoSession) {
                mainHandler.post { onCloseRequested(session) }
            }

            override fun onExternalResponse(
                session: GeckoSession,
                response: org.mozilla.geckoview.WebResponse
            ) {
                ExtensionBrowsingDataAndDownloadHelper.handlePopupExternalResponse(
                    appContext = appContext,
                    response = response,
                    refererUrl = currentUrlRef.get(),
                    executeIo = executeIo,
                    onInstallExtension = { url -> mainHandler.post { onInstallExtensionUrl(url) } },
                    onDownloadRequest = { req -> mainHandler.post { onDownloadRequest(req) } }
                )
            }
        }
        popupSession.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                currentUrlRef.set(url)
                mainHandler.post { onProgressChanged(session, true, 15) }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                mainHandler.post { onProgressChanged(session, progress < 100, progress.coerceIn(0, 100)) }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                mainHandler.post { onProgressChanged(session, false, 100) }
            }
        }
        popupSession.promptDelegate = GeckoSessionDelegates.buildPromptDelegate(
            tabId = "ext_popup_$extensionId",
            urlProvider = { currentUrlRef.get() },
            chromeHandlersProvider = chromeHandlersProvider
        )
        ExtensionBrowsingDataAndDownloadHelper.attachPopupPermissionDelegate(
            popupSession = popupSession,
            appContext = appContext,
            extensionId = extensionId,
            urlProvider = { currentUrlRef.get() },
            chromeHandlersProvider = chromeHandlersProvider
        )
        popupSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                if (ExtensionPopupNavigationHelper.shouldOpenNavigationInBrowserTab(request.uri, request.target)) {
                    mainHandler.post { onOpenExternalUrl(session, request.uri) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                currentUrlRef.set(request.uri)
                return GeckoResult.fromValue(AllowOrDeny.ALLOW)
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (uri.isNotBlank()) {
                    mainHandler.post { onOpenExternalUrl(session, uri) }
                }
                return GeckoResult.fromValue(null)
            }
        }
        popupSession.open(runtime)
        return popupSession
    }
}

internal class ExtensionIconStore(
    parentScope: CoroutineScope? = null
) {
    private val icons = ConcurrentHashMap<String, Bitmap>()
    private val lastRequestedIconHash = ConcurrentHashMap<String, Int>()
    private val inFlightIds = ConcurrentHashMap.newKeySet<String>()
    private val compareJobs = ConcurrentHashMap<String, Job>()
    private val compareSupervisor = SupervisorJob(parentScope?.coroutineContext?.get(Job))
    private val iconCompareScope = CoroutineScope(
        compareSupervisor + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }
    )

    internal val isScopeActive: Boolean
        get() = compareSupervisor.isActive

    fun getCachedIcon(extensionId: String): Bitmap? = icons[extensionId]

    fun remove(extensionId: String) {
        compareJobs.remove(extensionId)?.cancel()
        icons.remove(extensionId)
        lastRequestedIconHash.remove(extensionId)
        inFlightIds.remove(extensionId)
    }

    fun close() {
        compareSupervisor.cancel()
        compareJobs.clear()
        inFlightIds.clear()
    }

    fun cancelPendingComparisons() {
        compareSupervisor.cancelChildren()
        compareJobs.clear()
    }

    fun syncIcons(
        extensions: Collection<WebExtension>,
        resolveAction: (String) -> WebExtension.Action?,
        onIconUpdated: (String, Bitmap) -> Unit
    ) {
        extensions.forEach { ext ->
            val iconResource = resolveAction(ext.id)?.icon ?: ext.metaData.icon
            val iconIdentity = System.identityHashCode(iconResource)
            if (lastRequestedIconHash[ext.id] == iconIdentity && icons.containsKey(ext.id)) {
                return@forEach
            }
            if (!inFlightIds.add(ext.id)) {
                return@forEach
            }
            lastRequestedIconHash[ext.id] = iconIdentity
            val started = runCatching {
                iconResource.getBitmap(96).accept(
                    { bmp ->
                        inFlightIds.remove(ext.id)
                        if (bmp != null) {
                            val previous = icons.put(ext.id, bmp)
                            if (previous == null ||
                                previous.width != bmp.width ||
                                previous.height != bmp.height ||
                                previous.config != bmp.config ||
                                previous.byteCount != bmp.byteCount
                            ) {
                                onIconUpdated(ext.id, bmp)
                            } else if (previous !== bmp) {
                                compareJobs.remove(ext.id)?.cancel()
                                val job = iconCompareScope.launch {
                                    val differs = !areBitmapsEqual(previous, bmp)
                                    if (differs && icons[ext.id] === bmp) {
                                        onIconUpdated(ext.id, bmp)
                                    }
                                }
                                compareJobs[ext.id] = job
                                job.invokeOnCompletion { compareJobs.remove(ext.id, job) }
                            }
                        }
                    },
                    {
                        inFlightIds.remove(ext.id)
                        lastRequestedIconHash.remove(ext.id, iconIdentity)
                    }
                )
            }
            if (started.isFailure) {
                inFlightIds.remove(ext.id)
                lastRequestedIconHash.remove(ext.id, iconIdentity)
            }
        }
    }

    private fun areBitmapsEqual(first: Bitmap, second: Bitmap): Boolean {
        if (first === second) return true
        if (first.isRecycled || second.isRecycled) return false
        if (first.width != second.width ||
            first.height != second.height ||
            first.config != second.config ||
            first.byteCount != second.byteCount
        ) {
            return false
        }
        val pixelCount = first.width * first.height
        if (pixelCount <= 0) return true
        return runCatching {
            val firstPixels = IntArray(pixelCount)
            val secondPixels = IntArray(pixelCount)
            first.getPixels(firstPixels, 0, first.width, 0, 0, first.width, first.height)
            second.getPixels(secondPixels, 0, second.width, 0, 0, second.width, second.height)
            firstPixels.contentEquals(secondPixels)
        }.getOrDefault(false)
    }
}

internal object ExtensionUiMapper {

    fun buildPermissionPromptUi(
        requestId: String,
        extension: WebExtension,
        permissions: Array<String>,
        origins: Array<String>,
        dataCollectionPermissions: Array<String>,
        isUpdate: Boolean,
        isInstallPrompt: Boolean = false,
        isOptionalPrompt: Boolean = false
    ): ExtensionPermissionPromptUi {
        val cleanPermissions = permissions.filter { it.isNotBlank() }.distinct()
        val cleanOrigins = origins.filter { it.isNotBlank() }.distinct()
        val cleanDataPerms = dataCollectionPermissions.filter { it.isNotBlank() }.distinct()
        val meta = extension.metaData
        val verifiedSigned = meta.signedState == WebExtension.SignedStateFlags.SIGNED ||
            meta.signedState == WebExtension.SignedStateFlags.SYSTEM ||
            meta.signedState == WebExtension.SignedStateFlags.PRIVILEGED
        return ExtensionPermissionPromptUi(
            requestId = requestId,
            extensionId = extension.id,
            name = meta.name?.takeIf { it.isNotBlank() } ?: extension.id,
            version = meta.version.orEmpty(),
            permissions = cleanPermissions,
            origins = cleanOrigins,
            dataCollectionPermissions = cleanDataPerms,
            isUpdate = isUpdate,
            isInstallPrompt = isInstallPrompt,
            isOptionalPrompt = isOptionalPrompt,
            requestsTechnicalDataConsent = ExtensionPermissionCatalog.shouldShowTechnicalDataConsent(cleanDataPerms),
            creatorName = meta.creatorName?.takeIf { it.isNotBlank() },
            isRecommended = meta.isRecommended,
            isVerifiedSigned = verifiedSigned
        )
    }

    fun mapToUi(
        ext: WebExtension,
        hasActionPopup: Boolean,
        hasToolbarAction: Boolean,
        badgeText: String?,
        iconBitmap: Bitmap? = null
    ): InstalledExtensionUi {
        val meta = ext.metaData
        val optionsUrl = meta.optionsPageUrl?.takeIf { it.isNotBlank() }
        return InstalledExtensionUi(
            id = ext.id,
            name = meta.name?.takeIf { it.isNotBlank() } ?: ext.id,
            version = meta.version.orEmpty(),
            description = meta.description.orEmpty(),
            creatorName = meta.creatorName?.takeIf { it.isNotBlank() },
            homepageUrl = meta.homepageUrl?.takeIf { it.isNotBlank() },
            amoListingUrl = meta.amoListingUrl?.takeIf { it.isNotBlank() },
            enabled = meta.enabled,
            allowedInPrivateBrowsing = meta.allowedInPrivateBrowsing,
            incognitoMode = meta.incognito?.takeIf { it.isNotBlank() },
            optionsPageUrl = optionsUrl,
            hasActionPopup = hasActionPopup,
            hasToolbarAction = hasToolbarAction,
            badgeText = badgeText,
            iconBitmap = iconBitmap,
            isRecommended = meta.isRecommended,
            signedState = meta.signedState,
            blocklistState = meta.blocklistState,
            disabledFlags = meta.disabledFlags,
            requiredPermissions = meta.requiredPermissions.filter { it.isNotBlank() }.distinct(),
            requiredOrigins = meta.requiredOrigins.filter { it.isNotBlank() }.distinct(),
            requiredDataCollectionPermissions = meta.requiredDataCollectionPermissions.filter { it.isNotBlank() }.distinct(),
            optionalPermissions = meta.optionalPermissions.filter { it.isNotBlank() }.distinct(),
            grantedOptionalPermissions = meta.grantedOptionalPermissions.filter { it.isNotBlank() }.distinct(),
            optionalOrigins = meta.optionalOrigins.filter { it.isNotBlank() }.distinct(),
            grantedOptionalOrigins = meta.grantedOptionalOrigins.filter { it.isNotBlank() }.distinct(),
            optionalDataCollectionPermissions = meta.optionalDataCollectionPermissions.filter { it.isNotBlank() }.distinct(),
            grantedOptionalDataCollectionPermissions = meta.grantedOptionalDataCollectionPermissions.filter { it.isNotBlank() }.distinct()
        )
    }

    fun bindExtensionDelegates(
        extension: WebExtension,
        mainHandler: Handler,
        sessionCoordinator: ExtensionSessionCoordinator,
        onOpenPopup: (WebExtension, WebExtension.Action) -> GeckoResult<GeckoSession>?,
        onTogglePopup: (WebExtension, WebExtension.Action) -> GeckoResult<GeckoSession>?,
        onClosePopup: () -> Unit,
        onOpenTabUrl: (String) -> Unit,
        onCreateTab: ((WebExtension.CreateTabDetails) -> GeckoResult<GeckoSession>?)? = null,
        downloadDelegate: WebExtension.DownloadDelegate? = null,
        browsingDataDelegate: WebExtension.BrowsingDataDelegate? = null
    ) {
        extension.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(ext: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                sessionCoordinator.recordGlobalAction(ext.id, session, action, isPageAction = false)
            }

            override fun onPageAction(ext: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                sessionCoordinator.recordGlobalAction(ext.id, session, action, isPageAction = true)
            }

            override fun onOpenPopup(ext: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? =
                onOpenPopup(ext, action)

            override fun onTogglePopup(ext: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? =
                onTogglePopup(ext, action)
        })

        if (downloadDelegate != null) {
            runCatching { extension.setDownloadDelegate(downloadDelegate) }
        }
        if (browsingDataDelegate != null) {
            runCatching { extension.browsingDataDelegate = browsingDataDelegate }
        }

        extension.tabDelegate = object : WebExtension.TabDelegate {
            override fun onNewTab(
                source: WebExtension,
                createDetails: WebExtension.CreateTabDetails
            ): GeckoResult<GeckoSession>? = resolveNewTabResult(
                createDetails = createDetails,
                mainHandler = mainHandler,
                onClosePopup = onClosePopup,
                onOpenTabUrl = onOpenTabUrl,
                onCreateTab = onCreateTab
            )

            override fun onOpenOptionsPage(source: WebExtension) {
                val optionsUrl = source.metaData.optionsPageUrl
                if (!optionsUrl.isNullOrBlank()) {
                    mainHandler.post {
                        onClosePopup()
                        onOpenTabUrl(optionsUrl)
                    }
                }
            }
        }
    }

    internal fun resolveNewTabResult(
        createDetails: WebExtension.CreateTabDetails,
        mainHandler: Handler,
        onClosePopup: () -> Unit,
        onOpenTabUrl: (String) -> Unit,
        onCreateTab: ((WebExtension.CreateTabDetails) -> GeckoResult<GeckoSession>?)? = null
    ): GeckoResult<GeckoSession>? {
        val customResult = onCreateTab?.invoke(createDetails)
        if (customResult != null) return customResult

        val targetUrl = createDetails.url?.takeIf { it.isNotBlank() } ?: UrlUtils.START_PAGE_URL
        mainHandler.post {
            onClosePopup()
            onOpenTabUrl(targetUrl)
        }
        return GeckoResult.fromValue(null)
    }
}
