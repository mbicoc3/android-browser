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
import com.example.feature.browser.model.MiniBrowserUiState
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
    miniState: MiniBrowserUiState,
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
                isIncognito = miniState.isIncognito,
                preferences = preferences,
                callbacks = viewModel.miniSessionCallbacks,
                isDesktopMode = miniState.isDesktopMode,
                onContextMenuRequested = onContextMenuRequested,
                chromeUiHandlers = chromeHandlers,
                onDownloadRequestDetailed = onDownloadRequestDetailed
            )
            session.resumeSession()
            val pendingUrl = viewModel.consumeMiniPendingLoad()
            val effectiveAutofillUrl = pendingUrl?.takeIf { !UrlUtils.isStartPage(it) }
                ?: session.currentUrl?.takeIf { !UrlUtils.isStartPage(it) }
                ?: miniState.url
            geckoView.syncAutofillPolicy(
                enabled = preferences.systemAutofillEnabled,
                isIncognito = miniState.isIncognito,
                allowInPrivate = preferences.systemAutofillInPrivateTabs,
                url = effectiveAutofillUrl
            )
            geckoView.onSystemAutofillApplied = {
                sessionPool.markExternalSystemAutofillApplied(MINI_BROWSER_SESSION_ID)
            }

            val miniWrapper = session as? GeckoWebEngineSession
            val displayWrapper = activePopupWrapper ?: miniWrapper
            if (activePopupWrapper != null) {
                miniWrapper?.keepAliveWithoutFocus()
                activePopupWrapper.resumeSession()
            }
            if (displayWrapper != null && !displayWrapper.isClosedOrDestroyed) {
                displayWrapper.syncExternalOpenStateIfNeeded()
                if (geckoView.session !== displayWrapper.geckoSession) {
                    if (geckoView.session != null) {
                        runCatching { geckoView.releaseSession() }
                    }
                    geckoView.setSession(displayWrapper.geckoSession)
                }
                displayWrapper.attachGeckoView(geckoView)
            }

            if (activePopupWrapper == null) {
                if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                    session.loadUrl(pendingUrl)
                } else if (session.currentUrl.isNullOrBlank() &&
                    miniState.hasActiveSession &&
                    !UrlUtils.isStartPage(miniState.url) &&
                    session.lastDispatchedUrl != miniState.url
                ) {
                    session.loadUrl(miniState.url)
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
