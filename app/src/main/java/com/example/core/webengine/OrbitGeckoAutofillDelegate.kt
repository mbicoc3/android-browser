package com.example.core.webengine

import com.example.core.common.UrlUtils
import org.mozilla.geckoview.Autofill
import org.mozilla.geckoview.GeckoSession

internal data class OrbitAutofillPolicy(
    val enabled: Boolean = true,
    val isIncognito: Boolean = false,
    val allowInPrivate: Boolean = false,
    val isWebPage: Boolean = false
) {
    val allowed: Boolean
        get() = enabled && isWebPage && (!isIncognito || allowInPrivate)

    companion object {
        fun forSession(
            enabled: Boolean,
            isIncognito: Boolean,
            allowInPrivate: Boolean,
            url: String?
        ): OrbitAutofillPolicy {
            val clean = url?.trim().orEmpty()
            val isWeb = clean.isNotEmpty() &&
                !UrlUtils.isStartPage(clean) &&
                !clean.startsWith("about:", ignoreCase = true) &&
                !clean.startsWith("moz-extension:", ignoreCase = true)
            return OrbitAutofillPolicy(
                enabled = enabled,
                isIncognito = isIncognito,
                allowInPrivate = allowInPrivate,
                isWebPage = isWeb
            )
        }
    }
}

/**
 * Privacy- and crash-hardened wrapper around GeckoView's platform [Autofill.Delegate]:
 * 1) Blocks OS autofill commit/save prompts in Incognito/Private sessions (routing to cancel).
 * 2) Guards GeckoView's `onNodeAdd` against `Objects.requireNonNull(focused)` NPE on dynamic SPAs.
 * 3) Suppresses virtual node notifications when autofill is disabled or non-webpage content is shown.
 */
internal class OrbitGeckoAutofillDelegate(
    private val delegateProvider: () -> Autofill.Delegate?,
    private val policyProvider: () -> OrbitAutofillPolicy,
    private val onFocusChanged: (Boolean) -> Unit = {}
) : Autofill.Delegate {

    override fun onSessionStart(session: GeckoSession) {
        val delegate = delegateProvider() ?: return
        if (!policyProvider().allowed) {
            runCatching { delegate.onSessionCancel(session) }
            return
        }
        runCatching { delegate.onSessionStart(session) }
    }

    override fun onSessionCommit(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        val delegate = delegateProvider() ?: return
        val policy = policyProvider()
        // Never allow OS autofill commit/save prompts inside Incognito tabs or disabled autofill states.
        if (!policy.allowed || policy.isIncognito) {
            runCatching { delegate.onSessionCancel(session) }
            return
        }
        runCatching { delegate.onSessionCommit(session, node, data) }
    }

    override fun onSessionCancel(session: GeckoSession) {
        onFocusChanged(false)
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onSessionCancel(session) }
    }

    override fun onNodeAdd(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        if (!policyProvider().allowed) return
        val afSession = runCatching { session.autofillSession }.getOrNull() ?: return
        // GeckoView$AndroidAutofillDelegate.onNodeAdd throws NPE if focused/focusedData is null.
        if (afSession.focused == null || afSession.focusedData == null) return
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onNodeAdd(session, node, data) }
    }

    override fun onNodeRemove(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        if (!policyProvider().allowed) return
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onNodeRemove(session, node, data) }
    }

    override fun onNodeUpdate(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        if (!policyProvider().allowed) return
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onNodeUpdate(session, node, data) }
    }

    override fun onNodeFocus(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        if (!policyProvider().allowed) return
        onFocusChanged(true)
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onNodeFocus(session, node, data) }
    }

    override fun onNodeBlur(
        session: GeckoSession,
        node: Autofill.Node,
        data: Autofill.NodeData
    ) {
        onFocusChanged(false)
        if (!policyProvider().allowed) return
        val delegate = delegateProvider() ?: return
        runCatching { delegate.onNodeBlur(session, node, data) }
    }
}
