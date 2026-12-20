package com.example

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.OrbitShareHelper
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.feature.browser.ui.BrowserPageMenuCallbacks
import com.example.feature.browser.ui.BrowserPageMoreMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OrbitShareQuickActionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun manifest_declaresActionSendTextPlainQueryWithoutQueryAllPackages() {
        val manifestFile = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue(manifestFile.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        val permissions = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permissions.length) {
            val name = (permissions.item(i) as Element).getAttribute("android:name")
            assertFalse(
                "Must never declare QUERY_ALL_PACKAGES",
                name == "android.permission.QUERY_ALL_PACKAGES"
            )
        }

        val queries = doc.getElementsByTagName("queries")
        assertTrue("Manifest must include <queries> for Android 11+ share target visibility", queries.length > 0)

        var foundSendTextPlain = false
        for (i in 0 until queries.length) {
            val intents = (queries.item(i) as Element).getElementsByTagName("intent")
            for (j in 0 until intents.length) {
                val intentEl = intents.item(j) as Element
                val actions = intentEl.getElementsByTagName("action")
                val datas = intentEl.getElementsByTagName("data")
                val hasSend = (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") == Intent.ACTION_SEND
                }
                val hasTextPlain = (0 until datas.length).any {
                    (datas.item(it) as Element).getAttribute("android:mimeType") == "text/plain"
                }
                if (hasSend && hasTextPlain) {
                    foundSendTextPlain = true
                }
            }
        }
        assertTrue("Expected <intent> query for ACTION_SEND with mimeType text/plain", foundSendTextPlain)
    }

    @Test
    fun shareHelper_validatesExportedComponentAndRendersQuickShareTargetInMenu() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val targetComponent = ComponentName("org.telegram.messenger", "org.telegram.ui.LaunchActivity")
        val privateComponent = ComponentName("com.private.app", "com.private.app.HiddenShareActivity")
        val shadowPm = shadowOf(context.packageManager)

        registerShareActivity(shadowPm, targetComponent, appLabel = "Telegram", exported = true)
        registerShareActivity(shadowPm, privateComponent, appLabel = "HiddenApp", exported = false)

        assertTrue(OrbitShareHelper.isComponentAvailable(context, targetComponent))
        assertFalse(OrbitShareHelper.isComponentAvailable(context, privateComponent))
        assertEquals("Telegram", OrbitShareHelper.resolveComponentAppLabel(context, targetComponent))
        assertNotNull(OrbitShareHelper.resolveComponentIcon(context, targetComponent.flattenToString()))

        var quickShared = false
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                BrowserPageMoreMenu(
                    expanded = true,
                    onDismiss = {},
                    currentUrl = "https://example.com/article",
                    isBookmarked = false,
                    isDesktopMode = false,
                    lastShareComponent = targetComponent.flattenToString(),
                    lastShareAppLabel = "",
                    callbacks = BrowserPageMenuCallbacks(
                        onToggleBookmark = {},
                        onShare = {},
                        onQuickShare = { quickShared = true },
                        onToggleDesktopMode = {},
                        onAddToSpeedDial = {},
                        onFindInPage = {},
                        onSaveOffline = {},
                        onOpenSiteData = {}
                    )
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_menu_share_row").assertIsDisplayed()
        composeRule.onNodeWithTag("more_menu_quick_share_button").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Quick share via Telegram")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("more_menu_quick_share_button").performClick()
        assertTrue(quickShared)
    }

    @Test
    fun quickShareToLastApp_launchesDirectIntentForAvailableComponent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val targetComponent = ComponentName("com.whatsapp", "com.whatsapp.ContactPicker")
        val shadowPm = shadowOf(context.packageManager)
        registerShareActivity(shadowPm, targetComponent, appLabel = "WhatsApp", exported = true)

        val launchedDirect = OrbitShareHelper.quickShareToLastApp(
            context = context,
            title = "Example Title",
            text = "https://example.com",
            lastComponentFlatten = targetComponent.flattenToString()
        )
        assertTrue(launchedDirect)

        val startedIntent = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .nextStartedActivity
        assertNotNull(startedIntent)
        assertEquals(Intent.ACTION_SEND, startedIntent.action)
        assertEquals("text/plain", startedIntent.type)
        assertEquals(targetComponent, startedIntent.component)
        assertEquals("https://example.com", startedIntent.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("Example Title", startedIntent.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    private fun registerShareActivity(
        shadowPm: org.robolectric.shadows.ShadowPackageManager,
        component: ComponentName,
        appLabel: String,
        exported: Boolean
    ) {
        val appInfo = ApplicationInfo().apply {
            packageName = component.packageName
            nonLocalizedLabel = appLabel
        }
        val actInfo = ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
            applicationInfo = appInfo
            this.exported = exported
        }
        val pkgInfo = PackageInfo().apply {
            packageName = component.packageName
            applicationInfo = appInfo
            activities = arrayOf(actInfo)
        }
        shadowPm.installPackage(pkgInfo)
        shadowPm.addOrUpdateActivity(actInfo)
        shadowPm.setApplicationIcon(component.packageName, ColorDrawable(Color.BLUE))
        val probeIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            this.component = component
        }
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            activityInfo = actInfo
        }
        shadowPm.addResolveInfoForIntent(probeIntent, resolveInfo)
    }
}
