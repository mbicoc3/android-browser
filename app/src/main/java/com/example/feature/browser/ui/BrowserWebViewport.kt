package com.example.feature.browser.ui

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.core.common.UrlUtils
import com.example.core.datastore.BrowserPreferences
import com.example.feature.browser.model.BrowserTabModel
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.viewmodel.BrowserViewModel
import com.example.feature.browser.webview.OrbitPullRefreshWebView
import com.example.feature.browser.webview.OrbitWebPullRefreshOverlay
import com.example.feature.browser.webview.OrbitWebViewPool
import com.example.feature.browser.webview.PullRefreshCallbacks
import com.example.feature.browser.webview.WebChromeUiHandlers

@Composable
internal fun BrowserWebViewport(
    context: Context,
    activeTab: BrowserTabModel,
    isStartPage: Boolean,
    preferences: BrowserPreferences,
    viewModel: BrowserViewModel,
    webViewPool: OrbitWebViewPool,
    webChromeUiHandlers: WebChromeUiHandlers,
    pullRefreshCallbacks: PullRefreshCallbacks,
    canAllowHideBars: Boolean,
    showBars: Boolean,
    pullRefreshFraction: Float,
    isPullRefreshing: Boolean,
    onContextMenuRequested: (WebContextMenuTarget) -> Unit,
    onDownloadRequested: (String, String?, String?) -> Unit,
    onScrollBarsVisibilityChanged: (Boolean) -> Unit
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { container ->
            val webView = webViewPool.getOrCreate(
                context = context,
                tab = activeTab,
                preferences = preferences,
                callbacks = viewModel,
                onContextMenuRequested = onContextMenuRequested,
                onDownloadRequested = onDownloadRequested,
                webChromeUiHandlers = webChromeUiHandlers
            )
            (webView as? OrbitPullRefreshWebView)?.let { pullWebView ->
                pullWebView.pullRefreshEnabled = !isStartPage
                pullWebView.pullRefreshCallbacks = pullRefreshCallbacks
                pullWebView.scrollToHideEnabled = canAllowHideBars
                pullWebView.onScrollBarsVisibilityChanged = onScrollBarsVisibilityChanged
                pullWebView.syncBarsHiddenState(!showBars)
            }
            if (webView.parent !== container) {
                (webView.parent as? ViewGroup)?.removeView(webView)
                container.removeAllViews()
                container.addView(
                    webView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            val pendingUrl = viewModel.consumePendingLoad(activeTab.id)
            if (pendingUrl != null && !UrlUtils.isStartPage(pendingUrl)) {
                webView.loadUrl(pendingUrl)
            } else if (webView.url.isNullOrBlank() && !UrlUtils.isStartPage(activeTab.url)) {
                webView.loadUrl(activeTab.url)
            }
        }
    )
    OrbitWebPullRefreshOverlay(
        pullFraction = pullRefreshFraction,
        isRefreshing = isPullRefreshing
    )
}
