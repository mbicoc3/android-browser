package com.example.feature.browser.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.core.webengine.EngineChromeUiHandlers
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.GeckoWebEngineSession
import com.example.core.webengine.OrbitGeckoView
import com.example.core.webengine.OrbitSessionPool
import com.example.feature.browser.model.MINI_BROWSER_SESSION_ID
import com.example.feature.browser.model.MiniWebCommand
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel

@Composable
internal fun BrowserMiniCommandsEffect(
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool
) {
    LaunchedEffect(viewModel, sessionPool) {
        viewModel.miniCommands.collect { cmd ->
            when (cmd) {
                is MiniWebCommand.LoadUrl -> {
                    sessionPool.getMiniSessionIfPresent()?.let { session ->
                        viewModel.clearMiniPendingLoad(cmd.url)
                        session.loadUrl(cmd.url)
                    }
                }
                MiniWebCommand.Reload -> sessionPool.getMiniSessionIfPresent()?.reload()
                MiniWebCommand.StopLoading -> sessionPool.getMiniSessionIfPresent()?.stopLoading()
                MiniWebCommand.GoBack -> sessionPool.getMiniSessionIfPresent()?.goBack()
                MiniWebCommand.GoForward -> sessionPool.getMiniSessionIfPresent()?.goForward()
                is MiniWebCommand.SetDesktopMode -> {
                    sessionPool.setMiniDesktopMode(cmd.enabled, viewModel.uiState.value.preferences)
                }
                is MiniWebCommand.FindAll -> sessionPool.getMiniSessionIfPresent()?.findAllAsync(cmd.query)
                is MiniWebCommand.FindNext -> sessionPool.getMiniSessionIfPresent()?.findNext(cmd.forward)
                MiniWebCommand.ClearFind -> sessionPool.getMiniSessionIfPresent()?.clearMatches()
                MiniWebCommand.Destroy -> sessionPool.destroyMiniSession()
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun MiniBrowserGeckoViewport(
    context: Context,
    isIncognito: Boolean,
    isDesktopMode: Boolean,
    hasActiveSession: Boolean,
    url: String,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    sessionPool: OrbitSessionPool,
    surfaceColorArgb: Int,
    activePopupWrapper: GeckoWebEngineSession?,
    chromeHandlers: EngineChromeUiHandlers,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequestDetailed: (EngineDownloadRequest) -> Unit,
    onGeckoViewChanged: (OrbitGeckoView?) -> Unit
) {
    val stableAutofillApplied = androidx.compose.runtime.remember(sessionPool) {
        { sessionPool.markExternalSystemAutofillApplied(MINI_BROWSER_SESSION_ID) }
    }
    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .testTag("mini_browser_geckoview"),
        factory = { ctx ->
            OrbitGeckoView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                coverUntilFirstPaint(surfaceColorArgb)
                suppressConsumedTopBottomInsets = true
                suppressConsumedImeInset = true
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE -> {
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    false
                }
                onGeckoViewChanged(this)
            }
        },
        update = { geckoView ->
            onGeckoViewChanged(geckoView)
            val session = sessionPool.getOrCreateMiniSession(
                context = context,
                isIncognito = isIncognito,
                preferences = preferences,
                callbacks = viewModel.miniSessionCallbacks,
                isDesktopMode = isDesktopMode,
                onContextMenuRequested = onContextMenuRequested,
                chromeUiHandlers = chromeHandlers,
                onDownloadRequestDetailed = onDownloadRequestDetailed
            )
            session.resumeSession()
            val pendingUrl = viewModel.consumeMiniPendingLoad()
            val effectiveAutofillUrl = pendingUrl?.takeIf { !UrlUtils.isStartPage(it) }
                ?: session.currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
                ?: url
            geckoView.syncAutofillPolicy(
                enabled = preferences.systemAutofillEnabled,
                isIncognito = isIncognito,
                allowInPrivate = preferences.systemAutofillInPrivateTabs,
                url = effectiveAutofillUrl
            )
            geckoView.onSystemAutofillApplied = stableAutofillApplied

            val miniWrapper = session as? GeckoWebEngineSession
            val displayWrapper = activePopupWrapper ?: miniWrapper
            if (activePopupWrapper != null) {
                miniWrapper?.keepAliveWithoutFocus()
                activePopupWrapper.resumeSession()
            }
            if (displayWrapper != null && !displayWrapper.isClosedOrDestroyed) {
                displayWrapper.syncExternalOpenStateIfNeeded()
                val forceRebind = displayWrapper.consumeDisplayRebindPending()
                val swapped = geckoView.session !== displayWrapper.geckoSession
                if (swapped || forceRebind) {
                    if (geckoView.session != null) {
                        runCatching { geckoView.releaseSession() }
                    }
                    if (!displayWrapper.hasPaintedForCurrentOpen || swapped || forceRebind) {
                        runCatching { geckoView.coverUntilFirstPaint(surfaceColorArgb) }
                    }
                    geckoView.setSession(displayWrapper.geckoSession)
                    if (forceRebind) {
                        geckoView.post {
                            if (geckoView.session === displayWrapper.geckoSession && geckoView.isAttachedToWindow) {
                                geckoView.refreshSurfaceIfAttached(minIntervalMs = 150L)
                            }
                        }
                    }
                }
                displayWrapper.attachGeckoView(geckoView)
            }

            if (activePopupWrapper == null) {
                if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                    session.loadUrl(pendingUrl)
                } else if (session.currentUrl.isNullOrBlank() &&
                    hasActiveSession &&
                    !UrlUtils.isStartPage(url) &&
                    session.lastDispatchedUrl != url
                ) {
                    session.loadUrl(url)
                }
            }
        },
        onRelease = { geckoView ->
            onGeckoViewChanged(null)
            geckoView.onSystemAutofillApplied = null
            activePopupWrapper?.detachGeckoView(geckoView)
            (sessionPool.getMiniSessionIfPresent() as? GeckoWebEngineSession)?.detachGeckoView(geckoView)
            runCatching { geckoView.releaseSession() }
            sessionPool.getMiniSessionIfPresent()?.pauseSession()
        }
    )
}
