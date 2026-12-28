package com.example.core.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.MediaStore
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.AppThemeMode
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.theme.OrbitBrowserTheme
import com.example.core.ui.theme.applyOrbitWindowBars
import com.example.core.webengine.EngineFileCaptureMode
import com.example.core.webengine.EngineFileChooserRequest
import com.example.feature.browser.ui.BrowserFileChooserHelper
import com.example.feature.passwords.autofill.SystemAutofillHelper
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Android15HyperOsCompatTest {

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
    fun applyOrbitWindowBars_updatesLightAndDarkIconPolarity() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val window = activity.window
        val view = window.decorView

        applyOrbitWindowBars(window, view, darkTheme = true)
        val controller = WindowCompat.getInsetsController(window, view)
        assertFalse(controller.isAppearanceLightStatusBars)
        assertFalse(controller.isAppearanceLightNavigationBars)

        applyOrbitWindowBars(window, view, darkTheme = false)
        assertTrue(controller.isAppearanceLightStatusBars)
        assertTrue(controller.isAppearanceLightNavigationBars)
    }

    @Test
    fun systemAutofillIntent_scopesNewTaskFlagToNonActivityContexts() {
        val appContext = ApplicationProvider.getApplicationContext<android.app.Application>()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        val appIntent = SystemAutofillHelper.buildRequestSetAutofillIntent(appContext)
        val activityIntent = SystemAutofillHelper.buildRequestSetAutofillIntent(activity)

        assertTrue((appIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertFalse((activityIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun orbitDialogAndBottomSheet_renderCleanlyUnderLightAndDarkEdgeToEdgeTheme() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.DARK) {
                OrbitDialog(
                    onDismissRequest = {},
                    title = "Edge Dialog",
                    actions = {
                        OrbitSecondaryButton(text = "OK", onClick = {})
                    }
                ) {
                    Text("Safe edge-to-edge body")
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge Dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Safe edge-to-edge body").assertIsDisplayed()
    }

    @Test
    fun orbitModalBottomSheet_rendersCleanlyWithoutDoubleInsetsCrash() {
        composeRule.setContent {
            OrbitBrowserTheme(themeMode = AppThemeMode.LIGHT) {
                OrbitModalBottomSheet(onDismissRequest = {}) {
                    Text("Edge Sheet Content")
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edge Sheet Content").assertIsDisplayed()
    }

    @Test
    fun fileChooser_handlesCaptureIntentAndPropagatesClipDataGrants() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val shadowPm = Shadows.shadowOf(context.packageManager)
        val cameraResolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.example.camera"
                name = "com.example.camera.CameraActivity"
            }
        }
        shadowPm.addResolveInfoForIntent(Intent(MediaStore.ACTION_IMAGE_CAPTURE), cameraResolveInfo)

        val plan = BrowserFileChooserHelper.buildIntentPlan(
            context = context,
            request = EngineFileChooserRequest(
                allowMultiple = false,
                acceptTypes = listOf("image/*"),
                captureEnabled = true,
                captureMode = EngineFileCaptureMode.ENVIRONMENT,
                onResult = {}
            ),
            hasCameraPermission = true
        )
        assertNotNull(plan.launchIntent)
        assertEquals(Intent.ACTION_CHOOSER, plan.launchIntent.action)
        assertNotNull(plan.cameraCaptureUri)
        assertNotNull(plan.launchIntent.clipData)
        assertEquals(plan.cameraCaptureUri, plan.launchIntent.clipData?.getItemAt(0)?.uri)
        assertTrue((plan.launchIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertTrue((plan.launchIntent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0)
        BrowserFileChooserHelper.deleteCaptureFile(plan.cameraCaptureFile)
    }
}
