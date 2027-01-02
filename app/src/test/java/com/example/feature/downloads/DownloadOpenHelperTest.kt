package com.example.feature.downloads

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.core.content.FileProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.entity.DownloadEntity
import com.example.core.database.entity.DownloadStatus
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.downloads.engine.DownloadOpenAppOption
import com.example.feature.downloads.engine.DownloadOpenHelper
import com.example.feature.downloads.engine.DownloadOpenResult
import com.example.feature.downloads.engine.PreparedDownloadFile
import com.example.feature.downloads.ui.DownloadOpenWithSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DownloadOpenHelperTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun resetFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache")
            field.isAccessible = true
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun resolveEffectiveMimeType_prefersExtensionOverGenericStoredMime() {
        assertEquals(
            DownloadOpenHelper.MIME_APK,
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "WeDebug-v1.0.37.apk",
                storedMime = "application/octet-stream"
            )
        )
        assertEquals(
            DownloadOpenHelper.MIME_XPI,
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "ublock_origin.xpi",
                storedMime = "application/octet-stream"
            )
        )
        assertEquals(
            "application/pdf",
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "report.pdf",
                storedMime = "binary/octet-stream"
            )
        )
        assertEquals(
            "image/webp",
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "wallpaper.webp",
                storedMime = "*/*"
            )
        )
        assertEquals(
            "video/mp4",
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "clip.mp4",
                storedMime = "application/octet-stream"
            )
        )
        assertEquals(
            "audio/mpeg",
            DownloadOpenHelper.resolveEffectiveMimeType(
                fileName = "song.mp3",
                storedMime = ""
            )
        )
    }

    @Test
    fun sniffMimeFromBytes_detectsExtensionlessFiles() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pdf = "%PDF-1.7".toByteArray(Charsets.US_ASCII)
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00)
        val mp4 = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray(Charsets.US_ASCII)

        assertEquals("image/jpeg", DownloadOpenHelper.sniffMimeFromBytes(jpeg))
        assertEquals("image/png", DownloadOpenHelper.sniffMimeFromBytes(png))
        assertEquals("application/pdf", DownloadOpenHelper.sniffMimeFromBytes(pdf))
        assertEquals("application/zip", DownloadOpenHelper.sniffMimeFromBytes(zip))
        assertEquals("video/mp4", DownloadOpenHelper.sniffMimeFromBytes(mp4))
    }

    @Test
    fun prepareDownloadForOpen_sniffsExtensionlessImageAndStagesFileProviderUri() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val tempFile = File(context.cacheDir, "lemons green color pallet")
        tempFile.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0))

        val entity = DownloadEntity(
            id = 42L,
            url = "https://example.com/img",
            fileName = "lemons green color pallet",
            mimeType = "application/octet-stream",
            localPath = tempFile.absolutePath,
            status = DownloadStatus.COMPLETED.name
        )

        val prepared = DownloadOpenHelper.prepareDownloadForOpen(context, entity).getOrThrow()
        assertEquals("image/png", prepared.mimeType)
        assertTrue(prepared.displayName.endsWith(".png"))
        assertEquals("content", prepared.uri.scheme)
        assertEquals("${context.packageName}.fileprovider", prepared.uri.authority)
    }

    @Test
    fun prepareDownloadForOpen_missingFileReturnsFailure() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val entity = DownloadEntity(
            id = 99L,
            url = "https://example.com/missing.pdf",
            fileName = "missing.pdf",
            mimeType = "application/pdf",
            localPath = File(context.cacheDir, "does_not_exist_99.pdf").absolutePath,
            status = DownloadStatus.COMPLETED.name
        )

        val result = DownloadOpenHelper.prepareDownloadForOpen(context, entity)
        assertTrue(result.isFailure)
    }

    @Test
    fun openPreparedFile_routesXpiToExtensionInstaller() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val tempFile = File(context.cacheDir, "addon.xpi").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) }
        val entity = DownloadEntity(
            id = 100L,
            url = "https://addons.mozilla.org/addon.xpi",
            fileName = "addon.xpi",
            mimeType = "application/octet-stream",
            localPath = tempFile.absolutePath,
            status = DownloadStatus.COMPLETED.name
        )

        val prepared = DownloadOpenHelper.prepareDownloadForOpen(context, entity).getOrThrow()
        assertTrue(prepared.isExtension)
        val outcome = DownloadOpenHelper.openPreparedFile(context, prepared)
        assertTrue(outcome is DownloadOpenResult.InstallExtension)
    }

    @Test
    fun buildViewAndShareIntents_setClipDataReadFlagAndSkipNewTaskForActivity() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val tempFile = File(activity.cacheDir, "doc.pdf").apply { writeBytes("%PDF-1.4".toByteArray()) }
        val entity = DownloadEntity(
            id = 77L,
            url = "https://example.com/doc.pdf",
            fileName = "doc.pdf",
            mimeType = "application/pdf",
            localPath = tempFile.absolutePath,
            status = DownloadStatus.COMPLETED.name
        )
        val prepared = DownloadOpenHelper.prepareDownloadForOpen(activity, entity).getOrThrow()

        val viewIntent = DownloadOpenHelper.buildViewIntent(activity, prepared)
        assertEquals(Intent.ACTION_VIEW, viewIntent.action)
        assertEquals("application/pdf", viewIntent.type)
        assertNotNull(viewIntent.clipData)
        assertTrue((viewIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertFalse((viewIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)

        val shareChooser = DownloadOpenHelper.buildShareChooserIntent(activity, prepared)
        assertEquals(Intent.ACTION_CHOOSER, shareChooser.action)
        assertNotNull(shareChooser.clipData)
        assertTrue((shareChooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertFalse((shareChooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun queryViewerApps_returnsExternalViewersAndExcludesOwnPackage() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val shadowPm = shadowOf(context.packageManager)
        val tempFile = File(context.cacheDir, "photo.jpg").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())) }
        val entity = DownloadEntity(
            id = 12L,
            url = "https://example.com/photo.jpg",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            localPath = tempFile.absolutePath,
            status = DownloadStatus.COMPLETED.name
        )
        val prepared = DownloadOpenHelper.prepareDownloadForOpen(context, entity).getOrThrow()

        val viewerIntent = Intent(Intent.ACTION_VIEW).setDataAndType(prepared.uri, "image/jpeg")
        shadowPm.addResolveInfoForIntent(
            viewerIntent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.example.gallery"
                    name = "com.example.gallery.ViewActivity"
                    exported = true
                }
            }
        )
        shadowPm.addResolveInfoForIntent(
            viewerIntent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = context.packageName
                    name = "com.example.MainActivity"
                    exported = true
                }
            }
        )

        val apps = DownloadOpenHelper.queryViewerApps(context, prepared.uri, prepared.mimeType)
        assertEquals(1, apps.size)
        assertEquals("com.example.gallery", apps.first().packageName)
    }

    @Test
    fun openWithSheet_displaysAppsApkHintAndInvokesSelection() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val tempFile = File(context.cacheDir, "app.apk").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04)) }
        val entity = DownloadEntity(
            id = 15L,
            url = "https://example.com/app.apk",
            fileName = "app.apk",
            mimeType = DownloadOpenHelper.MIME_APK,
            localPath = tempFile.absolutePath,
            status = DownloadStatus.COMPLETED.name
        )
        val prepared: PreparedDownloadFile = DownloadOpenHelper.prepareDownloadForOpen(context, entity).getOrThrow()
        var chosenPackage: String? = null
        var shared = false

        val options = listOf(
            DownloadOpenAppOption("com.google.android.packageinstaller", "Install", "Package Installer", null, false),
            DownloadOpenAppOption("com.example.files", "FilesActivity", "Files", null, true)
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                DownloadOpenWithSheet(
                    file = prepared,
                    apps = options,
                    onSelectApp = { chosenPackage = it.packageName },
                    onShare = { shared = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("download_open_with_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Package Installer").assertIsDisplayed()
        composeRule.onNodeWithTag("download_open_app_com.example.files").performClick()
        assertEquals("com.example.files", chosenPackage)
        composeRule.onNodeWithTag("download_open_with_share_button").performClick()
        assertTrue(shared)
    }

    @Test
    fun stageFileToOpenCache_returnsNullWhenBothSourcesAreMissing() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val result = DownloadOpenHelper.stageFileToOpenCache(
            context = context,
            sourceUri = null,
            sourceFile = null,
            downloadId = 99L,
            displayName = "missing.bin"
        )
        assertTrue("Expected null when both sourceUri and sourceFile are null", result == null)
    }
}
