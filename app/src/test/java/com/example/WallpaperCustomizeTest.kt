package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.BUILT_IN_WALLPAPERS
import com.example.core.datastore.BrowserPreferencesDataStore
import com.example.core.datastore.DEFAULT_START_WALLPAPER_URL
import com.example.core.datastore.MAX_RECENT_WALLPAPERS
import com.example.core.datastore.StartBackgroundMode
import com.example.core.datastore.isSupportedWallpaperValue
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.repository.WallpaperStorageHelper
import com.example.feature.browser.ui.HomeCustomizeSheet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WallpaperCustomizeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `isSupportedWallpaperValue rejects base64 data URIs and accepts https and local file paths`() {
        assertFalse(isSupportedWallpaperValue("data:image/png;base64,AAAA"))
        assertFalse(isSupportedWallpaperValue(""))
        assertTrue(isSupportedWallpaperValue(DEFAULT_START_WALLPAPER_URL))
        assertTrue(isSupportedWallpaperValue("/storage/emulated/0/Android/data/com.mirazkbr.orbitbrowser/files/Pictures/orbit_wallpapers/wallpaper_1.jpg"))
    }

    @Test
    fun `preferencesDataStore records deduplicates caps and removes recent wallpapers`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = BrowserPreferencesDataStore(context)

        store.clearRecentWallpapers()
        // Reject base64 data URIs
        store.setStartWallpaperUri("data:image/jpeg;base64,/9j/4AAQ")
        val afterRejected = store.preferencesFlow.first()
        assertFalse(afterRejected.startWallpaperUri.startsWith("data:"))

        // Add 10 distinct URLs -> deduplicates and caps at MAX_RECENT_WALLPAPERS (8)
        for (i in 1..10) {
            store.setStartWallpaperUri("https://images.unsplash.com/photo-150000000000$i?w=1080")
        }
        val afterFill = store.preferencesFlow.first()
        assertEquals(MAX_RECENT_WALLPAPERS, afterFill.recentWallpapers.size)
        assertEquals("https://images.unsplash.com/photo-15000000000010?w=1080", afterFill.recentWallpapers.first())

        // Re-selecting an older item moves it to the top without duplicating
        val targetRepeat = "https://images.unsplash.com/photo-1500000000005?w=1080"
        store.setStartWallpaperUri(targetRepeat)
        val afterRepeat = store.preferencesFlow.first()
        assertEquals(targetRepeat, afterRepeat.recentWallpapers.first())
        assertEquals(1, afterRepeat.recentWallpapers.count { it == targetRepeat })

        // Removing the active item promotes the next recent item
        store.removeRecentWallpaper(targetRepeat)
        val afterRemove = store.preferencesFlow.first()
        assertFalse(targetRepeat in afterRemove.recentWallpapers)
        assertEquals("https://images.unsplash.com/photo-15000000000010?w=1080", afterRemove.startWallpaperUri)
    }

    @Test
    fun `pruneManagedWallpapers retains active and recent files while deleting orphans`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = WallpaperStorageHelper.getWallpaperDirectory(context)
        dir.listFiles()?.forEach { it.delete() }

        val recentFile = File(dir, "wallpaper_1001.jpg").apply { writeText("recent") }
        val orphanFile = File(dir, "wallpaper_1002.jpg").apply { writeText("orphan") }
        val bmp = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
        }
        val croppedResult = WallpaperStorageHelper.saveCroppedExternalWallpaper(
            context = context,
            sourceBitmap = bmp,
            targetAspectRatio = 0.5f,
            zoom = 1f,
            panNormX = 0f,
            panNormY = 0f
        )
        assertTrue(croppedResult.isSuccess)
        val savedPath = croppedResult.getOrThrow()
        // Previous recentFile is still preserved by trimExcessLocalFilesSync until explicitly pruned
        assertTrue(File(savedPath).exists())
        assertTrue(recentFile.exists())

        WallpaperStorageHelper.pruneManagedWallpapers(
            context = context,
            keepPaths = setOf(savedPath, recentFile.absolutePath)
        )
        assertTrue(File(savedPath).exists())
        assertTrue(recentFile.exists())
        assertFalse(orphanFile.exists())

        WallpaperStorageHelper.deleteManagedWallpaperFile(context, recentFile.absolutePath)
        assertFalse(recentFile.exists())
    }

    @Test
    fun `homeCustomizeSheet renders recent and builtIn URL wallpapers and handles clicks`() {
        var selectedWallpaper = ""
        var removedWallpaper = ""
        var clearedRecents = false
        val recentOne = BUILT_IN_WALLPAPERS[2].imageUrl
        val recentTwo = BUILT_IN_WALLPAPERS[3].imageUrl

        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                HomeCustomizeSheet(
                    themeMode = AppThemeMode.DARK,
                    backgroundMode = StartBackgroundMode.IMAGE,
                    wallpaperUri = recentOne,
                    recentWallpapers = listOf(recentOne, recentTwo),
                    onThemeModeSelected = {},
                    onBackgroundModeSelected = {},
                    onWallpaperUriSelected = { selectedWallpaper = it },
                    onRemoveRecentWallpaper = { removedWallpaper = it },
                    onClearRecentWallpapers = { clearedRecents = true },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("customize_recent_wallpapers_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("customize_recent_1").performClick()
        assertEquals(recentTwo, selectedWallpaper)

        composeRule.onNodeWithTag("customize_recent_remove_0").performClick()
        assertEquals(recentOne, removedWallpaper)

        composeRule.onNodeWithTag("customize_clear_recent_wallpapers").performClick()
        assertTrue(clearedRecents)

        composeRule.onNodeWithTag("customize_builtin_wallpapers_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("customize_builtin_alpine").performClick()
        assertEquals(BUILT_IN_WALLPAPERS.first { it.id == "alpine" }.imageUrl, selectedWallpaper)
    }
}
