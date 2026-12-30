package com.example.feature.media.resolver

import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaFormatType
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.MediaQualityOption
import com.example.feature.media.model.PageMediaSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Combines on-demand companion DOM/resource snapshots with lightweight site-aware extraction:
 *  - Reddit: public `<post>.json` endpoint (galleries + `v.redd.it` video/audio manifests)
 *  - Facebook / Instagram / X: embedded HD progressive MP4, DASH/HLS & `name=orig` image URLs
 *  - Generic: HTML5 `<video>`, `<source>`, `og:video`, `og:image`, `srcset` max, Resource Timing
 * Never persists private tab URLs/cookies and respects YouTube / DRM blocks cleanly.
 */
class SiteMediaExtractor(
    private val okHttpClient: OkHttpClient
) {
    private val embeddedVideoKeyRegex = Regex(
        """"(?:playable_url_quality_hd|browser_native_hd_url|playable_url|browser_native_sd_url|hd_src_no_ratelimit|hd_src|sd_src|video_url|contentUrl|hls_url|dash_url|fallback_url)"\s*:\s*"(https?:[^"]+)""""
    )
    private val escapedMp4Regex = Regex(
        """https?:\\?/\\?/[^"'\s<>\\]+\.(?:mp4|m3u8|mpd)(?:\?[^"'\s<>\\]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val ogMetaRegex = Regex(
        """<meta[^>]+(?:property|name)=["']([^"']+)["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val imgSrcRegex = Regex(
        """<img[^>]+src=["'](https?://[^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    suspend fun extract(
        pageUrl: String,
        pageTitle: String,
        snapshot: PageMediaSnapshot?,
        userAgent: String? = null,
        cookieHeader: String? = null
    ): MediaDetectionState = withContext(Dispatchers.IO) {
        val normalizedUrl = pageUrl.trim()
        if (!MediaUrlUpgrader.isHttpUrl(normalizedUrl)) {
            return@withContext MediaDetectionState.Unsupported(
                pageUrl = normalizedUrl,
                reason = "Open a standard web page (HTTP/HTTPS) to detect downloadable media."
            )
        }
        MediaUrlUpgrader.isUnsupportedSite(normalizedUrl)?.let { reason ->
            return@withContext MediaDetectionState.Unsupported(pageUrl = normalizedUrl, reason = reason)
        }

        val platform = MediaUrlUpgrader.detectPlatformLabel(normalizedUrl)
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: snapshot?.userAgent?.takeIf { it.isNotBlank() }
        val effectiveTitle = pageTitle.ifBlank { snapshot?.title.orEmpty() }.ifBlank { "$platform Media" }

        val videoBuckets = linkedMapOf<String, MutableList<MediaQualityOption>>()
        val manifestUrls = linkedSetOf<String>()
        val imageItems = linkedMapOf<String, DetectedMediaItem>()
        var drmSkipped = 0
        var bestPoster: String? = snapshot?.ogTags?.get("og:image")
            ?: snapshot?.ogTags?.get("twitter:image")

        // 1. Parse companion DOM + Resource Timing snapshot (zero-cost during scrolling)
        if (snapshot != null) {
            for (video in snapshot.videos) {
                if (bestPoster.isNullOrBlank() && video.poster.isNotBlank()) bestPoster = video.poster
                val candidates = (listOf(video.src) + video.sources)
                    .map { MediaUrlUpgrader.resolveRelativeUrl(normalizedUrl, it) }
                    .filter { MediaUrlUpgrader.isHttpUrl(it) && !MediaUrlUpgrader.isUnsupportedMediaUrl(it) }
                for (url in candidates) {
                    if (MediaUrlUpgrader.isManifestUrl(url)) {
                        manifestUrls.add(url)
                    } else if (MediaUrlUpgrader.isVideoFileUrl(url) || url.contains("video", ignoreCase = true)) {
                        addVideoOption(videoBuckets, url, video.width, video.height, "Video", MediaFormatType.DIRECT)
                    }
                }
            }

            // OpenGraph / Twitter meta tags
            snapshot.ogTags.forEach { (key, value) ->
                val resolved = MediaUrlUpgrader.resolveRelativeUrl(normalizedUrl, value)
                if (!MediaUrlUpgrader.isHttpUrl(resolved) || MediaUrlUpgrader.isUnsupportedMediaUrl(resolved)) return@forEach
                when {
                    key.startsWith("og:video") || key.startsWith("twitter:player:stream") -> {
                        if (MediaUrlUpgrader.isManifestUrl(resolved)) manifestUrls.add(resolved)
                        else if (MediaUrlUpgrader.isVideoFileUrl(resolved)) {
                            addVideoOption(videoBuckets, resolved, 0, 0, "HD", MediaFormatType.DIRECT)
                        }
                    }
                    key == "og:image" || key == "twitter:image" || key == "twitter:image:src" -> {
                        val upgraded = MediaUrlUpgrader.upgradeImageUrl(resolved)
                        if (!MediaUrlUpgrader.isLowValueImage(upgraded)) {
                            addImageItem(imageItems, upgraded, effectiveTitle, normalizedUrl, effectiveUa, platform, 0, 0)
                        }
                    }
                }
            }

            // Resource Timing API captured media requests (catches X/IG/FB progressive MP4 & HLS/DASH)
            for (rawRes in snapshot.resourceUrls) {
                val resolved = MediaUrlUpgrader.unescapeJsonUrl(rawRes)
                if (!MediaUrlUpgrader.isHttpUrl(resolved) || MediaUrlUpgrader.isUnsupportedMediaUrl(resolved)) continue
                when {
                    MediaUrlUpgrader.isManifestUrl(resolved) -> manifestUrls.add(resolved)
                    MediaUrlUpgrader.isVideoFileUrl(resolved) -> {
                        addVideoOption(videoBuckets, resolved, 0, 0, inferLabelFromUrl(resolved), MediaFormatType.DIRECT)
                    }
                    MediaUrlUpgrader.isImageFileUrl(resolved) -> {
                        val upgraded = MediaUrlUpgrader.upgradeImageUrl(resolved)
                        if (!MediaUrlUpgrader.isLowValueImage(upgraded)) {
                            addImageItem(imageItems, upgraded, effectiveTitle, normalizedUrl, effectiveUa, platform, 0, 0)
                        }
                    }
                }
            }

            // Embedded JSON hints extracted on-demand from <script> tags
            for (hint in snapshot.embeddedHints) {
                parseEmbeddedText(hint, normalizedUrl, effectiveTitle, effectiveUa, platform, videoBuckets, manifestUrls, imageItems)
            }

            // DOM <img> + srcset max-resolution selection
            for (img in snapshot.images) {
                val bestSrcset = MediaUrlUpgrader.pickBestFromSrcset(img.srcset)
                val rawCandidate = bestSrcset?.first
                    ?: img.currentSrc.takeIf { it.isNotBlank() }
                    ?: img.src
                val resolved = MediaUrlUpgrader.resolveRelativeUrl(normalizedUrl, rawCandidate)
                val upgraded = MediaUrlUpgrader.upgradeImageUrl(resolved)
                val width = maxOf(img.naturalWidth, bestSrcset?.second ?: 0)
                val height = img.naturalHeight
                if (!MediaUrlUpgrader.isLowValueImage(upgraded, width, height)) {
                    val itemTitle = img.alt.trim().ifBlank { effectiveTitle }
                    addImageItem(imageItems, upgraded, itemTitle, normalizedUrl, effectiveUa, platform, width, height)
                }
            }
        }

        // 2. Site-aware enrichment: Reddit public JSON endpoint
        if (platform == "Reddit" && normalizedUrl.contains("/comments/")) {
            val redditResult = fetchAndParseRedditPostJson(normalizedUrl, effectiveTitle, effectiveUa, cookieHeader)
            redditResult.manifestUrls.forEach { manifestUrls.add(it) }
            redditResult.directVideos.forEach { opt ->
                addVideoOption(
                    videoBuckets,
                    opt.url,
                    opt.width,
                    opt.height,
                    opt.label,
                    opt.formatType,
                    opt.audioUrl,
                    hasAudio = opt.hasAudio
                )
            }
            redditResult.images.forEach { img ->
                addImageItem(imageItems, img.url, img.title, normalizedUrl, effectiveUa, "Reddit", img.width, img.height)
            }
            if (bestPoster.isNullOrBlank()) bestPoster = redditResult.posterUrl
        }

        // 3. Fallback lightweight HTML fetch if companion snapshot was missing or found nothing
        if (snapshot == null || (videoBuckets.isEmpty() && manifestUrls.isEmpty() && imageItems.isEmpty())) {
            val html = fetchText(normalizedUrl, effectiveUa, normalizedUrl, cookieHeader, maxBytes = 1_500_000)
            if (!html.isNullOrBlank()) {
                parseEmbeddedText(html, normalizedUrl, effectiveTitle, effectiveUa, platform, videoBuckets, manifestUrls, imageItems)
                ogMetaRegex.findAll(html).forEach { m ->
                    val key = m.groupValues[1].lowercase()
                    val value = MediaUrlUpgrader.unescapeJsonUrl(m.groupValues[2])
                    val resolved = MediaUrlUpgrader.resolveRelativeUrl(normalizedUrl, value)
                    if (!MediaUrlUpgrader.isHttpUrl(resolved) || MediaUrlUpgrader.isUnsupportedMediaUrl(resolved)) return@forEach
                    if (key == "og:image" || key == "twitter:image") {
                        val up = MediaUrlUpgrader.upgradeImageUrl(resolved)
                        if (!MediaUrlUpgrader.isLowValueImage(up)) {
                            addImageItem(imageItems, up, effectiveTitle, normalizedUrl, effectiveUa, platform, 0, 0)
                        }
                    } else if (key.startsWith("og:video") || key.startsWith("twitter:player:stream")) {
                        if (MediaUrlUpgrader.isManifestUrl(resolved)) manifestUrls.add(resolved)
                        else if (MediaUrlUpgrader.isVideoFileUrl(resolved)) {
                            addVideoOption(videoBuckets, resolved, 0, 0, "HD", MediaFormatType.DIRECT)
                        }
                    }
                }
                if (imageItems.isEmpty()) {
                    imgSrcRegex.findAll(html).take(40).forEach { m ->
                        val up = MediaUrlUpgrader.upgradeImageUrl(m.groupValues[1])
                        if (!MediaUrlUpgrader.isLowValueImage(up)) {
                            addImageItem(imageItems, up, effectiveTitle, normalizedUrl, effectiveUa, platform, 0, 0)
                        }
                    }
                }
            }
        }

        // 4. Resolve up to 6 HLS/DASH manifests for exact resolution + audio-pair options
        val resolvedManifestOptions = mutableListOf<MediaQualityOption>()
        for (mUrl in manifestUrls.take(6)) {
            if (MediaUrlUpgrader.isLikelyAudioUrl(mUrl)) continue
            val body = fetchText(mUrl, effectiveUa, normalizedUrl, cookieHeader, maxBytes = 512_000) ?: continue
            val parsed = if (MediaUrlUpgrader.isHlsUrl(mUrl) || body.trimStart().startsWith("#EXTM3U")) {
                ManifestParser.parseHlsPlaylist(mUrl, body)
            } else {
                ManifestParser.parseDashMpd(mUrl, body)
            }
            if (parsed.isDrmProtected) {
                drmSkipped++
                continue
            }
            resolvedManifestOptions.addAll(parsed.options)
        }

        // 5. Build final ranked DetectedMediaItem list (videos first, then best-res images)
        val finalItems = mutableListOf<DetectedMediaItem>()

        // Combine all direct video variants + manifest options cleanly
        val allVideoOptions = buildList {
            videoBuckets.values.forEach { addAll(it) }
            addAll(resolvedManifestOptions)
        }.filterNot { MediaUrlUpgrader.isLikelyAudioUrl(it.url) && !it.requiresMux }

        if (allVideoOptions.isNotEmpty()) {
            val ranked = ManifestParser.rankAndMarkBest(allVideoOptions)
            finalItems.add(
                DetectedMediaItem(
                    id = "video_${normalizedUrl.hashCode()}",
                    title = effectiveTitle,
                    kind = MediaKind.VIDEO,
                    thumbnailUrl = bestPoster,
                    options = ranked,
                    selectedOptionId = ranked.first().id,
                    sourcePageUrl = normalizedUrl,
                    refererUrl = normalizedUrl,
                    userAgent = effectiveUa,
                    platformLabel = platform
                )
            )
        }

        finalItems.addAll(
            imageItems.values
                .sortedByDescending { it.bestOption.resolutionArea }
                .take(80)
        )

        if (finalItems.isEmpty() && drmSkipped > 0) {
            return@withContext MediaDetectionState.Unsupported(
                pageUrl = normalizedUrl,
                reason = "Detected stream is encrypted or DRM-protected and cannot be downloaded."
            )
        }

        MediaDetectionState.Ready(
            pageUrl = normalizedUrl,
            pageTitle = effectiveTitle,
            platformLabel = platform,
            items = finalItems,
            drmItemsSkipped = drmSkipped
        )
    }

    internal fun parseRedditPostJson(
        pageUrl: String,
        jsonBody: String,
        fallbackTitle: String,
        userAgent: String?
    ): RedditParsedMedia {
        val manifests = mutableListOf<String>()
        val directVideos = mutableListOf<MediaQualityOption>()
        val images = mutableListOf<SimpleImageCandidate>()
        var posterUrl: String? = null

        runCatching {
            val root = JSONArray(jsonBody)
            val postData = root.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data") ?: return@runCatching
            val title = postData.optString("title").ifBlank { fallbackTitle }
            val thumb = postData.optString("thumbnail")
            if (MediaUrlUpgrader.isHttpUrl(thumb)) posterUrl = MediaUrlUpgrader.unescapeJsonUrl(thumb)

            // Video (v.redd.it)
            val redditVideo = postData.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                ?: postData.optJSONObject("media")?.optJSONObject("reddit_video")
            if (redditVideo != null) {
                redditVideo.optString("hls_url").takeIf { MediaUrlUpgrader.isHttpUrl(it) }?.let {
                    manifests.add(MediaUrlUpgrader.unescapeJsonUrl(it))
                }
                redditVideo.optString("dash_url").takeIf { MediaUrlUpgrader.isHttpUrl(it) }?.let {
                    manifests.add(MediaUrlUpgrader.unescapeJsonUrl(it))
                }
                redditVideo.optString("fallback_url").takeIf { MediaUrlUpgrader.isHttpUrl(it) }?.let { fb ->
                    val cleanFb = MediaUrlUpgrader.unescapeJsonUrl(fb)
                    val h = redditVideo.optInt("height", 0)
                    val w = redditVideo.optInt("width", 0)
                    val isSilentFallback = cleanFb.contains("DASH_", ignoreCase = true) || cleanFb.contains("source=fallback", ignoreCase = true)
                    val baseLabel = ManifestParser.buildQualityLabel(w, h, 0, "MP4")
                    directVideos.add(
                        MediaQualityOption(
                            id = "reddit_fb_${h}_${cleanFb.hashCode()}",
                            url = cleanFb,
                            label = if (isSilentFallback) "$baseLabel · Video only" else baseLabel,
                            width = w,
                            height = h,
                            mimeType = "video/mp4",
                            formatType = MediaFormatType.DIRECT,
                            hasAudio = !isSilentFallback
                        )
                    )
                }
            }

            // Gallery images (highest resolution `s.u`)
            val metadata = postData.optJSONObject("media_metadata")
            if (metadata != null) {
                val galleryItems = postData.optJSONObject("gallery_data")?.optJSONArray("items")
                val orderedIds = if (galleryItems != null) {
                    (0 until galleryItems.length()).mapNotNull { galleryItems.optJSONObject(it)?.optString("media_id") }
                } else {
                    metadata.keys().asSequence().toList()
                }
                orderedIds.forEachIndexed { idx, mediaId ->
                    val metaObj = metadata.optJSONObject(mediaId) ?: return@forEachIndexed
                    val sObj = metaObj.optJSONObject("s") ?: return@forEachIndexed
                    val rawImg = sObj.optString("u").ifBlank { sObj.optString("gif") }
                    val cleanImg = MediaUrlUpgrader.unescapeJsonUrl(rawImg)
                    if (MediaUrlUpgrader.isHttpUrl(cleanImg)) {
                        images.add(
                            SimpleImageCandidate(
                                url = cleanImg,
                                title = "$title (${idx + 1})",
                                width = sObj.optInt("x", 0),
                                height = sObj.optInt("y", 0)
                            )
                        )
                    }
                }
            }

            // Single direct post image
            val urlOverridden = postData.optString("url_overridden_by_dest").ifBlank { postData.optString("url") }
            if (MediaUrlUpgrader.isImageFileUrl(urlOverridden)) {
                images.add(SimpleImageCandidate(MediaUrlUpgrader.upgradeImageUrl(urlOverridden), title, 0, 0))
            }
        }

        return RedditParsedMedia(manifests, directVideos, images, posterUrl)
    }

    internal fun parseEmbeddedMediaFields(text: String): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        embeddedVideoKeyRegex.findAll(text).forEach { m ->
            val rawMatch = m.value
            val key = rawMatch.substringBefore(':').trim().trim('"')
            val url = MediaUrlUpgrader.unescapeJsonUrl(m.groupValues[1])
            if (MediaUrlUpgrader.isHttpUrl(url) && !MediaUrlUpgrader.isUnsupportedMediaUrl(url)) {
                found.add(key to url)
            }
        }
        return found
    }

    private fun parseEmbeddedText(
        text: String,
        pageUrl: String,
        title: String,
        userAgent: String?,
        platform: String,
        videoBuckets: MutableMap<String, MutableList<MediaQualityOption>>,
        manifestUrls: MutableSet<String>,
        imageItems: MutableMap<String, DetectedMediaItem>
    ) {
        if (text.isBlank()) return
        for ((key, url) in parseEmbeddedMediaFields(text)) {
            when {
                MediaUrlUpgrader.isManifestUrl(url) -> manifestUrls.add(url)
                MediaUrlUpgrader.isVideoFileUrl(url) || key.contains("hd") || key.contains("playable") || key.contains("video") -> {
                    val label = when {
                        key.contains("hd", ignoreCase = true) -> "HD"
                        key.contains("sd", ignoreCase = true) -> "SD"
                        else -> inferLabelFromUrl(url)
                    }
                    val estimatedHeight = when {
                        key.contains("hd", ignoreCase = true) -> 1080
                        key.contains("sd", ignoreCase = true) -> 480
                        else -> 0
                    }
                    addVideoOption(videoBuckets, url, 0, estimatedHeight, label, MediaFormatType.DIRECT)
                }
                MediaUrlUpgrader.isImageFileUrl(url) -> {
                    val up = MediaUrlUpgrader.upgradeImageUrl(url)
                    if (!MediaUrlUpgrader.isLowValueImage(up)) {
                        addImageItem(imageItems, up, title, pageUrl, userAgent, platform, 0, 0)
                    }
                }
            }
        }
        escapedMp4Regex.findAll(text).take(24).forEach { m ->
            val url = MediaUrlUpgrader.unescapeJsonUrl(m.value)
            if (!MediaUrlUpgrader.isHttpUrl(url) || MediaUrlUpgrader.isUnsupportedMediaUrl(url)) return@forEach
            if (MediaUrlUpgrader.isManifestUrl(url)) manifestUrls.add(url)
            else if (MediaUrlUpgrader.isVideoFileUrl(url)) {
                addVideoOption(videoBuckets, url, 0, 0, inferLabelFromUrl(url), MediaFormatType.DIRECT)
            }
        }
    }

    private suspend fun fetchAndParseRedditPostJson(
        pageUrl: String,
        title: String,
        userAgent: String?,
        cookieHeader: String?
    ): RedditParsedMedia {
        val cleanBase = pageUrl.substringBefore('#').substringBefore('?').trimEnd('/')
        val jsonUrl = if (cleanBase.endsWith(".json")) cleanBase else "$cleanBase.json"
        val body = fetchText(jsonUrl, userAgent, pageUrl, cookieHeader, maxBytes = 1_500_000)
            ?: return RedditParsedMedia()
        return parseRedditPostJson(pageUrl, body, title, userAgent)
    }

    private fun fetchText(
        url: String,
        userAgent: String?,
        refererUrl: String?,
        cookieHeader: String?,
        maxBytes: Int
    ): String? {
        return runCatching {
            val req = Request.Builder().url(url).apply {
                if (!userAgent.isNullOrBlank()) header("User-Agent", userAgent)
                if (!refererUrl.isNullOrBlank()) header("Referer", refererUrl)
                if (!cookieHeader.isNullOrBlank()) header("Cookie", cookieHeader)
                header("Accept", "application/json,text/html,application/vnd.apple.mpegurl,application/dash+xml,*/*")
            }.build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val source = body.source()
                source.request(maxBytes.toLong())
                val buffered = source.buffer.clone()
                val readLen = minOf(buffered.size, maxBytes.toLong())
                buffered.readUtf8(readLen)
            }
        }.getOrNull()
    }

    private fun addVideoOption(
        buckets: MutableMap<String, MutableList<MediaQualityOption>>,
        url: String,
        width: Int,
        height: Int,
        label: String,
        formatType: MediaFormatType,
        audioUrl: String? = null,
        hasAudio: Boolean = true
    ) {
        val key = MediaUrlUpgrader.canonicalKey(url)
        val list = buckets.getOrPut(key) { mutableListOf() }
        if (list.any { it.url == url }) return
        val effectiveHeight = if (height > 0) height else inferHeightFromUrl(url)
        val effectiveLabel = if (label.contains("Video only", ignoreCase = true)) {
            label
        } else if (height > 0 || effectiveHeight > 0) {
            ManifestParser.buildQualityLabel(width, effectiveHeight, 0, label)
        } else {
            label
        }
        list.add(
            MediaQualityOption(
                id = "vid_${effectiveHeight}_${url.hashCode()}",
                url = url,
                audioUrl = audioUrl,
                label = effectiveLabel,
                width = width,
                height = effectiveHeight,
                mimeType = MediaUrlUpgrader.guessMimeType(url, "video/mp4"),
                formatType = formatType,
                requiresMux = audioUrl != null,
                hasAudio = hasAudio || audioUrl != null
            )
        )
    }

    private fun addImageItem(
        images: MutableMap<String, DetectedMediaItem>,
        url: String,
        title: String,
        pageUrl: String,
        userAgent: String?,
        platform: String,
        width: Int,
        height: Int
    ) {
        val key = MediaUrlUpgrader.canonicalKey(url)
        val existing = images[key]
        val newArea = width.toLong() * height.toLong()
        val incomingIsOrig = url.contains("name=orig", ignoreCase = true)
        val existingIsOrig = existing?.bestOption?.url?.contains("name=orig", ignoreCase = true) == true
        if (existing != null) {
            val existingArea = existing.bestOption.resolutionArea
            val keepExisting = when {
                existingArea > 0L && newArea == 0L -> true
                existingArea >= newArea && !(incomingIsOrig && !existingIsOrig) -> true
                else -> false
            }
            if (keepExisting) return
        }
        val optId = "img_${url.hashCode()}"
        val isOrig = url.contains("name=orig", ignoreCase = true) || !url.contains("?")
        val label = when {
            width > 0 && height > 0 -> "${width}x${height}"
            isOrig -> "ORIG"
            else -> "Best"
        }
        val opt = MediaQualityOption(
            id = optId,
            url = url,
            label = label,
            width = width,
            height = height,
            mimeType = MediaUrlUpgrader.guessMimeType(url, "image/jpeg"),
            formatType = MediaFormatType.DIRECT,
            isBest = true
        )
        images[key] = DetectedMediaItem(
            id = existing?.id ?: "img_${UUID.randomUUID().toString().take(8)}",
            title = title.ifBlank { "$platform Image" },
            kind = MediaKind.IMAGE,
            thumbnailUrl = url,
            options = listOf(opt),
            selectedOptionId = optId,
            sourcePageUrl = pageUrl,
            refererUrl = pageUrl,
            userAgent = userAgent,
            platformLabel = platform
        )
    }

    private fun inferHeightFromUrl(url: String): Int {
        val m = Regex("""(?:^|[/_.?\-])(2160|1440|1080|720|480|360)p?(?:$|[/_.?\-])""", RegexOption.IGNORE_CASE).find(url)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun inferLabelFromUrl(url: String): String {
        val h = inferHeightFromUrl(url)
        return if (h > 0) "${h}p" else "MP4"
    }

    internal data class SimpleImageCandidate(
        val url: String,
        val title: String,
        val width: Int,
        val height: Int
    )

    internal data class RedditParsedMedia(
        val manifestUrls: List<String> = emptyList(),
        val directVideos: List<MediaQualityOption> = emptyList(),
        val images: List<SimpleImageCandidate> = emptyList(),
        val posterUrl: String? = null
    )
}
