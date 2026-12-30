package com.example.feature.media.resolver

import com.example.feature.media.model.MediaFormatType
import com.example.feature.media.model.MediaQualityOption
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/**
 * Result of parsing an HLS (.m3u8) or DASH (.mpd) manifest.
 */
data class ManifestParseResult(
    val options: List<MediaQualityOption>,
    val isDrmProtected: Boolean = false
)

/**
 * yt-dlp inspired pure Kotlin parser for HLS master/media playlists and DASH MPD manifests.
 * Detects encryption/DRM gracefully and pairs highest-bitrate video with best audio tracks.
 */
object ManifestParser {

    private val RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
    private val BANDWIDTH_REGEX = Regex("""(?:AVERAGE-)?BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
    private val URI_ATTR_REGEX = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val GROUP_ID_REGEX = Regex("""GROUP-ID="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val AUDIO_REF_REGEX = Regex("""AUDIO="([^"]+)"""", RegexOption.IGNORE_CASE)

    fun parseHlsPlaylist(manifestUrl: String, body: String): ManifestParseResult {
        if (body.isBlank() || !body.contains("#EXTM3U", ignoreCase = true)) {
            return ManifestParseResult(emptyList())
        }
        // Detect encrypted/DRM streams (SAMPLE-AES, AES-128 with non-NONE method, FairPlay/Widevine)
        val hasEncryptedKey = body.lineSequence().any { raw ->
            val line = raw.trim()
            if (line.startsWith("#EXT-X-KEY", ignoreCase = true) || line.startsWith("#EXT-X-SESSION-KEY", ignoreCase = true)) {
                !line.contains("METHOD=NONE", ignoreCase = true)
            } else {
                false
            }
        }
        if (hasEncryptedKey) {
            return ManifestParseResult(emptyList(), isDrmProtected = true)
        }

        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }
        if (!isMaster) {
            // Single media playlist — expose as one direct HLS option
            return ManifestParseResult(
                options = listOf(
                    MediaQualityOption(
                        id = "hls_default_${manifestUrl.hashCode()}",
                        url = manifestUrl,
                        label = "HLS Stream",
                        mimeType = "video/mp4",
                        formatType = MediaFormatType.HLS_M3U8,
                        isBest = true
                    )
                )
            )
        }

        val audioTracksByGroup = linkedMapOf<String, String>()
        var defaultAudioUrl: String? = null
        for (line in lines) {
            if (!line.startsWith("#EXT-X-MEDIA", ignoreCase = true)) continue
            if (!line.contains("TYPE=AUDIO", ignoreCase = true)) continue
            val audioUri = URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1) ?: continue
            val resolvedAudio = MediaUrlUpgrader.resolveRelativeUrl(manifestUrl, audioUri)
            if (defaultAudioUrl == null || line.contains("DEFAULT=YES", ignoreCase = true)) {
                defaultAudioUrl = resolvedAudio
            }
            val groupId = GROUP_ID_REGEX.find(line)?.groupValues?.getOrNull(1)
            if (!groupId.isNullOrBlank()) {
                if (groupId !in audioTracksByGroup || line.contains("DEFAULT=YES", ignoreCase = true)) {
                    audioTracksByGroup[groupId] = resolvedAudio
                }
            }
        }

        val rawOptions = mutableListOf<MediaQualityOption>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val resMatch = RESOLUTION_REGEX.find(line)
                val width = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val height = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val bandwidth = BANDWIDTH_REGEX.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val bitrateKbps = (bandwidth / 1000L).toInt()
                val audioGroup = AUDIO_REF_REGEX.find(line)?.groupValues?.getOrNull(1)
                val matchedAudio = audioGroup?.let { audioTracksByGroup[it] } ?: defaultAudioUrl

                var nextIdx = i + 1
                while (nextIdx < lines.size && lines[nextIdx].startsWith("#")) {
                    nextIdx++
                }
                if (nextIdx < lines.size) {
                    val streamUrl = MediaUrlUpgrader.resolveRelativeUrl(manifestUrl, lines[nextIdx])
                    if (MediaUrlUpgrader.isHttpUrl(streamUrl) && !MediaUrlUpgrader.isUnsupportedMediaUrl(streamUrl)) {
                        val label = buildQualityLabel(width, height, bitrateKbps, "HLS")
                        rawOptions.add(
                            MediaQualityOption(
                                id = "hls_${height}_${bitrateKbps}_${streamUrl.hashCode()}",
                                url = streamUrl,
                                audioUrl = matchedAudio,
                                label = label,
                                width = width,
                                height = height,
                                bitrateKbps = bitrateKbps,
                                mimeType = "video/mp4",
                                formatType = MediaFormatType.HLS_M3U8,
                                requiresMux = matchedAudio != null,
                                audioMimeType = if (matchedAudio != null) "audio/mp4" else null
                            )
                        )
                    }
                    i = nextIdx
                }
            }
            i++
        }

        return ManifestParseResult(options = rankAndMarkBest(rawOptions))
    }

    /**
     * Parses unencrypted HLS media playlist segment URLs (plus optional EXT-X-MAP init segment).
     */
    fun parseHlsSegments(playlistUrl: String, body: String): Pair<String?, List<String>>? {
        if (body.isBlank() || !body.contains("#EXTM3U", ignoreCase = true)) return null
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // Refuse master playlists here so child .m3u8 text URLs are never concatenated as binary segments.
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }) {
            return null
        }
        var initSegment: String? = null
        val segments = mutableListOf<String>()
        for (line in lines) {
            if (line.startsWith("#EXT-X-KEY", ignoreCase = true) &&
                !line.contains("METHOD=NONE", ignoreCase = true)
            ) {
                return null // Refuse encrypted streams cleanly
            }
            if (line.startsWith("#EXT-X-MAP", ignoreCase = true)) {
                val mapUri = URI_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1)
                if (!mapUri.isNullOrBlank()) {
                    initSegment = MediaUrlUpgrader.resolveRelativeUrl(playlistUrl, mapUri)
                }
                continue
            }
            if (!line.startsWith("#")) {
                val resolved = MediaUrlUpgrader.resolveRelativeUrl(playlistUrl, line)
                if (MediaUrlUpgrader.isHttpUrl(resolved)) {
                    segments.add(resolved)
                }
            }
        }
        return initSegment to segments
    }

    /**
     * Safely parses a DASH MPD XML manifest using XmlPullParser (no external entities / XXE).
     */
    fun parseDashMpd(manifestUrl: String, xmlBody: String): ManifestParseResult {
        if (xmlBody.isBlank()) return ManifestParseResult(emptyList())
        val lowerBody = xmlBody.lowercase()
        if (lowerBody.contains("<contentprotection") || lowerBody.contains("cenc:default_kid")) {
            return ManifestParseResult(emptyList(), isDrmProtected = true)
        }

        val videoReps = mutableListOf<DashRep>()
        val audioReps = mutableListOf<DashRep>()

        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xmlBody))

            var mpdBaseUrl = manifestUrl
            var currentSetType = ""
            var currentSetMime = ""
            var currentSetBaseUrl = ""
            var currentRep: DashRepBuilder? = null
            var inBaseUrl = false
            var insideAdaptationSet = false
            var insideRepresentation = false

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':').lowercase()
                        when (tag) {
                            "baseurl" -> inBaseUrl = true
                            "adaptationset" -> {
                                insideAdaptationSet = true
                                currentSetMime = parser.getAttributeValue(null, "mimeType").orEmpty()
                                val contentType = parser.getAttributeValue(null, "contentType").orEmpty()
                                currentSetType = when {
                                    contentType.equals("video", true) || currentSetMime.startsWith("video/", true) -> "video"
                                    contentType.equals("audio", true) || currentSetMime.startsWith("audio/", true) -> "audio"
                                    else -> ""
                                }
                                currentSetBaseUrl = mpdBaseUrl
                            }
                            "representation" -> {
                                insideRepresentation = true
                                val repMime = parser.getAttributeValue(null, "mimeType").orEmpty().ifBlank { currentSetMime }
                                val type = currentSetType.ifBlank {
                                    when {
                                        repMime.startsWith("video/", true) -> "video"
                                        repMime.startsWith("audio/", true) -> "audio"
                                        else -> ""
                                    }
                                }
                                currentRep = DashRepBuilder(
                                    id = parser.getAttributeValue(null, "id").orEmpty(),
                                    type = type,
                                    mimeType = repMime,
                                    width = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 0,
                                    height = parser.getAttributeValue(null, "height")?.toIntOrNull() ?: 0,
                                    bandwidth = parser.getAttributeValue(null, "bandwidth")?.toLongOrNull() ?: 0L,
                                    baseUrl = currentSetBaseUrl
                                )
                            }
                            "initialization" -> {
                                val src = parser.getAttributeValue(null, "sourceURL").orEmpty()
                                val rep = currentRep
                                if (src.isNotBlank() && rep != null) {
                                    rep.initUrl = MediaUrlUpgrader.resolveRelativeUrl(rep.baseUrl, src)
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inBaseUrl) {
                            val text = parser.text.orEmpty().trim()
                            if (text.isNotBlank()) {
                                when {
                                    insideRepresentation && currentRep != null -> {
                                        currentRep.baseUrl = MediaUrlUpgrader.resolveRelativeUrl(currentRep.baseUrl, text)
                                        currentRep.hasExplicitBaseUrl = true
                                    }
                                    insideAdaptationSet -> {
                                        currentSetBaseUrl = MediaUrlUpgrader.resolveRelativeUrl(mpdBaseUrl, text)
                                    }
                                    else -> {
                                        mpdBaseUrl = MediaUrlUpgrader.resolveRelativeUrl(manifestUrl, text)
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.substringAfter(':').lowercase()
                        when (tag) {
                            "baseurl" -> inBaseUrl = false
                            "representation" -> {
                                currentRep?.build()?.let { rep ->
                                    if (MediaUrlUpgrader.isHttpUrl(rep.url) && !MediaUrlUpgrader.isUnsupportedMediaUrl(rep.url)) {
                                        when (rep.type) {
                                            "video" -> videoReps.add(rep)
                                            "audio" -> audioReps.add(rep)
                                        }
                                    }
                                }
                                currentRep = null
                                insideRepresentation = false
                            }
                            "adaptationset" -> {
                                insideAdaptationSet = false
                                currentSetType = ""
                                currentSetMime = ""
                                currentSetBaseUrl = ""
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
        }

        val bestAudio = audioReps.maxByOrNull { it.bandwidth }
        val rawOptions = videoReps.map { v ->
            val bitrateKbps = (v.bandwidth / 1000L).toInt()
            val label = buildQualityLabel(v.width, v.height, bitrateKbps, "DASH")
            MediaQualityOption(
                id = "dash_${v.id.ifBlank { "${v.height}_$bitrateKbps" }}_${v.url.hashCode()}",
                url = v.url,
                audioUrl = bestAudio?.url,
                label = label,
                width = v.width,
                height = v.height,
                bitrateKbps = bitrateKbps,
                mimeType = v.mimeType.ifBlank { "video/mp4" },
                formatType = MediaFormatType.DASH_MPD,
                requiresMux = bestAudio != null,
                initSegmentUrl = v.initUrl,
                audioInitSegmentUrl = bestAudio?.initUrl,
                audioMimeType = bestAudio?.mimeType?.ifBlank { "audio/mp4" }
            )
        }
        return ManifestParseResult(options = rankAndMarkBest(rawOptions))
    }

    fun rankAndMarkBest(options: List<MediaQualityOption>): List<MediaQualityOption> {
        if (options.isEmpty()) return emptyList()
        val deduped = options
            .distinctBy { "${MediaUrlUpgrader.canonicalKey(it.url)}|${it.audioUrl?.let(MediaUrlUpgrader::canonicalKey).orEmpty()}" }
            .sortedWith(
                compareByDescending<MediaQualityOption> { !it.isAudioOnly }
                    .thenByDescending { it.hasAudio }
                    .thenByDescending { it.resolutionArea }
                    .thenByDescending { it.height }
                    .thenByDescending { it.bitrateKbps }
                    .thenByDescending { it.estimatedBytes ?: 0L }
                    .thenByDescending { if (it.formatType == MediaFormatType.DIRECT) 1 else 0 }
            )
        return deduped.mapIndexed { index, opt -> opt.copy(isBest = index == 0) }
    }

    fun buildQualityLabel(width: Int, height: Int, bitrateKbps: Int, fallback: String): String {
        val resLabel = when {
            height >= 2160 || width >= 3840 -> "4K"
            height >= 1440 || width >= 2560 -> "1440p"
            height >= 1080 || width >= 1920 -> "1080p"
            height >= 720 || width >= 1280 -> "720p"
            height >= 480 || width >= 854 -> "480p"
            height >= 360 || width >= 640 -> "360p"
            height > 0 -> "${height}p"
            else -> ""
        }
        return when {
            resLabel.isNotBlank() && bitrateKbps > 0 -> "$resLabel · ${bitrateKbps} kbps"
            resLabel.isNotBlank() -> resLabel
            bitrateKbps > 0 -> "${bitrateKbps} kbps"
            else -> fallback
        }
    }

    private data class DashRep(
        val id: String,
        val type: String,
        val mimeType: String,
        val width: Int,
        val height: Int,
        val bandwidth: Long,
        val url: String,
        val initUrl: String?
    )

    private class DashRepBuilder(
        val id: String,
        val type: String,
        val mimeType: String,
        val width: Int,
        val height: Int,
        val bandwidth: Long,
        var baseUrl: String,
        var initUrl: String? = null,
        var hasExplicitBaseUrl: Boolean = false
    ) {
        fun build(): DashRep? {
            if (type.isBlank() || baseUrl.isBlank() || !hasExplicitBaseUrl) return null
            if (MediaUrlUpgrader.isDashUrl(baseUrl)) return null
            return DashRep(id, type, mimeType, width, height, bandwidth, baseUrl, initUrl)
        }
    }
}
