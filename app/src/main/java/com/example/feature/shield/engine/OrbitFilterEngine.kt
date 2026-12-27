package com.example.feature.shield.engine

import com.example.core.webengine.BlockDecision
import com.example.core.webengine.ContentBlockerEngine
import com.example.core.webengine.OrbitCompanionBridge
import com.example.core.webengine.WebResourceCategory
import com.example.feature.shield.model.ShieldEngineStats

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
    val nativeBlockRuleCount: Int = 0,
    val nativeExceptionRuleCount: Int = 0,
    val nativeCosmeticRuleCount: Int = 0,
    val nativeRustActive: Boolean = false
)

/**
 * High-speed ABP / EasyPrivacy / AdGuard rule & CSS cosmetic filter engine.
 * Compiles rules via [AbpRuleParser] into an immutable snapshot for O(label-depth) lookups
 * and safeCompanion WebExtension export without false-positive image blocking.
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
        var nativeStats: NativeRuleStats? = null
        val nativeActive = if (preferNativeEngine && nativeBackend.isAvailable()) {
            val combinedRaw = buildString {
                if (customRules.isNotEmpty()) {
                    customRules.forEach { appendLine(it) }
                }
                sources.forEach { (_, lines) ->
                    lines.take(MAX_NATIVE_RULES_PER_LIST).forEach { appendLine(it) }
                }
            }
            val built = nativeBackend.rebuildEngine(combinedRaw)
            if (built) {
                nativeStats = nativeBackend.getRuleStats()
                    ?: NativeAdblockBridge.countRulesFromLines(combinedRaw.lineSequence())
            }
            built
        } else {
            nativeBackend.releaseEngine()
            false
        }
        synchronized(cosmeticCacheLock) {
            cosmeticCssCache.clear()
        }
        compiledWithDefaultSeedsOnly = false
        snapshot = compiled.copy(
            nativeBlockRuleCount = nativeStats?.networkBlockRuleCount ?: 0,
            nativeExceptionRuleCount = nativeStats?.exceptionRuleCount ?: 0,
            nativeCosmeticRuleCount = nativeStats?.cosmeticRuleCount ?: 0,
            nativeRustActive = nativeActive
        )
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
            networkBlockRuleCount = if (current.nativeRustActive) current.nativeBlockRuleCount else current.blockRuleCount,
            exceptionRuleCount = if (current.nativeRustActive) current.nativeExceptionRuleCount else current.exceptionRuleCount,
            cosmeticRuleCount = if (current.nativeRustActive) current.nativeCosmeticRuleCount else current.cosmeticRuleCount
        )
    }

    fun exportCompanionShieldConfig(
        enabled: Boolean,
        maxDomains: Int = 15_000,
        maxPaths: Int = 250
    ): OrbitCompanionBridge.CompanionShieldConfig {
        if (!enabled) {
            return OrbitCompanionBridge.CompanionShieldConfig(enabled = false)
        }
        val current = snapshot
        val globalBlock = ArrayList<String>()
        val thirdPartyBlock = ArrayList<String>()
        val nonImageBlock = ArrayList<String>()
        val thirdPartyNonImageBlock = ArrayList<String>()

        for ((domain, entry) in current.blockDomains) {
            // Never export document-scoped ($domain=) or $first-party-only rules as unscoped globals.
            if (entry.includedDocDomains.isNotEmpty() ||
                entry.excludedDocDomains.isNotEmpty() ||
                entry.firstPartyOnly
            ) {
                continue
            }
            val imageBit = AbpRuleParser.categoryBit(WebResourceCategory.IMAGE)
            val appliesToImages = !entry.excludeImage &&
                (entry.requiredCategoryMask == 0 || (entry.requiredCategoryMask and imageBit) != 0)
            when {
                appliesToImages && !entry.thirdPartyOnly -> if (globalBlock.size < maxDomains) globalBlock.add(domain)
                appliesToImages && entry.thirdPartyOnly -> if (thirdPartyBlock.size < maxDomains) thirdPartyBlock.add(domain)
                !appliesToImages && !entry.thirdPartyOnly -> if (nonImageBlock.size < maxDomains) nonImageBlock.add(domain)
                !appliesToImages && entry.thirdPartyOnly -> {
                    if (thirdPartyNonImageBlock.size < maxDomains) thirdPartyNonImageBlock.add(domain)
                }
            }
        }

        val unscopedExceptions = current.exceptionDomains.entries
            .asSequence()
            .filter { (_, entry) ->
                entry.includedDocDomains.isEmpty() &&
                    entry.excludedDocDomains.isEmpty() &&
                    !entry.thirdPartyOnly &&
                    !entry.firstPartyOnly &&
                    entry.requiredCategoryMask == 0
            }
            .map { it.key }
            .take(maxDomains)
            .toList()

        val imageSafePaths = ArrayList<String>()
        val nonImagePaths = ArrayList<String>()
        for (rule in current.blockPathRules) {
            if (rule.includedDocDomains.isNotEmpty() ||
                rule.excludedDocDomains.isNotEmpty() ||
                rule.firstPartyOnly
            ) {
                continue
            }
            val imageBit = AbpRuleParser.categoryBit(WebResourceCategory.IMAGE)
            val appliesToImages = !rule.excludeImage &&
                (rule.requiredCategoryMask == 0 || (rule.requiredCategoryMask and imageBit) != 0)
            if (appliesToImages && !rule.thirdPartyOnly) {
                if (imageSafePaths.size < maxPaths) imageSafePaths.add(rule.patternLower)
            } else {
                if (nonImagePaths.size < maxPaths) nonImagePaths.add(rule.patternLower)
            }
        }

        return OrbitCompanionBridge.CompanionShieldConfig(
            enabled = enabled,
            blockDomains = globalBlock,
            exceptionDomains = unscopedExceptions,
            pathPatterns = imageSafePaths,
            thirdPartyBlockDomains = thirdPartyBlock,
            nonImageBlockDomains = nonImageBlock,
            thirdPartyNonImageBlockDomains = thirdPartyNonImageBlock,
            nonImagePathPatterns = nonImagePaths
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

        val exceptionMatch = findMatchingDomain(
            host = requestHost,
            table = current.exceptionDomains,
            isThirdParty = isThirdParty,
            documentHost = normalizedDocHost,
            category = category
        )
        if (exceptionMatch != null) {
            return BlockDecision(
                shouldBlock = false,
                matchedRule = exceptionMatch.rawRule,
                listSource = exceptionMatch.listSource
            )
        }

        val domainMatch = findMatchingDomain(
            host = requestHost,
            table = current.blockDomains,
            isThirdParty = isThirdParty,
            documentHost = normalizedDocHost,
            category = category
        )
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
                val matchesScope = AbpRuleParser.matchesCategoryAndParty(
                    thirdPartyOnly = rule.thirdPartyOnly,
                    firstPartyOnly = rule.firstPartyOnly,
                    excludeImage = rule.excludeImage,
                    requiredCategoryMask = rule.requiredCategoryMask,
                    includedDocDomains = rule.includedDocDomains,
                    excludedDocDomains = rule.excludedDocDomains,
                    isThirdParty = isThirdParty,
                    documentHost = normalizedDocHost,
                    category = category
                )
                if (matchesScope && lowerUrl.contains(rule.patternLower)) {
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
        documentHost: String?,
        category: WebResourceCategory
    ): NetworkMatcherEntry? {
        if (table.isEmpty()) return null
        var matched: NetworkMatcherEntry? = null
        visitHostChain(host) { candidate ->
            val entry = table[candidate]
            if (entry != null &&
                AbpRuleParser.matchesCategoryAndParty(
                    thirdPartyOnly = entry.thirdPartyOnly,
                    firstPartyOnly = entry.firstPartyOnly,
                    excludeImage = entry.excludeImage,
                    requiredCategoryMask = entry.requiredCategoryMask,
                    includedDocDomains = entry.includedDocDomains,
                    excludedDocDomains = entry.excludedDocDomains,
                    isThirdParty = isThirdParty,
                    documentHost = documentHost,
                    category = category
                )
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
                when (val parsed = AbpRuleParser.parseLine(lines[i], sourceName)) {
                    is ParsedAbpLine.Cosmetic -> {
                        parseCosmeticRule(parsed.domainPart, parsed.selector, globalCosmetic, hostCosmetic)
                    }
                    is ParsedAbpLine.DomainRule -> {
                        if (parsed.isException) {
                            exceptionDomains.putIfAbsent(parsed.domain, parsed.entry)
                        } else {
                            blockDomains.putIfAbsent(parsed.domain, parsed.entry)
                        }
                    }
                    is ParsedAbpLine.PathRule -> blockPaths.add(parsed.entry)
                    null -> Unit
                }
            }
        }

        // Ingest user custom rules before built-in lists so custom domain/exception/path rules take precedence.
        if (customRules.isNotEmpty()) {
            ingest("Custom Rules", customRules)
        }
        sources.forEach { (name, lines) -> ingest(name, lines) }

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
        val tokens = domainPart.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val excluded = tokens.asSequence()
            .filter { it.startsWith("~") }
            .mapNotNull { normalizeHost(it.removePrefix("~")) }
            .toSet()
        val included = tokens.asSequence()
            .filterNot { it.startsWith("~") }
            .mapNotNull { normalizeHost(it) }
            .toList()
        val entry = CosmeticSelectorEntry(selector = selector, excludedHosts = excluded)
        if (included.isEmpty()) {
            if (excluded.isNotEmpty()) {
                globalCosmetic.add(entry)
            }
        } else {
            included.forEach { domain ->
                hostCosmetic.getOrPut(domain) { ArrayList() }.add(entry)
            }
        }
    }

    private fun normalizeHost(rawHost: String?): String? =
        ShieldDomainUtils.normalizeHost(rawHost)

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
        private const val MAX_NATIVE_RULES_PER_LIST = 30_000
        private const val MAX_COSMETIC_CACHE_ENTRIES = 64

        internal fun parseHostLower(rawUrl: String): String? =
            ShieldDomainUtils.parseHostLower(rawUrl)

        internal fun baseDomain(host: String): String =
            ShieldDomainUtils.baseDomain(host)
    }
}
