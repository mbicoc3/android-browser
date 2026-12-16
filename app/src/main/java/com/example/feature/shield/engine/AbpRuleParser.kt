package com.example.feature.shield.engine

import com.example.core.webengine.WebResourceCategory

internal data class NetworkMatcherEntry(
    val rawRule: String,
    val listSource: String,
    val thirdPartyOnly: Boolean = false,
    val firstPartyOnly: Boolean = false,
    val excludeImage: Boolean = false,
    val requiredCategoryMask: Int = 0,
    val includedDocDomains: Set<String> = emptySet(),
    val excludedDocDomains: Set<String> = emptySet()
)

internal data class PathRuleEntry(
    val patternLower: String,
    val rawRule: String,
    val listSource: String,
    val thirdPartyOnly: Boolean = false,
    val firstPartyOnly: Boolean = false,
    val excludeImage: Boolean = false,
    val requiredCategoryMask: Int = 0,
    val includedDocDomains: Set<String> = emptySet(),
    val excludedDocDomains: Set<String> = emptySet()
)

internal sealed interface ParsedAbpLine {
    data class Cosmetic(
        val domainPart: String,
        val selector: String
    ) : ParsedAbpLine

    data class DomainRule(
        val isException: Boolean,
        val domain: String,
        val entry: NetworkMatcherEntry
    ) : ParsedAbpLine

    data class PathRule(
        val entry: PathRuleEntry
    ) : ParsedAbpLine
}

/**
 * ABP / EasyPrivacy / AdGuard filter rule parser that preserves type constraints (`$script`,
 * `$~image`, `$third-party`, `$domain=...`) and safely drops non-network modifier rules (`$badfilter`,
 * `$removeparam`, `$csp`, `$redirect`, `$elemhide`, etc.) so CDNs and user images never get
 * over-blocked globally.
 */
internal object AbpRuleParser {

    fun categoryBit(category: WebResourceCategory): Int = 1 shl category.ordinal

    fun matchesCategoryAndParty(
        thirdPartyOnly: Boolean,
        firstPartyOnly: Boolean,
        excludeImage: Boolean,
        requiredCategoryMask: Int,
        includedDocDomains: Set<String>,
        excludedDocDomains: Set<String>,
        isThirdParty: Boolean,
        documentHost: String?,
        category: WebResourceCategory
    ): Boolean {
        if (thirdPartyOnly && !isThirdParty) return false
        if (firstPartyOnly && isThirdParty) return false
        if (excludeImage && category == WebResourceCategory.IMAGE) return false
        if (requiredCategoryMask != 0 && (requiredCategoryMask and categoryBit(category)) == 0) {
            return false
        }
        if (excludedDocDomains.isNotEmpty() && matchesHostSet(documentHost, excludedDocDomains)) {
            return false
        }
        if (includedDocDomains.isNotEmpty() && !matchesHostSet(documentHost, includedDocDomains)) {
            return false
        }
        return true
    }

    fun matchesHostSet(host: String?, hosts: Set<String>): Boolean {
        if (host.isNullOrBlank() || hosts.isEmpty()) return false
        if (host in hosts) return true
        var offset = host.indexOf('.') + 1
        while (offset > 0 && offset < host.length) {
            if (host.substring(offset) in hosts) return true
            val next = host.indexOf('.', offset)
            if (next < 0) break
            offset = next + 1
        }
        return false
    }

    fun parseLine(rawLine: String, sourceName: String): ParsedAbpLine? {
        val line = rawLine.trim()
        if (line.isEmpty() ||
            line[0] == '!' ||
            line.startsWith("[Adblock", ignoreCase = true) ||
            line.startsWith("# ") ||
            line == "#"
        ) {
            return null
        }
        if (line.contains("#?#") || line.contains("#$#") || line.contains("#@#") || line.contains("+js(")) {
            return null
        }
        val cosmeticIdx = line.indexOf("##")
        if (cosmeticIdx >= 0) {
            val domainPart = line.substring(0, cosmeticIdx).trim()
            val selector = line.substring(cosmeticIdx + 2).trim()
            return if (isSafeCssSelector(selector)) {
                ParsedAbpLine.Cosmetic(domainPart = domainPart, selector = selector)
            } else {
                null
            }
        }

        val isException = line.startsWith("@@")
        val bodyStart = if (isException) 2 else 0
        val dollarIdx = line.indexOf('$', bodyStart)
        val patternPart = (if (dollarIdx >= 0) line.substring(bodyStart, dollarIdx) else line.substring(bodyStart)).trim()

        var thirdPartyOnly = false
        var firstPartyOnly = false
        var excludeImage = false
        var requiredCategoryMask = 0
        var includedDocDomains: Set<String> = emptySet()
        var excludedDocDomains: Set<String> = emptySet()

        if (dollarIdx >= 0 && dollarIdx + 1 < line.length) {
            val optionsRaw = line.substring(dollarIdx + 1)
            val optionTokens = optionsRaw.split(',')
            for (rawToken in optionTokens) {
                val token = rawToken.trim().lowercase()
                if (token.isEmpty()) continue
                if (isUnsupportedOrActionModifier(token)) {
                    return null
                }
                when {
                    token == "third-party" || token == "3p" -> thirdPartyOnly = true
                    token == "~third-party" || token == "~3p" || token == "first-party" || token == "1p" -> {
                        firstPartyOnly = true
                    }
                    token == "~image" -> excludeImage = true
                    token == "script" -> requiredCategoryMask = requiredCategoryMask or categoryBit(WebResourceCategory.SCRIPT)
                    token == "image" -> requiredCategoryMask = requiredCategoryMask or categoryBit(WebResourceCategory.IMAGE)
                    token == "stylesheet" || token == "css" -> {
                        requiredCategoryMask = requiredCategoryMask or categoryBit(WebResourceCategory.STYLESHEET)
                    }
                    token == "xmlhttprequest" || token == "xhr" || token == "fetch" -> {
                        requiredCategoryMask = requiredCategoryMask or categoryBit(WebResourceCategory.XHR_FETCH)
                    }
                    token == "ping" || token == "beacon" || token == "subdocument" ||
                        token == "frame" || token == "font" || token == "media" ||
                        token == "websocket" || token == "other" || token == "object" -> {
                        requiredCategoryMask = requiredCategoryMask or categoryBit(WebResourceCategory.OTHER)
                    }
                    token.startsWith("domain=") -> {
                        val domainSpec = token.removePrefix("domain=").trim()
                        if (domainSpec.isEmpty()) return null
                        val inc = LinkedHashSet<String>()
                        val exc = LinkedHashSet<String>()
                        domainSpec.split('|').forEach { part ->
                            val cleanPart = part.trim()
                            if (cleanPart.startsWith("~")) {
                                ShieldDomainUtils.normalizeHost(cleanPart.removePrefix("~"))?.let { exc.add(it) }
                            } else {
                                ShieldDomainUtils.normalizeHost(cleanPart)?.let { inc.add(it) }
                            }
                        }
                        if (inc.isEmpty() && exc.isEmpty()) return null
                        includedDocDomains = inc
                        excludedDocDomains = exc
                    }
                }
            }
        }

        // Skip regex rules in pure Kotlin matcher so regex syntax never becomes a substring blocker.
        if (patternPart.startsWith("/") && patternPart.endsWith("/") && patternPart.length > 2) {
            return null
        }

        val domainCandidate = extractDomainCandidate(patternPart)
        if (domainCandidate != null) {
            val entry = NetworkMatcherEntry(
                rawRule = line,
                listSource = sourceName,
                thirdPartyOnly = thirdPartyOnly,
                firstPartyOnly = firstPartyOnly,
                excludeImage = excludeImage,
                requiredCategoryMask = requiredCategoryMask,
                includedDocDomains = includedDocDomains,
                excludedDocDomains = excludedDocDomains
            )
            return ParsedAbpLine.DomainRule(
                isException = isException,
                domain = domainCandidate,
                entry = entry
            )
        }

        if (!isException && patternPart.length >= 6 && !patternPart.startsWith("/")) {
            val cleanPattern = patternPart.trim('*', '|').lowercase()
            if (isSafePathSubstring(cleanPattern)) {
                return ParsedAbpLine.PathRule(
                    PathRuleEntry(
                        patternLower = cleanPattern,
                        rawRule = line,
                        listSource = sourceName,
                        thirdPartyOnly = thirdPartyOnly,
                        firstPartyOnly = firstPartyOnly,
                        excludeImage = excludeImage,
                        requiredCategoryMask = requiredCategoryMask,
                        includedDocDomains = includedDocDomains,
                        excludedDocDomains = excludedDocDomains
                    )
                )
            }
        }
        return null
    }

    internal fun isUnsupportedOrActionModifier(token: String): Boolean {
        if (token in UNSUPPORTED_EXACT_MODIFIERS) return true
        return UNSUPPORTED_PREFIX_MODIFIERS.any { token.startsWith(it) }
    }

    internal fun isSafePathSubstring(cleanPattern: String): Boolean {
        if (cleanPattern.length < 6 || cleanPattern.contains('*') || cleanPattern.contains('$')) {
            return false
        }
        if (cleanPattern in UNSAFE_SCHEME_FRAGMENTS) return false
        if (cleanPattern.startsWith("http:") || cleanPattern.startsWith("https:")) {
            return cleanPattern.length > "https://".length + 4
        }
        return true
    }

    internal fun extractDomainCandidate(pattern: String): String? {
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
            domain.contains(':') ||
            !domain.contains('.')
        ) {
            return null
        }
        return domain
    }

    internal fun isSafeCssSelector(selector: String): Boolean {
        if (selector.isBlank() || selector.length > 180) return false
        return !selector.contains('{') &&
            !selector.contains('}') &&
            !selector.contains("</style", ignoreCase = true)
    }

    private val UNSUPPORTED_EXACT_MODIFIERS = setOf(
        "badfilter",
        "document",
        "doc",
        "popup",
        "popunder",
        "elemhide",
        "ehide",
        "generichide",
        "ghide",
        "specifichide",
        "shide",
        "stealth",
        "empty",
        "mp4",
        "noop",
        "webrtc",
        "network"
    )

    private val UNSUPPORTED_PREFIX_MODIFIERS = arrayOf(
        "removeparam=",
        "csp=",
        "redirect=",
        "redirect-rule=",
        "rewrite=",
        "header=",
        "cookie=",
        "replace=",
        "hls=",
        "jsonprune=",
        "xmlprune=",
        "permissions=",
        "app=",
        "method="
    )

    private val UNSAFE_SCHEME_FRAGMENTS = setOf(
        "http:", "https:", "http:/", "https:/", "http://", "https://"
    )
}
