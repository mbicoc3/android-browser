package com.example.core.webengine

import com.example.feature.passwords.model.WebFormType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class OrbitCompanionBridgeTest {

    @Test
    fun `encodeShieldConfig and encodeSessionConfig round-trip expected fields`() {
        val shieldJson = OrbitCompanionBridge.encodeShieldConfig(
            OrbitCompanionBridge.CompanionShieldConfig(
                enabled = true,
                blockDomains = listOf("ads.example.com", "tracker.test"),
                exceptionDomains = listOf("allow.example.com"),
                pathPatterns = listOf("/pixel.gif")
            )
        )
        assertEquals("shield_config", shieldJson.getString("type"))
        assertTrue(shieldJson.getBoolean("enabled"))
        assertEquals(2, shieldJson.getJSONArray("blockDomains").length())
        assertEquals("allow.example.com", shieldJson.getJSONArray("exceptionDomains").getString(0))
        assertEquals("/pixel.gif", shieldJson.getJSONArray("pathPatterns").getString(0))

        val sessionJson = OrbitCompanionBridge.encodeSessionConfig(
            isIncognito = true,
            javaScriptEnabled = true,
            keepMobileSitesInBrowser = false,
            cosmeticCss = ".ad { display: none; }",
            mobileCompatCss = ".nag { display: none; }"
        )
        assertEquals("session_config", sessionJson.getString("type"))
        assertTrue(sessionJson.getBoolean("isIncognito"))
        assertFalse(sessionJson.getBoolean("keepMobileSitesInBrowser"))
        assertEquals(".ad { display: none; }", sessionJson.getString("cosmeticCss"))
    }

    @Test
    fun `parseDirectImageMessage and parseFaviconUrls handle valid and invalid payloads`() {
        val imageJson = JSONObject().apply {
            put("isImage", true)
            put("pageUrl", "https://cdn.example.com/photo.png")
            put("src", "https://cdn.example.com/photo.png")
            put("width", 1280)
            put("height", 720)
            put("mimeType", "image/png")
            put("sizeBytes", 48200L)
        }
        val imageInfo = OrbitCompanionBridge.parseDirectImageMessage(imageJson)
        assertNotNull(imageInfo)
        assertEquals(1280, imageInfo?.width)
        assertEquals(720, imageInfo?.height)
        assertEquals("image/png", imageInfo?.mimeType)
        assertEquals(48200L, imageInfo?.fileSizeBytes)

        assertNull(OrbitCompanionBridge.parseDirectImageMessage(JSONObject().put("isImage", false)))

        val faviconJson = JSONObject().apply {
            put("pageUrl", "https://orbit.dev/")
            put("urls", JSONArray(listOf("https://orbit.dev/apple-touch-icon.png", "", "https://orbit.dev/favicon.ico")))
        }
        val (pageUrl, icons) = OrbitCompanionBridge.parseFaviconUrls(faviconJson)
        assertEquals("https://orbit.dev/", pageUrl)
        assertEquals(listOf("https://orbit.dev/apple-touch-icon.png", "https://orbit.dev/favicon.ico"), icons)
    }

    @Test
    fun `parsePasswordFocus, parsePasswordSubmit, and parseBlobChunk decode cleanly`() {
        val focus = OrbitCompanionBridge.parsePasswordFocus(
            JSONObject().apply {
                put("pageUrl", "https://auth.example.com/login")
                put("formType", "registration")
                put("hasUser", true)
                put("hasPass", true)
            }
        )
        assertEquals(WebFormType.REGISTRATION, focus?.formType)
        assertTrue(focus?.hasUser == true)

        val submit = OrbitCompanionBridge.parsePasswordSubmit(
            JSONObject().apply {
                put("pageUrl", "https://auth.example.com/login")
                put("formType", "password_change")
                put("username", "alice@example.com")
                put("password", "s3cr3t!")
            }
        )
        assertEquals(WebFormType.PASSWORD_CHANGE, submit?.formType)
        assertEquals("alice@example.com", submit?.username)
        assertEquals("s3cr3t!", submit?.password)

        val chunk = OrbitCompanionBridge.parseBlobChunk(
            JSONObject().apply {
                put("transferId", "b_123/../../bad")
                put("fileName", "report.pdf")
                put("mimeType", "application/pdf")
                put("chunkIndex", 0)
                put("base64Chunk", "JVBERi0=")
                put("isLastChunk", true)
            }
        )
        assertEquals("b_123bad", chunk?.transferId)
        assertEquals("report.pdf", chunk?.fileName)
        assertTrue(chunk?.isLastChunk == true)
    }
}
