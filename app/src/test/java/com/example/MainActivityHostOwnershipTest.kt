package com.example

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainActivityHostOwnershipTest {

    @Test
    fun manifestConfiguresMainActivityAsSingleTask() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() }
        assertTrue("AndroidManifest.xml not found", manifestFile != null)

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile!!)
        val activities = doc.getElementsByTagName("activity")
        var launchMode: String? = null
        for (i in 0 until activities.length) {
            val el = activities.item(i) as org.w3c.dom.Element
            if (el.getAttribute("android:name") == ".MainActivity") {
                launchMode = el.getAttribute("android:launchMode")
                break
            }
        }
        assertEquals("singleTask", launchMode)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, MainActivity::class.java),
            0
        )
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }

    @Test
    fun hostRegistry_preventsStaleInstanceFromReleasingNewOwner() {
        val firstToken = MainActivityHostRegistry.claim()
        val secondToken = MainActivityHostRegistry.claim()

        // Stale first instance teardown must NOT release ownership held by second instance
        assertFalse(MainActivityHostRegistry.release(firstToken))
        // Zero token is always ignored
        assertFalse(MainActivityHostRegistry.release(0))
        // Active owner releases cleanly once
        assertTrue(MainActivityHostRegistry.release(secondToken))
        assertFalse(MainActivityHostRegistry.release(secondToken))
    }

    @Test
    fun orbitApplication_launchBackgroundTask_completesAndIsolatesFailures() {
        val app = ApplicationProvider.getApplicationContext<OrbitApplication>()
        val completed = CountDownLatch(1)

        app.launchBackgroundTask("failing_test_task") {
            throw IllegalStateException("Expected isolated test error")
        }
        app.launchBackgroundTask("healthy_test_task") {
            delay(10L)
            completed.countDown()
        }

        assertTrue("Expected supervised background task to complete", completed.await(3, TimeUnit.SECONDS))
    }
}
