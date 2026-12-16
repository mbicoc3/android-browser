package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.UrlUtils
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.webengine.EngineChoiceOption
import com.example.core.webengine.EngineConfirmActionKind
import com.example.core.webengine.EngineDownloadRequest
import com.example.core.webengine.EngineWebPromptRequest
import com.example.core.webengine.GeckoSessionDelegates
import com.example.feature.browser.ui.BrowserWebPromptHost
import com.example.feature.browser.webview.MobileWebCompatHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BrowsingReliabilityFixTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun errorUnknown17_triggersBlockedSiteRecoveryHint() {
        val error = WebRequestError(
            WebRequestError.ERROR_UNKNOWN,
            WebRequestError.ERROR_CATEGORY_UNKNOWN
        )
        assertTrue(
            "ERROR_UNKNOWN (code 17) must be treated as recoverable/blocked network error",
            GeckoSessionDelegates.isLikelyBlockedNetworkError(error)
        )
    }

    @Test
    fun mobileCompatScript_gatesOverflowUnlockToAppNagHostsOnly() {
        val generalScript = MobileWebCompatHelper.buildMobileCompatScript("app.example.org")
        assertTrue(
            "General websites must NOT have forced html/body overflow:auto applied over bottomsheets",
            generalScript.contains("if(false)")
        )

        listOf("reddit.com", "old.reddit.com", "x.com", "m.facebook.com", "www.tiktok.com").forEach { host ->
            val nagScript = MobileWebCompatHelper.buildMobileCompatScript(host)
            assertTrue("Expected overflow unlock enabled for app-nag host $host", nagScript.contains("if(true)"))
            assertTrue(nagScript.contains("[data-radix-portal]"))
        }
    }

    @Test
    fun popupBlankUrl_remainsMountedAsWebViewportInsteadOfStartPage() {
        assertFalse(UrlUtils.isStartPage(UrlUtils.POPUP_BLANK_URL))
        assertTrue(UrlUtils.isStartPage(UrlUtils.START_PAGE_URL))
        assertTrue(UrlUtils.isStartPage("about:blank"))
    }

    @Test
    fun externalHttpStreamDownload_stagesBoundedBodyAndFallsBackOverLimit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stagingDir = File(context.cacheDir, "download_staging").apply { mkdirs() }
        val stalePart = File(stagingDir, "stale_old.part").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(System.currentTimeMillis() - (48L * 60L * 60L * 1000L))
        }

        val payload = "export,col1,col2\n1,2,3\n".toByteArray()
        val response = WebResponse.Builder("https://docs.example.com/export?format=csv")
            .header("Content-Type", "text/csv; charset=utf-8")
            .header("Content-Disposition", "attachment; filename=\"report.csv\"")
            .body(ByteArrayInputStream(payload))
            .build()

        var captured: EngineDownloadRequest? = null
        GeckoSessionDelegates.handleExternalResponse(
            appContext = context,
            response = response,
            refererUrl = "https://docs.example.com/sheet",
            executeIo = { task -> task() },
            onInstallExtension = {},
            onDownloadRequest = { req -> captured = req }
        )

        val req = requireNotNull(captured)
        assertEquals("report.csv", req.suggestedFileName)
        assertNotNull("Open HTTP stream <= 25MB should be staged to preserve auth/POST body", req.stagedFilePath)
        val stagedFile = File(req.stagedFilePath!!)
        assertTrue(stagedFile.exists())
        assertEquals(payload.size.toLong(), stagedFile.length())
        assertFalse("Stale .part staging file >24h old should be pruned", stalePart.exists())
        stagedFile.delete()

        val overLimitResponse = WebResponse.Builder("https://cdn.example.com/huge.bin")
            .body(ByteArrayInputStream(ByteArray(256)))
            .build()
        val rejected = GeckoSessionDelegates.stageExternalResponseBodyIfNeeded(
            context = context,
            response = overLimitResponse,
            maxBytes = 64L
        )
        assertNull("Streams exceeding maxBytes cap must clean up and return null", rejected)
    }

    @Test
    fun webPromptHost_singleChoiceSelectsAndConfirms() {
        var confirmed: List<String>? = null
        val request = EngineWebPromptRequest.Choice(
            tabId = "tab-1",
            url = "https://shop.example.com/checkout",
            title = "Country",
            isMultiple = false,
            items = listOf(
                EngineChoiceOption(id = "grp", label = "Asia", isGroupHeader = true, disabled = true),
                EngineChoiceOption(id = "bd", label = "Bangladesh", selected = true, isIndented = true),
                EngineChoiceOption(id = "jp", label = "Japan", selected = false, isIndented = true)
            ),
            onConfirm = { picked -> confirmed = picked },
            onCancel = {}
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                BrowserWebPromptHost(request = request, onDismissed = {})
            }
        }

        composeRule.onNodeWithTag("web_choice_prompt_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Asia").assertIsDisplayed()
        composeRule.onNodeWithTag("choice_option_jp").performClick()

        composeRule.runOnIdle {
            assertEquals(listOf("jp"), confirmed)
        }
    }

    @Test
    fun webPromptHost_multiChoiceAndPopupConfirmWorkCleanly() {
        var multiResult: List<String>? = null
        val multiReq = EngineWebPromptRequest.Choice(
            tabId = "tab-1",
            url = "https://forms.example.com",
            title = "Topics",
            isMultiple = true,
            items = listOf(
                EngineChoiceOption(id = "a", label = "Android", selected = true),
                EngineChoiceOption(id = "b", label = "Privacy", selected = false)
            ),
            onConfirm = { picked -> multiResult = picked },
            onCancel = {}
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                BrowserWebPromptHost(request = multiReq, onDismissed = {})
            }
        }

        composeRule.onNodeWithTag("choice_option_b").performClick()
        composeRule.onNodeWithTag("choice_prompt_done").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("a", "b"), multiResult)
        }
    }

    @Test
    fun webPromptHost_repostConfirmActionAllowsResubmission() {
        var allowed = false
        val repostReq = EngineWebPromptRequest.ConfirmAction(
            tabId = "tab-1",
            url = "https://pay.example.com/submit",
            kind = EngineConfirmActionKind.REPOST,
            onConfirm = { allowed = true },
            onCancel = {}
        )

        composeRule.setContent {
            OrbitBrowserTheme {
                BrowserWebPromptHost(request = repostReq, onDismissed = {})
            }
        }

        composeRule.onNodeWithTag("confirm_prompt_allow").performClick()
        composeRule.runOnIdle {
            assertTrue(allowed)
        }
    }
}
