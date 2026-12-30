package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.media.MediaDetectorController
import com.example.feature.media.MediaDownloadRequest
import com.example.feature.media.MediaDownloaderFeature
import com.example.feature.media.MediaDownloaderRegistry
import com.example.feature.media.MediaTransferEvent
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaFilterMode
import com.example.feature.media.model.MediaFormatType
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.MediaQualityOption
import com.example.feature.media.model.PageMediaSnapshot
import com.example.feature.media.resolver.ManifestParser
import com.example.feature.media.resolver.MediaUrlUpgrader
import com.example.feature.media.resolver.SiteMediaExtractor
import com.example.feature.media.ui.MediaDetectorSheet
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaDownloaderModuleTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        MediaDownloaderRegistry.setOverride(null)
    }

    @Test
    fun urlUpgrader_upgradesTwitterMediaToOrigAndDeduplicates() {
        val small = "https://pbs.twimg.com/media/Abc123XYZ?format=jpg&name=small"
        val upgraded = MediaUrlUpgrader.upgradeImageUrl(small)
        assertTrue(upgraded.contains("name=orig"))
        assertTrue(upgraded.contains("format=jpg"))

        val large = "https://pbs.twimg.com/media/Abc123XYZ?format=jpg&name=large"
        assertEquals(MediaUrlUpgrader.canonicalKey(small), MediaUrlUpgrader.canonicalKey(large))
    }

    @Test
    fun urlUpgrader_picksHighestWidthFromSrcsetWithEmbeddedCommas() {
        val srcset = "https://cdn.example.com/img/w_400,q_80/photo.jpg 400w, " +
            "https://cdn.example.com/img/w_1920,q_90/photo.jpg 1920w, " +
            "https://cdn.example.com/img/w_800,q_85/photo.jpg 800w"
        val picked = MediaUrlUpgrader.pickBestFromSrcset(srcset)
        assertNotNull(picked)
        assertEquals(1920, picked?.second)
        assertEquals("https://cdn.example.com/img/w_1920,q_90/photo.jpg", picked?.first)
    }

    @Test
    fun urlUpgrader_blocksYouTubeAndDrmPlatforms() {
        assertNotNull(MediaUrlUpgrader.isUnsupportedSite("https://www.youtube.com/watch?v=abc"))
        assertNotNull(MediaUrlUpgrader.isUnsupportedSite("https://youtu.be/abc"))
        assertNotNull(MediaUrlUpgrader.isUnsupportedSite("https://www.netflix.com/watch/123"))
        assertNull(MediaUrlUpgrader.isUnsupportedSite("https://www.reddit.com/r/pics/comments/abc/title/"))
        assertNull(MediaUrlUpgrader.isUnsupportedSite("https://x.com/user/status/123456"))
        assertNull(MediaUrlUpgrader.isUnsupportedSite("https://www.instagram.com/p/xyz/"))
        assertNull(MediaUrlUpgrader.isUnsupportedSite("https://www.facebook.com/watch/?v=999"))
    }

    @Test
    fun urlUpgrader_detectsPlatformLabels() {
        assertEquals("Reddit", MediaUrlUpgrader.detectPlatformLabel("https://www.reddit.com/r/aww/"))
        assertEquals("X", MediaUrlUpgrader.detectPlatformLabel("https://x.com/orbit/status/1"))
        assertEquals("Instagram", MediaUrlUpgrader.detectPlatformLabel("https://www.instagram.com/reel/abc/"))
        assertEquals("Facebook", MediaUrlUpgrader.detectPlatformLabel("https://m.facebook.com/watch/"))
    }

    @Test
    fun manifestParser_parsesHlsMasterAndPairsAudioTrack() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="eng",DEFAULT=YES,URI="audio_128.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480,AUDIO="aud"
            video_480.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,AUDIO="aud"
            video_1080.m3u8
        """.trimIndent()

        val result = ManifestParser.parseHlsPlaylist("https://v.redd.it/sample/HLSPlaylist.m3u8", m3u8)
        assertFalse(result.isDrmProtected)
        assertEquals(2, result.options.size)
        val best = result.options.first()
        assertTrue(best.isBest)
        assertEquals(1080, best.height)
        assertTrue(best.requiresMux)
        assertEquals("https://v.redd.it/sample/audio_128.m3u8", best.audioUrl)
    }

    @Test
    fun manifestParser_rejectsEncryptedHlsAndDrmDash() {
        val encryptedHls = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="https://example.com/key"
            #EXTINF:4.0,
            seg1.ts
        """.trimIndent()
        val hlsRes = ManifestParser.parseHlsPlaylist("https://cdn.example.com/stream.m3u8", encryptedHls)
        assertTrue(hlsRes.isDrmProtected)
        assertTrue(hlsRes.options.isEmpty())

        val drmDash = """
            <MPD><Period><AdaptationSet mimeType="video/mp4">
              <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
              <Representation id="1" width="1920" height="1080" bandwidth="4000000"><BaseURL>v.mp4</BaseURL></Representation>
            </AdaptationSet></Period></MPD>
        """.trimIndent()
        val dashRes = ManifestParser.parseDashMpd("https://cdn.example.com/manifest.mpd", drmDash)
        assertTrue(dashRes.isDrmProtected)
        assertTrue(dashRes.options.isEmpty())
    }

    @Test
    fun manifestParser_parsesDashAndPairsBestAudio() {
        val mpd = """
            <MPD>
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v720" width="1280" height="720" bandwidth="2000000">
                    <BaseURL>DASH_720.mp4</BaseURL>
                  </Representation>
                  <Representation id="v1080" width="1920" height="1080" bandwidth="5000000">
                    <BaseURL>DASH_1080.mp4</BaseURL>
                  </Representation>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation id="a64" bandwidth="64000"><BaseURL>DASH_AUDIO_64.mp4</BaseURL></Representation>
                  <Representation id="a128" bandwidth="128000"><BaseURL>DASH_AUDIO_128.mp4</BaseURL></Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val result = ManifestParser.parseDashMpd("https://v.redd.it/abc/DASHPlaylist.mpd", mpd)
        assertFalse(result.isDrmProtected)
        assertEquals(2, result.options.size)
        val best = result.options.first()
        assertTrue(best.isBest)
        assertEquals("https://v.redd.it/abc/DASH_1080.mp4", best.url)
        assertEquals("https://v.redd.it/abc/DASH_AUDIO_128.mp4", best.audioUrl)
        assertTrue(best.requiresMux)
    }

    @Test
    fun siteMediaExtractor_parsesRedditGalleryAndVideoJson() {
        val json = """
            [{"data":{"children":[{"data":{
              "title":"Sample Post",
              "thumbnail":"https://b.thumbs.redditmedia.com/thumb.jpg",
              "secure_media":{"reddit_video":{
                "hls_url":"https://v.redd.it/xyz/HLSPlaylist.m3u8?a=1&amp;b=2",
                "dash_url":"https://v.redd.it/xyz/DASHPlaylist.mpd",
                "fallback_url":"https://v.redd.it/xyz/DASH_1080.mp4?source=fallback",
                "width":1920,"height":1080
              }},
              "gallery_data":{"items":[{"media_id":"m1"}]},
              "media_metadata":{"m1":{"s":{"u":"https://preview.redd.it/full.jpg?auto=webp&amp;s=abc","x":2400,"y":1800}}}
            }}]}}]
        """.trimIndent()
        val extractor = SiteMediaExtractor(OkHttpClient())
        val parsed = extractor.parseRedditPostJson(
            "https://www.reddit.com/r/pics/comments/123/sample_post/",
            json,
            "Fallback",
            null
        )
        assertEquals(2, parsed.manifestUrls.size)
        assertEquals(1, parsed.directVideos.size)
        assertEquals(1080, parsed.directVideos.first().height)
        assertEquals(1, parsed.images.size)
        assertEquals(2400, parsed.images.first().width)
        assertTrue(parsed.images.first().url.contains("auto=webp&s=abc"))
    }

    @Test
    fun siteMediaExtractor_parsesEmbeddedFacebookHdField() {
        val scriptSnippet = """{"playable_url_quality_hd":"https:\/\/video.xx.fbcdn.net\/v\/t42\/hd_sample.mp4?oe=123\u0026oh=456"}"""
        val extractor = SiteMediaExtractor(OkHttpClient())
        val fields = extractor.parseEmbeddedMediaFields(scriptSnippet)
        assertEquals(1, fields.size)
        assertEquals("playable_url_quality_hd", fields.first().first)
        assertEquals("https://video.xx.fbcdn.net/v/t42/hd_sample.mp4?oe=123&oh=456", fields.first().second)
    }

    @Test
    fun controller_parsesCompanionSnapshotJson() {
        val payload = """
            {
              "pageUrl":"https://x.com/orbit/status/1",
              "title":"Post",
              "userAgent":"OrbitUA",
              "ogTags":{"og:image":"https://pbs.twimg.com/media/abc?format=jpg&name=large"},
              "videos":[{"src":"https://video.twimg.com/ext_tw_video/1080.mp4","poster":"","sources":[],"width":1920,"height":1080}],
              "images":[{"src":"https://pbs.twimg.com/media/abc?format=jpg&name=small","currentSrc":"","srcset":"","alt":"Hero","naturalWidth":1200,"naturalHeight":800}],
              "resourceUrls":["https://video.twimg.com/ext_tw_video/pl/master.m3u8"],
              "embeddedHints":[]
            }
        """.trimIndent()
        val snap = MediaDetectorController.parseSnapshotJson(payload, "https://x.com", "Fallback")
        assertNotNull(snap)
        assertEquals("OrbitUA", snap?.userAgent)
        assertEquals(1, snap?.videos?.size)
        assertEquals(1, snap?.images?.size)
        assertEquals(1, snap?.resourceUrls?.size)
    }

    @Test
    fun registry_allowsSwappingOrDisablingModuleCleanly() {
        val disabled = object : MediaDownloaderFeature {
            override val isEnabled: Boolean = false
            override suspend fun detectMedia(
                pageUrl: String,
                pageTitle: String,
                snapshot: PageMediaSnapshot?,
                isPrivateTab: Boolean,
                userAgent: String?,
                cookieHeader: String?
            ) = MediaDetectionState.Idle

            override suspend fun downloadMedia(
                request: MediaDownloadRequest,
                onEvent: (MediaTransferEvent) -> Unit
            ) = Result.success("ok")

            override suspend fun downloadAllImages(
                items: List<DetectedMediaItem>,
                isPrivateTab: Boolean,
                cookieHeader: String?
            ) = Result.success(0)
        }
        MediaDownloaderRegistry.setOverride(disabled)
        assertNull(MediaDownloaderRegistry.resolve { disabled })
    }

    @Test
    fun mediaDetectorSheet_rendersReadyStateAndTriggersQualityAndDownloadCallbacks() {
        var selectedOptId: String? = null
        var downloadedId: String? = null
        val item = DetectedMediaItem(
            id = "v1",
            title = "Test Social Video",
            kind = MediaKind.VIDEO,
            thumbnailUrl = null,
            options = listOf(
                MediaQualityOption(
                    id = "q_1080",
                    url = "https://cdn.example.com/1080.mp4",
                    audioUrl = "https://cdn.example.com/audio.m4a",
                    label = "1080p",
                    width = 1920,
                    height = 1080,
                    formatType = MediaFormatType.DASH_MPD,
                    isBest = true,
                    requiresMux = true
                ),
                MediaQualityOption(
                    id = "q_720",
                    url = "https://cdn.example.com/720.mp4",
                    label = "720p",
                    width = 1280,
                    height = 720,
                    formatType = MediaFormatType.DIRECT
                )
            ),
            selectedOptionId = "q_1080",
            sourcePageUrl = "https://x.com/orbit/status/1",
            platformLabel = "X"
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                MediaDetectorSheet(
                    state = MediaDetectionState.Ready(
                        pageUrl = "https://x.com/orbit/status/1",
                        pageTitle = "Test",
                        platformLabel = "X",
                        items = listOf(item)
                    ),
                    filterMode = MediaFilterMode.ALL,
                    transferStates = emptyMap(),
                    isPrivateTab = false,
                    batchQueueing = false,
                    onSelectFilter = {},
                    onSelectQuality = { _, optId -> selectedOptId = optId },
                    onDownloadItem = { downloadedId = it.id },
                    onCancelItem = {},
                    onDownloadAllImages = {},
                    onRescan = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("media_item_card_0").assertIsDisplayed()
        composeRule.onNodeWithTag("media_quality_chip_0_1").performClick()
        assertEquals("q_720", selectedOptId)
        composeRule.onNodeWithTag("media_download_button_0").performClick()
        assertEquals("v1", downloadedId)
    }

    @Test
    fun mediaDetectorSheet_rendersUnsupportedView() {
        composeRule.setContent {
            OrbitBrowserTheme {
                MediaDetectorSheet(
                    state = MediaDetectionState.Unsupported(
                        pageUrl = "https://www.youtube.com/watch?v=123",
                        reason = "YouTube downloads are not supported."
                    ),
                    filterMode = MediaFilterMode.ALL,
                    transferStates = emptyMap(),
                    isPrivateTab = false,
                    batchQueueing = false,
                    onSelectFilter = {},
                    onSelectQuality = { _, _ -> },
                    onDownloadItem = {},
                    onCancelItem = {},
                    onDownloadAllImages = {},
                    onRescan = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("media_detector_unsupported_view").assertIsDisplayed()
    }

    @Test
    fun urlUpgrader_preservesSignedRedditPreviewParamsAndDetectsAudioHls() {
        val signed = "https://preview.redd.it/abc123.jpg?width=640&crop=smart&auto=webp&s=deadbeef"
        assertEquals(signed, MediaUrlUpgrader.upgradeImageUrl(signed))
        assertTrue(MediaUrlUpgrader.isLikelyAudioUrl("https://v.redd.it/xyz/HLS_AUDIO_128.m3u8"))
        assertTrue(MediaUrlUpgrader.isLikelyAudioUrl("https://cdn.example.com/audio_track.m4a"))
        assertFalse(MediaUrlUpgrader.isLikelyAudioUrl("https://v.redd.it/xyz/HLS_1080.m3u8"))
    }

    @Test
    fun manifestParser_rejectsMasterInSegmentParserAndSkipsDashWithoutExplicitBaseUrl() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720
            v720.m3u8
        """.trimIndent()
        assertNull(ManifestParser.parseHlsSegments("https://cdn.example.com/master.m3u8", master))

        val segmentTemplateMpd = """
            <MPD><Period><AdaptationSet mimeType="video/mp4">
              <Representation id="1" width="1920" height="1080" bandwidth="4000000">
                <SegmentTemplate media="seg_${'$'}Number${'$'}.m4s"/>
              </Representation>
            </AdaptationSet></Period></MPD>
        """.trimIndent()
        val res = ManifestParser.parseDashMpd("https://cdn.example.com/manifest.mpd", segmentTemplateMpd)
        assertTrue(res.options.isEmpty())
    }

    @Test
    fun rankAndMarkBest_prefersAudioPairedStreamOverSilentFallback() {
        val silentFallback = MediaQualityOption(
            id = "fb",
            url = "https://v.redd.it/xyz/DASH_1080.mp4?source=fallback",
            label = "1080p · Video only",
            width = 1920,
            height = 1080,
            formatType = MediaFormatType.DIRECT,
            hasAudio = false
        )
        val audioPairedDash = MediaQualityOption(
            id = "dash",
            url = "https://v.redd.it/xyz/DASH_1080.mp4",
            audioUrl = "https://v.redd.it/xyz/DASH_AUDIO_128.mp4",
            label = "1080p",
            width = 1920,
            height = 1080,
            formatType = MediaFormatType.DASH_MPD,
            requiresMux = true,
            hasAudio = true
        )
        val ranked = ManifestParser.rankAndMarkBest(listOf(silentFallback, audioPairedDash))
        assertEquals("dash", ranked.first().id)
        assertTrue(ranked.first().isBest)
    }
}
