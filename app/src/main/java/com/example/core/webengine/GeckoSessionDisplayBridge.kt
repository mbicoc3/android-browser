package com.example.core.webengine

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import java.lang.ref.WeakReference

/**
 * Manages the weakly-held [GeckoView] attachment, safe main-thread display rebinding,
 * surface refreshes, and release during session teardown for [GeckoWebEngineSession].
 */
internal class GeckoSessionDisplayBridge(
    private val mainHandler: Handler,
    private val fallbackContext: Context
) {
    @Volatile
    private var attachedGeckoViewRef: WeakReference<GeckoView>? = null

    fun currentView(): GeckoView? = attachedGeckoViewRef?.get()

    fun printContext(): Context = attachedGeckoViewRef?.get()?.context ?: fallbackContext

    fun isViewAttached(): Boolean = attachedGeckoViewRef?.get() != null

    /** Returns true when the attached view reference actually changed. */
    fun attach(view: GeckoView?): Boolean {
        val previous = attachedGeckoViewRef?.get()
        val changed = previous !== view
        attachedGeckoViewRef = view?.let { WeakReference(it) }
        return changed
    }

    /** Returns true if [view] was the currently attached view and was cleared. */
    fun detach(view: GeckoView): Boolean {
        if (attachedGeckoViewRef?.get() === view) {
            attachedGeckoViewRef = null
            return true
        }
        return false
    }

    fun rebindIfNeeded(
        geckoSession: GeckoSession,
        isDestroyed: () -> Boolean,
        needsDisplayRebind: () -> Boolean,
        onRebindConsumed: () -> Unit,
        force: Boolean = false
    ) {
        if (isDestroyed()) return
        val perform = {
            val view = attachedGeckoViewRef?.get()
            if (view != null && !isDestroyed() && geckoSession.isOpen) {
                if (force || needsDisplayRebind() || view.session !== geckoSession) {
                    onRebindConsumed()
                    if (view.session != null) {
                        runCatching { view.releaseSession() }
                    }
                    runCatching { view.setSession(geckoSession) }
                    if (view is OrbitGeckoView) {
                        view.refreshSurfaceIfAttached()
                    } else {
                        view.requestLayout()
                        view.postInvalidateOnAnimation()
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) perform() else mainHandler.post { perform() }
    }

    fun refreshSurfaceAfterActivate(
        geckoSession: GeckoSession,
        isAppForeground: Boolean,
        hasCompositedSinceAttach: Boolean,
        needsDisplayRebind: Boolean
    ) {
        val view = attachedGeckoViewRef?.get()
        val needsSurfaceRefresh = view is OrbitGeckoView && (
            GeckoSessionRuntimeSupport.shouldRefreshSurfaceOnForeground(
                isAppForeground = isAppForeground,
                isViewAttached = view.isAttachedToWindow,
                hasCompositedSinceAttach = hasCompositedSinceAttach,
                needsDisplayRebind = needsDisplayRebind
            ) || view.session !== geckoSession
        )
        if (needsSurfaceRefresh) {
            view.refreshSurfaceIfAttached()
        } else {
            view?.postInvalidateOnAnimation()
        }
    }

    fun refreshAttachedSurface() {
        (attachedGeckoViewRef?.get() as? OrbitGeckoView)?.refreshSurfaceIfAttached()
    }

    fun releaseForDestroy(geckoSession: GeckoSession) {
        val attachedView = attachedGeckoViewRef?.get()
        attachedGeckoViewRef?.clear()
        attachedGeckoViewRef = null
        if (attachedView != null) {
            runCatching {
                if (attachedView.session === geckoSession) {
                    attachedView.releaseSession()
                }
            }
        }
    }
}
