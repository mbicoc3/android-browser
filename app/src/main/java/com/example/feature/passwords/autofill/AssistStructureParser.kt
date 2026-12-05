package com.example.feature.passwords.autofill

import android.app.assist.AssistStructure
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import androidx.annotation.RequiresApi
import com.example.feature.passwords.domain.DomainMatcher

/**
 * Bounded, null-safe parser for [AssistStructure] view hierarchies across native Android apps
 * and browsers. Rejects Orbit's own UI to avoid recursive triggers and restricts trusted web
 * domains strictly to known browser packages so untrusted apps cannot spoof `webDomain`.
 */
@RequiresApi(Build.VERSION_CODES.O)
object AssistStructureParser {

    private const val MAX_TRAVERSAL_NODES = 2_500

    private val TRUSTED_BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.microsoft.emmx",
        "com.microsoft.emmx.beta",
        "com.microsoft.emmx.dev",
        "com.brave.browser",
        "com.brave.browser_beta",
        "com.brave.browser_nightly",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.opera.gx",
        "com.opera.touch",
        "com.vivaldi.browser",
        "com.duckduckgo.mobile.android",
        "com.sec.android.app.sbrowser",
        "com.kiwibrowser.browser",
        "org.torproject.torbrowser",
        "com.yandex.browser"
    )

    private val EXCLUDED_KEYWORDS = listOf(
        "search", "query", "filter", "find", "captcha", "otp", "one_time", "one-time",
        "verification", "verify", "promo", "coupon", "voucher", "postal", "zip", "address"
    )

    private val USERNAME_KEYWORDS = listOf(
        "user", "username", "email", "e-mail", "login", "account", "identifier", "userid", "acct", "phone"
    )

    private val NEW_PASSWORD_KEYWORDS = listOf(
        "newpassword", "new_password", "new-password", "confirm", "retype", "repeat", "signup", "register"
    )

    internal data class AutofillNodeSource(
        val autofillId: AutofillId?,
        val autofillType: Int = View.AUTOFILL_TYPE_TEXT,
        val autofillHints: List<String> = emptyList(),
        val htmlTag: String? = null,
        val htmlAttributes: List<Pair<String, String>> = emptyList(),
        val inputType: Int = 0,
        val idEntry: String? = null,
        val hint: String? = null,
        val className: String? = null,
        val webDomain: String? = null,
        val webScheme: String? = null,
        val isFocused: Boolean = false,
        val textValue: String? = null,
        val children: List<AutofillNodeSource> = emptyList()
    )

    private fun AssistStructure.ViewNode.toSource(depth: Int = 0): AutofillNodeSource {
        val childSources = if (depth < 48 && childCount > 0) {
            buildList(childCount) {
                for (i in 0 until childCount) {
                    getChildAt(i)?.let { add(it.toSource(depth + 1)) }
                }
            }
        } else {
            emptyList()
        }
        val attrs = htmlInfo?.attributes?.mapNotNull { pair ->
            val k = pair.first ?: return@mapNotNull null
            val v = pair.second ?: return@mapNotNull null
            k to v
        }.orEmpty()
        val resolvedText = autofillValue?.let {
            if (it.isText) it.textValue.toString() else null
        } ?: text?.toString()
        val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) webScheme else null
        return AutofillNodeSource(
            autofillId = autofillId,
            autofillType = autofillType,
            autofillHints = autofillHints.orEmpty().mapNotNull { it },
            htmlTag = htmlInfo?.tag,
            htmlAttributes = attrs,
            inputType = inputType,
            idEntry = idEntry,
            hint = hint,
            className = className,
            webDomain = webDomain,
            webScheme = scheme,
            isFocused = isFocused,
            textValue = resolvedText,
            children = childSources
        )
    }

    fun isTrustedBrowserPackage(packageName: String?): Boolean {
        val clean = packageName?.trim()?.lowercase().orEmpty()
        return clean.isNotEmpty() && clean in TRUSTED_BROWSER_PACKAGES
    }

    fun parseStructure(
        structure: AssistStructure,
        selfPackageName: String
    ): ParsedAutofillForm? {
        val packageName = resolvePackageName(structure)
        if (packageName.isBlank() || packageName.equals(selfPackageName, ignoreCase = true)) {
            return null
        }
        val roots = buildList {
            for (i in 0 until structure.windowNodeCount) {
                structure.getWindowNodeAt(i).rootViewNode?.let { add(it.toSource()) }
            }
        }
        return parseNodeSources(packageName, roots, selfPackageName)
    }

    internal fun parseNodeSources(
        packageName: String,
        rootNodes: List<AutofillNodeSource>,
        selfPackageName: String
    ): ParsedAutofillForm? {
        if (packageName.isBlank() || packageName.equals(selfPackageName, ignoreCase = true)) {
            return null
        }

        val isBrowser = isTrustedBrowserPackage(packageName)
        val collector = Collector(isTrustedBrowser = isBrowser)

        for (root in rootNodes) {
            if (collector.visitedNodes >= MAX_TRAVERSAL_NODES) break
            traverseSource(root, collector, depth = 0)
        }

        val primaryPasswordId = collector.focusedPasswordId ?: collector.passwordIds.firstOrNull()
        val usernameId = collector.focusedUsernameId ?: collector.usernameId
        if (primaryPasswordId == null && usernameId == null) {
            return null
        }
        // Only match isolated username fields when explicit autofill hint/type flagged them
        // OR when a password field is also present on the screen.
        if (primaryPasswordId == null && !collector.hasStrongUsernameSignal) {
            return null
        }

        val appOrigin = DomainMatcher.nativeAppOrigin(packageName)
        val rawDomain = collector.webDomain?.trim().orEmpty()
        val scheme = collector.webScheme?.trim()?.lowercase()?.takeIf { it == "http" || it == "https" }
            ?: "https"
        val webOriginUrl = if (isBrowser && rawDomain.isNotBlank()) {
            val candidate = if (rawDomain.contains("://")) rawDomain else "$scheme://$rawDomain"
            DomainMatcher.parseOrigin(candidate)?.originKey
        } else {
            null
        }
        val webHost = webOriginUrl?.let { DomainMatcher.parseOrigin(it)?.host }

        return ParsedAutofillForm(
            packageName = packageName,
            isTrustedBrowser = isBrowser,
            webOriginUrl = webOriginUrl,
            webHost = webHost,
            appOriginUrl = appOrigin,
            usernameId = usernameId,
            usernameValue = collector.usernameValue,
            passwordIds = collector.passwordIds.distinct(),
            primaryPasswordId = primaryPasswordId,
            passwordValue = collector.passwordValue,
            focusedId = collector.focusedId,
            isNewOrChangePassword = collector.isNewOrChangePassword
        )
    }

    /**
     * Parses a multi-context [android.service.autofill.SaveRequest] history, merging username
     * from earlier screens if a split sign-in flow separated username and password steps.
     */
    fun parseForSave(
        structures: List<AssistStructure>,
        selfPackageName: String
    ): ParsedAutofillForm? {
        if (structures.isEmpty()) return null
        val parsedList = structures.mapNotNull { parseStructure(it, selfPackageName) }
        return mergeParsedSaveContexts(parsedList)
    }

    internal fun parseNodeSourcesForSave(
        entries: List<Pair<String, List<AutofillNodeSource>>>,
        selfPackageName: String
    ): ParsedAutofillForm? {
        if (entries.isEmpty()) return null
        val parsedList = entries.mapNotNull { (pkg, roots) ->
            parseNodeSources(pkg, roots, selfPackageName)
        }
        return mergeParsedSaveContexts(parsedList)
    }

    private fun mergeParsedSaveContexts(parsedList: List<ParsedAutofillForm>): ParsedAutofillForm? {
        val last = parsedList.lastOrNull() ?: return null
        val resolvedPassword = parsedList.asReversed()
            .firstNotNullOfOrNull { it.passwordValue?.takeIf { pw -> pw.isNotEmpty() } }
            ?: return null
        val resolvedUsername = parsedList.asReversed()
            .firstNotNullOfOrNull { it.usernameValue?.trim()?.takeIf { u -> u.isNotEmpty() } }
        val resolvedOrigin = parsedList.asReversed()
            .firstNotNullOfOrNull { it.webOriginUrl }
            ?: last.webOriginUrl
        val resolvedHost = parsedList.asReversed()
            .firstNotNullOfOrNull { it.webHost }
            ?: last.webHost

        return last.copy(
            webOriginUrl = resolvedOrigin,
            webHost = resolvedHost,
            usernameValue = resolvedUsername,
            passwordValue = resolvedPassword
        )
    }

    private fun resolvePackageName(structure: AssistStructure): String {
        val componentPkg = structure.activityComponent?.packageName?.trim().orEmpty()
        if (componentPkg.isNotEmpty()) return componentPkg
        for (i in 0 until structure.windowNodeCount) {
            val idPkg = structure.getWindowNodeAt(i).rootViewNode?.idPackage?.trim().orEmpty()
            if (idPkg.isNotEmpty() && idPkg != "android") return idPkg
        }
        return ""
    }

    private fun traverseSource(
        node: AutofillNodeSource,
        collector: Collector,
        depth: Int
    ) {
        if (collector.visitedNodes >= MAX_TRAVERSAL_NODES || depth > 48) return
        collector.visitedNodes++

        if (collector.isTrustedBrowser) {
            val domain = node.webDomain?.trim()
            if (!domain.isNullOrEmpty() && collector.webDomain == null) {
                collector.webDomain = domain
                collector.webScheme = node.webScheme
            }
        }

        inspectLeafSource(node, collector)

        for (child in node.children) {
            if (collector.visitedNodes >= MAX_TRAVERSAL_NODES) break
            traverseSource(child, collector, depth + 1)
        }
    }

    private fun inspectLeafSource(node: AutofillNodeSource, collector: Collector) {
        val autofillId = node.autofillId ?: return
        val hints = node.autofillHints.map { it.trim().lowercase() }
        val htmlTag = node.htmlTag?.lowercase()
        val htmlType = node.htmlAttributes
            .firstOrNull { it.first.equals("type", ignoreCase = true) }
            ?.second?.trim()?.lowercase()
        val htmlAutocomplete = node.htmlAttributes
            .firstOrNull { it.first.equals("autocomplete", ignoreCase = true) }
            ?.second?.trim()?.lowercase()
        val inputType = node.inputType
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val idAndHintText = buildString {
            node.idEntry?.let { append(it).append(' ') }
            node.hint?.let { append(it).append(' ') }
            node.htmlAttributes.forEach { (k, v) ->
                if (k.equals("name", true) || k.equals("id", true) || k.equals("placeholder", true)) {
                    append(v).append(' ')
                }
            }
        }.lowercase()

        if (node.isFocused) {
            collector.focusedId = autofillId
        }

        val hasEditCapability = node.autofillType == View.AUTOFILL_TYPE_TEXT ||
            htmlTag == "input" ||
            node.className?.contains("EditText", ignoreCase = true) == true ||
            hints.isNotEmpty()
        if (!hasEditCapability) return

        val textValue = node.textValue

        val isPasswordByHint = hints.any {
            it == View.AUTOFILL_HINT_PASSWORD ||
                it == "newpassword" ||
                it == "new-password" ||
                it == "current-password" ||
                it == "password"
        } || htmlAutocomplete == "current-password" || htmlAutocomplete == "new-password"
        val isPasswordByInputType = (inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val isPasswordByHtml = htmlTag == "input" && htmlType == "password"

        if (isPasswordByHint || isPasswordByInputType || isPasswordByHtml) {
            collector.passwordIds += autofillId
            if (node.isFocused) {
                collector.focusedPasswordId = autofillId
            }
            if (!textValue.isNullOrEmpty() && (collector.passwordValue.isNullOrEmpty() || node.isFocused)) {
                collector.passwordValue = textValue
            }
            if (hints.any { it == "newpassword" || it == "new-password" } ||
                htmlAutocomplete == "new-password" ||
                NEW_PASSWORD_KEYWORDS.any { idAndHintText.contains(it) } ||
                collector.passwordIds.size > 1
            ) {
                collector.isNewOrChangePassword = true
            }
            return
        }

        // Skip obvious search / OTP / promo / URL inputs
        if (EXCLUDED_KEYWORDS.any { idAndHintText.contains(it) }) {
            return
        }

        val isStrongUsername = hints.any {
            it == View.AUTOFILL_HINT_USERNAME ||
                it == View.AUTOFILL_HINT_EMAIL_ADDRESS ||
                it == "username" ||
                it == "email" ||
                it == "emailaddress" ||
                it == "email-address"
        } || htmlAutocomplete == "username" || htmlAutocomplete == "email" ||
            htmlType == "email" ||
            (inputClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                ))

        val isHeuristicUsername = USERNAME_KEYWORDS.any { idAndHintText.contains(it) } &&
            (htmlTag == "input" || node.className?.contains("EditText", ignoreCase = true) == true)

        if (isStrongUsername || isHeuristicUsername) {
            if (isStrongUsername) {
                collector.hasStrongUsernameSignal = true
            }
            if (collector.usernameId == null || isStrongUsername) {
                collector.usernameId = autofillId
            }
            if (node.isFocused) {
                collector.focusedUsernameId = autofillId
            }
            if (!textValue.isNullOrBlank() && (collector.usernameValue.isNullOrBlank() || node.isFocused)) {
                collector.usernameValue = textValue.trim()
            }
        }
    }

    private class Collector(val isTrustedBrowser: Boolean) {
        var visitedNodes = 0
        var webDomain: String? = null
        var webScheme: String? = null
        var focusedId: AutofillId? = null
        var usernameId: AutofillId? = null
        var focusedUsernameId: AutofillId? = null
        var hasStrongUsernameSignal = false
        var usernameValue: String? = null
        val passwordIds = mutableListOf<AutofillId>()
        var focusedPasswordId: AutofillId? = null
        var passwordValue: String? = null
        var isNewOrChangePassword = false
    }
}
