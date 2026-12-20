package com.example

import android.Manifest
import com.example.core.webengine.GeckoSessionRuntimeSupport
import com.example.core.webengine.SitePermissionDecision
import com.example.core.webengine.SitePermissionType
import com.example.core.webengine.SitePermissionsStore
import com.example.feature.browser.ui.areAndroidPermissionsSatisfied
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SitePermissionsTest {

    @Test
    fun manifest_declaresRuntimeSitePermissionsAndOptionalHardwareFeatures() {
        val manifestFile = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        assertTrue(manifestFile.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        val permissions = mutableSetOf<String>()
        val permNodes = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            permissions += (permNodes.item(i) as Element).getAttribute("android:name")
        }
        assertTrue(Manifest.permission.CAMERA in permissions)
        assertTrue(Manifest.permission.RECORD_AUDIO in permissions)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in permissions)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in permissions)

        val optionalFeatures = mutableMapOf<String, String>()
        val featureNodes = doc.getElementsByTagName("uses-feature")
        for (i in 0 until featureNodes.length) {
            val el = featureNodes.item(i) as Element
            optionalFeatures[el.getAttribute("android:name")] = el.getAttribute("android:required")
        }
        assertEquals("false", optionalFeatures["android.hardware.camera"])
        assertEquals("false", optionalFeatures["android.hardware.microphone"])
        assertEquals("false", optionalFeatures["android.hardware.location.gps"])
    }

    @Test
    fun store_enforcesDefaultsPerSiteOverridesResetAndIncognitoIsolation() {
        val store = SitePermissionsStore(dataStore = null)
        val site = "https://meet.example.com/room/123"

        // Defaults
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision(site, SitePermissionType.LOCATION, false))
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision(site, SitePermissionType.CAMERA, false))
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision(site, SitePermissionType.MICROPHONE, false))
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision(site, SitePermissionType.NOTIFICATIONS, false))
        assertEquals(SitePermissionDecision.ALLOW, store.resolveDecision(site, SitePermissionType.PROTECTED_MEDIA, false))
        assertEquals(SitePermissionDecision.ALLOW, store.resolveDecision(site, SitePermissionType.AUTOPLAY, false))
        assertEquals(SitePermissionDecision.BLOCK, store.resolveDecision(site, SitePermissionType.PROTECTED_MEDIA, true))
        assertEquals(SitePermissionDecision.BLOCK, store.resolveDecision(site, SitePermissionType.PERSISTENT_STORAGE, true))

        // Per-site override scoped by origin
        store.setSiteDecision(site, SitePermissionType.CAMERA, SitePermissionDecision.ALLOW, isIncognito = false)
        assertEquals(SitePermissionDecision.ALLOW, store.resolveDecision("https://meet.example.com/other", SitePermissionType.CAMERA, false))
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision("https://other.example.com/", SitePermissionType.CAMERA, false))

        // Incognito decision stays strictly in private memory
        store.setSiteDecision("https://private.example.com/", SitePermissionType.LOCATION, SitePermissionDecision.ALLOW, isIncognito = true)
        assertEquals(SitePermissionDecision.ALLOW, store.resolveDecision("https://private.example.com/", SitePermissionType.LOCATION, true))
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision("https://private.example.com/", SitePermissionType.LOCATION, false))
        assertNull(store.state.value.siteOverrides["https://private.example.com"])

        store.clearPrivateSessionOverrides()
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision("https://private.example.com/", SitePermissionType.LOCATION, true))

        // Global default change applies to sites without explicit override
        store.setGlobalDefault(SitePermissionType.AUTOPLAY, SitePermissionDecision.BLOCK)
        assertEquals(SitePermissionDecision.BLOCK, store.resolveDecision(site, SitePermissionType.AUTOPLAY, false))

        // Reset clears site overrides cleanly
        store.resetSitePermissions(site)
        assertEquals(SitePermissionDecision.ASK, store.resolveDecision(site, SitePermissionType.CAMERA, false))
    }

    @Test
    fun store_jsonSerializationRoundTripsAccurately() {
        val defaults = mapOf(
            SitePermissionType.LOCATION to SitePermissionDecision.BLOCK,
            SitePermissionType.AUTOPLAY to SitePermissionDecision.ASK
        )
        val parsedDefaults = SitePermissionsStore.parseDefaultsJson(SitePermissionsStore.encodeDefaultsJson(defaults))
        assertEquals(SitePermissionDecision.BLOCK, parsedDefaults[SitePermissionType.LOCATION])
        assertEquals(SitePermissionDecision.ASK, parsedDefaults[SitePermissionType.AUTOPLAY])
        assertEquals(SitePermissionDecision.ASK, parsedDefaults[SitePermissionType.CAMERA])

        val sites = mapOf(
            "https://maps.example.com" to mapOf(
                SitePermissionType.LOCATION to SitePermissionDecision.ALLOW,
                SitePermissionType.NOTIFICATIONS to SitePermissionDecision.BLOCK
            )
        )
        val parsedSites = SitePermissionsStore.parseSiteOverridesJson(SitePermissionsStore.encodeSiteOverridesJson(sites))
        assertEquals(sites, parsedSites)
    }

    @Test
    fun runtimeSupport_mapsGeckoPermissionsAndHonorsStoreAndShield() {
        val store = SitePermissionsStore(dataStore = null)
        val url = "https://app.example.com/"

        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_PROMPT,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = url,
                permissionsStore = store
            )
        )

        store.setSiteDecision(url, SitePermissionType.LOCATION, SitePermissionDecision.ALLOW)
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = url,
                permissionsStore = store
            )
        )

        store.setSiteDecision(url, SitePermissionType.NOTIFICATIONS, SitePermissionDecision.BLOCK)
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = url,
                permissionsStore = store
            )
        )

        // Tracker storage access still honors Ad & Tracker Shield.
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                isIncognito = false,
                privateMode = false,
                blockTrackers = true,
                uri = url,
                permissionsStore = store
            )
        )
        assertEquals(
            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW,
            GeckoSessionRuntimeSupport.resolveContentPermissionDecision(
                permission = GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                isIncognito = true,
                privateMode = true,
                blockTrackers = true,
                uri = url,
                permissionsStore = store
            )
        )
    }

    @Test
    fun androidPermissionHelper_acceptsCoarseLocationWhenFineDenied() {
        val locPair = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        assertTrue(
            areAndroidPermissionsSatisfied(
                locPair,
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true
                )
            )
        )
        assertFalse(
            areAndroidPermissionsSatisfied(
                locPair,
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to false
                )
            )
        )
        assertTrue(
            areAndroidPermissionsSatisfied(
                locPair + Manifest.permission.CAMERA,
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                    Manifest.permission.CAMERA to true
                )
            )
        )
        assertFalse(
            areAndroidPermissionsSatisfied(
                locPair + Manifest.permission.CAMERA,
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to true,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                    Manifest.permission.CAMERA to false
                )
            )
        )
    }
}
