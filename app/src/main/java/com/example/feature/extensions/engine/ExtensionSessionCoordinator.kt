package com.example.feature.extensions.engine

import android.os.Handler
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates per-tab [GeckoSession] WebExtension action/tab delegates, active tab resolution,
 * and action badge merging across live browser tabs.
 */
internal class ExtensionSessionCoordinator(
    private val mainHandler: Handler,
    private val onStateChanged: () -> Unit,
    private val onOpenPopup: (WebExtension, WebExtension.Action) -> GeckoResult<GeckoSession>?,
    private val onTogglePopup: (WebExtension, WebExtension.Action) -> GeckoResult<GeckoSession>?,
    private val onNavigateTabById: (String, String) -> Boolean = { _, _ -> false },
    private val onSelectTabById: (String) -> Unit,
    private val onCloseTabById: (String) -> Boolean
) {
    private val liveSessions = ConcurrentHashMap<String, WeakReference<GeckoSession>>()
    private val boundDelegates = ConcurrentHashMap<String, Pair<WeakReference<GeckoSession>, MutableSet<Int>>>()
    private val defaultActions = ConcurrentHashMap<String, WebExtension.Action>()
    private val tabActions = ConcurrentHashMap<String, ConcurrentHashMap<String, WebExtension.Action>>()

    @Volatile
    var activeTabId: String? = null
        private set

    fun registerSession(
        tabId: String,
        geckoSession: GeckoSession,
        isActive: Boolean,
        installedExtensions: Collection<WebExtension>
    ) {
        liveSessions[tabId] = WeakReference(geckoSession)
        if (boundDelegates[tabId]?.first?.get() !== geckoSession) {
            boundDelegates[tabId] = WeakReference(geckoSession) to ConcurrentHashMap.newKeySet()
        }
        if (isActive) {
            activeTabId = tabId
        }
        if (installedExtensions.isNotEmpty() || isActive) {
            mainHandler.post {
                val activeRef = liveSessions[tabId]?.get()
                if (activeRef === geckoSession) {
                    installedExtensions.forEach { ext ->
                        bindExtensionOnSessionIfNeeded(ext, tabId, geckoSession)
                    }
                }
                if (isActive && activeTabId == tabId) {
                    onStateChanged()
                }
            }
        }
    }

    fun onSessionActiveChanged(
        tabId: String,
        geckoSession: GeckoSession,
        isActive: Boolean
    ) {
        liveSessions[tabId] = WeakReference(geckoSession)
        var changed = false
        if (isActive) {
            if (activeTabId != tabId) {
                activeTabId = tabId
                changed = true
            }
        } else if (activeTabId == tabId) {
            activeTabId = null
            changed = true
        }
        if (changed) {
            onStateChanged()
        }
    }

    fun unregisterSession(tabId: String, geckoSession: GeckoSession) {
        val currentRef = liveSessions[tabId]?.get()
        if (currentRef == null || currentRef === geckoSession) {
            liveSessions.remove(tabId)
            boundDelegates.remove(tabId)
            tabActions.remove(tabId)
            if (activeTabId == tabId) {
                activeTabId = null
                onStateChanged()
            }
        }
    }

    fun getActiveSessionOrNull(): GeckoSession? = activeTabId?.let { liveSessions[it]?.get() }

    fun bindExtensionAcrossSessions(extension: WebExtension) {
        val iterator = liveSessions.entries.iterator()
        while (iterator.hasNext()) {
            val (tabId, ref) = iterator.next()
            val session = ref.get()
            if (session == null) {
                iterator.remove()
                boundDelegates.remove(tabId)
                tabActions.remove(tabId)
            } else {
                bindExtensionOnSessionIfNeeded(extension, tabId, session)
            }
        }
    }

    fun recordGlobalAction(
        extensionId: String,
        session: GeckoSession?,
        action: WebExtension.Action,
        isPageAction: Boolean
    ) {
        if (session == null) {
            if (isPageAction) {
                defaultActions.putIfAbsent(extensionId, action)
            } else {
                defaultActions[extensionId] = action
            }
        } else {
            val matchingTabId = findTabIdForSession(session)
            if (matchingTabId != null) {
                recordTabAction(matchingTabId, extensionId, action)
            } else if (isPageAction) {
                defaultActions.putIfAbsent(extensionId, action)
            } else {
                defaultActions[extensionId] = action
            }
        }
        onStateChanged()
    }

    fun removeExtension(extensionId: String, extensionIdentity: Int? = null) {
        defaultActions.remove(extensionId)
        tabActions.values.forEach { it.remove(extensionId) }
        if (extensionIdentity != null) {
            removeExtensionIdentity(extensionIdentity)
        }
    }

    fun removeExtensionIdentity(extensionIdentity: Int) {
        boundDelegates.values.forEach { (_, boundIds) ->
            boundIds.remove(extensionIdentity)
        }
    }

    fun resolveAction(extensionId: String): WebExtension.Action? {
        val defaultAction = defaultActions[extensionId]
        val tabAction = activeTabId?.let { tabActions[it]?.get(extensionId) }
        return when {
            tabAction != null && defaultAction != null -> runCatching {
                tabAction.withDefault(defaultAction)
            }.getOrDefault(tabAction)
            tabAction != null -> tabAction
            else -> defaultAction
        }
    }

    fun hasResolvedToolbarAction(extensionId: String): Boolean =
        resolveAction(extensionId)?.let { it.enabled != false } == true

    fun resolveHasActionPopup(extensionId: String, optionsPageUrl: String?): Boolean {
        val action = resolveAction(extensionId)
        return ExtensionActionStateHelper.resolveHasActionPopup(
            hasResolvedAction = action != null,
            actionEnabled = action?.enabled,
            optionsPageUrl = optionsPageUrl
        )
    }

    fun resolveBadgeText(extensionId: String): String? =
        ExtensionActionStateHelper.normalizeBadgeText(resolveAction(extensionId)?.badgeText)

    private fun bindExtensionOnSessionIfNeeded(
        extension: WebExtension,
        tabId: String,
        session: GeckoSession
    ) {
        val extIdentity = System.identityHashCode(extension)
        val entry = boundDelegates.compute(tabId) { _, existing ->
            if (existing?.first?.get() === session) {
                existing
            } else {
                WeakReference(session) to ConcurrentHashMap.newKeySet()
            }
        } ?: return
        if (!entry.second.add(extIdentity)) {
            return
        }
        bindExtensionOnSession(extension, tabId, session)
    }

    private fun bindExtensionOnSession(
        extension: WebExtension,
        tabId: String,
        session: GeckoSession
    ) {
        runCatching {
            val controller = session.webExtensionController
            controller.setActionDelegate(extension, object : WebExtension.ActionDelegate {
                override fun onBrowserAction(
                    ext: WebExtension,
                    targetSession: GeckoSession?,
                    action: WebExtension.Action
                ) {
                    recordTabAction(tabId, ext.id, action)
                    onStateChanged()
                }

                override fun onPageAction(
                    ext: WebExtension,
                    targetSession: GeckoSession?,
                    action: WebExtension.Action
                ) {
                    recordTabAction(tabId, ext.id, action)
                    onStateChanged()
                }

                override fun onOpenPopup(
                    ext: WebExtension,
                    action: WebExtension.Action
                ): GeckoResult<GeckoSession>? = onOpenPopup(ext, action)

                override fun onTogglePopup(
                    ext: WebExtension,
                    action: WebExtension.Action
                ): GeckoResult<GeckoSession>? = onTogglePopup(ext, action)
            })

            controller.setTabDelegate(extension, object : WebExtension.SessionTabDelegate {
                override fun onCloseTab(
                    source: WebExtension?,
                    targetSession: GeckoSession
                ): GeckoResult<AllowOrDeny> {
                    val closed = onCloseTabById(tabId)
                    return GeckoResult.fromValue(if (closed) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                }

                override fun onUpdateTab(
                    source: WebExtension,
                    targetSession: GeckoSession,
                    details: WebExtension.UpdateTabDetails
                ): GeckoResult<AllowOrDeny> {
                    mainHandler.post {
                        val nextUrl = details.url?.trim()?.takeIf { it.isNotEmpty() }
                        if (nextUrl != null) {
                            val handled = onNavigateTabById(tabId, nextUrl)
                            if (!handled) {
                                targetSession.loadUri(nextUrl)
                            }
                        }
                        if (details.active == true) {
                            onSelectTabById(tabId)
                        }
                    }
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }
            })
        }
    }

    private fun recordTabAction(
        tabId: String,
        extensionId: String,
        action: WebExtension.Action
    ) {
        val perTab = tabActions.getOrPut(tabId) { ConcurrentHashMap() }
        perTab[extensionId] = action
    }

    private fun findTabIdForSession(session: GeckoSession): String? {
        for ((tabId, ref) in liveSessions) {
            if (ref.get() === session) {
                return tabId
            }
        }
        return null
    }
}

internal object ExtensionActionStateHelper {
    fun normalizeBadgeText(rawBadge: String?): String? =
        rawBadge?.trim()?.takeIf { it.isNotEmpty() }?.take(8)

    fun resolveHasActionPopup(
        hasResolvedAction: Boolean,
        actionEnabled: Boolean?,
        optionsPageUrl: String?
    ): Boolean {
        if (hasResolvedAction) {
            return actionEnabled != false
        }
        return !optionsPageUrl.isNullOrBlank()
    }
}
