package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(ExperimentalCoroutinesApi::class)
class BusOverlayEngineAndLayoutTest {

    private class FakeTimBusClient(
        private val responses: ArrayDeque<Result<List<BusVehicle>>>
    ) : ITimBusClient {
        var callCount: Int = 0
            private set
        var lastStationId: Int? = null
            private set
        var lastRouteFilter: String? = null
            private set

        override suspend fun fetchStationVehicles(
            stationId: Int,
            routeFilter: String
        ): Result<List<BusVehicle>> {
            callCount++
            lastStationId = stationId
            lastRouteFilter = routeFilter
            return if (responses.isNotEmpty()) {
                responses.removeFirst()
            } else {
                Result.success(emptyList())
            }
        }
    }

    private fun sampleVehicle(
        plate: String = "29E-957.62",
        distanceMeters: Double = 2800.0,
        etaSeconds: Long? = 420L
    ): BusVehicle = BusVehicle(
        plate = plate,
        route = "40",
        distanceMeters = distanceMeters,
        etaSeconds = etaSeconds,
        speedKmh = 25.0,
        fleetCode = "40 (Aeon Mall Long Biên)",
        direction = 1
    )

    private fun findResFile(subPath: String): File {
        val candidates = listOf(
            "app/src/main/res/$subPath",
            "src/main/res/$subPath",
            "../app/src/main/res/$subPath"
        )
        for (path in candidates) {
            val file = File(path)
            if (file.exists()) {
                return file
            }
        }
        return File(File(".").canonicalFile, "app/src/main/res/$subPath")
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

    @Test
    fun controller_startPolling_fetchesImmediatelyAndEvery20Seconds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val v1 = sampleVehicle(plate = "29E-957.62", distanceMeters = 2800.0, etaSeconds = 420L)
        val v2 = sampleVehicle(plate = "29E-112.23", distanceMeters = 5400.0, etaSeconds = 840L)
        val v3 = sampleVehicle(plate = "29E-333.44", distanceMeters = 1500.0, etaSeconds = 210L)

        val client = FakeTimBusClient(
            ArrayDeque(
                listOf(
                    Result.success(listOf(v1, v2)),
                    Result.success(listOf(v3)),
                    Result.success(listOf(v1))
                )
            )
        )

        var tick = 0
        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            localTimeProvider = { 10 to 15 },
            timeLabelProvider = { "10:15:0${tick++}" }
        )

        assertEquals(BusUiState.Loading, controller.uiState.value)

        controller.startPolling()
        // Idempotent second call while active must not schedule duplicate loop
        controller.startPolling()
        runCurrent()

        assertEquals(1, client.callCount)
        assertEquals(STATION_AEON_MALL, client.lastStationId)
        assertEquals(ROUTE_40, client.lastRouteFilter)
        val state1 = controller.uiState.value as BusUiState.Success
        assertEquals(v1, state1.primary)
        assertEquals(v2, state1.next)
        assertEquals(2, state1.totalCount)
        assertEquals("10:15:00", state1.updatedAtFormatted)

        // Before 20s, no extra fetch
        advanceTimeBy(19_999L)
        runCurrent()
        assertEquals(1, client.callCount)

        // At t = 20_000ms, second fetch runs
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, client.callCount)
        val state2 = controller.uiState.value as BusUiState.Success
        assertEquals(v3, state2.primary)
        assertNull(state2.next)
        assertEquals(1, state2.totalCount)

        // At t = 40_000ms, third fetch runs
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(3, client.callCount)
        val state3 = controller.uiState.value as BusUiState.Success
        assertEquals(v1, state3.primary)

        controller.stop()
    }

    @Test
    fun controller_refreshNow_triggersImmediateFetchAndResets20sTimer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val v1 = sampleVehicle(plate = "29E-111.11")
        val v2 = sampleVehicle(plate = "29E-222.22")
        val v3 = sampleVehicle(plate = "29E-333.33")

        val client = FakeTimBusClient(
            ArrayDeque(
                listOf(
                    Result.success(listOf(v1)),
                    Result.success(listOf(v2)),
                    Result.success(listOf(v3))
                )
            )
        )

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            localTimeProvider = { 12 to 0 },
            timeLabelProvider = { "12:00:00" }
        )

        controller.startPolling()
        runCurrent()
        assertEquals(1, client.callCount)

        // Advance 10s, then manually refresh
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, client.callCount)

        controller.refreshNow()
        runCurrent()
        assertEquals(2, client.callCount)
        assertEquals(v2, (controller.uiState.value as BusUiState.Success).primary)

        // At t = 20_000ms (10s after manual refresh), no duplicate fetch should happen
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(2, client.callCount)

        // At t = 30_000ms (20s after manual refresh), next automatic poll fires
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(3, client.callCount)
        assertEquals(v3, (controller.uiState.value as BusUiState.Success).primary)

        controller.stop()
    }

    @Test
    fun controller_stop_cancelsPollingAndPreventsFurtherCalls() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val client = FakeTimBusClient(
            ArrayDeque(
                listOf(
                    Result.success(listOf(sampleVehicle())),
                    Result.success(listOf(sampleVehicle(plate = "29E-999.99")))
                )
            )
        )

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            localTimeProvider = { 14 to 30 },
            timeLabelProvider = { "14:30:00" }
        )

        controller.startPolling()
        runCurrent()
        assertEquals(1, client.callCount)

        controller.stop()
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, client.callCount)

        // Can cleanly restart after stop()
        controller.startPolling()
        runCurrent()
        assertEquals(2, client.callCount)

        controller.stop()
    }

    @Test
    fun controller_errorThenRecovery_emitsErrorAndRecoversOnNextTick() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val recovered = sampleVehicle(plate = "29E-555.66", distanceMeters = 900.0, etaSeconds = 95L)

        val client = FakeTimBusClient(
            ArrayDeque(
                listOf(
                    Result.failure(IOException("Network unreachable")),
                    Result.success(listOf(recovered))
                )
            )
        )

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            localTimeProvider = { 16 to 0 },
            timeLabelProvider = { "16:00:00" }
        )

        controller.startPolling()
        runCurrent()

        assertEquals(1, client.callCount)
        val errorState = controller.uiState.value as BusUiState.Error
        assertEquals(BusOverlayController.CONNECTION_ERROR_MESSAGE, errorState.message)
        assertEquals("16:00:00", errorState.updatedAtFormatted)

        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(2, client.callCount)
        val successState = controller.uiState.value as BusUiState.Success
        assertEquals(recovered, successState.primary)

        controller.stop()
    }

    @Test
    fun controller_emptyListAndOffServiceHours_emitExpectedStates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var currentTime = 18 to 0
        val client = FakeTimBusClient(
            ArrayDeque(listOf(Result.success(emptyList())))
        )

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            localTimeProvider = { currentTime },
            timeLabelProvider = { "22:00:00" }
        )

        controller.startPolling()
        runCurrent()
        assertEquals(1, client.callCount)
        assertEquals(BusUiState.Empty("22:00:00"), controller.uiState.value)

        // Switch to 22:00 (off-service hours 21:30–05:00) and verify zero client calls
        currentTime = 22 to 0
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(1, client.callCount)
        assertEquals(BusUiState.OffServiceHours("22:00:00"), controller.uiState.value)

        controller.stop()

        // Verify CancellationException is never swallowed if thrown by client
        val cancellingClient = object : ITimBusClient {
            override suspend fun fetchStationVehicles(
                stationId: Int,
                routeFilter: String
            ): Result<List<BusVehicle>> {
                throw CancellationException("Cancelled externally")
            }
        }
        val cancelController = BusOverlayController(
            scope = scope,
            client = cancellingClient,
            ioDispatcher = dispatcher,
            localTimeProvider = { 10 to 0 },
            timeLabelProvider = { "10:00:00" }
        )
        cancelController.startPolling()
        runCurrent()
        assertEquals(BusUiState.Loading, cancelController.uiState.value)
        cancelController.stop()
    }

    @Test
    fun dragClampHelper_tapVsDragAndBoundaryClamping() {
        val helper = OverlayDragClampHelper(touchSlopPx = 12)
        val viewW = 260
        val viewH = 140
        val screenW = 1080
        val screenH = 2400

        // 1. Small movement within touchSlop stays a tap
        helper.onDown(windowX = 500, windowY = 200, rawTouchX = 600f, rawTouchY = 250f)
        val tapMove = helper.onMove(
            rawTouchX = 610f,
            rawTouchY = 258f,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertFalse(tapMove.isDragging)
        assertTrue(helper.onUp())

        // 2. Movement beyond touchSlop transitions to drag and stays clamped
        helper.onDown(windowX = 100, windowY = 100, rawTouchX = 200f, rawTouchY = 200f)
        val dragMove = helper.onMove(
            rawTouchX = 220f,
            rawTouchY = 205f,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertTrue(dragMove.isDragging)
        assertEquals(120, dragMove.x)
        assertEquals(105, dragMove.y)

        // 3. Dragging past top-left (-50, -30) clamps to (0, 0)
        val negativeClamp = helper.onMove(
            rawTouchX = 50f,
            rawTouchY = 70f,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertEquals(0, negativeClamp.x)
        assertEquals(0, negativeClamp.y)

        // 4. Dragging past bottom-right clamps to (screenW - viewW, screenH - viewH)
        val maxClamp = helper.onMove(
            rawTouchX = 2000f,
            rawTouchY = 3000f,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = screenW,
            screenHeight = screenH
        )
        assertEquals(screenW - viewW, maxClamp.x)
        assertEquals(screenH - viewH, maxClamp.y)
        assertFalse(helper.onUp())

        // 5. Orientation rotation re-clamping: portrait (1080x2400) -> landscape (2400x1080) and back
        val landscapeClamped = OverlayDragClampHelper.clampPosition(
            x = 820,
            y = 2260,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = 2400,
            screenHeight = 1080
        )
        assertEquals(820, landscapeClamped.first)
        assertEquals(1080 - viewH, landscapeClamped.second)

        val portraitReclamped = OverlayDragClampHelper.clampPosition(
            x = 2140,
            y = 500,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertEquals(1080 - viewW, portraitReclamped.first)
        assertEquals(500, portraitReclamped.second)

        // 6. Default initial top-right position and oversized overlay safety
        assertEquals(
            1080 - 260 - 16 to 16,
            OverlayDragClampHelper.defaultInitialPosition(
                screenWidth = 1080,
                overlayWidthPx = 260,
                marginPx = 16
            )
        )
        assertEquals(
            0 to 16,
            OverlayDragClampHelper.defaultInitialPosition(
                screenWidth = 200,
                overlayWidthPx = 260,
                marginPx = 16
            )
        )
    }

    @Test
    fun floatingLayoutXml_andDrawables_containRequiredViewsAndAttributes() {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val builder = factory.newDocumentBuilder()

        // Verify all 4 drawables exist and parse cleanly
        val bgFile = findResFile("drawable/bg_floating_bus_card.xml")
        val busIconFile = findResFile("drawable/ic_bus.xml")
        val refreshIconFile = findResFile("drawable/ic_refresh.xml")
        val closeIconFile = findResFile("drawable/ic_close.xml")

        for (file in listOf(bgFile, busIconFile, refreshIconFile, closeIconFile)) {
            assertTrue("Drawable must exist: ${file.path}", file.exists() && file.isFile)
            val doc = builder.parse(file)
            assertNotNull(doc.documentElement)
        }

        val bgRoot = builder.parse(bgFile).documentElement
        assertEquals("shape", bgRoot.tagName)
        assertEquals("rectangle", bgRoot.androidAttr("shape"))

        for (iconFile in listOf(busIconFile, refreshIconFile, closeIconFile)) {
            val iconRoot = builder.parse(iconFile).documentElement
            assertEquals("vector", iconRoot.tagName)
        }

        // Verify view_floating_bus40.xml structure and required view IDs
        val layoutFile = findResFile("layout/view_floating_bus40.xml")
        assertTrue("Layout must exist: ${layoutFile.path}", layoutFile.exists() && layoutFile.isFile)
        val layoutDoc = builder.parse(layoutFile)
        val root = layoutDoc.documentElement

        assertEquals("LinearLayout", root.tagName)
        assertEquals("260dp", root.androidAttr("layout_width"))
        assertEquals("wrap_content", root.androidAttr("layout_height"))
        assertEquals("vertical", root.androidAttr("orientation"))
        assertEquals("@drawable/bg_floating_bus_card", root.androidAttr("background"))

        val ids = mutableMapOf<String, Element>()
        collectIds(root, ids)

        val requiredIds = listOf(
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
        for (id in requiredIds) {
            assertTrue("Missing required view ID @$id in view_floating_bus40.xml", ids.containsKey(id))
        }

        assertEquals("36dp", ids.getValue("btnBusRefresh").androidAttr("layout_width"))
        assertEquals("36dp", ids.getValue("btnBusClose").androidAttr("layout_width"))
        assertEquals("gone", ids.getValue("pbBusLoading").androidAttr("visibility"))
        assertEquals("gone", ids.getValue("tvBusNext").androidAttr("visibility"))
        assertEquals("gone", ids.getValue("tvBusStatus").androidAttr("visibility"))
    }
}
