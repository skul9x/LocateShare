package com.skul9x.locateshare

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.skul9x.locateshare.bus.Bus40KeyValueStore
import com.skul9x.locateshare.bus.Bus40OverlayHost
import com.skul9x.locateshare.bus.Bus40OverlayPreferences
import com.skul9x.locateshare.bus.BusStation
import com.skul9x.locateshare.bus.STATION_AEON_MALL
import com.skul9x.locateshare.bus.STATION_BV_K
import com.skul9x.locateshare.network.ApiService
import com.skul9x.locateshare.network.CurrentLocation
import com.skul9x.locateshare.network.FavoriteLocation
import com.skul9x.locateshare.network.InsertFavorite
import com.skul9x.locateshare.network.UpdateCurrentLocation
import com.skul9x.locateshare.network.UpdateFavorite
import com.skul9x.locateshare.network.UpdateStarred
import com.skul9x.locateshare.util.MapsUrlHelper
import com.skul9x.locateshare.util.UrlValidationResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import retrofit2.Response
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(ExperimentalCoroutinesApi::class)
class MobileMainAndPhoneUiTest {

    @Before
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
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
        var drawOverlays: Boolean = true,
        var overlayRunning: Boolean = false
    ) : Bus40OverlayHost {
        var openSettingsCalls = 0
        val startedStations = mutableListOf<Int?>()
        val refreshedStations = mutableListOf<Int?>()
        val switchedStations = mutableListOf<Int>()
        val toasts = mutableListOf<Pair<String, Boolean>>()
        val loggedErrors = mutableListOf<String>()

        override fun canDrawOverlays(): Boolean = drawOverlays
        override fun isOverlayRunning(): Boolean = overlayRunning
        override fun needsNotificationPermission(): Boolean = false
        override fun hasNotificationPermission(): Boolean = true
        override fun requestNotificationPermission() {}
        override fun openOverlayPermissionSettings() {
            openSettingsCalls++
        }
        override fun startOverlayService(stationId: Int?) {
            startedStations.add(stationId)
        }
        override fun refreshOverlayService(stationId: Int?) {
            refreshedStations.add(stationId)
        }
        override fun switchOverlayStation(stationId: Int) {
            switchedStations.add(stationId)
        }
        override fun showToast(message: String, longDuration: Boolean) {
            toasts.add(message to longDuration)
        }
        override fun logError(message: String) {
            loggedErrors.add(message)
        }
    }

    private class FakeApiService(
        private val onUpdateCurrentLocation: suspend (UpdateCurrentLocation) -> Response<Unit> = {
            Response.success(Unit)
        }
    ) : ApiService {
        val sentLocations = mutableListOf<UpdateCurrentLocation>()

        override suspend fun getCurrentLocation(select: String, id: String): List<CurrentLocation> =
            emptyList()

        override suspend fun updateCurrentLocation(
            id: String,
            body: UpdateCurrentLocation
        ): Response<Unit> {
            sentLocations.add(body)
            return onUpdateCurrentLocation(body)
        }

        override suspend fun getFavorites(select: String, order: String): List<FavoriteLocation> =
            emptyList()

        override suspend fun getStarredFavorite(
            select: String,
            isStarred: String,
            limit: Int
        ): List<FavoriteLocation> = emptyList()

        override suspend fun addFavorite(body: InsertFavorite): Response<Unit> =
            Response.success(Unit)

        override suspend fun updateFavorite(id: String, body: UpdateFavorite): Response<Unit> =
            Response.success(Unit)

        override suspend fun unstarAll(isStarred: String, body: UpdateStarred): Response<Unit> =
            Response.success(Unit)

        override suspend fun deleteFavorite(id: String): Response<Unit> =
            Response.success(Unit)
    }

    private fun resolveAppFile(appRelativePath: String): File {
        val candidates = listOf(
            "app/$appRelativePath",
            appRelativePath,
            "../app/$appRelativePath"
        )
        for (path in candidates) {
            val file = File(path)
            if (file.exists()) return file
        }
        return File(File(".").canonicalFile, "app/$appRelativePath")
    }

    private fun parseXml(file: File): Document {
        assertTrue("XML file must exist: ${file.path}", file.exists())
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(file).apply {
            documentElement.normalize()
        }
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

    private fun Element.appAttr(name: String): String {
        return getAttributeNS("http://schemas.android.com/apk/res-auto", name)
            .ifEmpty { getAttribute("app:$name") }
    }

    private fun parseDp(raw: String): Int? = raw.removeSuffix("dp").toIntOrNull()

    private fun hasTag(doc: Document, tagName: String): Boolean {
        return doc.getElementsByTagName(tagName).length > 0 ||
            doc.getElementsByTagNameNS("*", tagName).length > 0
    }

    @Test
    fun activityMainXml_andThemeTokens_satisfyMaterial3AmoledDarkAndThumbZoneRequirements() {
        // Verify colors.xml defines dark AMOLED surface palette
        val colorsDoc = parseXml(resolveAppFile("src/main/res/values/colors.xml"))
        val colorNodes = colorsDoc.getElementsByTagName("color")
        val colors = mutableMapOf<String, String>()
        for (i in 0 until colorNodes.length) {
            val elem = colorNodes.item(i) as Element
            colors[elem.getAttribute("name")] = elem.textContent.trim()
        }
        assertEquals("#FF090B0E", colors["amoled_background"]?.uppercase())
        assertNotNull(colors["amoled_surface_container"])
        assertNotNull(colors["bus_amber"])
        assertNotNull(colors["brand_primary"])

        // Verify both themes.xml and values-night/themes.xml use Material3 Dark & preserve FloatingDialog
        val themePaths = listOf(
            "src/main/res/values/themes.xml",
            "src/main/res/values-night/themes.xml"
        )
        for (path in themePaths) {
            val doc = parseXml(resolveAppFile(path))
            val styles = doc.getElementsByTagName("style")
            val styleMap = mutableMapOf<String, Element>()
            for (i in 0 until styles.length) {
                val elem = styles.item(i) as Element
                styleMap[elem.getAttribute("name")] = elem
            }
            val baseStyle = styleMap["Base.Theme.LocateShare"]
            assertNotNull("Base.Theme.LocateShare missing in $path", baseStyle)
            assertEquals("Theme.Material3.Dark.NoActionBar", baseStyle!!.getAttribute("parent"))

            val floatingStyle = styleMap["Theme.LocateShare.FloatingDialog"]
            assertNotNull("Theme.LocateShare.FloatingDialog must remain in $path", floatingStyle)
        }

        // Verify activity_main.xml structure & ergonomics
        val mainDoc = parseXml(resolveAppFile("src/main/res/layout/activity_main.xml"))
        val root = mainDoc.documentElement
        assertEquals("androidx.core.widget.NestedScrollView", root.tagName)
        assertEquals("true", root.androidAttr("fillViewport"))
        assertEquals("false", root.androidAttr("clipToPadding"))
        assertEquals("@color/amoled_background", root.androidAttr("background"))

        assertFalse(
            "Legacy RadioGroup should be replaced by MaterialButtonToggleGroup",
            hasTag(mainDoc, "RadioGroup")
        )

        val ids = mutableMapOf<String, Element>()
        collectIds(root, ids)

        // Upper Bus 40 Quick Status Card + dual-station quick-select chips
        assertNotNull(ids["cardBus40Status"])
        assertNotNull(ids["viewBus40StatusDot"])
        assertNotNull(ids["tvBus40StatusBadge"])
        assertNotNull(ids["tvBus40SelectedStation"])

        val chipGroup = ids["chipGroupBus40Station"]
        assertNotNull(chipGroup)
        assertEquals("true", chipGroup!!.appAttr("singleSelection"))
        assertEquals("true", chipGroup.appAttr("selectionRequired"))

        val chipBvK = ids["chipStationBvK"]
        val chipAeon = ids["chipStationAeon"]
        assertNotNull(chipBvK)
        assertNotNull(chipAeon)
        assertTrue((parseDp(chipBvK!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertTrue((parseDp(chipAeon!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertTrue(chipBvK.androidAttr("contentDescription").isNotBlank())
        assertTrue(chipAeon.androidAttr("contentDescription").isNotBlank())

        // Lower thumb-zone primary action buttons >= 52dp
        for (primaryId in listOf("btnLaunchBus40", "btnPhoneMode", "btnCarMode")) {
            val button = ids[primaryId]
            assertNotNull("Missing primary action button: $primaryId", button)
            val minHeight = parseDp(button!!.androidAttr("minHeight")) ?: 0
            assertTrue("$primaryId minHeight must be >= 52dp, was $minHeight", minHeight >= 52)
            assertTrue(
                "$primaryId must have contentDescription",
                button.androidAttr("contentDescription").isNotBlank()
            )
        }

        // MaterialButtonToggleGroup auto-launch selector
        val toggleGroup = ids["toggleDefaultMode"]
        assertNotNull(toggleGroup)
        assertEquals("com.google.android.material.button.MaterialButtonToggleGroup", toggleGroup!!.tagName)
        assertEquals("true", toggleGroup.appAttr("singleSelection"))
        assertEquals("true", toggleGroup.appAttr("selectionRequired"))

        for (segId in listOf("btnModeNone", "btnModePhone", "btnModeCar")) {
            val seg = ids[segId]
            assertNotNull("Missing segmented option: $segId", seg)
            assertTrue((parseDp(seg!!.androidAttr("minHeight")) ?: 0) >= 48)
            assertTrue(seg.androidAttr("contentDescription").isNotBlank())
        }

        // Utility shortcuts >= 48dp
        for (utilId in listOf("btnOpenSettings", "btnViewLogs")) {
            val util = ids[utilId]
            assertNotNull("Missing utility shortcut: $utilId", util)
            assertTrue((parseDp(util!!.androidAttr("minHeight")) ?: 0) >= 48)
            assertTrue(util.androidAttr("contentDescription").isNotBlank())
        }
    }

    @Test
    fun activityPhoneXml_satisfiesDarkAmoledThemeAndDualFlowWorkspaceRequirements() {
        val phoneFile = resolveAppFile("src/main/res/layout/activity_phone.xml")
        val rawXml = phoneFile.readText()
        assertFalse(
            "activity_phone.xml must completely eliminate legacy #F5F5F5 light background",
            rawXml.contains("#F5F5F5", ignoreCase = true)
        )

        val phoneDoc = parseXml(phoneFile)
        val root = phoneDoc.documentElement
        assertEquals("androidx.core.widget.NestedScrollView", root.tagName)
        assertEquals("true", root.androidAttr("fillViewport"))
        assertEquals("false", root.androidAttr("clipToPadding"))
        assertEquals("@color/amoled_background", root.androidAttr("background"))

        val ids = mutableMapOf<String, Element>()
        collectIds(root, ids)

        // Status & progress feedback
        assertNotNull(ids["cardSendStatus"])
        assertNotNull(ids["progressBar"])
        assertNotNull(ids["statusText"])
        assertNotNull(ids["tvStatusDetail"])

        // Navigation & Settings shortcuts
        val btnBack = ids["btnBack"]
        val btnSettings = ids["btnOpenSettingsPhone"]
        assertNotNull(btnBack)
        assertNotNull(btnSettings)
        assertTrue((parseDp(btnBack!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertTrue((parseDp(btnSettings!!.androidAttr("layout_height")) ?: 0) >= 48)
        assertTrue((parseDp(btnSettings.androidAttr("layout_width")) ?: 0) >= 48)
        assertTrue(btnBack.androidAttr("contentDescription").isNotBlank())
        assertTrue(btnSettings.androidAttr("contentDescription").isNotBlank())

        // Material TextInputLayout URL input + paste affordances
        val tilMapsUrl = ids["tilMapsUrl"]
        val etMapsUrl = ids["etMapsUrl"]
        val btnPaste = ids["btnPasteClipboard"]
        assertNotNull(tilMapsUrl)
        assertEquals("com.google.android.material.textfield.TextInputLayout", tilMapsUrl!!.tagName)
        assertEquals("@drawable/ic_content_paste", tilMapsUrl.appAttr("endIconDrawable"))
        assertNotNull(etMapsUrl)
        assertTrue((parseDp(etMapsUrl!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertNotNull(btnPaste)
        assertTrue((parseDp(btnPaste!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertTrue(btnPaste.androidAttr("contentDescription").isNotBlank())

        // Optional place name field
        val tilPlaceName = ids["tilPlaceName"]
        val etPlaceName = ids["etPlaceName"]
        assertNotNull(tilPlaceName)
        assertEquals("com.google.android.material.textfield.TextInputLayout", tilPlaceName!!.tagName)
        assertNotNull(etPlaceName)
        assertTrue((parseDp(etPlaceName!!.androidAttr("minHeight")) ?: 0) >= 48)

        // Primary actions: Send to Car & Floating Bus 40
        val btnSend = ids["btnSendToCar"]
        val btnBus40 = ids["btnBus40Phone"]
        assertNotNull(btnSend)
        assertNotNull(btnBus40)
        assertTrue((parseDp(btnSend!!.androidAttr("minHeight")) ?: 0) >= 52)
        assertTrue((parseDp(btnBus40!!.androidAttr("minHeight")) ?: 0) >= 48)
        assertTrue(btnSend.androidAttr("contentDescription").isNotBlank())
        assertTrue(btnBus40.androidAttr("contentDescription").isNotBlank())
    }

    @Test
    fun mobileActivities_sourceWiring_enablesEdgeToEdgeAndWindowInsetsAndContracts() {
        val mainSource = resolveAppFile("src/main/java/com/skul9x/locateshare/MainActivity.kt").readText()
        val phoneSource = resolveAppFile("src/main/java/com/skul9x/locateshare/PhoneActivity.kt").readText()

        for ((name, source) in listOf("MainActivity.kt" to mainSource, "PhoneActivity.kt" to phoneSource)) {
            assertTrue("$name must call enableEdgeToEdge()", source.contains("enableEdgeToEdge("))
            assertTrue("$name must configure SystemBarStyle.dark", source.contains("SystemBarStyle.dark("))
            assertTrue(
                "$name must register ViewCompat.setOnApplyWindowInsetsListener",
                source.contains("ViewCompat.setOnApplyWindowInsetsListener")
            )
            assertTrue(
                "$name must consume systemBars() insets",
                source.contains("WindowInsetsCompat.Type.systemBars()")
            )
            assertTrue(
                "$name must consume displayCutout() insets",
                source.contains("WindowInsetsCompat.Type.displayCutout()")
            )
            assertTrue(
                "$name must consume ime() insets",
                source.contains("WindowInsetsCompat.Type.ime()")
            )
        }

        // Preserve LocateSharePrefs contract & log viewer in MainActivity
        assertTrue(mainSource.contains("\"LocateSharePrefs\""))
        assertTrue(mainSource.contains("\"default_mode\""))
        assertTrue(mainSource.contains("\"none\""))
        assertTrue(mainSource.contains("\"phone\""))
        assertTrue(mainSource.contains("\"car\""))
        assertTrue(mainSource.contains("AppLogger.getLogs()"))

        // Preserve ACTION_SEND contract, LocationParser & duplicate-submit guard in PhoneActivity
        assertTrue(phoneSource.contains("Intent.ACTION_SEND"))
        assertTrue(phoneSource.contains("\"text/plain\""))
        assertTrue(phoneSource.contains("LocationParser"))
        assertTrue(phoneSource.contains("isSubmitting"))
    }

    @Test
    fun mapsUrlHelper_extractsAndValidatesGoogleMapsAndRejectsInvalidInputs() {
        // Valid full & short URLs
        val fullUrl = "https://www.google.com/maps/place/Aeon+Mall+Long+Bi%C3%AAn/data=!4m2"
        assertTrue(MapsUrlHelper.isValidHttpUrl(fullUrl))
        assertTrue(MapsUrlHelper.isGoogleMapsUrl(fullUrl))
        assertEquals("Aeon Mall Long Biên", (MapsUrlHelper.parseAndValidate(fullUrl) as UrlValidationResult.Valid).suggestedName)

        val shortUrl = "https://maps.app.goo.gl/AbCdEf123"
        assertTrue(MapsUrlHelper.isValidHttpUrl(shortUrl))
        assertTrue(MapsUrlHelper.isGoogleMapsUrl(shortUrl))
        assertTrue(MapsUrlHelper.needsRedirectResolution(shortUrl, ""))
        assertFalse(MapsUrlHelper.needsRedirectResolution(shortUrl, "BV K Hà Nội"))

        assertTrue(MapsUrlHelper.isGoogleMapsUrl("https://goo.gl/maps/xyz789"))
        assertFalse(MapsUrlHelper.isGoogleMapsUrl("https://example.com/maps"))
        assertTrue(MapsUrlHelper.isValidHttpUrl("http://example.com/place"))

        // Multi-line ACTION_SEND share (named place + generic dropped pin)
        val namedShare = """
            Cộng Cà Phê
            101 Hoàng Sa, Quận 1
            https://maps.app.goo.gl/abc123.
        """.trimIndent()
        val namedResult = MapsUrlHelper.parseAndValidate(namedShare) as UrlValidationResult.Valid
        assertEquals("https://maps.app.goo.gl/abc123", namedResult.url)
        assertEquals("Cộng Cà Phê", namedResult.suggestedName)

        val manualOverride = MapsUrlHelper.parseAndValidate(namedShare, manualName = "Quán quen") as UrlValidationResult.Valid
        assertEquals("Quán quen", manualOverride.suggestedName)

        val pinnedShare = """
            Đã ghim
            Gần Hải Châu, Đà Nẵng
            (https://maps.app.goo.gl/pin999)
        """.trimIndent()
        // Note: leading paren won't match regex start, trailing paren is trimmed safely
        val pinnedWithSpace = """
            Đã ghim
            Gần Hải Châu, Đà Nẵng
            https://maps.app.goo.gl/pin999),
        """.trimIndent()
        val pinnedResult = MapsUrlHelper.parseAndValidate(pinnedWithSpace) as UrlValidationResult.Valid
        assertEquals("https://maps.app.goo.gl/pin999", pinnedResult.url)
        assertEquals("Đã ghim (Gần Hải Châu, Đà Nẵng)", pinnedResult.suggestedName)
        assertNotNull(MapsUrlHelper.extractFirstUrl(pinnedShare))

        // Clipboard normalization
        val clipParsed = MapsUrlHelper.normalizeClipboardText(namedShare)
        assertNotNull(clipParsed)
        assertEquals("https://maps.app.goo.gl/abc123", clipParsed!!.url)
        assertEquals("Cộng Cà Phê", clipParsed.suggestedName)
        assertNull(MapsUrlHelper.normalizeClipboardText("just some random note"))

        // Rejected invalid inputs
        val invalidInputs = listOf(
            null,
            "",
            "   \n\t  ",
            "Bệnh viện K cơ sở Tân Triều",
            "ftp://maps.google.com/place/test",
            "javascript:alert(1)",
            "https://",
            "https://invalid",
            "https://.example.com"
        )
        for (input in invalidInputs) {
            assertTrue(
                "Expected Invalid for input: <$input>",
                MapsUrlHelper.parseAndValidate(input) is UrlValidationResult.Invalid
            )
        }
        assertFalse(MapsUrlHelper.isValidHttpUrl("https://.example.com"))
        assertFalse(MapsUrlHelper.isValidHttpUrl("https://example.com."))
        assertFalse(MapsUrlHelper.isValidHttpUrl("https://maps.app.goo.gl/a b"))
    }

    @Test
    fun mainAndPhoneActivities_delegateBus40LaunchAndGuardManualSubmission() = runTest {
        // 1. MainActivity auto-launch preference mapping
        assertEquals(MainActivity.AutoLaunchMode.NONE, MainActivity.resolveAutoLaunchMode(null))
        assertEquals(MainActivity.AutoLaunchMode.NONE, MainActivity.resolveAutoLaunchMode("none"))
        assertEquals(MainActivity.AutoLaunchMode.NONE, MainActivity.resolveAutoLaunchMode("unknown"))
        assertEquals(MainActivity.AutoLaunchMode.PHONE, MainActivity.resolveAutoLaunchMode("phone"))
        assertEquals(MainActivity.AutoLaunchMode.CAR, MainActivity.resolveAutoLaunchMode("car"))

        // 2. MainActivity Bus 40 station selection & shared launcher delegation
        val mainHost = FakeOverlayHost(drawOverlays = true, overlayRunning = false)
        val mainPrefs = Bus40OverlayPreferences(FakeKeyValueStore())
        val mainActivity = MainActivity().apply {
            bus40OverlayHostOverride = mainHost
            bus40PreferencesOverride = mainPrefs
            isOverlayRunningProvider = { mainHost.overlayRunning }
            activeOverlayStationProvider = { BusStation.BV_K }
        }

        // Selecting BV K while stopped persists 176 without starting service
        mainActivity.onBus40StationSelected(BusStation.BV_K)
        assertEquals(BusStation.BV_K, mainPrefs.getSelectedStation())
        assertTrue(mainHost.startedStations.isEmpty())
        assertTrue(mainHost.switchedStations.isEmpty())

        // Launch button starts overlay on selected BV K (176)
        mainActivity.onBus40LaunchClicked()
        assertEquals(listOf<Int?>(STATION_BV_K), mainHost.startedStations)

        // Running overlay + clicking launch on same active station refreshes overlay
        mainHost.overlayRunning = true
        mainActivity.onBus40LaunchClicked()
        assertEquals(listOf<Int?>(null), mainHost.refreshedStations)

        // Selecting Aeon while running delegates station switch to shared launcher
        mainActivity.onBus40StationSelected(BusStation.AEON_MALL)
        assertEquals(listOf(STATION_AEON_MALL), mainHost.switchedStations)
        assertEquals(BusStation.AEON_MALL, mainPrefs.getSelectedStation())

        // Missing permission opens settings & resumes pending station launch upon grant
        val permHost = FakeOverlayHost(drawOverlays = false, overlayRunning = false)
        val permMain = MainActivity().apply {
            bus40OverlayHostOverride = permHost
            bus40PreferencesOverride = Bus40OverlayPreferences(FakeKeyValueStore())
            selectedBusStation = BusStation.BV_K
            isOverlayRunningProvider = { permHost.overlayRunning }
        }
        permMain.onBus40LaunchClicked()
        assertEquals(1, permHost.openSettingsCalls)
        assertTrue(permHost.startedStations.isEmpty())
        permMain.handleOverlayPermissionResult(true)
        assertEquals(listOf<Int?>(STATION_BV_K), permHost.startedStations)

        // 3. PhoneActivity Bus 40 launch seam
        val phoneHost = FakeOverlayHost(drawOverlays = true, overlayRunning = false)
        val phonePrefs = Bus40OverlayPreferences(FakeKeyValueStore()).apply {
            saveSelectedStation(BusStation.BV_K)
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val testScope = TestScope(dispatcher)
        val deferred = CompletableDeferred<Response<Unit>>()
        val fakeApi = FakeApiService(onUpdateCurrentLocation = { deferred.await() })

        val phoneActivity = PhoneActivity().apply {
            bus40OverlayHostOverride = phoneHost
            bus40PreferencesOverride = phonePrefs
            isOverlayRunningProvider = { phoneHost.overlayRunning }
            api = fakeApi
            redirectResolver = { "Aeon Mall Long Biên" }
            coroutineScopeOverride = testScope
        }

        phoneActivity.onBus40ButtonClicked()
        assertEquals(listOf<Int?>(STATION_BV_K), phoneHost.startedStations)
        phoneHost.overlayRunning = true
        phoneActivity.onBus40ButtonClicked()
        assertEquals(listOf<Int?>(null), phoneHost.refreshedStations)

        // 4. PhoneActivity manual validation rejects blank & invalid text with 0 API calls
        assertFalse(phoneActivity.submitManualInput("", ""))
        assertEquals(MapsUrlHelper.ERROR_BLANK_URL, phoneActivity.lastValidationError)
        assertFalse(phoneActivity.submitManualInput("khong phai url", ""))
        assertEquals(MapsUrlHelper.ERROR_INVALID_URL, phoneActivity.lastValidationError)
        assertTrue(fakeApi.sentLocations.isEmpty())

        // 5. PhoneActivity duplicate-submit guard blocks concurrent submit while first is in-flight
        val firstStarted = phoneActivity.submitManualInput("https://maps.app.goo.gl/test123", "")
        assertTrue(firstStarted)
        assertTrue(phoneActivity.isSubmitting.get())

        val duplicateStarted = phoneActivity.submitManualInput("https://maps.app.goo.gl/other456", "")
        assertFalse(duplicateStarted)

        testScope.runCurrent()
        assertEquals(1, fakeApi.sentLocations.size)
        assertEquals("https://maps.app.goo.gl/test123", fakeApi.sentLocations[0].url)
        assertEquals("Aeon Mall Long Biên", fakeApi.sentLocations[0].name)

        // Complete first request and verify guard releases cleanly for a subsequent submit
        deferred.complete(Response.success(Unit))
        testScope.runCurrent()
        assertFalse(phoneActivity.isSubmitting.get())
        assertEquals(true, phoneActivity.lastSubmissionSucceeded)

        val secondDeferredApi = FakeApiService()
        phoneActivity.api = secondDeferredApi
        assertTrue(phoneActivity.submitManualInput("https://maps.app.goo.gl/second789", "Nhà"))
        testScope.runCurrent()
        assertEquals(1, secondDeferredApi.sentLocations.size)
        assertEquals("Nhà", secondDeferredApi.sentLocations[0].name)
        assertFalse(phoneActivity.isSubmitting.get())
    }
}
