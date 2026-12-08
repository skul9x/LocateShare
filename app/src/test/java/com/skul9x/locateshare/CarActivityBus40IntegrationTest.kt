package com.skul9x.locateshare

import android.content.ComponentName
import android.content.Intent
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.skul9x.locateshare.util.INetworkConnectivityObserver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class CarActivityBus40IntegrationTest {

    private class NoOpNetworkObserver : INetworkConnectivityObserver {
        override fun startListening(onInternetRestored: () -> Unit) {}
        override fun stopListening() {}
        override fun isListening(): Boolean = false
    }

    class TestableCarActivity : CarActivity() {
        var startOverlayCalls = 0
        var refreshOverlayCalls = 0
        var settingsLaunchCalls = 0
        var stopOverlayCalls = 0
        var notificationPromptCalls = 0
        var shouldThrowOnStartOverlay = false

        override fun startBus40OverlayService() {
            if (shouldThrowOnStartOverlay) {
                super.startBus40OverlayService()
                return
            }
            startOverlayCalls++
        }

        override fun refreshRunningBus40Overlay() {
            refreshOverlayCalls++
        }

        override fun launchOverlayPermissionSettings() {
            settingsLaunchCalls++
        }

        override fun requestNotificationPermissionIfNeeded() {
            notificationPromptCalls++
        }

        override fun startService(service: Intent?): ComponentName? {
            if (shouldThrowOnStartOverlay) {
                throw IllegalStateException("ForegroundServiceStartNotAllowedException simulated")
            }
            return null
        }

        override fun startForegroundService(service: Intent?): ComponentName? {
            if (shouldThrowOnStartOverlay) {
                throw IllegalStateException("ForegroundServiceStartNotAllowedException simulated")
            }
            return null
        }

        override fun stopService(name: Intent?): Boolean {
            stopOverlayCalls++
            return true
        }
    }

    private lateinit var testActivity: TestableCarActivity

    @Before
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) {
                runnable.run()
            }

            override fun postToMainThread(runnable: Runnable) {
                runnable.run()
            }

            override fun isMainThread(): Boolean = true
        })

        testActivity = TestableCarActivity().apply {
            networkObserver = NoOpNetworkObserver()
        }
    }

    @After
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private fun resolveLayoutFile(relativePath: String): File {
        val direct = File(relativePath)
        val appPrefixed = File("app/$relativePath")
        return if (direct.exists()) direct else appPrefixed
    }

    @Test
    fun carLayoutXml_containsBus40ButtonAndPreservesWifiAndRootAttributes() {
        val targetFile = resolveLayoutFile("src/main/res/layout/activity_car.xml")
        assertTrue("Layout file activity_car.xml should exist at ${targetFile.path}", targetFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(targetFile)
        doc.documentElement.normalize()

        val rootElement = doc.documentElement
        assertEquals("@+id/rootCarLayout", rootElement.getAttribute("android:id"))
        assertEquals("true", rootElement.getAttribute("android:fitsSystemWindows"))

        val textViews = doc.getElementsByTagName("TextView")
        var tvTitleElement: Element? = null
        for (i in 0 until textViews.length) {
            val element = textViews.item(i) as? Element ?: continue
            if (element.getAttribute("android:id") == "@+id/tvTitle") {
                tvTitleElement = element
                break
            }
        }
        assertNotNull("tvTitle must exist in activity_car.xml", tvTitleElement)
        assertEquals(
            "tvTitle end constraint must point to @id/btnBus40",
            "@id/btnBus40",
            tvTitleElement!!.getAttribute("app:layout_constraintEnd_toStartOf")
        )

        val imageButtons = doc.getElementsByTagName("ImageButton")
        var bus40Button: Element? = null
        var wifiButton: Element? = null
        for (i in 0 until imageButtons.length) {
            val element = imageButtons.item(i) as? Element ?: continue
            when (element.getAttribute("android:id")) {
                "@+id/btnBus40" -> bus40Button = element
                "@+id/btnWifiSettings" -> wifiButton = element
            }
        }

        assertNotNull("btnBus40 ImageButton must be present in activity_car.xml", bus40Button)
        assertEquals("@drawable/ic_bus", bus40Button!!.getAttribute("android:src"))
        assertEquals("@id/btnWifiSettings", bus40Button.getAttribute("app:layout_constraintEnd_toStartOf"))

        assertNotNull("btnWifiSettings ImageButton must remain present", wifiButton)
        assertEquals("@drawable/ic_wifi", wifiButton!!.getAttribute("android:src"))
    }

    @Test
    fun onBus40ButtonClicked_permissionGranted_startsOverlayService() {
        testActivity.overlayPermissionChecker = { true }
        testActivity.isBus40OverlayRunning = { false }

        testActivity.onBus40ButtonClicked()

        assertEquals(1, testActivity.startOverlayCalls)
        assertEquals(0, testActivity.settingsLaunchCalls)
        assertEquals(0, testActivity.refreshOverlayCalls)
        assertFalse(testActivity.pendingBus40LaunchAfterPermission)
    }

    @Test
    fun onBus40ButtonClicked_permissionMissing_opensSettingsAndAutoStartsOnReturn() {
        testActivity.overlayPermissionChecker = { false }
        testActivity.isBus40OverlayRunning = { false }

        testActivity.onBus40ButtonClicked()

        assertEquals(1, testActivity.settingsLaunchCalls)
        assertEquals(0, testActivity.startOverlayCalls)
        assertTrue(testActivity.pendingBus40LaunchAfterPermission)

        testActivity.handleOverlayPermissionResult(granted = true)

        assertEquals(1, testActivity.startOverlayCalls)
        assertFalse(testActivity.pendingBus40LaunchAfterPermission)
    }

    @Test
    fun onBus40ButtonClicked_permissionDeniedOnReturn_doesNotStartOverlay() {
        testActivity.overlayPermissionChecker = { false }
        testActivity.isBus40OverlayRunning = { false }

        testActivity.onBus40ButtonClicked()
        assertTrue(testActivity.pendingBus40LaunchAfterPermission)

        testActivity.handleOverlayPermissionResult(granted = false)

        assertEquals(0, testActivity.startOverlayCalls)
        assertFalse(testActivity.pendingBus40LaunchAfterPermission)
    }

    @Test
    fun onBus40ButtonClicked_overlayAlreadyRunning_sendsRefreshOnly() {
        testActivity.isBus40OverlayRunning = { true }
        testActivity.overlayPermissionChecker = { true }

        testActivity.onBus40ButtonClicked()

        assertEquals(1, testActivity.refreshOverlayCalls)
        assertEquals(0, testActivity.startOverlayCalls)
        assertEquals(0, testActivity.settingsLaunchCalls)
    }

    @Test
    fun startBus40OverlayService_exceptionHandledGracefullyAndSurvivesCarDestroy() {
        testActivity.shouldThrowOnStartOverlay = true
        testActivity.overlayPermissionChecker = { true }
        testActivity.isBus40OverlayRunning = { false }

        // Must catch IllegalStateException (simulating Android 15 ForegroundServiceStartNotAllowedException)
        testActivity.onBus40ButtonClicked()

        // Closing CarActivity must never stop Bus40OverlayService
        testActivity.handleDestroy()
        assertEquals(0, testActivity.stopOverlayCalls)
    }
}
