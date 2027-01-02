package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.core.datastore.AppThemeMode
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.OrbitCompanionBridge
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import com.example.feature.qrcode.engine.QrCodeEngine
import com.example.feature.qrcode.engine.QrPayloadKind
import com.example.feature.reader.engine.ReaderModeExtractor
import com.example.feature.reader.model.ReaderArticle
import com.example.feature.reader.model.ReaderBlock
import com.example.feature.reader.model.ReaderBlockType
import com.example.feature.reader.model.ReaderDisplaySettings
import com.example.feature.reader.model.ReaderFontStyle
import com.example.feature.reader.model.ReaderLoadState
import com.example.feature.reader.model.ReaderTheme
import com.example.feature.reader.ui.ReaderModeContent
import org.json.JSONArray
import org.json.JSONObject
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
class ReaderModeAndQrCodeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun readerModeExtractor_validatesReadableUrls() {
        assertTrue(ReaderModeExtractor.isLikelyReadablePage("https://example.com/blog/post"))
        assertTrue(ReaderModeExtractor.isLikelyReadablePage("http://news.example.org/article"))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage(""))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage("orbit://start"))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage("about:blank"))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage("file:///storage/emulated/0/page.html"))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage("https://example.com/photo.webp"))
        assertFalse(ReaderModeExtractor.isLikelyReadablePage("https://example.com/report.pdf"))
    }

    @Test
    fun readerModeExtractor_parsesBlocksDeduplicatesAndComputesStats() {
        val blocks = JSONArray().apply {
            put(JSONObject().put("type", "h1").put("text", "Orbit Reader Title"))
            put(JSONObject().put("type", "p").put("text", "First   paragraph with plenty of readable words for testing Orbit reader mode."))
            put(JSONObject().put("type", "p").put("text", "First paragraph with plenty of readable words for testing Orbit reader mode."))
            put(JSONObject().put("type", "h2").put("text", "Section Heading"))
            put(JSONObject().put("type", "blockquote").put("text", "A memorable quote from the article."))
            put(JSONObject().put("type", "li").put("text", "Clean distraction-free typography across light, sepia, and dark themes."))
            put(JSONObject().put("type", "pre").put("text", "val answer = 42\nprintln(answer)"))
        }
        val payload = JSONObject().apply {
            put("url", "https://www.example.com/posts/reader")
            put("title", "Orbit Reader Title")
            put("byline", "Jane Doe")
            put("siteName", "")
            put("leadImageUrl", "https://cdn.example.com/hero.jpg")
            put("blocks", blocks)
        }.toString()

        val article = ReaderModeExtractor.parsePayload(payload)
        assertNotNull(article)
        requireNotNull(article)
        assertEquals("Orbit Reader Title", article.title)
        assertEquals("Jane Doe", article.byline)
        assertEquals("example.com", article.siteName)
        assertEquals("https://cdn.example.com/hero.jpg", article.leadImageUrl)
        // Leading duplicate title & duplicate consecutive paragraph should be removed.
        assertEquals(5, article.blocks.size)
        assertEquals(ReaderBlockType.PARAGRAPH, article.blocks[0].type)
        assertEquals(ReaderBlockType.HEADING_2, article.blocks[1].type)
        assertEquals(ReaderBlockType.QUOTE, article.blocks[2].type)
        assertEquals(ReaderBlockType.LIST_ITEM, article.blocks[3].type)
        assertEquals(ReaderBlockType.CODE, article.blocks[4].type)
        assertEquals(1, article.estimatedReadMinutes)
        assertTrue(article.wordCount > 25)

        val plain = ReaderModeExtractor.formatPlainText(article)
        assertTrue(plain.contains("Orbit Reader Title"))
        assertTrue(plain.contains("• Clean distraction-free"))
        assertTrue(plain.contains("> A memorable quote"))
        assertTrue(plain.contains("https://www.example.com/posts/reader"))
    }

    @Test
    fun readerModeExtractor_rejectsTinyOrInvalidPayloads() {
        assertNull(ReaderModeExtractor.parsePayload(null))
        assertNull(ReaderModeExtractor.parsePayload("not-json"))
        val tiny = JSONObject().apply {
            put("url", "https://example.com")
            put("title", "Short")
            put("blocks", JSONArray().put(JSONObject().put("type", "p").put("text", "Too short.")))
        }.toString()
        assertNull(ReaderModeExtractor.parsePayload(tiny))
    }

    @Test
    fun companionBridge_encodesAndCompletesReaderExtractRequests() {
        var received: String? = null
        val reqId = OrbitCompanionBridge.registerReaderExtractCallback { received = it }
        val encoded = OrbitCompanionBridge.encodeExtractReader(reqId)
        assertEquals("extract_reader", encoded.getString("type"))
        assertEquals(reqId, encoded.getString("requestId"))

        OrbitCompanionBridge.completeReaderExtractRequest(reqId, "{\"ok\":true}")
        assertEquals("{\"ok\":true}", received)
    }

    @Test
    fun qrCodeEngine_roundTripsBitmapEncodeDecodeAndClassifiesPayloads() {
        val sampleUrl = "https://github.com/mirazkbr/orbit-browser"
        val bitmap = QrCodeEngine.generateQrBitmap(sampleUrl, sizePx = 320)
        assertNotNull(bitmap)
        requireNotNull(bitmap)

        val decoded = QrCodeEngine.decodeQrFromBitmap(bitmap)
        assertEquals(sampleUrl, decoded)

        val urlPayload = QrCodeEngine.classifyPayload(sampleUrl)
        assertEquals(QrPayloadKind.URL, urlPayload.kind)
        assertEquals(sampleUrl, urlPayload.openableUrl)
        assertEquals("github.com", urlPayload.displayTitle)

        val wifiPayload = QrCodeEngine.classifyPayload("WIFI:T:WPA;S:OrbitHome;P:secret123;;")
        assertEquals(QrPayloadKind.WIFI, wifiPayload.kind)
        assertEquals("Wi-Fi: OrbitHome", wifiPayload.displayTitle)
        assertNull(wifiPayload.openableUrl)

        val textPayload = QrCodeEngine.classifyPayload("Hello Orbit Browser")
        assertEquals(QrPayloadKind.TEXT, textPayload.kind)
        assertNull(textPayload.openableUrl)

        assertNull(QrCodeEngine.generateQrBitmap("   "))
        bitmap.recycle()
    }

    @Test
    fun browserToolRegistry_exposesReaderModeAndQrCodeModules() {
        val ids = BrowserToolRegistry.getQuickSheetTools().map { it.id }
        assertTrue(ids.contains(BrowserToolRegistry.ACTION_READER_MODE))
        assertTrue(ids.contains(BrowserToolRegistry.ACTION_QR_CODE))
    }

    @Test
    fun readerModeContent_displaysArticleAndUpdatesAppearanceSettings() {
        val sample = ReaderArticle(
            title = "Clean Reading Experience",
            byline = "Orbit Team",
            siteName = "example.com",
            url = "https://example.com/article",
            leadImageUrl = null,
            blocks = listOf(
                ReaderBlock(ReaderBlockType.PARAGRAPH, "Distraction-free prose renders clearly on mobile and tablet screens."),
                ReaderBlock(ReaderBlockType.QUOTE, "Simple typography makes long reading comfortable.")
            ),
            wordCount = 15,
            estimatedReadMinutes = 1
        )
        var latestSettings = ReaderDisplaySettings()
        var copied = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                ReaderModeContent(
                    state = ReaderLoadState.Ready(sample),
                    settings = latestSettings,
                    onSettingsChanged = { latestSettings = it },
                    onRetry = {},
                    onCopyText = { copied = true },
                    onShareArticle = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("reader_mode_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_article_list").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_copy_button").performClick()
        assertTrue(copied)

        composeRule.onNodeWithTag("reader_appearance_button").performClick()
        composeRule.onNodeWithTag("reader_appearance_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_theme_sepia").performClick()
        assertEquals(ReaderTheme.SEPIA, latestSettings.theme)

        composeRule.onNodeWithTag("reader_font_sans").performClick()
        assertEquals(ReaderFontStyle.SANS, latestSettings.fontStyle)
    }

    @Test
    fun pageMoreMenu_displaysReaderModeAndQrCodeActions() {
        var readerClicked = false
        var qrClicked = false

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.com/post",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = "",
                    lastShareAppLabel = "",
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = {},
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {},
                        onOpenReaderMode = { readerClicked = true },
                        onOpenQrCode = { qrClicked = true }
                    )
                )
            }
        }

        composeRule.onNodeWithTag("more_menu_reader_mode").assertIsDisplayed().performClick()
        assertTrue(readerClicked)
        composeRule.onNodeWithTag("more_menu_qr_code").assertIsDisplayed().performClick()
        assertTrue(qrClicked)
    }

    @Test
    fun qrScannerSessionGuard_preventsBindingAndFrameDispatchAfterDispose() {
        val guard = com.example.feature.qrcode.ui.QrScannerSessionGuard()
        assertTrue(guard.shouldBind(isExecutorShutdown = false))
        assertFalse(guard.shouldBind(isExecutorShutdown = true))
        assertTrue(guard.shouldDispatchFrame(paused = false))
        assertFalse(guard.shouldDispatchFrame(paused = true))

        var cleanupCalls = 0
        assertTrue(guard.dispose { cleanupCalls++ })
        assertFalse(guard.dispose { cleanupCalls++ })
        assertEquals(1, cleanupCalls)

        assertTrue(guard.isDisposed)
        assertFalse(guard.shouldBind(isExecutorShutdown = false))
        assertFalse(guard.shouldDispatchFrame(paused = false))
    }
}
