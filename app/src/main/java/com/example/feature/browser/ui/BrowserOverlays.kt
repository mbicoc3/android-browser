package com.example.feature.browser.ui

import android.content.Context
import android.net.Uri
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.registry.BrowserFeatureModule
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.MiniBrowserUiState
import com.example.feature.browser.model.SpeedDialShortcut
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.OrbitGeckoView
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.downloads.engine.DownloadUriHelper
import com.example.feature.downloads.model.PendingDownloadRequest
import com.example.feature.downloads.ui.DownloadConfirmSheet
import com.example.feature.extensions.model.InstalledExtensionUi
import com.example.feature.imageexport.ImageExportFeature
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.ui.ImageExportSheetHost
import com.example.feature.imageexport.ui.ImageExportSheetTarget
import com.example.feature.imageexport.ui.launchImageExportDownload
import com.example.feature.media.MediaDetectorController
import com.example.feature.media.MediaDownloaderFeature
import com.example.feature.media.ui.MediaDetectorSheet
import com.example.feature.passwords.autofill.BrowserPasswordCoordinator
import com.example.feature.passwords.autofill.SystemAutofillHelper
import com.example.feature.passwords.crypto.VaultBiometricKeystoreHelper
import com.example.feature.passwords.provider.ProtonPassIntegration
import com.example.feature.passwords.repository.LocalVaultRepository
import com.example.feature.passwords.ui.BrowserAutofillPromptSheet
import com.example.feature.passwords.ui.SaveOrUpdateCredentialDialog
import com.example.core.common.OrbitShareHelper
import com.example.feature.qrcode.ui.QrCodeSheet
import com.example.feature.qrcode.ui.QrSheetTab
import com.example.feature.reader.engine.ReaderModeExtractor
import com.example.feature.reader.model.ReaderDisplaySettings
import com.example.feature.reader.model.ReaderLoadState
import com.example.feature.reader.ui.ReaderModeOverlay
import com.example.feature.sandbox.engine.SandboxProfileEngine
import com.example.feature.sandbox.model.SandboxModel
import com.example.feature.sandbox.model.SandboxPresets
import com.example.feature.sandbox.ui.CreateEditSandboxDialog
import com.example.feature.sandbox.ui.SandboxPickerDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

@Composable
internal fun BrowserOverlaysHost(
    context: Context,
    activeTab: BrowserTabModel?,
    isStartPage: Boolean,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    snackbarHostState: SnackbarHostState,
    coroutineScope: CoroutineScope,
    showToolsSheet: Boolean,
    onDismissToolsSheet: () -> Unit,
    sandboxes: List<SandboxModel> = emptyList(),
    showSandboxPicker: Boolean = false,
    onDismissSandboxPicker: () -> Unit = {},
    showCreateSandboxDialog: Boolean = false,
    onShowCreateSandboxDialog: () -> Unit = {},
    onDismissCreateSandboxDialog: () -> Unit = {},
    onOpenSandboxesManager: () -> Unit = {},
    contextMenuTarget: WebContextMenuTarget?,
    onDismissContextMenu: () -> Unit,
    pendingDownload: PendingDownloadRequest?,
    onDismissPendingDownload: (Boolean) -> Unit,
    onToggleBlockTrackers: (Boolean) -> Unit,
    onToggleCosmeticFiltering: (Boolean) -> Unit,
    onSaveBookmark: (title: String, url: String) -> Unit,
    onCollectImage: (title: String, imageUrl: String, sourcePageUrl: String) -> Unit = { _, _, _ -> },
    onScrapeImages: (String) -> Unit = {},
    onBeforeTabLeave: () -> Unit = {},
    onDownloadFolderPicked: (Uri) -> Unit,
    onConfirmBeforeDownloadChanged: (Boolean) -> Unit,
    onRequestDownload: (url: String, contentDisposition: String?, mimeType: String?) -> Unit,
    onEnqueueDownload: (
        url: String,
        fileName: String,
        mimeType: String?,
        chunkCount: Int,
        folderUri: String,
        folderLabel: String,
        wifiOnly: Boolean,
        isPrivateTab: Boolean,
        stagedFilePath: String?,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?
    ) -> Unit,
    onModuleAction: (BrowserFeatureModule) -> Unit,
    passwordCoordinator: BrowserPasswordCoordinator,
    localVaultRepository: LocalVaultRepository,
    biometricHelper: VaultBiometricKeystoreHelper,
    protonPassIntegration: ProtonPassIntegration,
    activePopupExtensions: List<InstalledExtensionUi> = emptyList(),
    onOpenExtensionPopup: (String) -> Unit = {},
    tabs: List<BrowserTabModel> = emptyList(),
    speedDialItems: List<SpeedDialShortcut> = emptyList(),
    miniBrowserState: MiniBrowserUiState = MiniBrowserUiState(),
    onOpenMiniBrowser: (String?) -> Unit = {},
    onContextMenuRequested: (WebContextMenuTarget) -> Unit = {},
    onDownloadRequestDetailed: (EngineDownloadRequest) -> Unit = {},
    onInstallExtensionFromUrl: (String) -> Unit = {},
    onTriggerSystemAutofill: () -> Unit = {},
    miniGeckoView: OrbitGeckoView? = null,
    onMiniGeckoViewChanged: (OrbitGeckoView?) -> Unit = {},
    mediaDownloaderFeature: MediaDownloaderFeature? = null,
    showMediaDetector: Boolean = false,
    onDismissMediaDetector: () -> Unit = {},
    imageExportFeature: ImageExportFeature? = null,
    showReaderMode: Boolean = false,
    onDismissReaderMode: () -> Unit = {},
    showQrCodeSheet: Boolean = false,
    qrInitialTab: QrSheetTab = QrSheetTab.SCAN,
    onDismissQrCodeSheet: () -> Unit = {}
) {
    var pendingWallpaperAdjust by remember { mutableStateOf<WallpaperAdjustInput?>(null) }
    var imageExportTarget by remember { mutableStateOf<ImageExportSheetTarget?>(null) }
    var readerSettings by remember { mutableStateOf(ReaderDisplaySettings()) }
    val autofillPrompt by passwordCoordinator.autofillPrompt.collectAsStateWithLifecycle()
    val pendingSavePrompt by passwordCoordinator.pendingSavePrompt.collectAsStateWithLifecycle()
    val vaultSecuritySettings by localVaultRepository.securitySettings.collectAsStateWithLifecycle()

    if (showToolsSheet) {
        ToolsMenuSheet(
            isDesktopMode = activeTab?.isDesktopMode == true,
            isPageActive = !isStartPage,
            blockTrackers = preferences.blockTrackers,
            cosmeticFilteringEnabled = preferences.cosmeticFilteringEnabled,
            blockedTrackersCount = activeTab?.blockedTrackersCount ?: 0,
            onToggleBlockTrackers = onToggleBlockTrackers,
            onToggleCosmeticFiltering = onToggleCosmeticFiltering,
            onReloadActivePage = viewModel::reloadOrStop,
            onDismiss = onDismissToolsSheet,
            onModuleClick = onModuleAction,
            siteUnblockMode = preferences.siteUnblockMode,
            onToggleSiteUnblock = viewModel::toggleSiteUnblockQuick,
            activePopupExtensions = activePopupExtensions,
            onOpenExtensionPopup = onOpenExtensionPopup,
            hasMinimizedMiniBrowser = miniBrowserState.hasActiveSession && !miniBrowserState.isSheetVisible,
            onOpenMiniBrowser = { onOpenMiniBrowser(null) }
        )
    }

    if (miniBrowserState.isSheetVisible && !miniBrowserState.isPinned) {
        MiniBrowserSheet(
            context = context,
            miniState = miniBrowserState,
            tabs = tabs,
            activeTabId = activeTab?.id.orEmpty(),
            speedDialItems = speedDialItems,
            preferences = preferences,
            viewModel = viewModel,
            sessionPool = sessionPool,
            onContextMenuRequested = onContextMenuRequested,
            onDownloadRequestDetailed = onDownloadRequestDetailed,
            onInstallExtensionFromUrl = onInstallExtensionFromUrl,
            onGeckoViewChanged = onMiniGeckoViewChanged
        )
    }

    contextMenuTarget?.let { target ->
        WebContextMenuSheet(
            target = target,
            onOpenInCurrentTab = { url -> viewModel.loadUrlInActiveTab(url) },
            onOpenInNewTab = { url, isIncognito ->
                val inheritFromActive = activeTab != null && activeTab.isIncognito == isIncognito
                val inheritedGroupId = if (inheritFromActive) activeTab.groupId else null
                val inheritSandbox = inheritFromActive && !isIncognito
                viewModel.openUrlInNewTab(
                    url = url,
                    isIncognito = isIncognito,
                    groupId = inheritedGroupId,
                    sandboxId = if (inheritSandbox) activeTab.sandboxId else null,
                    sandboxName = if (inheritSandbox) activeTab.sandboxName else null,
                    sandboxProfileName = if (inheritSandbox) activeTab.sandboxProfileName else null,
                    sandboxColorHex = if (inheritSandbox) activeTab.sandboxColorHex else null
                )
            },
            onOpenInMiniBrowser = { url -> onOpenMiniBrowser(url) },
            onSelectText = {
                val clip = target.linkText?.takeIf { it.isNotBlank() }
                    ?: target.imageAlt?.takeIf { it.isNotBlank() }
                    ?: target.primaryUrl
                if (!clip.isNullOrBlank()) {
                    copyTextToClipboard(context, "Selection", clip)
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.msg_selection_copied))
                    }
                } else {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.msg_no_selection))
                    }
                }
            },
            onSearchText = { query ->
                val searchUrl = UrlUtils.resolveInputToUrl(query, preferences.searchEngine)
                val inheritSandbox = activeTab != null && !activeTab.isIncognito
                viewModel.openUrlInNewTab(
                    url = searchUrl,
                    sandboxId = if (inheritSandbox) activeTab.sandboxId else null,
                    sandboxName = if (inheritSandbox) activeTab.sandboxName else null,
                    sandboxProfileName = if (inheritSandbox) activeTab.sandboxProfileName else null,
                    sandboxColorHex = if (inheritSandbox) activeTab.sandboxColorHex else null
                )
            },
            onDownloadUrl = { url ->
                onRequestDownload(url, null, null)
            },
            onConvertDownloadImage = imageExportFeature?.let {
                { imgUrl ->
                    val headers = activeTab?.url?.takeIf { it.isNotBlank() }?.let { mapOf("Referer" to it) }.orEmpty()
                    imageExportTarget = ImageExportSheetTarget(
                        url = imgUrl,
                        fileName = DownloadUriHelper.safeGuessFileName(imgUrl, null, null),
                        requestHeaders = headers,
                        isPrivateTab = activeTab?.isIncognito == true
                    )
                }
            },
            onSetAsBackgroundImage = { imageUrl ->
                pendingWallpaperAdjust = WallpaperAdjustInput.WebUrl(imageUrl)
            },
            onSaveBookmark = onSaveBookmark,
            onCollectImage = { title, imageUrl ->
                onCollectImage(title, imageUrl, activeTab?.url.orEmpty())
            },
            onScrapeImages = onScrapeImages,
            onPinToHome = { title, url ->
                viewModel.addSpeedDialShortcut(title, url)
            },
            onShowMessage = { msg ->
                coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
            },
            onDismiss = onDismissContextMenu
        )
    }

    pendingDownload?.let { request ->
        val requestHeaders = remember(request) {
            buildMap {
                request.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                request.refererUrl?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
                request.cookieHeader?.takeIf { it.isNotBlank() }?.let { put("Cookie", it) }
            }
        }
        var confirmImageConfig by remember(request) { mutableStateOf(ImageExportConfig()) }
        DownloadConfirmSheet(
            initialUrl = request.url,
            initialFileName = request.suggestedFileName,
            initialMimeType = request.mimeType,
            preferences = preferences,
            allowEditingUrl = false,
            stagedFilePath = request.stagedFilePath,
            knownSizeBytes = request.knownSizeBytes,
            requestHeaders = requestHeaders,
            imageExportFeature = imageExportFeature,
            selectedImageConfig = confirmImageConfig,
            onImageConfigChanged = { confirmImageConfig = it },
            onOpenCustomImageExport = { u, name, mime, cfg, fUri, fLabel, wifi ->
                onDismissPendingDownload(false)
                imageExportTarget = ImageExportSheetTarget(
                    u, name, mime, request.stagedFilePath, requestHeaders,
                    activeTab?.isIncognito == true, cfg, fUri, fLabel, wifi
                )
            },
            onConfirmImageExport = { u, name, mime, cfg, fUri, fLabel, wifi ->
                val feature = imageExportFeature ?: return@DownloadConfirmSheet
                val target = ImageExportSheetTarget(
                    u, name, mime, request.stagedFilePath, requestHeaders,
                    activeTab?.isIncognito == true, cfg, fUri, fLabel, wifi
                )
                onDismissPendingDownload(false)
                launchImageExportDownload(
                    context = context, feature = feature, target = target, fileName = name, config = cfg,
                    preferences = preferences, coroutineScope = coroutineScope, snackbarHostState = snackbarHostState,
                    onEnqueueDownload = onEnqueueDownload,
                    onStart = { coroutineScope.launch { snackbarHostState.showSnackbar(context.getString(R.string.image_export_converting)) } },
                    onFailure = { msg -> coroutineScope.launch { snackbarHostState.showSnackbar(msg) } },
                    discardInputStagingOnError = true
                )
            },
            onFolderPicked = onDownloadFolderPicked,
            onConfirmBeforeDownloadChanged = onConfirmBeforeDownloadChanged,
            onConfirmStart = { url, fileName, mimeType, chunkCount, folderUri, folderLabel, wifiOnly ->
                onEnqueueDownload(
                    url, fileName, mimeType, chunkCount, folderUri, folderLabel, wifiOnly,
                    activeTab?.isIncognito == true, request.stagedFilePath,
                    request.userAgent, request.refererUrl, request.cookieHeader
                )
                onDismissPendingDownload(false)
                val queuedMsg = if (chunkCount > 1) {
                    "Download queued: $fileName (${chunkCount}x chunks)"
                } else {
                    "Download queued: $fileName"
                }
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(queuedMsg)
                }
            },
            onDismiss = { onDismissPendingDownload(true) }
        )
    }

    pendingWallpaperAdjust?.let { input ->
        WallpaperAdjustDialog(
            input = input,
            onSaved = { savedExternalPath ->
                pendingWallpaperAdjust = null
                viewModel.updateStartWallpaperUri(savedExternalPath)
            },
            onError = { errMsg ->
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        "${context.getString(R.string.msg_background_failed)}: $errMsg"
                    )
                }
            },
            onDismiss = { pendingWallpaperAdjust = null }
        )
    }

    if (showSandboxPicker) {
        val currentUrl = activeTab?.url.orEmpty()
        SandboxPickerDialog(
            currentUrl = currentUrl,
            activeSandboxId = activeTab?.sandboxId,
            sandboxes = sandboxes,
            isMultiProfileSupported = remember { SandboxProfileEngine.isMultiProfileSupported() },
            onSelectSandbox = { sandbox ->
                onBeforeTabLeave()
                val targetUrl = if (UrlUtils.isStartPage(currentUrl)) sandbox.startUrl else currentUrl
                viewModel.openUrlInSandbox(targetUrl, sandbox)
            },
            onOpenInDefaultProfile = {
                onBeforeTabLeave()
                val targetUrl = if (UrlUtils.isStartPage(currentUrl)) UrlUtils.START_PAGE_URL else currentUrl
                viewModel.openUrlInNewTab(targetUrl, isIncognito = false)
            },
            onCreateNewSandbox = onShowCreateSandboxDialog,
            onManageSandboxes = onOpenSandboxesManager,
            onDismiss = onDismissSandboxPicker
        )
    }

    if (showCreateSandboxDialog) {
        val currentUrl = activeTab?.url.orEmpty()
        val host = UrlUtils.extractHost(currentUrl).removePrefix("www.")
        val suggestedColor = SandboxPresets.colors[sandboxes.size % SandboxPresets.colors.size].colorHex
        CreateEditSandboxDialog(
            prefillSiteUrl = if (UrlUtils.isStartPage(currentUrl)) "" else currentUrl,
            suggestedName = if (host.isNotBlank()) "$host (${sandboxes.size + 1})" else "",
            suggestedColorHex = suggestedColor,
            confirmLabel = "Create & Open",
            onConfirm = { name, siteUrl, colorHex, iconKey, keepLongTerm ->
                onDismissCreateSandboxDialog()
                val targetUrl = siteUrl.ifBlank { currentUrl }
                viewModel.createSandboxAndOpenUrl(
                    name = name,
                    targetUrl = targetUrl,
                    colorHex = colorHex,
                    iconKey = iconKey,
                    keepLongTerm = keepLongTerm,
                    openNow = true
                )
            },
            onDismiss = onDismissCreateSandboxDialog
        )
    }

    autofillPrompt?.let { prompt ->
        val protonStatus = remember(prompt.pageUrl) { protonPassIntegration.getStatus() }
        val systemAutofillStatus = remember(prompt.tabId, preferences.systemAutofillEnabled) {
            SystemAutofillHelper.getStatus(context)
        }
        val allowSystemTrigger = preferences.systemAutofillEnabled &&
            systemAutofillStatus.isExternalProviderActive &&
            (!prompt.isIncognito || preferences.systemAutofillInPrivateTabs)
        val activeSandbox = remember(activeTab?.sandboxId, sandboxes) {
            activeTab?.sandboxId?.let { id -> sandboxes.firstOrNull { it.id == id } }
        }
        BrowserAutofillPromptSheet(
            request = prompt,
            sessionProvider = {
                if (prompt.tabId == MINI_BROWSER_SESSION_ID) {
                    sessionPool.getMiniSessionIfPresent()
                } else {
                    sessionPool.getSessionIfPresent(prompt.tabId)
                }
            },
            coordinator = passwordCoordinator,
            localVaultRepository = localVaultRepository,
            biometricHelper = biometricHelper,
            protonPassIntegration = protonPassIntegration,
            protonStatus = protonStatus,
            biometricEnabled = vaultSecuritySettings.biometricEnabled,
            activeSandbox = activeSandbox,
            onCredentialSelectedInSandbox = { sandboxId, credId ->
                viewModel.bindSandboxPreferredCredential(sandboxId, credId)
            },
            showSystemAutofillAction = allowSystemTrigger,
            onUseSystemAutofill = {
                passwordCoordinator.suppressFormFocusTemporarily(prompt.tabId)
                passwordCoordinator.dismissAutofillPrompt()
                if (prompt.tabId == MINI_BROWSER_SESSION_ID) {
                    miniGeckoView?.requestSystemAutofillWhenFocused { triggered ->
                        if (!triggered) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    context.getString(R.string.autofill_trigger_unavailable)
                                )
                            }
                        }
                    }
                } else {
                    onTriggerSystemAutofill()
                }
            }
        )
    }

    pendingSavePrompt?.let { saveRequest ->
        SaveOrUpdateCredentialDialog(
            request = saveRequest,
            onConfirmSave = { title, saveAsNew ->
                passwordCoordinator.confirmSave(title, saveAsNew)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("Saved to Local Vault")
                }
            },
            onConfirmSaveEdited = { title, username, password, saveAsNew ->
                passwordCoordinator.confirmSave(
                    title = title,
                    saveAsNew = saveAsNew,
                    editedUsername = username,
                    editedPassword = password
                )
                val msg = if (saveRequest.existingCredentialId != null && !saveAsNew) {
                    "Updated in Local Vault"
                } else {
                    "Saved to Local Vault"
                }
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(msg)
                }
            },
            onNeverForSite = {
                passwordCoordinator.neverSaveForPendingSite()
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("Added ${saveRequest.domain} to Never Save list")
                }
            },
            onDismiss = passwordCoordinator::dismissSavePrompt
        )
    }

    if (showMediaDetector && mediaDownloaderFeature != null) {
        val currentUrl = activeTab?.url.orEmpty()
        val currentTitle = activeTab?.title.orEmpty()
        val isPrivate = activeTab?.isIncognito == true
        val controller = remember(mediaDownloaderFeature) {
            MediaDetectorController(
                feature = mediaDownloaderFeature,
                scope = coroutineScope,
                onNotify = { msg ->
                    coroutineScope.launch { snackbarHostState.showSnackbar(msg) }
                }
            )
        }
        val mediaState by controller.detectionState.collectAsStateWithLifecycle()
        val filterMode by controller.filterMode.collectAsStateWithLifecycle()
        val transferStates by controller.transferStates.collectAsStateWithLifecycle()
        val batchQueueing by controller.batchQueueing.collectAsStateWithLifecycle()

        LaunchedEffect(activeTab?.id, currentUrl) {
            val session = activeTab?.id?.let { sessionPool.getSessionIfPresent(it) }
            controller.startScan(
                pageUrl = currentUrl,
                pageTitle = currentTitle,
                isPrivateTab = isPrivate,
                session = session
            )
        }

        DisposableEffect(controller) {
            onDispose { controller.clear() }
        }

        MediaDetectorSheet(
            state = mediaState,
            filterMode = filterMode,
            transferStates = transferStates,
            isPrivateTab = isPrivate,
            batchQueueing = batchQueueing,
            onSelectFilter = controller::selectFilter,
            onSelectQuality = controller::selectQuality,
            onDownloadItem = { item -> controller.startDownload(item, isPrivate) },
            onCancelItem = controller::cancelDownload,
            onDownloadAllImages = { controller.downloadAllImages(isPrivate) },
            onRescan = {
                val session = activeTab?.id?.let { sessionPool.getSessionIfPresent(it) }
                controller.startScan(
                    pageUrl = currentUrl,
                    pageTitle = currentTitle,
                    isPrivateTab = isPrivate,
                    session = session
                )
            },
            onConvertImage = imageExportFeature?.let {
                { item ->
                    val opt = item.selectedOption
                    val headers = buildMap {
                        item.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                        item.refererUrl?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
                    }
                    controller.clear()
                    onDismissMediaDetector()
                    imageExportTarget = ImageExportSheetTarget(
                        url = opt.url,
                        fileName = item.title,
                        mimeType = opt.mimeType,
                        requestHeaders = headers,
                        isPrivateTab = isPrivate
                    )
                }
            },
            onDismiss = {
                controller.clear()
                onDismissMediaDetector()
            }
        )
    }

    ImageExportSheetHost(
        context = context,
        feature = imageExportFeature,
        target = imageExportTarget,
        preferences = preferences,
        coroutineScope = coroutineScope,
        snackbarHostState = snackbarHostState,
        onEnqueueDownload = onEnqueueDownload,
        onDismiss = { imageExportTarget = null }
    )

    if (showReaderMode) {
        val currentUrl = activeTab?.url.orEmpty()
        val currentTitle = activeTab?.title.orEmpty()
        var readerState by remember(activeTab?.id, currentUrl) {
            mutableStateOf<ReaderLoadState>(ReaderLoadState.Loading)
        }
        var retryToken by remember { mutableStateOf(0) }

        LaunchedEffect(activeTab?.id, currentUrl, retryToken) {
            if (!ReaderModeExtractor.isLikelyReadablePage(currentUrl)) {
                readerState = ReaderLoadState.Empty(
                    context.getString(R.string.reader_empty_unsupported)
                )
                return@LaunchedEffect
            }
            readerState = ReaderLoadState.Loading
            val session = activeTab?.id?.let { sessionPool.getSessionIfPresent(it) }
            if (session == null) {
                readerState = ReaderLoadState.Error(
                    context.getString(R.string.reader_error_no_session)
                )
                return@LaunchedEffect
            }
            val rawPayload = withTimeoutOrNull(4_500L) {
                suspendCancellableCoroutine<String?> { cont ->
                    val cancelHandle = session.extractReaderArticle { payload ->
                        if (cont.isActive) cont.resume(payload)
                    }
                    cont.invokeOnCancellation { cancelHandle() }
                }
            }
            val article = ReaderModeExtractor.parsePayload(
                rawJson = rawPayload,
                fallbackUrl = currentUrl,
                fallbackTitle = currentTitle
            )
            readerState = when {
                article != null -> ReaderLoadState.Ready(article)
                rawPayload == null -> ReaderLoadState.Error(
                    context.getString(R.string.reader_error_timeout)
                )
                else -> ReaderLoadState.Empty(
                    context.getString(R.string.reader_empty_no_article)
                )
            }
        }

        ReaderModeOverlay(
            state = readerState,
            settings = readerSettings,
            onSettingsChanged = { readerSettings = it },
            onRetry = { retryToken++ },
            onCopyText = { article ->
                copyTextToClipboard(context, article.title, ReaderModeExtractor.formatPlainText(article))
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.reader_copied_message))
                }
            },
            onShareArticle = { article ->
                OrbitShareHelper.shareWithChooser(
                    context = context,
                    title = article.title,
                    text = article.url.ifBlank { ReaderModeExtractor.formatPlainText(article) }
                )
            },
            onDismiss = onDismissReaderMode
        )
    }

    if (showQrCodeSheet) {
        QrCodeSheet(
            initialUrl = activeTab?.url.orEmpty(),
            initialTab = qrInitialTab,
            onOpenUrl = { url -> viewModel.loadUrlInActiveTab(url) },
            onOpenUrlInNewTab = { url ->
                val isPrivate = activeTab?.isIncognito == true
                viewModel.openUrlInNewTab(
                    url = url,
                    isIncognito = isPrivate,
                    groupId = activeTab?.groupId,
                    sandboxId = if (isPrivate) null else activeTab?.sandboxId,
                    sandboxName = if (isPrivate) null else activeTab?.sandboxName,
                    sandboxProfileName = if (isPrivate) null else activeTab?.sandboxProfileName,
                    sandboxColorHex = if (isPrivate) null else activeTab?.sandboxColorHex
                )
            },
            onSearchText = { query ->
                val searchUrl = UrlUtils.resolveInputToUrl(query, preferences.searchEngine)
                viewModel.loadUrlInActiveTab(searchUrl)
            },
            onCopyText = { text ->
                if (text.isNotBlank()) {
                    copyTextToClipboard(context, "QR", text)
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.qr_copied_message))
                    }
                }
            },
            onShareText = { text ->
                if (text.isNotBlank()) {
                    OrbitShareHelper.shareWithChooser(context, null, text)
                }
            },
            onNotify = { message ->
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(message)
                }
            },
            onDismiss = onDismissQrCodeSheet
        )
    }
}
