package com.skul9x.locateshare.bus

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.skul9x.locateshare.CarActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

class OnePlus13ROverlayAndLauncherTest {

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
    }

    @After
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private class FakeKeyValueStore : Bus40KeyValueStore {
        private val data = mutableMapOf<String, Int>()

        override fun getInt(key: String, defaultValue: Int): Int = data[key] ?: defaultValue

        override fun contains(key: String): Boolean = data.containsKey(key)

        override fun putInt(key: String, value: Int) {
            data[key] = value
        }

        override fun putInts(values: Map<String, Int>) {
            data.putAll(values)
        }
    }

    private class FakeOverlayHost(
        var drawOverlays: Boolean = false,
        var overlayRunning: Boolean = false,
        var needsNotif: Boolean = false,
        var hasNotif: Boolean = false
    ) : Bus40OverlayHost {
        var requestNotifCalls = 0
        var openSettingsCalls = 0
        val startedStations = mutableListOf<Int?>()
        val refreshedStations = mutableListOf<Int?>()
        val switchedStations = mutableListOf<Int>()
        val toasts = mutableListOf<Pair<String, Boolean>>()
        val loggedErrors = mutableListOf<String>()

        var throwOnRequestNotif: Exception? = null
        var throwOnOpenSettings: Exception? = null
        var throwOnStart: Exception? = null
        var throwOnRefresh: Exception? = null
        var throwOnSwitch: Exception? = null

        override fun canDrawOverlays(): Boolean = drawOverlays

        override fun isOverlayRunning(): Boolean = overlayRunning

        override fun needsNotificationPermission(): Boolean = needsNotif

        override fun hasNotificationPermission(): Boolean = hasNotif

        override fun requestNotificationPermission() {
            requestNotifCalls++
            throwOnRequestNotif?.let { throw it }
        }

        override fun openOverlayPermissionSettings() {
            openSettingsCalls++
            throwOnOpenSettings?.let { throw it }
        }

        override fun startOverlayService(stationId: Int?) {
            startedStations.add(stationId)
            throwOnStart?.let { throw it }
        }

        override fun refreshOverlayService(stationId: Int?) {
            refreshedStations.add(stationId)
            throwOnRefresh?.let { throw it }
        }

        override fun switchOverlayStation(stationId: Int) {
            switchedStations.add(stationId)
            throwOnSwitch?.let { throw it }
        }

        override fun showToast(message: String, longDuration: Boolean) {
            toasts.add(message to longDuration)
        }

        override fun logError(message: String) {
            loggedErrors.add(message)
        }
    }

    private fun resolveAppFile(appRelativePath: String): File {
        val candidates = listOf(
            "app/$appRelativePath",
            appRelativePath,
            "../app/$appRelativePath"
        )
        for (path in candidates) {
            val file = File(path)
            if (file.exists()) {
                return file
            }
        }
        return File(File(".").canonicalFile, "app/$appRelativePath")
    }

    private fun collectIds(node: Node, out: MutableMap<String, Element>) {
        if (node is Element) {
            val idAttr = node.getAttributeNS("http://schemas.android.com/apk/res/android", "id")
                .ifEmpty { node.getAttribute("android:id") }
            if (idAttr.isNotEmpty()) {
                val cleanId = idAttr.substringAfter("@+id/").substringAfter("@id/")
                out[cleanId] = node
            }
        }
        val children = node.childNodes
        for (i in 0 until children.length) {
            collectIds(children.item(i), out)
        }
    }

    private fun Element.androidAttr(name: String): String {
        return getAttributeNS("http://schemas.android.com/apk/res/android", name)
            .ifEmpty { getAttribute("android:$name") }
    }

    private fun parseDpValue(raw: String): Int? {
        return raw.removeSuffix("dp").toIntOrNull()
    }

    @Test
    fun floatingLayoutXml_stringsAndDrawables_preserveV1AndExposeDualStationAndPillControls() {
        val builder = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder()

        // 1. Validate all new companion drawables and updated card background
        val drawablePaths = listOf(
            "src/main/res/drawable/bg_floating_bus_card.xml" to "shape",
            "src/main/res/drawable/ic_collapse.xml" to "vector",
            "src/main/res/drawable/bg_station_switcher_track.xml" to "shape",
            "src/main/res/drawable/bg_station_chip_active.xml" to "shape",
            "src/main/res/drawable/bg_station_chip_inactive.xml" to "shape",
            "src/main/res/drawable/bg_floating_bus_pill.xml" to "shape",
            "src/main/res/drawable/bg_floating_bus_pill_near.xml" to "shape"
        )
        for ((relPath, expectedTag) in drawablePaths) {
            val file = resolveAppFile(relPath)
            assertTrue("Drawable must exist: ${file.path}", file.exists() && file.isFile)
            val root = builder.parse(file).documentElement
            assertEquals("Unexpected root tag for $relPath", expectedTag, root.tagName)
        }

        // 2. Validate strings.xml entries for station labels & accessibility
        val stringsFile = resolveAppFile("src/main/res/values/strings.xml")
        assertTrue("strings.xml must exist", stringsFile.exists())
        val stringNodes = builder.parse(stringsFile).getElementsByTagName("string")
        val strings = mutableMapOf<String, String>()
        for (i in 0 until stringNodes.length) {
            val el = stringNodes.item(i) as? Element ?: continue
            strings[el.getAttribute("name")] = el.textContent
        }
        assertEquals("BV K", strings["bus_station_bvk_short"])
        assertEquals("Aeon", strings["bus_station_aeon_short"])
        assertTrue(strings["bus_station_bvk_cd"].orEmpty().contains("176"))
        assertTrue(strings["bus_station_aeon_cd"].orEmpty().contains("1816"))
        assertFalse(strings["bus_overlay_collapse"].isNullOrBlank())
        assertFalse(strings["bus_overlay_expand"].isNullOrBlank())

        // 3. Validate view_floating_bus40.xml preserves ALL legacy v1 constraints + adds v2 controls
        val layoutFile = resolveAppFile("src/main/res/layout/view_floating_bus40.xml")
        assertTrue("view_floating_bus40.xml must exist", layoutFile.exists())
        val root = builder.parse(layoutFile).documentElement

        assertEquals("LinearLayout", root.tagName)
        assertEquals("260dp", root.androidAttr("layout_width"))
        assertEquals("wrap_content", root.androidAttr("layout_height"))
        assertEquals("vertical", root.androidAttr("orientation"))
        assertEquals("@drawable/bg_floating_bus_card", root.androidAttr("background"))

        val ids = mutableMapOf<String, Element>()
        collectIds(root, ids)

        val legacyIds = listOf(
            "floatingBusRoot",
            "tvBusTitle",
            "pbBusLoading",
            "btnBusRefresh",
            "btnBusClose",
            "llBusPrimary",
            "tvBusPrimarySummary",
            "tvBusPrimaryMeta",
            "tvBusNext",
            "tvBusStatus",
            "tvBusUpdated"
        )
        for (id in legacyIds) {
            assertTrue("Missing legacy ID @$id", ids.containsKey(id))
        }
        assertEquals("36dp", ids.getValue("btnBusRefresh").androidAttr("layout_width"))
        assertEquals("36dp", ids.getValue("btnBusClose").androidAttr("layout_width"))
        assertEquals("gone", ids.getValue("pbBusLoading").androidAttr("visibility"))
        assertEquals("gone", ids.getValue("tvBusNext").androidAttr("visibility"))
        assertEquals("gone", ids.getValue("tvBusStatus").androidAttr("visibility"))

        // Dual-station switcher controls
        val v2Ids = listOf(
            "llBusExpandedContainer",
            "btnBusCollapse",
            "llBusStationSwitcher",
            "btnStationBvK",
            "btnStationAeon",
            "llBusCompactPill",
            "ivBusPillIcon",
            "tvBusCompactPill"
        )
        for (id in v2Ids) {
            assertTrue("Missing Phase 03 view ID @$id", ids.containsKey(id))
        }

        val btnBvK = ids.getValue("btnStationBvK")
        val btnAeon = ids.getValue("btnStationAeon")
        assertEquals("@string/bus_station_bvk_short", btnBvK.androidAttr("text"))
        assertEquals("@string/bus_station_aeon_short", btnAeon.androidAttr("text"))
        assertTrue(btnBvK.androidAttr("contentDescription").isNotBlank())
        assertTrue(btnAeon.androidAttr("contentDescription").isNotBlank())
        assertEquals("true", btnBvK.androidAttr("clickable"))
        assertEquals("true", btnAeon.androidAttr("clickable"))

        // Collapse / Expand controls and Compact Pill height (44–48dp)
        val btnCollapse = ids.getValue("btnBusCollapse")
        assertTrue(btnCollapse.androidAttr("contentDescription").isNotBlank())

        val compactPill = ids.getValue("llBusCompactPill")
        assertEquals("gone", compactPill.androidAttr("visibility"))
        assertEquals("true", compactPill.androidAttr("clickable"))
        assertTrue(compactPill.androidAttr("contentDescription").isNotBlank())
        val pillHeightDp = parseDpValue(compactPill.androidAttr("layout_height"))
        assertNotNull("Compact pill layout_height must be in dp", pillHeightDp)
        assertTrue("Compact pill height should be 44..48dp, was $pillHeightDp", pillHeightDp!! in 44..48)
    }

    @Test
    fun manifest_retainsPermissionsAndSpecialUseServiceWithDualStationSubtype() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)
        doc.documentElement.normalize()

        val permissionNodes = doc.getElementsByTagName("uses-permission")
        val declaredPermissions = mutableSetOf<String>()
        for (i in 0 until permissionNodes.length) {
            val el = permissionNodes.item(i) as? Element ?: continue
            val name = el.androidAttr("name")
            if (name.isNotEmpty()) declaredPermissions.add(name)
        }

        val requiredPermissions = listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS"
        )
        for (perm in requiredPermissions) {
            assertTrue("Missing permission $perm", declaredPermissions.contains(perm))
        }

        val serviceNodes = doc.getElementsByTagName("service")
        var busService: Element? = null
        for (i in 0 until serviceNodes.length) {
            val el = serviceNodes.item(i) as? Element ?: continue
            if (el.androidAttr("name") == ".bus.Bus40OverlayService") {
                busService = el
                break
            }
        }
        assertNotNull("Missing .bus.Bus40OverlayService declaration", busService)
        assertEquals("false", busService!!.androidAttr("exported"))
        assertEquals("specialUse", busService.androidAttr("foregroundServiceType"))

        val properties = busService.getElementsByTagName("property")
        var subtype: String? = null
        for (i in 0 until properties.length) {
            val prop = properties.item(i) as? Element ?: continue
            if (prop.androidAttr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE") {
                subtype = prop.androidAttr("value")
                break
            }
        }
        assertNotNull("Missing PROPERTY_SPECIAL_USE_FGS_SUBTYPE", subtype)
        assertTrue("Subtype must be non-blank", subtype!!.isNotBlank())
        assertTrue("Subtype must document BV K station 176", subtype.contains("176"))
        assertTrue("Subtype must document Aeon Mall station 1816", subtype.contains("1816"))
    }

    @Test
    fun intentContract_preferencesPersistence_andGestureExclusionRectCap() {
        // 1. Intent constants & pure-JVM station resolution helper
        val actions = listOf(
            Bus40OverlayService.ACTION_START,
            Bus40OverlayService.ACTION_STOP,
            Bus40OverlayService.ACTION_REFRESH,
            Bus40OverlayService.ACTION_SWITCH_STATION
        )
        assertTrue(actions.all { it.isNotBlank() })
        assertEquals(4, actions.toSet().size)
        assertTrue(Bus40OverlayService.EXTRA_STATION_ID.isNotBlank())

        assertEquals(
            BusStation.BV_K,
            Bus40OverlayService.resolveRequestedStation(176, BusStation.AEON_MALL)
        )
        assertEquals(
            BusStation.AEON_MALL,
            Bus40OverlayService.resolveRequestedStation(1816, BusStation.BV_K)
        )
        assertEquals(
            BusStation.BV_K,
            Bus40OverlayService.resolveRequestedStation(null, BusStation.BV_K)
        )
        assertEquals(
            BusStation.BV_K,
            Bus40OverlayService.resolveRequestedStation(Bus40OverlayService.NO_STATION_EXTRA, BusStation.BV_K)
        )
        assertEquals(
            BusStation.DEFAULT,
            Bus40OverlayService.resolveRequestedStation(9999, BusStation.BV_K)
        )

        // 2. Bus40OverlayPreferences station persistence & fallback
        val store = FakeKeyValueStore()
        val prefs = Bus40OverlayPreferences(store)

        assertEquals(BusStation.DEFAULT, prefs.getSelectedStation())
        assertNull(prefs.getSavedPosition(isLandscape = false))
        assertNull(prefs.getSavedPosition(isLandscape = true))

        prefs.saveSelectedStation(BusStation.BV_K)
        assertEquals(BusStation.BV_K, prefs.getSelectedStation())

        // Corrupt/unrecognized persisted ID falls back safely to AEON_MALL (1816)
        store.putInt(Bus40OverlayPreferences.KEY_SELECTED_STATION_ID, 40404)
        assertEquals(BusStation.AEON_MALL, prefs.getSelectedStation())

        prefs.saveSelectedStationId(176)
        assertEquals(BusStation.BV_K, prefs.getSelectedStation())

        // 3. Per-orientation saved positions including (0, 0) and safe-inset clamping
        val density = 450f / 160f // OnePlus 13R ~450 PPI
        val edgeMarginPx = OverlayDragClampHelper.computeEdgeMarginPx(density, 14)

        val portraitW = 1264
        val portraitH = 2780
        val portraitInsets = OverlaySafeInsets(left = 0, top = 132, right = 0, bottom = 72)
        val portraitCardW = 664
        val portraitCardH = 480

        // Unset position falls back to safe top-right default
        assertEquals(
            (portraitW - portraitCardW - edgeMarginPx) to (portraitInsets.top + edgeMarginPx),
            prefs.resolveInitialPosition(
                isLandscape = false,
                viewWidth = portraitCardW,
                viewHeight = portraitCardH,
                screenWidth = portraitW,
                screenHeight = portraitH,
                edgeMarginPx = edgeMarginPx,
                safeInsets = portraitInsets
            )
        )

        // Save (0, 0) in portrait and verify it is honored as saved and clamped to top inset
        prefs.savePosition(isLandscape = false, x = 0, y = 0)
        assertEquals(0 to 0, prefs.getSavedPosition(isLandscape = false))
        assertNull(prefs.getSavedPosition(isLandscape = true))
        assertEquals(
            0 to portraitInsets.top,
            prefs.resolveInitialPosition(
                isLandscape = false,
                viewWidth = portraitCardW,
                viewHeight = portraitCardH,
                screenWidth = portraitW,
                screenHeight = portraitH,
                edgeMarginPx = edgeMarginPx,
                safeInsets = portraitInsets
            )
        )

        // Save out-of-bounds landscape coordinate independently without affecting portrait
        val landscapeW = 2780
        val landscapeH = 1264
        val landscapeInsets = OverlaySafeInsets(left = 132, top = 0, right = 0, bottom = 60)
        val landscapeCardW = 731
        val landscapeCardH = 460
        prefs.savePosition(isLandscape = true, x = 5000, y = 5000)
        assertEquals(0 to 0, prefs.getSavedPosition(isLandscape = false))
        assertEquals(5000 to 5000, prefs.getSavedPosition(isLandscape = true))
        assertEquals(
            (landscapeW - landscapeCardW) to (landscapeH - landscapeInsets.bottom - landscapeCardH),
            prefs.resolveInitialPosition(
                isLandscape = true,
                viewWidth = landscapeCardW,
                viewHeight = landscapeCardH,
                screenWidth = landscapeW,
                screenHeight = landscapeH,
                edgeMarginPx = edgeMarginPx,
                safeInsets = landscapeInsets
            )
        )

        // 4. Gesture exclusion rect strictly capped at <= 200dp
        val pillHeightPx = (46 * density).roundToInt()
        val pillWidthPx = (110 * density).roundToInt()
        val pillRect = OverlayDragClampHelper.computeGestureExclusionRect(
            viewWidth = pillWidthPx,
            viewHeight = pillHeightPx,
            density = density
        )
        assertNotNull(pillRect)
        assertEquals(0, pillRect!!.left)
        assertEquals(0, pillRect.top)
        assertEquals(pillWidthPx, pillRect.width)
        assertEquals(pillHeightPx, pillRect.height)

        val tallCardHeightPx = (260 * density).roundToInt()
        val tallRect = OverlayDragClampHelper.computeGestureExclusionRect(
            viewWidth = portraitCardW,
            viewHeight = tallCardHeightPx,
            density = density
        )
        assertNotNull(tallRect)
        assertEquals(portraitCardW, tallRect!!.width)
        assertTrue(
            "Exclusion height must never exceed 200dp, was ${tallRect.height / density}dp",
            tallRect.height / density <= 200f
        )

        // Attempted caller maxHeightDp > 200 still capped at 200dp
        val forcedCapRect = OverlayDragClampHelper.computeGestureExclusionRect(
            viewWidth = 400,
            viewHeight = 1200,
            density = 2.0f,
            maxHeightDp = 500
        )
        assertNotNull(forcedCapRect)
        assertEquals(400, forcedCapRect!!.height)

        // Zero / negative view dimensions return null safely
        assertNull(OverlayDragClampHelper.computeGestureExclusionRect(0, 100, density))
        assertNull(OverlayDragClampHelper.computeGestureExclusionRect(100, 0, density))
        assertNull(OverlayDragClampHelper.computeGestureExclusionRect(-10, 100, density))

        // Invalid density falls back safely to 1f without exceeding 200px
        val nanRect = OverlayDragClampHelper.computeGestureExclusionRect(300, 500, Float.NaN)
        assertNotNull(nanRect)
        assertEquals(200, nanRect!!.height)
    }

    @Test
    fun bus40OverlayLauncher_handlesPermissionsRunningStateExceptionsAndCarActivityDelegation() {
        // 1. Permission granted starts with requested station & non-blocking notification prompt
        val grantedHost = FakeOverlayHost(
            drawOverlays = true,
            overlayRunning = false,
            needsNotif = true,
            hasNotif = false
        ).apply {
            throwOnRequestNotif = IllegalStateException("Notification prompt unavailable")
        }
        val grantedLauncher = Bus40OverlayLauncher(grantedHost)
        grantedLauncher.launchOrUpdate(requestedStationId = STATION_BV_K)

        assertEquals(1, grantedHost.requestNotifCalls)
        assertEquals(listOf<Int?>(176), grantedHost.startedStations)
        assertEquals(0, grantedHost.openSettingsCalls)
        assertFalse(grantedLauncher.pendingLaunchAfterPermission)
        assertNull(grantedLauncher.pendingStationId)

        // Unknown station ID normalized to default 1816
        grantedLauncher.launchOrUpdate(requestedStationId = 9999)
        assertEquals(listOf<Int?>(176, 1816), grantedHost.startedStations)

        // Null station ID preserved for default/persisted service launch
        grantedLauncher.launchOrUpdate(requestedStationId = null)
        assertEquals(listOf<Int?>(176, 1816, null), grantedHost.startedStations)

        // 2. Permission missing -> sets pending, opens settings, auto-starts on granted return
        val missingHost = FakeOverlayHost(
            drawOverlays = false,
            overlayRunning = false,
            needsNotif = true,
            hasNotif = true
        )
        val missingLauncher = Bus40OverlayLauncher(missingHost)
        missingLauncher.launchOrUpdate(requestedStationId = STATION_BV_K)

        assertTrue(missingLauncher.pendingLaunchAfterPermission)
        assertEquals(STATION_BV_K, missingLauncher.pendingStationId)
        assertEquals(1, missingHost.openSettingsCalls)
        assertTrue(missingHost.startedStations.isEmpty())
        assertTrue(missingHost.toasts.last().second) // long duration educational toast

        // User enables permission in Settings and returns (always re-checks canDrawOverlays)
        missingHost.drawOverlays = true
        missingLauncher.onOverlayPermissionSettingsReturned()

        assertFalse(missingLauncher.pendingLaunchAfterPermission)
        assertNull(missingLauncher.pendingStationId)
        assertEquals(listOf<Int?>(STATION_BV_K), missingHost.startedStations)
        assertEquals(0, missingHost.requestNotifCalls) // already has notification permission

        // 3. Permission denied on return -> clears pending, aborts launch
        missingHost.drawOverlays = false
        missingLauncher.launchOrUpdate(requestedStationId = STATION_AEON_MALL)
        assertTrue(missingLauncher.pendingLaunchAfterPermission)

        missingLauncher.onOverlayPermissionSettingsReturned()
        assertFalse(missingLauncher.pendingLaunchAfterPermission)
        assertNull(missingLauncher.pendingStationId)
        assertEquals(1, missingHost.startedStations.size) // unchanged

        // Stray permission callback when not pending is a no-op
        missingHost.drawOverlays = true
        missingLauncher.onOverlayPermissionSettingsReturned()
        assertEquals(1, missingHost.startedStations.size)

        // 4. Settings launch failure clears pending state and logs error
        val brokenSettingsHost = FakeOverlayHost(drawOverlays = false).apply {
            throwOnOpenSettings = SecurityException("No settings activity")
        }
        val brokenSettingsLauncher = Bus40OverlayLauncher(brokenSettingsHost)
        brokenSettingsLauncher.launchOrUpdate(STATION_BV_K)
        assertFalse(brokenSettingsLauncher.pendingLaunchAfterPermission)
        assertNull(brokenSettingsLauncher.pendingStationId)
        assertEquals(1, brokenSettingsHost.loggedErrors.size)
        assertTrue(brokenSettingsHost.toasts.any { it.first.contains("Không thể mở cài đặt") })

        // 5. Already running overlay dispatches refresh or station-switch cleanly
        val runningHost = FakeOverlayHost(drawOverlays = true, overlayRunning = true)
        val runningLauncher = Bus40OverlayLauncher(runningHost)
        runningLauncher.launchOrUpdate(requestedStationId = null)
        assertEquals(listOf<Int?>(null), runningHost.refreshedStations)
        assertTrue(runningHost.switchedStations.isEmpty())
        assertTrue(runningHost.startedStations.isEmpty())

        runningLauncher.launchOrUpdate(requestedStationId = STATION_BV_K)
        assertEquals(listOf(STATION_BV_K), runningHost.switchedStations)
        assertTrue(runningHost.startedStations.isEmpty())

        // 6. Exceptions during start / refresh / switch are caught gracefully and logged
        val failingHost = FakeOverlayHost(drawOverlays = true, overlayRunning = false).apply {
            throwOnStart = IllegalStateException("ForegroundServiceStartNotAllowedException")
            throwOnRefresh = IllegalStateException("Refresh failed")
            throwOnSwitch = IllegalStateException("Switch failed")
        }
        val failingLauncher = Bus40OverlayLauncher(failingHost)
        failingLauncher.launchOrUpdate(STATION_AEON_MALL)
        assertEquals(1, failingHost.loggedErrors.size)
        assertTrue(failingHost.toasts.any { it.first.contains("Không thể mở cửa sổ nổi") })

        failingHost.overlayRunning = true
        failingLauncher.launchOrUpdate(null)
        failingLauncher.launchOrUpdate(STATION_BV_K)
        assertEquals(3, failingHost.loggedErrors.size)

        // 7. CarActivity delegates pending flag & callbacks through shared bus40OverlayLauncher
        val car = object : CarActivity() {
            var started = 0
            override fun startBus40OverlayService() {
                started++
            }

            override fun requestNotificationPermissionIfNeeded() {}
        }
        car.overlayPermissionChecker = { true }
        car.isBus40OverlayRunning = { false }
        car.pendingBus40LaunchAfterPermission = true
        assertTrue(car.bus40OverlayLauncher.pendingLaunchAfterPermission)
        car.handleOverlayPermissionResult(granted = true)
        assertFalse(car.pendingBus40LaunchAfterPermission)
        assertEquals(1, car.started)
    }
}
