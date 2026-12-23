package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
class Bus40DualStationAndGeometryTest {

    private fun sampleVehicle(
        plate: String = "29E-957.62",
        distanceMeters: Double = 650.0,
        etaSeconds: Long? = 180L,
        speedKmh: Double = 25.0,
        route: String = ROUTE_40
    ): BusVehicle = BusVehicle(
        plate = plate,
        route = route,
        distanceMeters = distanceMeters,
        etaSeconds = etaSeconds,
        speedKmh = speedKmh,
        fleetCode = route,
        direction = 1
    )

    @Test
    fun stationCatalog_lookupAndFallback_andBackwardCompatibleConstants() {
        assertEquals(1816, STATION_AEON_MALL)
        assertEquals(176, STATION_BV_K)
        assertEquals("40", ROUTE_40)

        assertEquals(2, BusStation.entries.size)
        assertEquals(BusStation.AEON_MALL, BusStation.DEFAULT)

        val bvk = BusStation.fromId(176)
        assertEquals(BusStation.BV_K, bvk)
        assertEquals(176, bvk.stationId)
        assertEquals("BV K Hà Nội", bvk.displayName)
        assertEquals("BV K", bvk.shortLabel)
        assertEquals("Bus 40 • BV K Hà Nội", bvk.overlayTitle)
        assertEquals("Bus 40 • BV K Hà Nội (176)", bvk.notificationTitle)

        val aeon = BusStation.fromId(1816)
        assertEquals(BusStation.AEON_MALL, aeon)
        assertEquals(1816, aeon.stationId)
        assertEquals("Aeon Mall Long Biên", aeon.displayName)
        assertEquals("Aeon", aeon.shortLabel)
        assertEquals("Bus 40 • Aeon Mall", aeon.overlayTitle)
        assertEquals("Bus 40 • Aeon Mall (1816)", aeon.notificationTitle)

        // Safe fallback to default station (1816) for unknown/invalid IDs
        assertEquals(BusStation.AEON_MALL, BusStation.fromId(null))
        assertEquals(BusStation.AEON_MALL, BusStation.fromId(0))
        assertEquals(BusStation.AEON_MALL, BusStation.fromId(-1))
        assertEquals(BusStation.AEON_MALL, BusStation.fromId(9999))

        // Backward-compatible BusUiState.Loading semantics
        assertEquals(BusStation.AEON_MALL, BusUiState.Loading.station)
        assertEquals(1816, BusUiState.Loading.stationId)
        assertEquals(BusUiState.Loading, BusUiState.Loading(BusStation.AEON_MALL))
        assertEquals(BusUiState.Loading, BusUiState.Loading(1816))
        assertEquals(BusUiState.Loading, BusUiState.Loading(9999))
        assertEquals(BusStation.BV_K, BusUiState.Loading(BusStation.BV_K).station)
        assertEquals(176, BusUiState.Loading(176).stationId)
        assertNotEquals(BusUiState.Loading, BusUiState.Loading(BusStation.BV_K))
        assertEquals(BusUiState.Loading(BusStation.BV_K), BusUiState.Loading(176))
        assertEquals(BusUiState.Loading(BusStation.BV_K).hashCode(), BusUiState.Loading(176).hashCode())
    }

    @Test
    fun controller_switchStation_cancelsPreviousRequestTagsStateAndResetsPollInterval() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)

        val requestStations = mutableListOf<Int>()
        val cancelledFlags = mutableListOf<Boolean>()
        val deferreds = mutableListOf<CompletableDeferred<Result<List<BusVehicle>>>>()

        val aeonBus = sampleVehicle(plate = "29E-181.60", distanceMeters = 1200.0, etaSeconds = 240L)
        val bvkBus1 = sampleVehicle(plate = "29E-176.01", distanceMeters = 450.0, etaSeconds = 60L)
        val bvkBus2 = sampleVehicle(plate = "29E-176.02", distanceMeters = 900.0, etaSeconds = 120L)

        val client = object : ITimBusClient {
            override suspend fun fetchStationVehicles(
                stationId: Int,
                routeFilter: String
            ): Result<List<BusVehicle>> {
                val index = requestStations.size
                requestStations.add(stationId)
                cancelledFlags.add(false)
                val deferred = CompletableDeferred<Result<List<BusVehicle>>>()
                deferreds.add(deferred)
                return try {
                    deferred.await()
                } catch (e: CancellationException) {
                    cancelledFlags[index] = true
                    throw e
                }
            }
        }

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            stationId = STATION_AEON_MALL,
            localTimeProvider = { 10 to 0 },
            timeLabelProvider = { "10:00:00" }
        )

        assertEquals(BusStation.AEON_MALL, controller.currentStation.value)
        assertEquals(BusUiState.Loading, controller.uiState.value)

        controller.startPolling()
        runCurrent()
        assertEquals(listOf(1816), requestStations)

        // Advance 12s while Aeon request #0 is still pending, then switch to BV K (176)
        advanceTimeBy(12_000L)
        controller.switchStation(BusStation.BV_K)

        assertEquals(BusStation.BV_K, controller.currentStation.value)
        assertEquals(BusStation.BV_K, controller.activeStation)
        assertEquals(176, controller.activeStationId)
        assertEquals(BusUiState.Loading(BusStation.BV_K), controller.uiState.value)

        runCurrent()
        assertTrue("Previous Aeon request must be cancelled on station switch", cancelledFlags[0])
        assertEquals(listOf(1816, 176), requestStations)

        // Even if the cancelled deferred is later completed, BV K loading stays unaffected
        deferreds[0].complete(Result.success(listOf(aeonBus)))
        runCurrent()
        assertEquals(BusUiState.Loading(BusStation.BV_K), controller.uiState.value)

        // Complete BV K request #1
        deferreds[1].complete(Result.success(listOf(bvkBus1)))
        runCurrent()
        val stateBvk = controller.uiState.value as BusUiState.Success
        assertEquals(BusStation.BV_K, stateBvk.station)
        assertEquals(176, stateBvk.stationId)
        assertEquals(bvkBus1, stateBvk.primary)

        // Poll interval must be reset from the switch moment (no poll after 8s, poll at 20s)
        advanceTimeBy(8_000L)
        runCurrent()
        assertEquals(2, requestStations.size)

        advanceTimeBy(11_999L)
        runCurrent()
        assertEquals(2, requestStations.size)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(1816, 176, 176), requestStations)
        deferreds[2].complete(Result.success(listOf(bvkBus2)))
        runCurrent()
        assertEquals(bvkBus2, (controller.uiState.value as BusUiState.Success).primary)

        // Unknown station ID falls back safely to 1816
        controller.switchStation(99999)
        assertEquals(BusStation.AEON_MALL, controller.currentStation.value)
        assertEquals(BusUiState.Loading, controller.uiState.value)
        runCurrent()
        assertEquals(listOf(1816, 176, 176, 1816), requestStations)

        controller.stop()
    }

    @Test
    fun controller_rapidSwitchingAndNonCooperativeLateResult_neverEmitsStaleStationData() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)

        val requestStations = mutableListOf<Int>()
        val deferreds = mutableListOf<CompletableDeferred<Result<List<BusVehicle>>>>()
        val cancelledFlags = mutableListOf<Boolean>()

        val bvkStaleBus = sampleVehicle(plate = "29E-176.99", distanceMeters = 300.0)
        val aeonFreshBus = sampleVehicle(plate = "29E-181.66", distanceMeters = 800.0)

        val rapidClient = object : ITimBusClient {
            override suspend fun fetchStationVehicles(
                stationId: Int,
                routeFilter: String
            ): Result<List<BusVehicle>> {
                val idx = requestStations.size
                requestStations.add(stationId)
                cancelledFlags.add(false)
                val deferred = CompletableDeferred<Result<List<BusVehicle>>>()
                deferreds.add(deferred)
                return try {
                    deferred.await()
                } catch (e: CancellationException) {
                    cancelledFlags[idx] = true
                    throw e
                }
            }
        }

        val controller = BusOverlayController(
            scope = scope,
            client = rapidClient,
            ioDispatcher = dispatcher,
            stationId = STATION_AEON_MALL,
            localTimeProvider = { 14 to 0 },
            timeLabelProvider = { "14:00:00" }
        )

        // Rapid switching: 1816 -> 176 -> 1816
        controller.startPolling()
        runCurrent()
        controller.switchStation(BusStation.BV_K)
        runCurrent()
        controller.switchStation(BusStation.AEON_MALL)
        runCurrent()

        assertEquals(listOf(1816, 176, 1816), requestStations)
        assertTrue(cancelledFlags[0])
        assertTrue(cancelledFlags[1])
        assertFalse(cancelledFlags[2])

        // Late completion of stale requests must never overwrite state
        deferreds[1].complete(Result.success(listOf(bvkStaleBus)))
        deferreds[0].complete(Result.success(listOf(aeonFreshBus.copy(plate = "29E-OLD.00"))))
        runCurrent()
        assertEquals(BusUiState.Loading(BusStation.AEON_MALL), controller.uiState.value)

        // Only the active generation result is emitted
        deferreds[2].complete(Result.success(listOf(aeonFreshBus)))
        runCurrent()
        val finalState = controller.uiState.value as BusUiState.Success
        assertEquals(BusStation.AEON_MALL, finalState.station)
        assertEquals(aeonFreshBus, finalState.primary)
        controller.stop()

        // Non-cooperative client that swallows CancellationException internally and returns stale data
        val nonCoopStaleDeferred = CompletableDeferred<Result<List<BusVehicle>>>()
        val nonCoopFreshDeferred = CompletableDeferred<Result<List<BusVehicle>>>()
        var nonCoopCall = 0
        val nonCoopClient = object : ITimBusClient {
            override suspend fun fetchStationVehicles(
                stationId: Int,
                routeFilter: String
            ): Result<List<BusVehicle>> {
                val callIdx = nonCoopCall++
                return kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (callIdx == 0) nonCoopStaleDeferred.await() else nonCoopFreshDeferred.await()
                }
            }
        }
        val nonCoopController = BusOverlayController(
            scope = scope,
            client = nonCoopClient,
            ioDispatcher = dispatcher,
            stationId = STATION_AEON_MALL,
            localTimeProvider = { 15 to 0 },
            timeLabelProvider = { "15:00:00" }
        )
        nonCoopController.startPolling()
        runCurrent()
        nonCoopController.switchStation(BusStation.BV_K)
        runCurrent()

        nonCoopFreshDeferred.complete(Result.success(listOf(sampleVehicle(plate = "29E-176.55"))))
        runCurrent()
        // Stale non-cancellable response arrives AFTER active switch succeeded
        nonCoopStaleDeferred.complete(Result.success(listOf(aeonFreshBus)))
        runCurrent()

        val afterLate = nonCoopController.uiState.value as BusUiState.Success
        assertEquals(BusStation.BV_K, afterLate.station)
        assertEquals("29E-176.55", afterLate.primary.plate)
        nonCoopController.stop()
    }

    @Test
    fun controller_tagsEmptyOffServiceErrorWithActiveStation_andPropagatesCancellationResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var hourMinute = 11 to 0
        var nextResult: Result<List<BusVehicle>> = Result.success(emptyList())

        val client = object : ITimBusClient {
            override suspend fun fetchStationVehicles(
                stationId: Int,
                routeFilter: String
            ): Result<List<BusVehicle>> = nextResult
        }

        val controller = BusOverlayController(
            scope = scope,
            client = client,
            ioDispatcher = dispatcher,
            stationId = STATION_BV_K,
            localTimeProvider = { hourMinute },
            timeLabelProvider = { "11:00:00" }
        )

        // Empty tagged with BV_K
        controller.startPolling()
        runCurrent()
        val emptyState = controller.uiState.value as BusUiState.Empty
        assertEquals(BusStation.BV_K, emptyState.station)
        assertEquals(176, emptyState.stationId)

        // Error tagged with BV_K
        nextResult = Result.failure(IOException("Timeout"))
        controller.refreshNow()
        runCurrent()
        val errorState = controller.uiState.value as BusUiState.Error
        assertEquals(BusStation.BV_K, errorState.station)
        assertEquals(176, errorState.stationId)

        // OffServiceHours tagged with BV_K
        hourMinute = 22 to 0
        controller.refreshNow()
        runCurrent()
        val offState = controller.uiState.value as BusUiState.OffServiceHours
        assertEquals(BusStation.BV_K, offState.station)
        assertEquals(176, offState.stationId)

        // CancellationException inside Result.failure must never emit Error state
        hourMinute = 12 to 0
        controller.switchStation(BusStation.AEON_MALL)
        nextResult = Result.failure(CancellationException("Cancelled"))
        runCurrent()
        assertEquals(BusUiState.Loading(BusStation.AEON_MALL), controller.uiState.value)

        controller.stop()
    }

    @Test
    fun toPresentation_dualStationCopyAndCompactPill_allFiveStateVariants() {
        val nearBus = sampleVehicle(plate = "29E-111.11", distanceMeters = 420.0, etaSeconds = 20L)
        val midBus = sampleVehicle(plate = "29E-222.22", distanceMeters = 1000.0, etaSeconds = 180L)
        val nextBus = sampleVehicle(plate = "29E-333.33", distanceMeters = 2800.0, etaSeconds = 420L)

        // 1. Loading (default 1816 preserves exact v1 string; 176 uses dynamic label with no "1816")
        val loading1816 = Bus40OverlayService.toPresentation(BusUiState.Loading)
        assertEquals(BusStation.AEON_MALL, loading1816.station)
        assertEquals("Bus 40 • Aeon Mall", loading1816.titleText)
        assertEquals("Bus 40 • Aeon Mall (1816)", loading1816.notificationTitle)
        assertEquals("Đang tải dữ liệu Bus 40...", loading1816.statusText)
        assertEquals("40 • ...", loading1816.compactPillText)

        val loading176 = Bus40OverlayService.toPresentation(BusUiState.Loading(BusStation.BV_K))
        assertEquals(BusStation.BV_K, loading176.station)
        assertEquals("Bus 40 • BV K Hà Nội", loading176.titleText)
        assertEquals("Bus 40 • BV K Hà Nội (176)", loading176.notificationTitle)
        assertTrue(loading176.statusText.contains("BV K"))
        assertFalse(loading176.statusText.contains("1816"))
        assertFalse(loading176.titleText.contains("1816"))
        assertEquals("40 • ...", loading176.compactPillText)

        // 2. Success near (< 1000m, < 30s -> <1p, amber) on station 176
        val successNear176 = Bus40OverlayService.toPresentation(
            BusUiState.Success(
                primary = nearBus,
                next = nextBus,
                totalCount = 2,
                updatedAtFormatted = "08:30:00",
                station = BusStation.BV_K
            )
        )
        assertEquals(BusStation.BV_K, successNear176.station)
        assertEquals("Bus 40 • BV K Hà Nội", successNear176.titleText)
        assertEquals("Bus 40 • BV K Hà Nội (176)", successNear176.notificationTitle)
        assertTrue(successNear176.isPrimaryNear)
        assertEquals(Bus40OverlayService.COLOR_AMBER, successNear176.primarySummaryColor)
        assertEquals("40 • <1p", successNear176.compactPillText)
        assertEquals("420 m  •  < 1 phút", successNear176.primarySummary)
        assertFalse(successNear176.titleText.contains("1816"))

        // 3. Success far (>= 1000m -> ~3p, white) on station 1816
        val successFar1816 = Bus40OverlayService.toPresentation(
            BusUiState.Success(
                primary = midBus,
                next = null,
                totalCount = 1,
                updatedAtFormatted = "08:30:20",
                station = BusStation.AEON_MALL
            )
        )
        assertEquals(BusStation.AEON_MALL, successFar1816.station)
        assertFalse(successFar1816.isPrimaryNear)
        assertEquals(Bus40OverlayService.COLOR_WHITE, successFar1816.primarySummaryColor)
        assertEquals("40 • ~3p", successFar1816.compactPillText)

        // 4. Empty (default 1816 preserves exact v1 string; 176 uses 176 with no "1816")
        val empty1816 = Bus40OverlayService.toPresentation(BusUiState.Empty("14:21:00"))
        assertEquals("Hiện chưa có xe tuyến 40 đang tới trạm 1816", empty1816.statusText)
        assertEquals("40 • Trống", empty1816.compactPillText)

        val empty176 = Bus40OverlayService.toPresentation(BusUiState.Empty("14:21:00", BusStation.BV_K))
        assertEquals("Hiện chưa có xe tuyến 40 đang tới trạm 176", empty176.statusText)
        assertFalse(empty176.statusText.contains("1816"))
        assertEquals("40 • Trống", empty176.compactPillText)

        // 5. OffServiceHours
        val off176 = Bus40OverlayService.toPresentation(BusUiState.OffServiceHours("22:00:00", BusStation.BV_K))
        assertEquals(BusStation.BV_K, off176.station)
        assertEquals("Ngoài giờ hoạt động (21:30 - 05:00)", off176.statusText)
        assertEquals("40 • Nghỉ", off176.compactPillText)
        assertFalse(off176.titleText.contains("1816"))

        // 6. Error
        val err176 = Bus40OverlayService.toPresentation(
            BusUiState.Error(BusOverlayController.CONNECTION_ERROR_MESSAGE, "14:22:00", BusStation.BV_K)
        )
        assertEquals(BusStation.BV_K, err176.station)
        assertEquals(BusOverlayController.CONNECTION_ERROR_MESSAGE, err176.statusText)
        assertEquals("40 • Lỗi", err176.compactPillText)
        assertFalse(err176.titleText.contains("1816"))
    }

    @Test
    fun safeInsetGeometry_onePlus13RPortraitLandscapeDragReclampAndDegenerateBounds() {
        // OnePlus 13R portrait: 1264 x 2780, punch-hole/status bar top=132, gesture bar bottom=72
        val portraitW = 1264
        val portraitH = 2780
        val portraitInsets = OverlaySafeInsets(left = 0, top = 132, right = 0, bottom = 72)
        val viewW = 664
        val viewH = 380
        val marginPx = 40

        // Clamping beyond top-left and bottom-right stays strictly inside safe bounds
        assertEquals(
            0 to 132,
            OverlayDragClampHelper.clampPosition(-100, 0, viewW, viewH, portraitW, portraitH, portraitInsets)
        )
        assertEquals(
            (portraitW - viewW) to (portraitH - portraitInsets.bottom - viewH),
            OverlayDragClampHelper.clampPosition(2000, 3000, viewW, viewH, portraitW, portraitH, portraitInsets)
        )

        // Default initial position clears top punch-hole/status bar and right edge margin
        assertEquals(
            (portraitW - viewW - marginPx) to (portraitInsets.top + marginPx),
            OverlayDragClampHelper.defaultInitialPosition(
                screenWidth = portraitW,
                overlayWidthPx = viewW,
                marginPx = marginPx,
                safeInsets = portraitInsets,
                screenHeight = portraitH,
                overlayHeightPx = viewH
            )
        )

        // Dragging honors asymmetric safe insets
        val helper = OverlayDragClampHelper(touchSlopPx = 12)
        helper.onDown(windowX = 100, windowY = 200, rawTouchX = 200f, rawTouchY = 300f)
        val draggedUp = helper.onMove(
            rawTouchX = 200f,
            rawTouchY = 0f,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = portraitW,
            screenHeight = portraitH,
            safeInsets = portraitInsets
        )
        assertTrue(draggedUp.isDragging)
        assertEquals(portraitInsets.top, draggedUp.y)

        // OnePlus 13R landscape: 2780 x 1264, camera cutout on left=132, gesture bar bottom=60
        val landscapeW = 2780
        val landscapeH = 1264
        val landscapeLeftCutout = OverlaySafeInsets(left = 132, top = 0, right = 0, bottom = 60)

        val rotatedToLandscape = OverlayDragClampHelper.clampPosition(
            x = 0,
            y = 2328,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = landscapeW,
            screenHeight = landscapeH,
            safeInsets = landscapeLeftCutout
        )
        assertEquals(132 to (landscapeH - 60 - viewH), rotatedToLandscape)

        // Flip to right-side cutout: left=0, right=132
        val landscapeRightCutout = OverlaySafeInsets(left = 0, top = 0, right = 132, bottom = 60)
        val rotatedRightCutout = OverlayDragClampHelper.clampPosition(
            x = 2500,
            y = 500,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = landscapeW,
            screenHeight = landscapeH,
            safeInsets = landscapeRightCutout
        )
        assertEquals((landscapeW - 132 - viewW) to 500, rotatedRightCutout)

        // Degenerate bounds: insets exceed screen/view bounds, negative inputs never crash or invert
        val hugeInsets = OverlaySafeInsets(left = 800, top = 1200, right = 800, bottom = 1200)
        val degenerate = OverlayDragClampHelper.clampPosition(
            x = 50,
            y = 50,
            viewWidth = 400,
            viewHeight = 300,
            screenWidth = 600,
            screenHeight = 500,
            safeInsets = hugeInsets
        )
        assertTrue(degenerate.first in 0..200)
        assertTrue(degenerate.second in 0..200)

        val negativeInputs = OverlayDragClampHelper.clampPosition(
            x = -10,
            y = -20,
            viewWidth = -50,
            viewHeight = -50,
            screenWidth = -100,
            screenHeight = -100,
            safeInsets = OverlaySafeInsets(-10, -20, -30, -40)
        )
        assertEquals(0 to 0, negativeInputs)
    }

    @Test
    fun edgeSnapAndResponsiveWidth_onePlus13RAndCarMode() {
        val density = 450f / 160f // 2.8125 px/dp (OnePlus 13R ~450 PPI)
        val edgeMarginPx = OverlayDragClampHelper.computeEdgeMarginPx(density, marginDp = 14)
        assertEquals((14 * density).roundToInt(), edgeMarginPx)
        assertEquals(14, OverlayDragClampHelper.computeEdgeMarginPx(0f, 14))
        assertEquals(14, OverlayDragClampHelper.computeEdgeMarginPx(Float.NaN, 14))
        assertEquals(14, OverlayDragClampHelper.computeEdgeMarginPx(-3f, 14))

        // Asymmetric insets in landscape (left cutout = 132, right = 0)
        val screenW = 2780
        val screenH = 1264
        val insets = OverlaySafeInsets(left = 132, top = 0, right = 0, bottom = 60)
        val viewW = 731 // ~260dp
        val viewH = 360
        // usableLeft = 132, usableRight = 2780 -> midpoint = 1456.0
        val expectedLeftSnap = 132 + edgeMarginPx
        val expectedRightSnap = 2780 - viewW - edgeMarginPx

        // Center just left of midpoint (1455.5 < 1456.0) -> snaps left
        val leftX = 1090 // 1090 + 365.5 = 1455.5
        assertEquals(
            expectedLeftSnap,
            OverlayDragClampHelper.computeEdgeSnapX(leftX, viewW, screenW, edgeMarginPx, insets)
        )

        // Center at midpoint (1456.5 >= 1456.0) -> snaps right
        val rightX = 1091 // 1091 + 365.5 = 1456.5
        assertEquals(
            expectedRightSnap,
            OverlayDragClampHelper.computeEdgeSnapX(rightX, viewW, screenW, edgeMarginPx, insets)
        )

        // snapToNearestEdge clamps Y within safe bottom gesture inset while snapping X
        assertEquals(
            expectedRightSnap to (screenH - insets.bottom - viewH),
            OverlayDragClampHelper.snapToNearestEdge(
                x = 1800,
                y = 2000,
                viewWidth = viewW,
                viewHeight = viewH,
                screenWidth = screenW,
                screenHeight = screenH,
                edgeMarginPx = edgeMarginPx,
                safeInsets = insets
            )
        )

        // Narrow/oversized view fallback when leftSnapX > rightSnapX
        val centeredOversized = OverlayDragClampHelper.computeEdgeSnapX(
            currentX = 50,
            viewWidth = 280,
            screenWidth = 300,
            edgeMarginPx = 40,
            safeInsets = OverlaySafeInsets.ZERO
        )
        assertEquals(10, centeredOversized)

        // Responsive width: OnePlus 13R portrait (1264 x 2780) -> ~236dp (<= 68% usable width)
        val portraitWidthPx = OverlayDragClampHelper.computeResponsiveWidthPx(
            screenWidthPx = 1264,
            screenHeightPx = 2780,
            density = density,
            safeInsets = OverlaySafeInsets(left = 0, top = 132, right = 0, bottom = 72)
        )
        val portraitWidthDp = portraitWidthPx / density
        assertTrue("Expected portrait width in 228..240dp, was $portraitWidthDp", portraitWidthDp in 228f..240f)
        assertTrue(portraitWidthPx <= (1264 * 0.68f).roundToInt())

        // Narrow portrait screen caps at 68% of usable width
        val narrowPortraitPx = OverlayDragClampHelper.computeResponsiveWidthPx(
            screenWidthPx = 600,
            screenHeightPx = 1200,
            density = 2.0f,
            safeInsets = OverlaySafeInsets(left = 20, top = 40, right = 20, bottom = 40)
        )
        assertEquals((560 * 0.68f).roundToInt(), narrowPortraitPx)

        // OnePlus 13R landscape & Car Mode keep full 260dp
        val landscapeWidthPx = OverlayDragClampHelper.computeResponsiveWidthPx(
            screenWidthPx = 2780,
            screenHeightPx = 1264,
            density = density,
            safeInsets = insets
        )
        assertEquals((260 * density).roundToInt(), landscapeWidthPx)

        val carModeWidthPx = OverlayDragClampHelper.computeResponsiveWidthPx(
            screenWidthPx = 1280,
            screenHeightPx = 720,
            density = 1.5f
        )
        assertEquals((260 * 1.5f).roundToInt(), carModeWidthPx)

        // Degenerate zero usable width safely returns 0
        assertEquals(
            0,
            OverlayDragClampHelper.computeResponsiveWidthPx(
                screenWidthPx = 200,
                screenHeightPx = 400,
                density = 2.0f,
                safeInsets = OverlaySafeInsets(left = 150, right = 150)
            )
        )
    }
}
