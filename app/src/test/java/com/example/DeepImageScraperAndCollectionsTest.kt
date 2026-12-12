package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.OrbitDatabase
import com.example.core.datastore.AppThemeMode
import com.example.core.network.NetworkClientFactory
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.model.ContextTargetKind
import com.example.feature.browser.model.WebContextMenuTarget
import com.example.feature.browser.ui.WebContextMenuSheet
import com.example.feature.collections.repository.ImageCollectionRepository
import com.example.feature.collections.scraper.DeepImageScraper
import com.example.feature.collections.ui.ImageCollectionsScreen
import com.example.feature.collections.viewmodel.ImageCollectionsViewModel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DeepImageScraperAndCollectionsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUpServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
        registerRoutes()
        server.start()
    }

    @After
    fun tearDownServer() {
        server.stop(0)
    }

    private fun registerRoutes() {
        val tinyBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

        // Direct image redirect + binary image endpoint
        server.createContext("/redirect-img") { exchange ->
            exchange.responseHeaders.add("Location", "$baseUrl/assets/direct-hero.jpg")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/assets/") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.sendResponseHeaders(200, tinyBytes.size.toLong())
            exchange.responseBody.use { it.write(tinyBytes) }
        }
        server.createContext("/media/") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/webp")
            exchange.sendResponseHeaders(200, tinyBytes.size.toLong())
            exchange.responseBody.use { it.write(tinyBytes) }
        }

        // Level-0 gallery page with og:image, srcset, JSON-LD, CSS bg, noise favicon, and nested gallery links
        server.createContext("/gallery") { exchange ->
            val html = """
                <html>
                <head>
                    <title>Orbit Gallery</title>
                    <meta property="og:image" content="/assets/og-banner.jpg" />
                    <script type="application/ld+json">{"contentUrl":"$baseUrl/media/jsonld-cover.webp"}</script>
                    <style>.hero { background-image: url('$baseUrl/assets/css-bg.png'); }</style>
                </head>
                <body>
                    <img src="/favicon.ico" />
                    <img src="/tracking/pixel.gif" />
                    <img srcset="/assets/thumb-400.jpg 400w, /assets/full-1600.jpg 1600w" alt="Mountain Peak" />
                    <a href="/post/1" title="Nested Post 1"><img src="/assets/post1-thumb.jpg" /></a>
                    <a href="/post/loop" title="Circular Post"><img src="/assets/loop-thumb.jpg" /></a>
                </body>
                </html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }

        // Level-1 post page linking to Level-2 viewer page
        server.createContext("/post/1") { exchange ->
            val html = """
                <html>
                <head><title>Post One</title></head>
                <body>
                    <a href="/viewer/original" title="View Original">Full Size Photo</a>
                    <a href="/gallery">Back to Gallery</a>
                </body>
                </html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }

        // Level-1 circular link page
        server.createContext("/post/loop") { exchange ->
            val html = """
                <html>
                <head><title>Loop Post</title></head>
                <body>
                    <a href="/gallery">Root</a>
                    <img data-original="/assets/loop-original.png" alt="Loop Original" />
                </body>
                </html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }

        // Level-2 original image viewer page
        server.createContext("/viewer/original") { exchange ->
            val html = """
                <html>
                <head><title>Original 4K Viewer</title></head>
                <body>
                    <a href="$baseUrl/media/original-4k.webp" title="Download Original">Original 4K</a>
                </body>
                </html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }
    }

    @Test
    fun deepImageScraper_handlesDirectImageRedirectFastPath() = runBlocking {
        val scraper = DeepImageScraper(NetworkClientFactory.createOkHttpClient())
        val output = scraper.scrape("$baseUrl/redirect-img")

        assertEquals(1, output.pagesScanned)
        assertEquals(1, output.candidates.size)
        assertEquals("$baseUrl/assets/direct-hero.jpg", output.candidates.first().imageUrl)
        assertEquals(0, output.candidates.first().depth)
    }

    @Test
    fun deepImageScraper_extractsMetadataSrcsetAndTraversesNestedLinks_filteringNoise() = runBlocking {
        val scraper = DeepImageScraper(NetworkClientFactory.createOkHttpClient())
        val output = scraper.scrape(
            rawUrl = "$baseUrl/gallery?imgurl=${java.net.URLEncoder.encode("$baseUrl/media/unwrapped.webp", "UTF-8")}",
            maxDepth = 2
        )

        val urls = output.candidates.map { it.imageUrl }
        assertTrue("Expected query-unwrapped image", "$baseUrl/media/unwrapped.webp" in urls)
        assertTrue("Expected og:image", "$baseUrl/assets/og-banner.jpg" in urls)
        assertTrue("Expected JSON-LD contentUrl", "$baseUrl/media/jsonld-cover.webp" in urls)
        assertTrue("Expected highest-width srcset image", "$baseUrl/assets/full-1600.jpg" in urls)
        assertTrue("Expected CSS background image", "$baseUrl/assets/css-bg.png" in urls)
        assertTrue("Expected depth-1 data-original image", "$baseUrl/assets/loop-original.png" in urls)
        assertTrue("Expected depth-2 nested viewer original image", "$baseUrl/media/original-4k.webp" in urls)

        val nestedOriginal = output.candidates.first { it.imageUrl == "$baseUrl/media/original-4k.webp" }
        assertEquals(2, nestedOriginal.depth)

        assertFalse("Must filter favicon noise", urls.any { it.contains("favicon.ico") })
        assertFalse("Must filter tracking pixel noise", urls.any { it.contains("pixel.gif") })
        assertTrue("Visited finite pages despite circular links", output.pagesScanned in 3..6)
    }

    @Test
    fun deepImageScraper_respectsMaxDepthZero_onlyScansRootPage() = runBlocking {
        val scraper = DeepImageScraper(NetworkClientFactory.createOkHttpClient())
        val output = scraper.scrape("$baseUrl/gallery", maxDepth = 0)

        assertEquals(1, output.pagesScanned)
        val urls = output.candidates.map { it.imageUrl }
        assertTrue("$baseUrl/assets/og-banner.jpg" in urls)
        assertFalse("Depth 0 must not fetch nested /viewer/original", "$baseUrl/media/original-4k.webp" in urls)
    }

    @Test
    fun imageCollectionRepository_supportsBatchCollectBulkMoveAndBulkDelete() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ImageCollectionRepository(db.imageCollectionDao())
            repo.collectImages(
                items = listOf(
                    Triple("Photo A", "https://cdn.example.com/a.jpg", "https://example.com/p1"),
                    Triple("Photo B", "https://cdn.example.com/b.webp", "https://example.com/p1"),
                    Triple("Photo C", "https://cdn.example.com/c.png", "https://example.com/p2")
                ),
                collectionName = "Wallpapers"
            )

            val afterInsert = repo.observeAll().first()
            assertEquals(3, afterInsert.size)
            assertTrue(afterInsert.all { it.collectionName == "Wallpapers" })

            val moveIds = afterInsert.take(2).map { it.id }.toSet()
            repo.moveToCollectionBulk(moveIds, "Favorites")
            val afterMove = repo.observeAll().first()
            assertEquals(2, afterMove.count { it.collectionName == "Favorites" })
            assertEquals(1, afterMove.count { it.collectionName == "Wallpapers" })

            repo.deleteByIds(moveIds)
            val afterDelete = repo.observeAll().first()
            assertEquals(1, afterDelete.size)
            assertEquals("Wallpapers", afterDelete.first().collectionName)
        } finally {
            db.close()
        }
    }

    @Test
    fun collectionsScreen_deepScrapeSheet_scrapesSelectsAndSavesToFolder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = ImageCollectionRepository(db.imageCollectionDao())
        val scraper = DeepImageScraper(NetworkClientFactory.createOkHttpClient())
        val viewModelStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            viewModelStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ImageCollectionsViewModel(repo, deepImageScraper = scraper) as T
            }
        )[ImageCollectionsViewModel::class.java]

        try {
            composeRule.setContent {
                OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                    ImageCollectionsScreen(
                        viewModel = viewModel,
                        onOpenUrl = {},
                        onDownloadUrl = {},
                        onBack = {}
                    )
                }
            }

            composeRule.onNodeWithTag("collections_scrape_button").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("scrape_sheet_url_input").performTextInput("$baseUrl/gallery")
            composeRule.onNodeWithTag("scrape_sheet_start_button").performClick()

            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodesWithTag("collections_scrape_save_button")
                    .fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("scrape_select_none_button").performScrollTo().performClick()
            composeRule.onNodeWithTag("scrape_select_all_button").performScrollTo().performClick()
            composeRule.onNodeWithTag("collections_scrape_save_button").performScrollTo().performClick()

            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodesWithTag("collections_grid").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("collections_scrape_save_button").fetchSemanticsNodes().isEmpty()
            }

            composeRule.onNodeWithTag("collections_grid").assertIsDisplayed()
            val savedCount = runBlocking { repo.observeAll().first().size }
            assertTrue("Expected scraped images persisted in Room, got $savedCount", savedCount >= 5)
        } finally {
            val vmJob = viewModel.viewModelScope.coroutineContext[Job]
            viewModelStore.clear()
            val deadline = System.currentTimeMillis() + 3_000L
            while (vmJob != null && !vmJob.isCompleted && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            db.close()
        }
    }

    @Test
    fun webContextMenuSheet_exposesScrapeImagesActionForWebLinks() {
        var scrapedUrl: String? = null
        val target = WebContextMenuTarget(
            tabId = "tab-1",
            kind = ContextTargetKind.LINK,
            linkUrl = "https://example.com/album/nature",
            linkText = "Nature Album"
        )

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                WebContextMenuSheet(
                    target = target,
                    onOpenInCurrentTab = {},
                    onOpenInNewTab = { _, _ -> },
                    onSelectText = {},
                    onSearchText = {},
                    onDownloadUrl = {},
                    onSetAsBackgroundImage = {},
                    onSaveBookmark = { _, _ -> },
                    onCollectImage = { _, _ -> },
                    onScrapeImages = { scrapedUrl = it },
                    onPinToHome = { _, _ -> },
                    onShowMessage = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("ctx_scrape_link_images")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals("https://example.com/album/nature", scrapedUrl)
    }
}
