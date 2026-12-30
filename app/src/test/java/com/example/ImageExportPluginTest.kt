package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.imageexport.DefaultImageExportPlugin
import com.example.feature.imageexport.ImageExportFeature
import com.example.feature.imageexport.ImageExportRegistry
import com.example.feature.imageexport.ImageExportRequest
import com.example.feature.imageexport.ImageExportResult
import com.example.feature.imageexport.engine.ImageTransformEngine
import com.example.feature.imageexport.model.ImageExportConfig
import com.example.feature.imageexport.model.ImageExportPreset
import com.example.feature.imageexport.model.ImageExportPresets
import com.example.feature.imageexport.model.ImageOutputFormat
import com.example.feature.imageexport.model.ImageResizeMode
import com.example.feature.imageexport.ui.ImageExportPresetStrip
import com.example.feature.imageexport.ui.ImageExportSheet
import com.example.feature.media.model.DetectedMediaItem
import com.example.feature.media.model.MediaDetectionState
import com.example.feature.media.model.MediaFilterMode
import com.example.feature.media.model.MediaFormatType
import com.example.feature.media.model.MediaKind
import com.example.feature.media.model.MediaQualityOption
import com.example.feature.media.ui.MediaDetectorSheet
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImageExportPluginTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        ImageExportRegistry.setOverride(null)
    }

    @Test
    fun computeTargetDimensions_handlesAllModesAndNoUpscale() {
        // ORIGINAL
        val orig = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 2000,
            srcHeight = 1000,
            config = ImageExportConfig(resizeMode = ImageResizeMode.ORIGINAL)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(2000, 1000), orig)

        // MAX_WIDTH downscale
        val maxDown = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 2000,
            srcHeight = 1000,
            config = ImageExportConfig(resizeMode = ImageResizeMode.MAX_WIDTH, targetWidth = 1000)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(1000, 500), maxDown)

        // MAX_WIDTH skips upscaling smaller images
        val maxNoUp = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 600,
            srcHeight = 400,
            config = ImageExportConfig(resizeMode = ImageResizeMode.MAX_WIDTH, targetWidth = 1920)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(600, 400), maxNoUp)

        // FIT_BOX preserves aspect ratio inside bounds
        val fit = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 4000,
            srcHeight = 2000,
            config = ImageExportConfig(resizeMode = ImageResizeMode.FIT_BOX, targetWidth = 1920, targetHeight = 1080)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(1920, 960), fit)

        // CENTER_CROP outputs exact requested box
        val crop = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 2000,
            srcHeight = 1000,
            config = ImageExportConfig(resizeMode = ImageResizeMode.CENTER_CROP, targetWidth = 1080, targetHeight = 1920)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(1080, 1920), crop)

        // SCALE_PERCENT halves and clamps max dimension
        val half = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 1200,
            srcHeight = 800,
            config = ImageExportConfig(resizeMode = ImageResizeMode.SCALE_PERCENT, scalePercent = 50)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(600, 400), half)

        val clamped = ImageTransformEngine.computeTargetDimensions(
            srcWidth = 3500,
            srcHeight = 3500,
            config = ImageExportConfig(resizeMode = ImageResizeMode.SCALE_PERCENT, scalePercent = 200)
        )
        assertEquals(ImageTransformEngine.OutputDimensions(4096, 4096), clamped)
    }

    @Test
    fun computeCenterCropBox_centersWideAndTallSources() {
        val wideCrop = ImageTransformEngine.computeCenterCropBox(2000, 1000, 1000, 1000)
        assertEquals(ImageTransformEngine.CropBox(left = 500, top = 0, width = 1000, height = 1000), wideCrop)

        val tallCrop = ImageTransformEngine.computeCenterCropBox(1000, 2000, 1000, 1000)
        assertEquals(ImageTransformEngine.CropBox(left = 0, top = 500, width = 1000, height = 1000), tallCrop)
    }

    @Test
    fun buildOutputFileName_replacesExtensionsAndHandlesOriginal() {
        assertEquals(
            "photo.webp",
            ImageTransformEngine.buildOutputFileName("photo.jpg", "image/jpeg", ImageOutputFormat.WEBP_LOSSY)
        )
        assertEquals(
            "banner.bmp",
            ImageTransformEngine.buildOutputFileName("banner.png", "image/png", ImageOutputFormat.BMP)
        )
        assertEquals(
            "wallpaper.png",
            ImageTransformEngine.buildOutputFileName("wallpaper", "image/png", ImageOutputFormat.ORIGINAL)
        )
        val blankOut = ImageTransformEngine.buildOutputFileName("   ", "image/webp", ImageOutputFormat.JPG)
        assertTrue(blankOut.startsWith("orbit_image_") && blankOut.endsWith(".jpg"))
    }

    @Test
    fun isImageDownload_filtersRasterImagesAndRejectsSvgOrVideo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val plugin = DefaultImageExportPlugin(context, OkHttpClient())

        assertTrue(plugin.isImageDownload("https://cdn.example.com/a.jpg", null))
        assertTrue(plugin.isImageDownload("https://cdn.example.com/a.avif?w=1080", null))
        assertTrue(plugin.isImageDownload("https://pbs.twimg.com/media/ABC123?format=jpg&name=orig", null))
        assertTrue(plugin.isImageDownload("data:image/png;base64,iVBORw0KGgo=", "image/png"))
        assertTrue(plugin.isImageDownload("https://cdn.example.com/blob", "image/webp; charset=utf-8"))

        assertFalse(plugin.isImageDownload("https://cdn.example.com/icon.svg", "image/svg+xml"))
        assertFalse(plugin.isImageDownload("data:image/svg+xml;base64,PHN2Zz4=", "image/svg+xml"))
        assertFalse(plugin.isImageDownload("https://cdn.example.com/clip.mp4", "video/mp4"))
        assertFalse(plugin.isImageDownload("https://example.com/page.html", "text/html"))
    }

    @Test
    fun registry_supportsSwappingAndDisablingPlugin() {
        val disabled = object : ImageExportFeature {
            override val isEnabled: Boolean = false
            override val presets: List<ImageExportPreset> = emptyList()
            override fun isImageDownload(url: String, mimeType: String?): Boolean = false
            override fun suggestedOutputFileName(baseFileName: String, sourceMimeType: String?, format: ImageOutputFormat): String = baseFileName
            override suspend fun exportImage(request: ImageExportRequest): Result<ImageExportResult> = Result.failure(UnsupportedOperationException())
        }
        ImageExportRegistry.setOverride(disabled)
        assertNull(ImageExportRegistry.resolve { error("Default should not be called") })

        val custom = object : ImageExportFeature {
            override val isEnabled: Boolean = true
            override val presets: List<ImageExportPreset> = ImageExportPresets.builtIn.take(2)
            override fun isImageDownload(url: String, mimeType: String?): Boolean = true
            override fun suggestedOutputFileName(baseFileName: String, sourceMimeType: String?, format: ImageOutputFormat): String = "custom.png"
            override suspend fun exportImage(request: ImageExportRequest): Result<ImageExportResult> = Result.failure(UnsupportedOperationException())
        }
        ImageExportRegistry.setOverride(custom)
        val resolved = ImageExportRegistry.resolve { error("Default should not be called") }
        assertNotNull(resolved)
        assertEquals(2, resolved?.presets?.size)
    }

    @Test
    fun transformAndEncode_convertsAndResizesToJpgWebpAndBmp() {
        val pngBytes = createTestPngBytes(width = 80, height = 40, color = Color.argb(180, 30, 120, 220))
        val tempDir = kotlin.io.path.createTempDirectory("orbit_img_test").toFile()
        try {
            val jpgFile = File(tempDir, "out.jpg")
            val (jw, jh, jSize) = ImageTransformEngine.transformAndEncode(
                sourceBytes = pngBytes,
                sourceMimeType = "image/png",
                config = ImageExportConfig(
                    format = ImageOutputFormat.JPG,
                    quality = 85,
                    resizeMode = ImageResizeMode.MAX_WIDTH,
                    targetWidth = 40
                ),
                outputFile = jpgFile
            )
            assertEquals(40, jw)
            assertEquals(20, jh)
            assertTrue(jSize > 0L && jpgFile.exists())

            val webpFile = File(tempDir, "out.webp")
            val (ww, wh, wSize) = ImageTransformEngine.transformAndEncode(
                sourceBytes = pngBytes,
                sourceMimeType = "image/png",
                config = ImageExportConfig(
                    format = ImageOutputFormat.WEBP_LOSSY,
                    quality = 82,
                    resizeMode = ImageResizeMode.SCALE_PERCENT,
                    scalePercent = 50
                ),
                outputFile = webpFile
            )
            assertEquals(40, ww)
            assertEquals(20, wh)
            assertTrue(wSize > 0L && webpFile.exists())

            val bmpFile = File(tempDir, "out.bmp")
            val (bw, bh, bSize) = ImageTransformEngine.transformAndEncode(
                sourceBytes = pngBytes,
                sourceMimeType = "image/png",
                config = ImageExportConfig(
                    format = ImageOutputFormat.BMP,
                    resizeMode = ImageResizeMode.CENTER_CROP,
                    targetWidth = 30,
                    targetHeight = 30
                ),
                outputFile = bmpFile
            )
            assertEquals(30, bw)
            assertEquals(30, bh)
            assertTrue(bSize > 54L)
            val bmpBytes = bmpFile.readBytes()
            assertEquals('B'.code.toByte(), bmpBytes[0])
            assertEquals('M'.code.toByte(), bmpBytes[1])
            val headerBuf = ByteBuffer.wrap(bmpBytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(30, headerBuf.getInt(18))
            assertEquals(30, headerBuf.getInt(22))
            assertEquals(24.toShort(), headerBuf.getShort(28))
            // Stride for 30px * 3 bytes = 90 -> padded to 92 bytes per row
            assertEquals(54 + (92 * 30), bmpBytes.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun plugin_exportImage_decodesDataUriAndWritesStagedFile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val plugin = DefaultImageExportPlugin(context, OkHttpClient())
        val pngBytes = createTestPngBytes(width = 64, height = 64, color = Color.RED)
        val dataUri = "data:image/png;base64," + Base64.encodeToString(pngBytes, Base64.NO_WRAP)

        val result = plugin.exportImage(
            ImageExportRequest(
                sourceUrl = dataUri,
                suggestedFileName = "sample.png",
                sourceMimeType = "image/png",
                isPrivateTab = true,
                config = ImageExportConfig(
                    format = ImageOutputFormat.BMP,
                    resizeMode = ImageResizeMode.SCALE_PERCENT,
                    scalePercent = 50
                )
            )
        )
        assertTrue(result.isSuccess)
        val exported = result.getOrThrow()
        try {
            assertEquals("sample.bmp", exported.outputFileName)
            assertEquals("image/bmp", exported.mimeType)
            assertEquals(32, exported.width)
            assertEquals(32, exported.height)
            assertTrue(exported.stagedFile.exists() && exported.sizeBytes > 54L)
        } finally {
            exported.stagedFile.delete()
        }
    }

    @Test
    fun presetStrip_selectsPresetAndOpensCustom() {
        var pickedPreset: ImageExportPreset? = null
        var openedCustom = false
        composeRule.setContent {
            OrbitBrowserTheme {
                ImageExportPresetStrip(
                    presets = ImageExportPresets.builtIn,
                    selectedConfig = ImageExportConfig(),
                    onSelectPreset = { pickedPreset = it },
                    onOpenCustom = { openedCustom = true }
                )
            }
        }
        composeRule.onNodeWithTag("image_preset_chip_webp_hd").performClick()
        assertEquals("webp_hd", pickedPreset?.id)

        composeRule.onNodeWithTag("image_preset_custom_button").performClick()
        assertTrue(openedCustom)
    }

    @Test
    fun exportSheet_emitsSquarePresetAndBmpFormat() {
        var emittedName: String? = null
        var emittedConfig: ImageExportConfig? = null

        composeRule.setContent {
            OrbitBrowserTheme {
                ImageExportSheet(
                    imageUrl = "",
                    initialFileName = "portrait.png",
                    sourceMimeType = "image/png",
                    presets = ImageExportPresets.builtIn,
                    onExportDownload = { name, cfg ->
                        emittedName = name
                        emittedConfig = cfg
                    },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("export_sheet_preset_square_1080").performScrollTo().performClick()
        composeRule.onNodeWithTag("export_format_bmp").performScrollTo().performClick()
        composeRule.onNodeWithText("portrait.bmp").assertIsDisplayed()
        composeRule.onNodeWithTag("export_confirm_download_button").performScrollTo().performClick()

        assertEquals("portrait.bmp", emittedName)
        assertEquals(ImageOutputFormat.BMP, emittedConfig?.format)
        assertEquals(ImageResizeMode.CENTER_CROP, emittedConfig?.resizeMode)
        assertEquals(1080, emittedConfig?.targetWidth)
        assertEquals(1080, emittedConfig?.targetHeight)
    }

    @Test
    fun mediaDetectorSheet_showsConvertButtonOnlyForImages() {
        var convertedItemId: String? = null
        val imageItem = DetectedMediaItem(
            id = "img_1",
            kind = MediaKind.IMAGE,
            title = "Photo",
            sourcePageUrl = "https://example.com",
            selectedOptionId = "o1",
            options = listOf(
                MediaQualityOption(
                    id = "o1",
                    label = "Original",
                    url = "https://cdn.example.com/photo.jpg",
                    formatType = MediaFormatType.DIRECT,
                    mimeType = "image/jpeg",
                    isBest = true
                )
            )
        )
        val videoItem = DetectedMediaItem(
            id = "vid_1",
            kind = MediaKind.VIDEO,
            title = "Clip",
            sourcePageUrl = "https://example.com",
            selectedOptionId = "v1",
            options = listOf(
                MediaQualityOption(
                    id = "v1",
                    label = "1080p",
                    url = "https://cdn.example.com/clip.mp4",
                    formatType = MediaFormatType.DIRECT,
                    mimeType = "video/mp4",
                    height = 1080,
                    isBest = true
                )
            )
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                MediaDetectorSheet(
                    state = MediaDetectionState.Ready(
                        pageUrl = "https://example.com",
                        pageTitle = "Example",
                        platformLabel = "Web",
                        items = listOf(imageItem, videoItem)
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
                    onConvertImage = { convertedItemId = it.id },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("media_convert_button_0").assertIsDisplayed().performClick()
        assertEquals("img_1", convertedItemId)
        composeRule.onNodeWithTag("media_convert_button_1").assertDoesNotExist()
    }

    @Test
    fun buildOutputFileName_preservesDottedNonImageNamesAndAlignsReencodeExtension() {
        assertEquals(
            "report.2026.final.webp",
            ImageTransformEngine.buildOutputFileName("report.2026.final", "image/jpeg", ImageOutputFormat.WEBP_LOSSY)
        )
        assertEquals(
            "v1.0.2.jpg",
            ImageTransformEngine.buildOutputFileName("v1.0.2", "image/png", ImageOutputFormat.JPG)
        )
        assertEquals(
            "photo.jpg",
            ImageTransformEngine.buildOutputFileName(
                baseFileName = "photo.avif",
                sourceMimeType = "image/avif",
                format = ImageOutputFormat.ORIGINAL,
                willReencode = true
            )
        )
        assertEquals(
            "anim.jpg",
            ImageTransformEngine.buildOutputFileName(
                baseFileName = "anim.gif",
                sourceMimeType = "image/gif",
                format = ImageOutputFormat.ORIGINAL,
                willReencode = true
            )
        )
        assertEquals(
            "photo.avif",
            ImageTransformEngine.buildOutputFileName(
                baseFileName = "photo.avif",
                sourceMimeType = "image/avif",
                format = ImageOutputFormat.ORIGINAL,
                willReencode = false
            )
        )
    }

    @Test
    fun plugin_exportImage_sniffsRealPngMimeAndRejectsExpiredStagedUrl() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val plugin = DefaultImageExportPlugin(context, OkHttpClient())
        val pngBytes = createTestPngBytes(width = 40, height = 40, color = Color.BLUE)
        val dataUri = "data:application/octet-stream;base64," + Base64.encodeToString(pngBytes, Base64.NO_WRAP)

        val sniffedResult = plugin.exportImage(
            ImageExportRequest(
                sourceUrl = dataUri,
                suggestedFileName = "sniff_me",
                sourceMimeType = "application/octet-stream",
                config = ImageExportConfig(
                    format = ImageOutputFormat.ORIGINAL,
                    resizeMode = ImageResizeMode.SCALE_PERCENT,
                    scalePercent = 50
                )
            )
        )
        assertTrue(sniffedResult.isSuccess)
        val exported = sniffedResult.getOrThrow()
        try {
            assertEquals("sniff_me.png", exported.outputFileName)
            assertEquals("image/png", exported.mimeType)
            assertEquals(20, exported.width)
            assertEquals(20, exported.height)
        } finally {
            exported.stagedFile.delete()
        }

        val expired = plugin.exportImage(
            ImageExportRequest(
                sourceUrl = "orbit-staged://blob/missing",
                suggestedFileName = "expired.png",
                stagedFilePath = "/nonexistent/missing.part",
                config = ImageExportConfig(format = ImageOutputFormat.JPG)
            )
        )
        assertTrue(expired.isFailure)
        assertTrue(expired.exceptionOrNull()?.message.orEmpty().contains("expired", ignoreCase = true))

        assertEquals("bmp", com.example.feature.downloads.engine.DownloadUriHelper.resolveExtensionForMime("image/bmp"))
        assertEquals("avif", com.example.feature.downloads.engine.DownloadUriHelper.resolveExtensionForMime("image/avif"))
    }

    @Test
    fun downloadUriHelper_identifiesImageTargetsForDirectDownload() {
        val helper = com.example.feature.downloads.engine.DownloadUriHelper
        assertTrue(helper.isImageDownloadTarget("https://cdn.example.com/photo.jpg", null))
        assertTrue(helper.isImageDownloadTarget("https://cdn.example.com/asset?id=9", "image/webp"))
        assertTrue(helper.isImageDownloadTarget("https://cdn.example.com/asset?id=9", null, "icon.svg"))
        assertTrue(helper.isImageDownloadTarget("data:image/png;base64,iVBORw0KGgo=", null))
        assertTrue(helper.isImageDownloadTarget("https://pbs.twimg.com/media/ABC123?format=jpg&name=orig", null))

        assertFalse(helper.isImageDownloadTarget("https://cdn.example.com/archive.zip", "application/zip", "archive.zip"))
        assertFalse(helper.isImageDownloadTarget("https://cdn.example.com/movie.mp4", "video/mp4", "movie.mp4"))
        assertFalse(helper.isImageDownloadTarget("https://cdn.example.com/report.pdf", "application/pdf", "report.pdf"))
        assertFalse(helper.isImageDownloadTarget("https://pbs.twimg.com/media/ABC123.mp4", "video/mp4"))
    }

    @Test
    fun chunkedDownloadEngine_downloadsImageDirectlyWithoutHeadProbeOrRanges() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val methods = mutableListOf<String>()
        val hadRangeHeader = mutableListOf<Boolean>()
        val pngBytes = createTestPngBytes(width = 16, height = 16, color = Color.GREEN)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                methods.add(req.method)
                hadRangeHeader.add(req.header("Range") != null)
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Accept-Ranges", "bytes")
                    .body(pngBytes.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()

        val engine = com.example.feature.downloads.engine.ChunkedDownloadEngine(client)
        val result = engine.downloadToStaging(
            context = context,
            downloadId = 9001L,
            url = "https://cdn.example.com/direct_photo.png",
            fileName = "direct_photo.png",
            requestedChunks = 8,
            existingStagingPath = "",
            requestHeaders = mapOf("X-Orbit-Mime" to "image/png"),
            isStopped = { false },
            onProgress = {}
        )
        try {
            assertEquals(listOf("GET"), methods)
            assertEquals(listOf(false), hadRangeHeader)
            assertEquals(1, result.chunkCount)
            assertFalse(result.supportsRanges)
            assertEquals(pngBytes.size.toLong(), result.bytesDownloaded)
            assertEquals("image/png", result.mimeType)
        } finally {
            result.stagingFile.delete()
        }
    }

    @Test
    fun downloadConfirmSheet_hidesChunksPanelForImagesAndForcesOneChunk() {
        var emittedChunks: Int? = null
        composeRule.setContent {
            OrbitBrowserTheme {
                com.example.feature.downloads.ui.DownloadConfirmSheet(
                    initialUrl = "https://cdn.example.com/photo.jpg",
                    initialFileName = "photo.jpg",
                    initialMimeType = "image/jpeg",
                    preferences = com.example.core.datastore.BrowserPreferences(downloadChunkCount = 6),
                    onFolderPicked = {},
                    onConfirmBeforeDownloadChanged = {},
                    onConfirmStart = { _, _, _, chunks, _, _, _ -> emittedChunks = chunks },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("download_confirm_chunk_4").assertDoesNotExist()
        composeRule.onNodeWithText("Direct").assertIsDisplayed()
        composeRule.onNodeWithTag("download_confirm_start_button").performScrollTo().performClick()
        assertEquals(1, emittedChunks)
    }

    @Test
    fun downloadConfirmSheet_hidesChunksPanelForSmallFilesAndForcesOneChunk() {
        var emittedChunks: Int? = null
        composeRule.setContent {
            OrbitBrowserTheme {
                com.example.feature.downloads.ui.DownloadConfirmSheet(
                    initialUrl = "https://cdn.example.com/archive.zip",
                    initialFileName = "archive.zip",
                    initialMimeType = "application/zip",
                    knownSizeBytes = 2L * 1024L * 1024L,
                    preferences = com.example.core.datastore.BrowserPreferences(downloadChunkCount = 8),
                    onFolderPicked = {},
                    onConfirmBeforeDownloadChanged = {},
                    onConfirmStart = { _, _, _, chunks, _, _, _ -> emittedChunks = chunks },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("download_confirm_chunk_4").assertDoesNotExist()
        composeRule.onNodeWithText("Direct").assertIsDisplayed()
        composeRule.onNodeWithTag("download_confirm_start_button").performScrollTo().performClick()
        assertEquals(1, emittedChunks)
    }

    @Test
    fun downloadConfirmSheet_showsSmartCappedChunksForLargeFile() {
        var emittedChunks: Int? = null
        composeRule.setContent {
            OrbitBrowserTheme {
                com.example.feature.downloads.ui.DownloadConfirmSheet(
                    initialUrl = "https://cdn.example.com/big-archive.zip",
                    initialFileName = "big-archive.zip",
                    initialMimeType = "application/zip",
                    knownSizeBytes = 50L * 1024L * 1024L,
                    preferences = com.example.core.datastore.BrowserPreferences(downloadChunkCount = 8),
                    onFolderPicked = {},
                    onConfirmBeforeDownloadChanged = {},
                    onConfirmStart = { _, _, _, chunks, _, _, _ -> emittedChunks = chunks },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("download_confirm_chunk_8").assertExists()
        composeRule.onNodeWithText("Smart-sized to 4x for this file (max 8x)").assertExists()
        composeRule.onNodeWithTag("download_confirm_start_button").performScrollTo().performClick()
        assertEquals(4, emittedChunks)
    }

    private fun createTestPngBytes(width: Int, height: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }
}
