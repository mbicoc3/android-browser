package com.example

import com.example.core.webengine.EngineSessionCallbacks
import com.example.core.webengine.OrbitSessionPoolCallbacks
import com.example.feature.browser.model.DirectImageInfo
import com.example.feature.shield.engine.OrbitFilterEngine
import com.example.feature.tabs.preview.TabPreviewStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LightweightPerformanceTest {

    @Test
    fun filterEngine_exportDisabledShieldConfigReturnsEmptyLists() {
        val engine = OrbitFilterEngine()
        val exported = engine.exportCompanionShieldConfig(enabled = false)
        assertFalse(exported.enabled)
        assertTrue(exported.blockDomains.isEmpty())
        assertTrue(exported.exceptionDomains.isEmpty())
        assertTrue(exported.pathPatterns.isEmpty())
        assertTrue(exported.thirdPartyBlockDomains.isEmpty())
        assertTrue(exported.nonImageBlockDomains.isEmpty())
        assertTrue(exported.thirdPartyNonImageBlockDomains.isEmpty())
        assertTrue(exported.nonImagePathPatterns.isEmpty())
    }

    @Test
    fun poolCallbacks_previewCapturesAreDebouncedAndNotForced() {
        val calls = mutableListOf<Triple<String, Boolean, Long>>()
        val noop = object : EngineSessionCallbacks {
            override fun onPageStarted(tabId: String, url: String) = Unit
            override fun onPageFinished(
                tabId: String,
                url: String,
                title: String,
                canGoBack: Boolean,
                canGoForward: Boolean
            ) = Unit
            override fun onProgressChanged(tabId: String, progress: Int) = Unit
            override fun onTitleReceived(tabId: String, title: String) = Unit
            override fun onTrackerBlocked(tabId: String) = Unit
            override fun onDirectImageDetected(tabId: String, imageInfo: DirectImageInfo?) = Unit
            override fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) = Unit
            override fun onFindMatchesUpdated(tabId: String, activeMatchOrdinal: Int, numberOfMatches: Int) = Unit
        }
        val wrapped = OrbitSessionPoolCallbacks.createPoolAwareCallbacks(
            callbacks = noop,
            previewStore = TabPreviewStore(),
            cancelPendingCapture = {},
            scheduleVisualPreviewCapture = { tabId, _, force, minIntervalMs, _ ->
                calls.add(Triple(tabId, force, minIntervalMs))
            }
        )

        wrapped.onPageFinished("tab-1", "https://example.com", "Example", false, false)
        wrapped.onUrlHistoryUpdated("tab-1", "https://example.com/feed", true, false, false, "Feed")
        wrapped.onVisualStateReady("tab-1", "https://example.com/feed")

        assertEquals(3, calls.size)
        calls.forEach { (_, force, minIntervalMs) ->
            assertFalse("Background browse preview capture must not force GPU readback", force)
            assertTrue("Preview capture cooldown must be >= 2000ms", minIntervalMs >= 2_000L)
        }
    }
}
