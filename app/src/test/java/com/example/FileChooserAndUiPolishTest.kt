package com.example

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.example.core.webengine.EngineFileCaptureMode
import com.example.core.webengine.EngineFileChooserRequest
import com.example.core.webengine.GeckoFilePromptStaging
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.feature.browser.ui.BrowserFileChooserHelper
import com.example.feature.browser.ui.normalizeAcceptTypesToMimeFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FileChooserAndUiPolishTest {

    @Test
    fun normalizeAcceptTypes_handlesExtensionsWildcardsAndDeduplication() {
        val result = normalizeAcceptTypesToMimeFilters(
            listOf(".pdf,.docx, .CSV", "*/*", "image/*", ".jpg", ".JPG", ".md", ".rar", ".heic")
        )
        assertFalse("*/*" in result)
        assertTrue("application/pdf" in result)
        assertTrue("application/vnd.openxmlformats-officedocument.wordprocessingml.document" in result)
        assertTrue("text/csv" in result)
        assertTrue("image/*" in result)
        assertTrue("image/jpeg" in result)
        assertTrue("text/markdown" in result)
        assertTrue(result.any { it in setOf("application/vnd.rar", "application/rar", "application/x-rar-compressed") })
        assertTrue("image/heic" in result)
        assertEquals(result.distinct().size, result.size)
    }

    @Test
    fun resolvePrimaryMimeType_groupsSingleFamilyCorrectly() {
        assertEquals("*/*", BrowserFileChooserHelper.resolvePrimaryMimeType(emptyList()))
        assertEquals("application/pdf", BrowserFileChooserHelper.resolvePrimaryMimeType(listOf("application/pdf")))
        assertEquals("image/*", BrowserFileChooserHelper.resolvePrimaryMimeType(listOf("image/jpeg", "image/png")))
        assertEquals("video/*", BrowserFileChooserHelper.resolvePrimaryMimeType(listOf("video/mp4", "video/webm")))
        assertEquals("audio/*", BrowserFileChooserHelper.resolvePrimaryMimeType(listOf("audio/mpeg", "audio/wav")))
        assertEquals("*/*", BrowserFileChooserHelper.resolvePrimaryMimeType(listOf("image/jpeg", "application/pdf")))
    }

    @Test
    fun needsCameraPermission_matchesCaptureAndMediaType() {
        val imgCapture = EngineFileChooserRequest(
            allowMultiple = false,
            acceptTypes = listOf("image/*"),
            captureEnabled = true,
            captureMode = EngineFileCaptureMode.ENVIRONMENT,
            onResult = {}
        )
        val vidCapture = imgCapture.copy(acceptTypes = listOf("video/*"))
        val pdfCapture = imgCapture.copy(acceptTypes = listOf("application/pdf"))
        val audioCapture = imgCapture.copy(acceptTypes = listOf("audio/*"))
        val noCapture = imgCapture.copy(captureEnabled = false, captureMode = EngineFileCaptureMode.NONE)

        assertTrue(BrowserFileChooserHelper.needsCameraPermission(imgCapture))
        assertTrue(BrowserFileChooserHelper.needsCameraPermission(vidCapture))
        assertFalse(BrowserFileChooserHelper.needsCameraPermission(pdfCapture))
        assertFalse(BrowserFileChooserHelper.needsCameraPermission(audioCapture))
        assertFalse(BrowserFileChooserHelper.needsCameraPermission(noCapture))
    }

    @Test
    fun buildIntentPlan_setsExtraAllowMultipleAndKeepsChooserForMultipleCapture() {
        val context = RuntimeEnvironment.getApplication()
        val request = EngineFileChooserRequest(
            allowMultiple = true,
            acceptTypes = listOf("image/*"),
            captureEnabled = true,
            captureMode = EngineFileCaptureMode.USER,
            onResult = {}
        )
        val plan = BrowserFileChooserHelper.buildIntentPlan(
            context = context,
            request = request,
            hasCameraPermission = true
        )
        assertNull(plan.directCaptureIntent)
        val target = plan.launchIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(target)
        assertTrue(target!!.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue(plan.fallbackIntent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }

    @Test
    fun extractPickedUris_deduplicatesMultiSelectClipDataAndDataUri() {
        val uri1 = Uri.parse("content://media/external/images/1")
        val uri2 = Uri.parse("content://media/external/images/2")
        val uri3 = Uri.parse("content://media/external/images/3")
        val intent = Intent().apply {
            data = uri2
            clipData = ClipData.newRawUri("files", uri1).apply {
                addItem(ClipData.Item(uri2))
                addItem(ClipData.Item(uri3))
            }
        }
        val tempFile = File.createTempFile("unused_cam_", ".jpg")
        val extracted = BrowserFileChooserHelper.extractPickedUris(
            data = intent,
            cameraCaptureFile = tempFile,
            cameraCaptureUri = Uri.fromFile(tempFile)
        )
        assertNotNull(extracted)
        assertEquals(listOf(uri1, uri2, uri3), extracted!!.toList())
        assertFalse(tempFile.exists())
    }

    @Test
    fun extractPickedUris_fallsBackToNonEmptyCameraCaptureFile() {
        val tempFile = File.createTempFile("cam_", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val camUri = Uri.fromFile(tempFile)
        try {
            val extracted = BrowserFileChooserHelper.extractPickedUris(
                data = null,
                cameraCaptureFile = tempFile,
                cameraCaptureUri = camUri
            )
            assertEquals(listOf(camUri), extracted?.toList())
            assertTrue(tempFile.exists())
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun resolveSafeFileName_preservesUnicodeAndInfersExtension() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        val preserved = GeckoFilePromptStaging.resolveSafeFileName(
            resolver = resolver,
            uri = Uri.parse("content://provider/doc/1"),
            rawDisplayName = "আমার_ছবি.jpg"
        )
        assertEquals("আমার_ছবি.jpg", preserved)
    }

    @Test
    fun blankTabRecoveryPolicies_guardBackgroundKillReloadAndWatchdog() {
        assertFalse(GeckoSessionRuntimeSupport.shouldRecoverProcessLossImmediately(isAppForeground = false, isViewAttached = true))
        assertFalse(GeckoSessionRuntimeSupport.shouldRecoverProcessLossImmediately(isAppForeground = true, isViewAttached = false))
        assertTrue(GeckoSessionRuntimeSupport.shouldRecoverProcessLossImmediately(isAppForeground = true, isViewAttached = true))

        assertTrue(
            GeckoSessionRuntimeSupport.shouldReloadViaLoadUri(
                wasOpen = false,
                isSessionBlankOrUnrendered = false,
                lastLoadFailed = false,
                hasRecoverableUrl = true,
                currentUrl = "https://example.com"
            )
        )
        assertTrue(
            GeckoSessionRuntimeSupport.shouldReloadViaLoadUri(
                wasOpen = true,
                isSessionBlankOrUnrendered = true,
                lastLoadFailed = false,
                hasRecoverableUrl = true,
                currentUrl = "https://example.com"
            )
        )
        assertTrue(
            GeckoSessionRuntimeSupport.shouldReloadViaLoadUri(
                wasOpen = true,
                isSessionBlankOrUnrendered = false,
                lastLoadFailed = false,
                hasRecoverableUrl = true,
                currentUrl = "about:blank"
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldReloadViaLoadUri(
                wasOpen = true,
                isSessionBlankOrUnrendered = false,
                lastLoadFailed = false,
                hasRecoverableUrl = true,
                currentUrl = "https://example.com"
            )
        )

        assertTrue(
            GeckoSessionRuntimeSupport.shouldTriggerBlankSessionRecovery(
                isAppForeground = true,
                isViewAttached = true,
                isSessionActive = true,
                hasCompositedSinceOpen = false,
                isCurrentlyLoading = false,
                hasRecoverableTarget = true,
                recoveryAttemptedForOpen = false
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldTriggerBlankSessionRecovery(
                isAppForeground = false,
                isViewAttached = true,
                isSessionActive = true,
                hasCompositedSinceOpen = false,
                isCurrentlyLoading = false,
                hasRecoverableTarget = true,
                recoveryAttemptedForOpen = false
            )
        )
        assertFalse(
            GeckoSessionRuntimeSupport.shouldTriggerBlankSessionRecovery(
                isAppForeground = true,
                isViewAttached = true,
                isSessionActive = true,
                hasCompositedSinceOpen = true,
                isCurrentlyLoading = false,
                hasRecoverableTarget = true,
                recoveryAttemptedForOpen = false
            )
        )
    }

    @Test
    fun directoryPicker_usesActionOpenDocumentTreeWithoutCameraPermission() {
        val context = RuntimeEnvironment.getApplication()
        val request = EngineFileChooserRequest(
            allowMultiple = false,
            acceptTypes = listOf("image/*"),
            captureEnabled = true,
            captureMode = EngineFileCaptureMode.ENVIRONMENT,
            isDirectory = true,
            onResult = {}
        )
        assertFalse(BrowserFileChooserHelper.needsCameraPermission(request))

        val plan = BrowserFileChooserHelper.buildIntentPlan(
            context = context,
            request = request,
            hasCameraPermission = false
        )
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, plan.launchIntent.action)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, plan.fallbackIntent.action)
        val expectedFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertTrue((plan.launchIntent.flags and expectedFlags) == expectedFlags)
        assertNull(plan.directCaptureIntent)
        assertNull(plan.cameraCaptureFile)
    }

    @Test
    fun staging_skipsSafTreeUrisUntouched() {
        val context = RuntimeEnvironment.getApplication()
        val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
        assertEquals(treeUri, GeckoFilePromptStaging.stageSingleUri(context, treeUri))
    }

    @Test
    fun fileChooserPendingStore_preservesOnConfigChangeAndCleansOnRealDispose() {
        val store = com.example.feature.browser.ui.EngineFileChooserPendingStore
        store.clearAllForTest()
        val tempFile = File.createTempFile("orbit_pending_cam_", ".jpg").apply { writeText("jpeg") }
        try {
            var callbackInvoked = false
            var callbackValue: Array<Uri>? = arrayOf(Uri.parse("content://sentinel"))
            val deleted = mutableListOf<File?>()
            val key = "slot-1"

            store.put(
                key,
                com.example.feature.browser.ui.PendingFileChooserSession(
                    callback = {
                        callbackInvoked = true
                        callbackValue = it
                    },
                    cameraFile = tempFile,
                    cameraUri = Uri.fromFile(tempFile)
                )
            )

            // Config change must NOT delete the capture file or cancel the callback
            val disposedForConfig = store.onHostDisposed(
                key = key,
                isChangingConfigurations = true,
                deleteCaptureFile = { deleted += it }
            )
            assertFalse(disposedForConfig)
            assertFalse(callbackInvoked)
            assertTrue(deleted.isEmpty())
            assertTrue(tempFile.exists())
            assertEquals(tempFile, store.get(key)?.cameraFile)

            // Genuine disposal MUST delete the capture file, cancel the callback with null, and clear the slot
            val disposedForExit = store.onHostDisposed(
                key = key,
                isChangingConfigurations = false,
                deleteCaptureFile = {
                    deleted += it
                    it?.delete()
                }
            )
            assertTrue(disposedForExit)
            assertTrue(callbackInvoked)
            assertNull(callbackValue)
            assertEquals(listOf<File?>(tempFile), deleted)
            assertFalse(tempFile.exists())
            assertNull(store.get(key))
        } finally {
            tempFile.delete()
            store.clearAllForTest()
        }
    }

    @Test
    fun mainActivity_handlesUiModeAndFontScaleConfigChanges() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, MainActivity::class.java),
            0
        )
        val required = android.content.pm.ActivityInfo.CONFIG_UI_MODE or
            android.content.pm.ActivityInfo.CONFIG_FONT_SCALE
        assertTrue(
            "MainActivity configChanges must include uiMode and fontScale",
            (info.configChanges and required) == required
        )
    }
}
