package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.example.core.webengine.OrbitMediaPipController
import com.example.core.webengine.OrbitMediaPipState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PipAndLocalizationTest {

    @After
    fun tearDown() {
        OrbitMediaPipController.reset()
    }

    @Test
    fun manifestEnablesPictureInPictureOnMainActivity() {
        val manifestFile = resolveProjectFile("src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val activities = doc.getElementsByTagName("activity")
        var mainActivity: Element? = null
        for (i in 0 until activities.length) {
            val el = activities.item(i) as Element
            if (el.getAttribute("android:name") == ".MainActivity") {
                mainActivity = el
                break
            }
        }
        assertTrue("MainActivity not found in AndroidManifest.xml", mainActivity != null)
        assertEquals(
            "true",
            mainActivity!!.getAttribute("android:supportsPictureInPicture")
        )
        val configChanges = mainActivity.getAttribute("android:configChanges")
        assertTrue(
            "configChanges must include smallestScreenSize for PiP: $configChanges",
            configChanges.contains("smallestScreenSize")
        )
    }

    @Test
    fun clampVideoDimensionsStaysWithinAndroidPipBounds() {
        assertEquals(16 to 9, OrbitMediaPipController.clampVideoDimensions(0, 0))
        assertEquals(16 to 9, OrbitMediaPipController.clampVideoDimensions(-100, 50))
        assertEquals(16 to 9, OrbitMediaPipController.clampVideoDimensions(1920, 0))

        val (wideW, wideH) = OrbitMediaPipController.clampVideoDimensions(4000, 500)
        val wideRatio = wideW.toFloat() / wideH.toFloat()
        assertTrue("Ultra-wide ratio must be <= 2.38f: $wideRatio", wideRatio in 0.42f..2.38f)

        val (tallW, tallH) = OrbitMediaPipController.clampVideoDimensions(500, 4000)
        val tallRatio = tallW.toFloat() / tallH.toFloat()
        assertTrue("Ultra-tall ratio must be >= 0.42f: $tallRatio", tallRatio in 0.42f..2.38f)

        val (hdW, hdH) = OrbitMediaPipController.clampVideoDimensions(1920, 1080)
        val hdRatio = hdW.toFloat() / hdH.toFloat()
        assertTrue("16:9 ratio should be preserved (~1.77): $hdRatio", hdRatio in 1.75f..1.80f)
    }

    @Test
    fun pipStateTransitionsAndResetWorkCorrectly() {
        OrbitMediaPipController.reset()
        assertFalse(OrbitMediaPipController.state.value.canEnterPip)

        OrbitMediaPipController.setFullscreenFallback(tabId = "tab-1", fullscreen = true)
        val fsState = OrbitMediaPipController.state.value
        assertTrue(fsState.isFullscreenVideo)
        assertTrue(fsState.canEnterPip)

        OrbitMediaPipController.setInPipMode(true)
        assertTrue(OrbitMediaPipController.state.value.isInPipMode)

        OrbitMediaPipController.setFullscreenFallback(tabId = "tab-2", fullscreen = false)
        assertTrue("Different tab should not clear active tab fullscreen", OrbitMediaPipController.state.value.isFullscreenVideo)

        OrbitMediaPipController.setFullscreenFallback(tabId = "tab-1", fullscreen = false)
        assertFalse(OrbitMediaPipController.state.value.isFullscreenVideo)
        assertFalse(OrbitMediaPipController.state.value.canEnterPip)

        assertTrue(
            OrbitMediaPipState(
                activeTabId = "tab-1",
                isMediaActive = true,
                hasVideoTrack = true,
                isPlaying = true
            ).canEnterPip
        )
        assertFalse(
            OrbitMediaPipState(
                activeTabId = "tab-1",
                isMediaActive = true,
                hasVideoTrack = false,
                isPlaying = true
            ).canEnterPip
        )

        OrbitMediaPipController.reset()
        assertEquals(OrbitMediaPipState(), OrbitMediaPipController.state.value)
    }

    @Test
    fun buildPipParamsUsesLocalizedRemoteActionLabels() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val bnConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("bn"))
        }
        val bnContext = baseContext.createConfigurationContext(bnConfig)

        val enParams = OrbitMediaPipController.buildPipParams(
            baseContext,
            OrbitMediaPipState(isPlaying = true, aspectWidth = 1920, aspectHeight = 1080)
        )
        assertEquals(1, enParams.actions.size)
        assertEquals("Pause", enParams.actions[0].title.toString())

        val bnParams = OrbitMediaPipController.buildPipParams(
            bnContext,
            OrbitMediaPipState(isPlaying = false, aspectWidth = 1920, aspectHeight = 1080)
        )
        assertEquals(1, bnParams.actions.size)
        assertEquals("চালান", bnParams.actions[0].title.toString())
    }

    @Test
    fun banglaStringsMatchEnglishKeysAndFormatPlaceholders() {
        val enMap = parseStringsXml(resolveProjectFile("src/main/res/values/strings.xml"))
        val bnMap = parseStringsXml(resolveProjectFile("src/main/res/values-bn/strings.xml"))

        assertEquals("Orbit", bnMap["app_name"])

        val missingKeys = enMap.keys - bnMap.keys
        assertTrue("Missing Bangla keys: $missingKeys", missingKeys.isEmpty())

        val extraKeys = bnMap.keys - enMap.keys
        assertTrue("Extra Bangla keys not in English: $extraKeys", extraKeys.isEmpty())

        val placeholderRegex = Regex("%\\d+\\$[sd]")
        val mismatched = mutableListOf<String>()
        for ((key, enValue) in enMap) {
            val bnValue = bnMap[key].orEmpty()
            val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.sorted().toList()
            val bnPlaceholders = placeholderRegex.findAll(bnValue).map { it.value }.sorted().toList()
            if (enPlaceholders != bnPlaceholders) {
                mismatched += "$key: en=$enPlaceholders bn=$bnPlaceholders"
            }
        }
        assertTrue("Format placeholder mismatches: $mismatched", mismatched.isEmpty())
    }

    @Test
    fun pipClearTabAndClearIfNotTabPreventStalePipState() {
        OrbitMediaPipController.setFullscreenFallback(tabId = "tab-video", fullscreen = true)
        assertTrue(OrbitMediaPipController.state.value.canEnterPip)

        OrbitMediaPipController.clearTab("tab-other")
        assertTrue(OrbitMediaPipController.state.value.canEnterPip)

        OrbitMediaPipController.clearIfNotTab("tab-article")
        assertFalse(OrbitMediaPipController.state.value.canEnterPip)

        OrbitMediaPipController.setFullscreenFallback(tabId = "tab-video", fullscreen = true)
        OrbitMediaPipController.setInPipMode(true)
        OrbitMediaPipController.clearIfNotTab("tab-article")
        assertTrue("Active PiP session must survive tab switch", OrbitMediaPipController.state.value.isFullscreenVideo)

        OrbitMediaPipController.clearTab("tab-video")
        assertFalse(OrbitMediaPipController.state.value.isFullscreenVideo)
    }

    @Test
    fun pipActionValidationRejectsSpoofedBroadcastIntent() {
        val spoofed = android.content.Intent(OrbitMediaPipController.ACTION_PIP_PLAY_PAUSE)
        assertFalse(OrbitMediaPipController.isValidPipActionIntent(spoofed))
        assertFalse(OrbitMediaPipController.isValidPipActionIntent(null))
        val wrongAction = android.content.Intent("com.example.OTHER")
        assertFalse(OrbitMediaPipController.isValidPipActionIntent(wrongAction))
    }

    private fun parseStringsXml(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val result = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name")
            if (name.isNotBlank()) {
                result[name] = el.textContent.orEmpty()
            }
        }
        return result
    }

    private fun resolveProjectFile(relativeToApp: String): File {
        val candidates = listOf(
            File(relativeToApp),
            File("app", relativeToApp)
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativeToApp from ${File(".").absolutePath}")
    }
}
