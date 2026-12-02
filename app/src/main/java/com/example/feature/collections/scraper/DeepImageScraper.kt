package com.example.feature.collections.scraper

import android.net.Uri
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.feature.collections.model.ScrapedImageCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bounded breadth-first deep scraper for Image Collections.
 * Extracts direct image URLs, highest-res srcset candidates, OpenGraph/JSON-LD metadata,
 * query-unwrapped target URLs, and nested gallery/viewer sub-page image links.
 */
class DeepImageScraper(
    okHttpClient: OkHttpClient
) {
    private val scrapeClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun scrape(
        rawUrl: String,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        maxPages: Int = DEFAULT_MAX_PAGES,
        maxImages: Int = DEFAULT_MAX_IMAGES,
        onProgress: (pagesScanned: Int, foundCount: Int) -> Unit = { _, _ -> }
    ): ScrapeOutput = withContext(Dispatchers.IO) {
        val rootUrl = normalizeRootUrl(rawUrl)
            ?: throw IllegalArgumentException("Invalid URL")

        val visitedPages = Collections.synchronizedSet(HashSet<String>())
        val collectedByUrl = ConcurrentHashMap<String, ScrapedImageCandidate>()
        val pagesScanned = AtomicInteger(0)
        val semaphore = Semaphore(CONCURRENCY)

        // Seed query-unwrapped direct images right away (e.g., ?imgurl=https://...)
        unwrapQueryImageUrls(rootUrl).forEach { unwrapped ->
            if (isLikelyDirectImageUrl(unwrapped)) {
                addCandidate(
                    collectedByUrl,
                    ScrapedImageCandidate(
                        imageUrl = unwrapped,
                        title = deriveTitleFromUrl(unwrapped),
                        sourcePageUrl = rootUrl,
                        depth = 0,
                        score = 115
                    )
                )
            }
        }

        var frontier: List<QueuedLink> = buildList {
            add(QueuedLink(url = rootUrl, priority = 200))
            unwrapQueryTargetPageUrls(rootUrl).forEach { nestedTarget ->
                add(QueuedLink(url = nestedTarget, priority = 180))
            }
        }.distinctBy { canonicalizeUrl(it.url) }

        var depth = 0
        while (depth <= maxDepth && frontier.isNotEmpty()) {
            if (pagesScanned.get() >= maxPages || collectedByUrl.size >= maxImages) break

            val remainingBudget = (maxPages - pagesScanned.get()).coerceAtLeast(0)
            val batch = frontier
                .filter { visitedPages.add(canonicalizeUrl(it.url)) }
                .sortedByDescending { it.priority }
                .take(remainingBudget)

            if (batch.isEmpty()) break

            val nextFrontier = Collections.synchronizedList(mutableListOf<QueuedLink>())
            val currentDepth = depth

            coroutineScope {
                batch.map { target ->
                    async {
                        semaphore.withPermit {
                            if (pagesScanned.get() >= maxPages || collectedByUrl.size >= maxImages) {
                                return@withPermit
                            }
                            val fetched = fetchTarget(target.url, referer = rootUrl) ?: return@withPermit
                            val scannedNow = pagesScanned.incrementAndGet()

                            when (fetched) {
                                is FetchResult.DirectImage -> {
                                    addCandidate(
                                        collectedByUrl,
                                        ScrapedImageCandidate(
                                            imageUrl = fetched.finalUrl,
                                            title = deriveTitleFromUrl(fetched.finalUrl),
                                            sourcePageUrl = target.url,
                                            depth = currentDepth,
                                            score = 130 - (currentDepth * 10)
                                        )
                                    )
                                }
                                is FetchResult.HtmlPage -> {
                                    val parsed = extractFromHtml(
                                        pageUrl = fetched.finalUrl,
                                        html = fetched.html,
                                        depth = currentDepth
                                    )
                                    parsed.images.forEach { candidate ->
                                        if (collectedByUrl.size < maxImages || candidate.score >= 100) {
                                            addCandidate(collectedByUrl, candidate)
                                        }
                                    }
                                    if (currentDepth < maxDepth) {
                                        parsed.nestedLinks.forEach { link ->
                                            if (canonicalizeUrl(link.url) !in visitedPages) {
                                                nextFrontier.add(link)
                                            }
                                        }
                                    }
                                }
                            }
                            onProgress(scannedNow, collectedByUrl.size)
                        }
                    }
                }.awaitAll()
            }

            frontier = nextFrontier
                .distinctBy { canonicalizeUrl(it.url) }
                .filter { canonicalizeUrl(it.url) !in visitedPages }
                .sortedByDescending { it.priority }
                .take(MAX_NEXT_FRONTIER)

            depth++
        }

        val ranked = collectedByUrl.values
            .sortedWith(
                compareByDescending<ScrapedImageCandidate> { it.score }
                    .thenBy { it.depth }
                    .thenBy { it.imageUrl }
            )
            .take(maxImages)

        ScrapeOutput(
            rootUrl = rootUrl,
            candidates = ranked,
            pagesScanned = pagesScanned.get()
        )
    }

    private fun fetchTarget(url: String, referer: String): FetchResult? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_MOBILE_HYBRID_UA)
            .header("Accept", "text/html,application/xhtml+xml,image/avif,image/webp,image/*;q=0.9,*/*;q=0.7")
            .header("Referer", referer)
            .build()

        return try {
            scrapeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val finalUrl = response.request.url.toString()
                val contentType = response.header("Content-Type")?.lowercase(Locale.US).orEmpty()
                val body = response.body ?: return null

                if (contentType.startsWith("image/")) {
                    if (contentType.contains("svg") && !isLikelyDirectImageUrl(finalUrl)) {
                        return null
                    }
                    return FetchResult.DirectImage(finalUrl = finalUrl)
                }

                val isHtmlOrText = contentType.isBlank() ||
                    contentType.contains("text/html") ||
                    contentType.contains("application/xhtml") ||
                    contentType.contains("text/plain")
                if (!isHtmlOrText) return null

                val html = readBoundedText(body.byteStream(), MAX_HTML_CHARS)
                if (html.isBlank()) null else FetchResult.HtmlPage(finalUrl = finalUrl, html = html)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun readBoundedText(stream: java.io.InputStream, maxChars: Int): String {
        val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
        val buffer = CharArray(8192)
        val sb = StringBuilder(minOf(maxChars, 32768))
        var remaining = maxChars
        while (remaining > 0) {
            val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            sb.appendRange(buffer, 0, read)
            remaining -= read
        }
        return sb.toString()
    }

    internal fun extractFromHtml(
        pageUrl: String,
        html: String,
        depth: Int
    ): ParsedPage {
        val baseHttpUrl = extractBaseUrl(pageUrl, html) ?: pageUrl.toHttpUrlOrNull()
        val pageTitle = extractPageTitle(html)
        val images = linkedMapOf<String, ScrapedImageCandidate>()
        val nested = mutableListOf<QueuedLink>()
        val pageHost = baseHttpUrl?.host?.lowercase(Locale.US).orEmpty()

        fun resolve(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val unescaped = decodeHtmlAndJsonEscapes(raw).trim()
            if (unescaped.isBlank() ||
                unescaped.startsWith("data:", ignoreCase = true) ||
                unescaped.startsWith("blob:", ignoreCase = true) ||
                unescaped.startsWith("javascript:", ignoreCase = true) ||
                unescaped.startsWith("mailto:", ignoreCase = true) ||
                unescaped.startsWith("tel:", ignoreCase = true) ||
                unescaped.startsWith("#")
            ) return null

            val resolved = baseHttpUrl?.resolve(unescaped)?.toString() ?: return null
            return if (resolved.startsWith("http://", ignoreCase = true) ||
                resolved.startsWith("https://", ignoreCase = true)
            ) resolved else null
        }

        fun recordImage(rawUrl: String?, titleHint: String?, baseScore: Int) {
            val resolved = resolve(rawUrl) ?: return
            unwrapQueryImageUrls(resolved).forEach { innerImg ->
                if (!isNoiseImageUrl(innerImg, depth)) {
                    val cleanTitle = cleanCandidateTitle(titleHint, pageTitle, innerImg)
                    val score = baseScore + 15 - (depth * 8)
                    val existing = images[innerImg]
                    if (existing == null || score > existing.score) {
                        images[innerImg] = ScrapedImageCandidate(
                            imageUrl = innerImg,
                            title = cleanTitle,
                            sourcePageUrl = pageUrl,
                            depth = depth,
                            score = score
                        )
                    }
                }
            }
            if (isNoiseImageUrl(resolved, depth)) return
            val cleanTitle = cleanCandidateTitle(titleHint, pageTitle, resolved)
            val score = baseScore - (depth * 8)
            val existing = images[resolved]
            if (existing == null || score > existing.score) {
                images[resolved] = ScrapedImageCandidate(
                    imageUrl = resolved,
                    title = cleanTitle,
                    sourcePageUrl = pageUrl,
                    depth = depth,
                    score = score
                )
            }
        }

        // 1. Meta tags (og:image, twitter:image, image_src)
        META_TAG_REGEX.findAll(html).forEach { match ->
            val attrs = match.value
            val key = (extractAttr(attrs, "property") ?: extractAttr(attrs, "name") ?: "")
                .lowercase(Locale.US)
            val content = extractAttr(attrs, "content")
            if (key in META_IMAGE_KEYS && !content.isNullOrBlank()) {
                recordImage(content, pageTitle, 108)
            }
            val httpEquiv = extractAttr(attrs, "http-equiv")?.lowercase(Locale.US)
            if (httpEquiv == "refresh" && !content.isNullOrBlank()) {
                val refreshUrl = REFRESH_URL_REGEX.find(content)?.groupValues?.getOrNull(1)
                resolve(refreshUrl)?.let { target ->
                    nested += QueuedLink(target, priority = 160)
                }
            }
        }

        LINK_TAG_REGEX.findAll(html).forEach { match ->
            val attrs = match.value
            val rel = extractAttr(attrs, "rel")?.lowercase(Locale.US).orEmpty()
            val href = extractAttr(attrs, "href")
            if (rel == "image_src" && !href.isNullOrBlank()) {
                recordImage(href, pageTitle, 102)
            }
        }

        // 2. JSON-LD embedded media objects
        JSON_LD_REGEX.findAll(html).forEach { match ->
            val json = match.groupValues.getOrNull(1).orEmpty()
            JSON_IMAGE_VALUE_REGEX.findAll(json).forEach { imgMatch ->
                val raw = imgMatch.groupValues.getOrNull(1)
                if (!raw.isNullOrBlank()) {
                    recordImage(raw, pageTitle, 96)
                }
            }
        }

        // 3. <source srcset="..."> & <img> tags (high-res priority)
        SOURCE_TAG_REGEX.findAll(html).forEach { match ->
            val srcset = extractAttr(match.value, "srcset") ?: extractAttr(match.value, "data-srcset")
            pickBestFromSrcset(srcset)?.let { best ->
                recordImage(best, pageTitle, 88)
            }
        }

        IMG_TAG_REGEX.findAll(html).forEach { match ->
            val tag = match.value
            val alt = extractAttr(tag, "alt") ?: extractAttr(tag, "title")
            val srcset = extractAttr(tag, "srcset") ?: extractAttr(tag, "data-srcset")
            pickBestFromSrcset(srcset)?.let { best ->
                recordImage(best, alt, 90)
            }
            HIGH_RES_IMG_ATTRS.forEachIndexed { idx, attrName ->
                val valUrl = extractAttr(tag, attrName)
                if (!valUrl.isNullOrBlank()) {
                    val attrScore = if (idx <= 3) 86 else 72
                    recordImage(valUrl, alt, attrScore)
                }
            }
        }

        // 4. CSS background-image: url(...)
        CSS_BG_URL_REGEX.findAll(html).forEach { match ->
            val raw = match.groupValues.getOrNull(1)
            if (!raw.isNullOrBlank()) {
                recordImage(raw, pageTitle, 58)
            }
        }

        // 5. <a href="..."> — either direct image URL (full-res original!) OR nested sub-page
        ANCHOR_REGEX.findAll(html).forEach { match ->
            val attrs = match.groupValues.getOrNull(1).orEmpty()
            val innerHtml = match.groupValues.getOrNull(2).orEmpty()
            val href = extractAttr(attrs, "href") ?: return@forEach
            val resolved = resolve(href) ?: return@forEach
            val anchorTitle = extractAttr(attrs, "title")
                ?: HTML_TAG_STRIP_REGEX.replace(innerHtml, " ").trim().takeIf { it.isNotBlank() }

            if (isLikelyDirectImageUrl(resolved)) {
                recordImage(resolved, anchorTitle ?: pageTitle, 118)
            } else {
                unwrapQueryImageUrls(resolved).forEach { unwrappedImg ->
                    if (isLikelyDirectImageUrl(unwrappedImg)) {
                        recordImage(unwrappedImg, anchorTitle ?: pageTitle, 114)
                    }
                }
                if (!isSkippableSubpageUrl(resolved)) {
                    val linkScore = scoreNestedLink(
                        url = resolved,
                        innerHtml = innerHtml,
                        anchorTitle = anchorTitle,
                        rootHost = pageHost
                    )
                    if (linkScore > 0) {
                        nested += QueuedLink(url = resolved, priority = linkScore)
                    }
                }
            }
        }

        // 6. <iframe src="..."> nested viewer pages
        IFRAME_TAG_REGEX.findAll(html).forEach { match ->
            val src = extractAttr(match.value, "src")
            val resolved = resolve(src) ?: return@forEach
            if (!isSkippableSubpageUrl(resolved)) {
                nested += QueuedLink(url = resolved, priority = 65)
            }
        }

        return ParsedPage(
            images = images.values.toList(),
            nestedLinks = nested
        )
    }

    private fun extractBaseUrl(pageUrl: String, html: String): HttpUrl? {
        val baseMatch = BASE_TAG_REGEX.find(html)?.value
        val baseHref = baseMatch?.let { extractAttr(it, "href") }?.trim()
        val pageHttp = pageUrl.toHttpUrlOrNull()
        if (baseHref.isNullOrBlank()) return pageHttp
        return pageHttp?.resolve(baseHref) ?: baseHref.toHttpUrlOrNull() ?: pageHttp
    }

    private fun extractPageTitle(html: String): String {
        val raw = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
        return decodeHtmlAndJsonEscapes(HTML_TAG_STRIP_REGEX.replace(raw, " "))
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(80)
    }

    private fun scoreNestedLink(
        url: String,
        innerHtml: String,
        anchorTitle: String?,
        rootHost: String
    ): Int {
        val lower = url.lowercase(Locale.US)
        if (NON_HTML_EXT_REGEX.containsMatchIn(lower)) return -1
        if (SKIP_PATH_KEYWORDS.any { lower.contains(it) }) return -1

        var score = 0
        val hasThumbImg = innerHtml.contains("<img", ignoreCase = true)
        if (hasThumbImg) score += 65

        val linkHost = url.toHttpUrlOrNull()?.host?.lowercase(Locale.US).orEmpty()
        if (linkHost.isNotBlank() && (linkHost == rootHost || linkHost.endsWith(".$rootHost") || rootHost.endsWith(".$linkHost"))) {
            score += 35
        } else {
            score += 10
        }

        val combinedText = "$lower ${anchorTitle.orEmpty().lowercase(Locale.US)}"
        val keywordMatches = MEDIA_LINK_HINTS.count { combinedText.contains(it) }
        score += keywordMatches * 22

        return score
    }

    private fun isSkippableSubpageUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return NON_HTML_EXT_REGEX.containsMatchIn(lower) ||
            SKIP_PATH_KEYWORDS.any { lower.contains(it) }
    }

    private fun pickBestFromSrcset(srcset: String?): String? {
        if (srcset.isNullOrBlank()) return null
        var bestUrl: String? = null
        var bestWeight = -1f
        srcset.split(',').forEach { entry ->
            val parts = entry.trim().split(WHITESPACE_REGEX).filter { it.isNotBlank() }
            val candidateUrl = parts.firstOrNull() ?: return@forEach
            val descriptor = parts.getOrNull(1)?.lowercase(Locale.US).orEmpty()
            val weight = when {
                descriptor.endsWith("w") -> descriptor.dropLast(1).toFloatOrNull() ?: 1f
                descriptor.endsWith("x") -> (descriptor.dropLast(1).toFloatOrNull() ?: 1f) * 1000f
                else -> 100f
            }
            if (weight >= bestWeight) {
                bestWeight = weight
                bestUrl = candidateUrl
            }
        }
        return bestUrl
    }

    private fun unwrapQueryImageUrls(url: String): List<String> {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<String>()
        val keys = runCatching { parsed.queryParameterNames }.getOrNull() ?: return emptyList()
        for (key in keys) {
            if (key.lowercase(Locale.US) in UNWRAP_IMAGE_QUERY_KEYS) {
                val value = runCatching { parsed.getQueryParameter(key) }.getOrNull().orEmpty()
                val decoded = decodePossibleUrl(value)
                if (decoded != null) results += decoded
            }
        }
        return results
    }

    private fun unwrapQueryTargetPageUrls(url: String): List<String> {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<String>()
        val keys = runCatching { parsed.queryParameterNames }.getOrNull() ?: return emptyList()
        for (key in keys) {
            if (key.lowercase(Locale.US) in UNWRAP_PAGE_QUERY_KEYS) {
                val value = runCatching { parsed.getQueryParameter(key) }.getOrNull().orEmpty()
                val decoded = decodePossibleUrl(value)
                if (decoded != null && !isLikelyDirectImageUrl(decoded)) {
                    results += decoded
                }
            }
        }
        return results
    }

    private fun decodePossibleUrl(raw: String): String? {
        val candidate = runCatching {
            URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
        }.getOrDefault(raw).trim()
        return if (candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        ) candidate else null
    }

    private fun isNoiseImageUrl(url: String, depth: Int): Boolean {
        val lower = url.lowercase(Locale.US)
        if (lower.startsWith("data:") || lower.startsWith("blob:")) return true
        if (NOISE_IMAGE_SUBSTRINGS.any { lower.contains(it) }) return true
        if (lower.contains(".svg") && depth > 0) return true
        if (lower.endsWith(".ico")) return true
        return false
    }

    private fun isLikelyDirectImageUrl(url: String): Boolean {
        val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
        return DIRECT_IMAGE_EXTENSIONS.any { clean.endsWith(it) }
    }

    private fun cleanCandidateTitle(
        titleHint: String?,
        pageTitle: String,
        imageUrl: String
    ): String {
        val hint = titleHint?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()
        if (hint.isNotBlank() && hint.length >= 2) return hint.take(72)
        if (pageTitle.isNotBlank()) return pageTitle.take(72)
        return deriveTitleFromUrl(imageUrl)
    }

    private fun deriveTitleFromUrl(url: String): String {
        val last = runCatching { Uri.parse(url).lastPathSegment }
            .getOrNull()
            ?.substringBefore('?')
            ?.trim()
            .orEmpty()
        return last.ifBlank { UrlUtils.extractHost(url).ifBlank { "Image" } }.take(72)
    }

    private fun normalizeRootUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val candidate = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            UrlUtils.normalizeShortcutUrl(trimmed)
                ?: UrlUtils.resolveInputToUrl(trimmed, SearchEngine.DUCKDUCKGO)
        }
        return candidate.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    private fun canonicalizeUrl(url: String): String {
        return url.substringBefore('#').trim()
    }

    private fun addCandidate(
        map: ConcurrentHashMap<String, ScrapedImageCandidate>,
        candidate: ScrapedImageCandidate
    ) {
        map.merge(candidate.imageUrl, candidate) { oldVal, newVal ->
            if (newVal.score > oldVal.score) newVal else oldVal
        }
    }

    private fun extractAttr(tagOrAttrs: String, attrName: String): String? {
        val pattern = Regex(
            """(?:^|[\s<a-zA-Z0-9])""" + Regex.escape(attrName) + """\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
            RegexOption.IGNORE_CASE
        )
        val match = pattern.find(tagOrAttrs) ?: return null
        return (match.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }
            ?: match.groupValues.getOrNull(2)?.takeIf { it.isNotEmpty() }
            ?: match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() })
            ?.let(::decodeHtmlAndJsonEscapes)
    }

    private fun decodeHtmlAndJsonEscapes(input: String): String {
        return input
            .replace("\\/", "/")
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\u003d", "=", ignoreCase = true)
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

    data class ScrapeOutput(
        val rootUrl: String,
        val candidates: List<ScrapedImageCandidate>,
        val pagesScanned: Int
    )

    internal data class QueuedLink(
        val url: String,
        val priority: Int
    )

    internal data class ParsedPage(
        val images: List<ScrapedImageCandidate>,
        val nestedLinks: List<QueuedLink>
    )

    private sealed interface FetchResult {
        data class DirectImage(val finalUrl: String) : FetchResult
        data class HtmlPage(val finalUrl: String, val html: String) : FetchResult
    }

    companion object {
        const val DEFAULT_MAX_DEPTH = 2
        const val DEFAULT_MAX_PAGES = 12
        const val DEFAULT_MAX_IMAGES = 40
        private const val CONCURRENCY = 4
        private const val MAX_NEXT_FRONTIER = 16
        private const val MAX_HTML_CHARS = 1_200_000
        private const val DESKTOP_MOBILE_HYBRID_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val DIRECT_IMAGE_EXTENSIONS = listOf(
            ".jpg", ".jpeg", ".png", ".webp", ".avif", ".gif", ".bmp"
        )
        private val META_IMAGE_KEYS = setOf(
            "og:image", "og:image:secure_url", "og:image:url", "twitter:image", "twitter:image:src"
        )
        private val HIGH_RES_IMG_ATTRS = listOf(
            "data-original", "data-full-src", "data-highres", "data-zoom-image",
            "data-src", "data-lazy-src", "data-url", "src"
        )
        private val UNWRAP_IMAGE_QUERY_KEYS = setOf(
            "imgurl", "img_url", "mediaurl", "image", "pic", "photo", "src", "file"
        )
        private val UNWRAP_PAGE_QUERY_KEYS = setOf("url", "u", "q", "target", "dest", "redirect")
        private val NOISE_IMAGE_SUBSTRINGS = listOf(
            "favicon", "apple-touch-icon", "spacer", "blank.gif", "pixel.gif",
            "1x1", "doubleclick", "analytics", "spinner", "loading.gif", "/sprite"
        )
        private val SKIP_PATH_KEYWORDS = listOf(
            "login", "signin", "signup", "register", "logout", "privacy", "terms",
            "cookie", "cart", "checkout", "mailto:", "javascript:", "/share", "intent="
        )
        private val MEDIA_LINK_HINTS = listOf(
            "photo", "pic", "image", "img", "pin", "wallpaper", "gallery", "album",
            "full", "original", "view", "media", "attachment", "zoom", "raw", "art", "post"
        )

        private val NON_HTML_EXT_REGEX = Regex(
            """\.(?:pdf|zip|rar|7z|tar|gz|mp4|webm|mkv|mp3|wav|ogg|css|js|mjs|woff2?|ttf|apk|exe)(?:$|[?#])""",
            RegexOption.IGNORE_CASE
        )
        private val TITLE_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val BASE_TAG_REGEX = Regex("""<base\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val META_TAG_REGEX = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val LINK_TAG_REGEX = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val SOURCE_TAG_REGEX = Regex("""<source\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val IFRAME_TAG_REGEX = Regex("""<iframe\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val ANCHOR_REGEX = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val JSON_LD_REGEX = Regex("""<script[^>]*type\s*=\s*["']application/ld\+json["'][^>]*>(.*?)</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val JSON_IMAGE_VALUE_REGEX = Regex("""["'](?:contentUrl|thumbnailUrl|image|url)["']\s*:\s*["'](https?:[^"'\s]+)["']""", RegexOption.IGNORE_CASE)
        private val CSS_BG_URL_REGEX = Regex("""background-image\s*:\s*url\(\s*['"]?([^'")\s]+)['"]?\s*\)""", RegexOption.IGNORE_CASE)
        private val REFRESH_URL_REGEX = Regex("""url\s*=\s*['"]?([^'";\s]+)['"]?""", RegexOption.IGNORE_CASE)
        private val HTML_TAG_STRIP_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
    }
}
