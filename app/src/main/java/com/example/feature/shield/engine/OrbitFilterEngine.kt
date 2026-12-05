package com.example.feature.shield.engine

import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.WebResourceCategory
import com.example.feature.shield.model.ShieldEngineStats

private data class NetworkMatcherEntry(
    val rawRule: String,
    val listSource: String,
    val thirdPartyOnly: Boolean = false,
    val requiredCategory: WebResourceCategory? = null
)

private data class PathRuleEntry(
    val patternLower: String,
    val rawRule: String,
    val listSource: String,
    val thirdPartyOnly: Boolean = false
)

private data class CosmeticSelectorEntry(
    val selector: String,
    val excludedHosts: Set<String>
)

private data class CompiledShieldSnapshot(
    val blockDomains: Map<String, NetworkMatcherEntry> = emptyMap(),
    val exceptionDomains: Map<String, NetworkMatcherEntry> = emptyMap(),
    val blockPathRules: List<PathRuleEntry> = emptyList(),
    val globalCosmeticSelectors: List<CosmeticSelectorEntry> = emptyList(),
    val hostCosmeticSelectors: Map<String, List<CosmeticSelectorEntry>> = emptyMap(),
    val blockRuleCount: Int = 0,
    val exceptionRuleCount: Int = 0,
    val cosmeticRuleCount: Int = 0,
    val nativeRustActive: Boolean = false
)

/**
 * High-speed ABP / EasyPrivacy / AdGuard rule & CSS cosmetic filter engine.
 * Compiles rules into an immutable domain map snapshot for O(label-depth) sub-resource lookups
 * on WebView's background IO thread, with bounded cosmetic CSS caching and optional native JNI delegation.
 */
class OrbitFilterEngine(
    private val nativeBackend: NativeAdblockBackend = NativeAdblockBridge
) : ContentBlockerEngine {

    private val cosmeticCacheLock = Any()
    private val cosmeticCssCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_COSMETIC_CACHE_ENTRIES
        }
    }

    @Volatile
    private var compiledWithDefaultSeedsOnly: Boolean = true

    @Volatile
    private var preferNativeEngine: Boolean = true

    @Volatile
    private var snapshot: CompiledShieldSnapshot = compileSources(
        sources = BuiltInFilterRules.defaultFilterLists(0L)
            .filter { it.enabled }
            .map { it.name to BuiltInFilterRules.seedRulesForList(it.id) },
        customRules = emptyList()
    )

    internal fun isCompiledWithDefaultSeedsOnly(): Boolean = compiledWithDefaultSeedsOnly

    fun reloadRules(
        sources: List<Pair<String, List<String>>>,
        customRules: List<String>,
        preferNativeEngine: Boolean = this.preferNativeEngine
    ) {
        this.preferNativeEngine = preferNativeEngine
        val compiled = compileSources(sources, customRules)
        val nativeActive = if (preferNativeEngine && nativeBackend.isAvailable()) {
            val combinedRaw = buildString {
                sources.forEach { (_, lines) ->
                    lines.take(MAX_NATIVE_RULES_PER_LIST).forEach { appendLine(it) }
                }
                customRules.forEach { appendLine(it) }
            }
            nativeBackend.rebuildEngine(combinedRaw)
        } else {
            nativeBackend.releaseEngine()
            false
        }
        synchronized(cosmeticCacheLock) {
            cosmeticCssCache.clear()
        }
        compiledWithDefaultSeedsOnly = false
        snapshot = compiled.copy(nativeRustActive = nativeActive)
    }

    fun getStats(): ShieldEngineStats {
        val current = snapshot
        return ShieldEngineStats(
            backendLabel = if (current.nativeRustActive) {
                "Brave adblock-rust (JNI)"
            } else {
                "OrbitFilterEngine (Kotlin ABP + Cosmetic)"
            },
            isNativeRustActive = current.nativeRustActive,
            nativeBinaryBundled = nativeBackend.isAvailable(),
            networkBlockRuleCount = current.blockRuleCount,
            exceptionRuleCount = current.exceptionRuleCount,
            cosmeticRuleCount = current.cosmeticRuleCount
        )
    }

    override fun evaluateRequest(
        requestUrl: String,
        documentHost: String?,
        category: WebResourceCategory
    ): BlockDecision {
        if (category == WebResourceCategory.MAIN_FRAME) {
            return BlockDecision(shouldBlock = false)
        }
        val current = snapshot
        if (current.nativeRustActive) {
            val sourcePage = documentHost?.let { "https://$it/" }.orEmpty()
            val nativeBlocked = nativeBackend.checkNetworkUrl(
                url = requestUrl,
                sourceUrl = sourcePage,
                requestType = category.toNativeType()
            )
            if (nativeBlocked != null) {
                return BlockDecision(
                    shouldBlock = nativeBlocked,
                    matchedRule = if (nativeBlocked) "adblock-rust" else null,
                    listSource = if (nativeBlocked) "adblock-rust" else null
                )
            }
        }

        val requestHost = parseHostLower(requestUrl) ?: return BlockDecision(shouldBlock = false)
        val normalizedDocHost = normalizeHost(documentHost)
        val isThirdParty = normalizedDocHost != null &&
            baseDomain(requestHost) != baseDomain(normalizedDocHost)

        val exceptionMatch = findMatchingDomain(requestHost, current.exceptionDomains, isThirdParty, category)
        if (exceptionMatch != null) {
            return BlockDecision(
                shouldBlock = false,
                matchedRule = exceptionMatch.rawRule,
                listSource = exceptionMatch.listSource
            )
        }

        val domainMatch = findMatchingDomain(requestHost, current.blockDomains, isThirdParty, category)
        if (domainMatch != null) {
            return BlockDecision(
                shouldBlock = true,
                matchedRule = domainMatch.rawRule,
                listSource = domainMatch.listSource
            )
        }

        if (current.blockPathRules.isNotEmpty()) {
            val lowerUrl = requestUrl.lowercase()
            val rules = current.blockPathRules
            for (i in 0 until rules.size) {
                val rule = rules[i]
                if ((!rule.thirdPartyOnly || isThirdParty) && lowerUrl.contains(rule.patternLower)) {
                    return BlockDecision(
                        shouldBlock = true,
                        matchedRule = rule.rawRule,
                        listSource = rule.listSource
                    )
                }
            }
        }

        return BlockDecision(shouldBlock = false)
    }

    override fun cosmeticCssForHost(host: String?): String? {
        val normalizedHost = normalizeHost(host) ?: return null

        val current = snapshot
        if (current.nativeRustActive) {
            nativeBackend.cosmeticCssForUrl("https://$normalizedHost/")?.let { return it }
        }

        synchronized(cosmeticCacheLock) {
            val cached = cosmeticCssCache[normalizedHost]
            if (cached != null) {
                return cached.ifEmpty { null }
            }
        }

        val selectors = LinkedHashSet<String>()
        current.globalCosmeticSelectors.forEach { entry ->
            if (!isHostExcluded(normalizedHost, entry.excludedHosts)) {
                selectors.add(entry.selector)
            }
        }
        visitHostChain(normalizedHost) { candidateHost ->
            current.hostCosmeticSelectors[candidateHost]?.forEach { entry ->
                if (!isHostExcluded(normalizedHost, entry.excludedHosts)) {
                    selectors.add(entry.selector)
                }
            }
            false
        }
        val builtCss = if (selectors.isEmpty()) {
            ""
        } else {
            val sb = StringBuilder(selectors.size * 24)
            var count = 0
            for (sel in selectors) {
                if (count >= MAX_SELECTORS_PER_PAGE) break
                if (count > 0) sb.append(", ")
                sb.append(sel)
                count++
            }
            sb.append(" { display: none !important; visibility: hidden !important; }")
            sb.toString()
        }

        synchronized(cosmeticCacheLock) {
            if (snapshot === current) {
                cosmeticCssCache[normalizedHost] = builtCss
            }
        }
        return builtCss.ifEmpty { null }
    }

    private fun findMatchingDomain(
        host: String,
        table: Map<String, NetworkMatcherEntry>,
        isThirdParty: Boolean,
        category: WebResourceCategory
    ): NetworkMatcherEntry? {
        if (table.isEmpty()) return null
        var matched: NetworkMatcherEntry? = null
        visitHostChain(host) { candidate ->
            val entry = table[candidate]
            if (entry != null &&
                (!entry.thirdPartyOnly || isThirdParty) &&
                (entry.requiredCategory == null || entry.requiredCategory == category)
            ) {
                matched = entry
                true
            } else {
                false
            }
        }
        return matched
    }

    private fun isHostExcluded(host: String, excludedHosts: Set<String>): Boolean {
        if (excludedHosts.isEmpty()) return false
        var excluded = false
        visitHostChain(host) { candidate ->
            if (candidate in excludedHosts) {
                excluded = true
                true
            } else {
                false
            }
        }
        return excluded
    }

    private inline fun visitHostChain(host: String, visitor: (String) -> Boolean) {
        val firstDot = host.indexOf('.')
        if (firstDot < 0) {
            visitor(host)
            return
        }
        if (visitor(host)) return
        var offset = firstDot + 1
        while (offset < host.length) {
            val nextDot = host.indexOf('.', offset)
            if (nextDot < 0) break
            if (visitor(host.substring(offset))) return
            offset = nextDot + 1
        }
    }

    private fun compileSources(
        sources: List<Pair<String, List<String>>>,
        customRules: List<String>
    ): CompiledShieldSnapshot {
        val blockDomains = HashMap<String, NetworkMatcherEntry>(1024)
        val exceptionDomains = HashMap<String, NetworkMatcherEntry>(128)
        val blockPaths = ArrayList<PathRuleEntry>()
        val globalCosmetic = ArrayList<CosmeticSelectorEntry>()
        val hostCosmetic = HashMap<String, MutableList<CosmeticSelectorEntry>>()

        fun ingest(sourceName: String, lines: List<String>) {
            for (i in 0 until lines.size) {
                val line = lines[i].trim()
                if (line.isEmpty() ||
                    line[0] == '!' ||
                    line.startsWith("[Adblock", ignoreCase = true) ||
                    line.startsWith("# ") ||
                    line == "#"
                ) {
                    continue
                }
                if (line.contains("#?#") || line.contains("#$#") || line.contains("#@#") || line.contains("+js(")) {
                    continue
                }
                val cosmeticIdx = line.indexOf("##")
                if (cosmeticIdx >= 0) {
                    val domainPart = line.substring(0, cosmeticIdx).trim()
                    val selector = line.substring(cosmeticIdx + 2).trim()
                    if (isSafeCssSelector(selector)) {
                        parseCosmeticRule(domainPart, selector, globalCosmetic, hostCosmetic)
                    }
                    continue
                }

                val isException = line.startsWith("@@")
                val bodyStart = if (isException) 2 else 0
                val dollarIdx = line.indexOf('$', bodyStart)
                val patternPart = (if (dollarIdx >= 0) line.substring(bodyStart, dollarIdx) else line.substring(bodyStart)).trim()

                var thirdPartyOnly = false
                var categoryHint: WebResourceCategory? = null
                if (dollarIdx >= 0 && dollarIdx + 1 < line.length) {
                    var optStart = dollarIdx + 1
                    while (optStart <= line.length) {
                        val comma = line.indexOf(',', optStart)
                        val optEnd = if (comma >= 0) comma else line.length
                        val token = line.substring(optStart, optEnd).trim().lowercase()
                        when (token) {
                            "third-party", "3p" -> thirdPartyOnly = true
                            "script" -> if (categoryHint == null) categoryHint = WebResourceCategory.SCRIPT
                            "image" -> if (categoryHint == null) categoryHint = WebResourceCategory.IMAGE
                            "stylesheet" -> if (categoryHint == null) categoryHint = WebResourceCategory.STYLESHEET
                            "xmlhttprequest", "xhr" -> if (categoryHint == null) categoryHint = WebResourceCategory.XHR_FETCH
                        }
                        if (comma < 0) break
                        optStart = comma + 1
                    }
                }

                val domainCandidate = extractDomainCandidate(patternPart)
                if (domainCandidate != null) {
                    val entry = NetworkMatcherEntry(
                        rawRule = line,
                        listSource = sourceName,
                        thirdPartyOnly = thirdPartyOnly,
                        requiredCategory = categoryHint
                    )
                    if (isException) {
                        exceptionDomains[domainCandidate] = entry
                    } else {
                        blockDomains.putIfAbsent(domainCandidate, entry)
                    }
                } else if (!isException && patternPart.length >= 6 && !patternPart.startsWith("/")) {
                    val cleanPattern = patternPart.trim('*').lowercase()
                    if (cleanPattern.length >= 6 && !cleanPattern.contains('*')) {
                        blockPaths.add(
                            PathRuleEntry(
                                patternLower = cleanPattern,
                                rawRule = line,
                                listSource = sourceName,
                                thirdPartyOnly = thirdPartyOnly
                            )
                        )
                    }
                }
            }
        }

        sources.forEach { (name, lines) -> ingest(name, lines) }
        if (customRules.isNotEmpty()) {
            ingest("Custom Rules", customRules)
        }

        val totalCosmetic = globalCosmetic.size + hostCosmetic.values.sumOf { it.size }
        val cappedPaths = if (blockPaths.size > MAX_PATH_FALLBACK_RULES) {
            blockPaths.subList(0, MAX_PATH_FALLBACK_RULES).toList()
        } else {
            blockPaths
        }
        return CompiledShieldSnapshot(
            blockDomains = blockDomains,
            exceptionDomains = exceptionDomains,
            blockPathRules = cappedPaths,
            globalCosmeticSelectors = globalCosmetic,
            hostCosmeticSelectors = hostCosmetic,
            blockRuleCount = blockDomains.size + cappedPaths.size,
            exceptionRuleCount = exceptionDomains.size,
            cosmeticRuleCount = totalCosmetic,
            nativeRustActive = false
        )
    }

    private fun parseCosmeticRule(
        domainPart: String,
        selector: String,
        globalCosmetic: MutableList<CosmeticSelectorEntry>,
        hostCosmetic: MutableMap<String, MutableList<CosmeticSelectorEntry>>
    ) {
        if (domainPart.isEmpty()) {
            globalCosmetic.add(CosmeticSelectorEntry(selector = selector, excludedHosts = emptySet()))
            return
        }
        val tokens = domainPart.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val excluded = tokens.filter { it.startsWith("~") }.map { it.removePrefix("~") }.toSet()
        val included = tokens.filterNot { it.startsWith("~") }
        val entry = CosmeticSelectorEntry(selector = selector, excludedHosts = excluded)
        if (included.isEmpty()) {
            globalCosmetic.add(entry)
        } else {
            included.forEach { domain ->
                hostCosmetic.getOrPut(domain) { ArrayList() }.add(entry)
            }
        }
    }

    private fun extractDomainCandidate(pattern: String): String? {
        var clean = pattern.trim()
        if (clean.startsWith("0.0.0.0 ") || clean.startsWith("127.0.0.1 ")) {
            clean = clean.substringAfter(' ').trim()
        }
        if (clean.startsWith("||")) {
            clean = clean.removePrefix("||")
        } else if (clean.startsWith("https://") || clean.startsWith("http://")) {
            clean = clean.substringAfter("://")
        }
        clean = clean.removePrefix("www.")
        val isPureDomainAnchor = clean.endsWith("^") || (!clean.contains('/') && !clean.contains('*'))
        if (!isPureDomainAnchor) return null

        val domain = clean.trimEnd('^', '/').lowercase()
        if (domain.isBlank() ||
            domain.contains('*') ||
            domain.contains('/') ||
            domain.contains(' ') ||
            !domain.contains('.')
        ) {
            return null
        }
        return domain
    }

    private fun isSafeCssSelector(selector: String): Boolean {
        if (selector.isBlank() || selector.length > 180) return false
        return !selector.contains('{') &&
            !selector.contains('}') &&
            !selector.contains("</style", ignoreCase = true)
    }

    private fun normalizeHost(rawHost: String?): String? {
        if (rawHost.isNullOrBlank()) return null
        val lower = rawHost.trim().lowercase()
        val stripped = if (lower.startsWith("www.")) lower.substring(4) else lower
        return stripped.takeIf { it.isNotBlank() }
    }

    private fun WebResourceCategory.toNativeType(): String = when (this) {
        WebResourceCategory.MAIN_FRAME -> "document"
        WebResourceCategory.SCRIPT -> "script"
        WebResourceCategory.IMAGE -> "image"
        WebResourceCategory.STYLESHEET -> "stylesheet"
        WebResourceCategory.XHR_FETCH -> "xmlhttprequest"
        WebResourceCategory.OTHER -> "other"
    }

    companion object {
        private const val MAX_SELECTORS_PER_PAGE = 160
        private const val MAX_PATH_FALLBACK_RULES = 250
        private const val MAX_NATIVE_RULES_PER_LIST = 15_000
        private const val MAX_COSMETIC_CACHE_ENTRIES = 64

        internal fun parseHostLower(rawUrl: String): String? {
            var start = 0
            var end = rawUrl.length
            while (start < end && rawUrl[start].isWhitespace()) start++
            while (end > start && rawUrl[end - 1].isWhitespace()) end--
            if (start >= end) return null

            val schemeSep = rawUrl.indexOf("://", start)
            if (schemeSep >= 0 && schemeSep < end) {
                start = schemeSep + 3
            } else if (start + 1 < end && rawUrl[start] == '/' && rawUrl[start + 1] == '/') {
                start += 2
            } else {
                // Non-network scheme like data:, about:, javascript:, blob:
                val colonIdx = rawUrl.indexOf(':', start)
                if (colonIdx in start until end) return null
            }

            var authEnd = end
            for (i in start until end) {
                val c = rawUrl[i]
                if (c == '/' || c == '?' || c == '#') {
                    authEnd = i
                    break
                }
            }
            if (start >= authEnd) return null

            val atIdx = rawUrl.indexOf('@', start)
            if (atIdx in start until authEnd) {
                start = atIdx + 1
            }
            if (start >= authEnd) return null

            if (rawUrl[start] == '[') {
                val closeBracket = rawUrl.indexOf(']', start + 1)
                if (closeBracket !in (start + 1) until authEnd) return null
                return rawUrl.substring(start + 1, closeBracket).lowercase()
            }

            val portColon = rawUrl.indexOf(':', start)
            if (portColon in start until authEnd) {
                authEnd = portColon
            }
            if (start >= authEnd) return null

            var host = rawUrl.substring(start, authEnd).lowercase()
            if (host.startsWith("www.")) host = host.substring(4)
            return host.takeIf { it.isNotBlank() }
        }

        internal fun baseDomain(host: String): String {
            val lastDot = host.lastIndexOf('.')
            if (lastDot <= 0) return host
            val prevDot = host.lastIndexOf('.', lastDot - 1)
            return if (prevDot >= 0) host.substring(prevDot + 1) else host
        }
    }
}

