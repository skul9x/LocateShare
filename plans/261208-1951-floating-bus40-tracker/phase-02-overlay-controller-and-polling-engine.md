# Phase 02: Overlay Controller, Drag Math & Floating UI Resources

**Status:** ✅ Completed  
**Dependencies:** [phase-01-timbus-domain-and-client.md](phase-01-timbus-domain-and-client.md)  
**Previous Phase:** [phase-01-timbus-domain-and-client.md](phase-01-timbus-domain-and-client.md)  
**Next Phase:** [phase-03-floating-overlay-foreground-service.md](phase-03-floating-overlay-foreground-service.md)

---

## Objective

Build the coroutine-based 20-second polling state controller (`BusOverlayController`), pure-JVM drag-vs-click disambiguation and coordinate clamping helper (`OverlayDragClampHelper`), and the high-contrast dark floating overlay layout (`view_floating_bus40.xml`) with vector/shape drawables.

---

## Scope

- `BusOverlayController` managing `StateFlow<BusUiState>` polling lifecycle (20s interval, manual refresh, stop/cancellation, off-service hours gate, error recovery).
- `OverlayDragClampHelper` encapsulating pointer `touchSlop` drag detection and screen boundary clamping for portrait/landscape rotations.
- XML layout `view_floating_bus40.xml` and supporting drawables/strings.
- Excludes Android `Service`, `WindowManager` calls, and `AndroidManifest.xml` (covered in Phase 03).

---

## Requirements

### Functional
1. **`BusOverlayController` Polling Lifecycle:**
   - Exposes `val uiState: StateFlow<BusUiState>` starting at `BusUiState.Loading`.
   - `startPolling()` is idempotent if already actively polling (or restarts cleanly when stopped); performs an immediate fetch, then repeats every `20_000L` ms (`POLL_INTERVAL_MS`).
   - `refreshNow()` cancels the current polling/delay job and immediately starts a fresh polling loop so the next automatic refresh fires 20s after the manual refresh (preventing duplicate consecutive requests).
   - `stop()` cancels the active polling job cleanly and guarantees zero subsequent network calls.
   - Before calling `ITimBusClient`, checks `TimBusParser.isOffServiceHours(hour, minute)` using an injectable local-time provider `() -> Pair<Int, Int>` (defaulting to `TimeZone.getTimeZone("Asia/Ho_Chi_Minh")`):
     - If off-service (`21:30–05:00`), emits `BusUiState.OffServiceHours(updatedAtFormatted)` without hitting the network.
   - On `Result.success(vehicles)`:
     - If empty → emits `BusUiState.Empty(updatedAtFormatted)`.
     - If non-empty → emits `BusUiState.Success(primary = vehicles[0], next = vehicles.getOrNull(1), totalCount = vehicles.size, updatedAtFormatted)`.
   - On `Result.failure(error)`:
     - Emits `BusUiState.Error("Lỗi kết nối — tự thử lại sau 20s", updatedAtFormatted)` and continues the 20s polling loop so it recovers automatically when connectivity returns.
   - Must always rethrow `kotlinx.coroutines.CancellationException`.
2. **`OverlayDragClampHelper` Drag & Bounds Math:**
   - Constructor takes `touchSlopPx: Int` (e.g., `ViewConfiguration.get(context).scaledTouchSlop`).
   - Pointer tracking state machine:
     - `onDown(windowX, windowY, rawTouchX, rawTouchY)` resets `isDragging = false` and stores anchor coordinates.
     - `onMove(rawTouchX, rawTouchY, viewWidth, viewHeight, screenWidth, screenHeight)`: returns `DragMoveResult(x, y, isDragging)` where `isDragging` transitions to `true` once `abs(deltaX) > touchSlopPx || abs(deltaY) > touchSlopPx`, and coordinates `(x, y)` are clamped inside `[0, (screenWidth - viewWidth).coerceAtLeast(0)]` and `[0, (screenHeight - viewHeight).coerceAtLeast(0)]`.
     - `onUp()`: returns `Boolean` (`true` if it was a tap/click i.e. `!isDragging`, `false` if a drag ended).
   - Static helper `clampPosition(x, y, viewWidth, viewHeight, screenWidth, screenHeight): Pair<Int, Int>` for orientation change re-clamping.
   - Static helper `defaultInitialPosition(screenWidth, overlayWidthPx, marginPx): Pair<Int, Int>` placing the card cleanly at top-right (`screenWidth - overlayWidthPx - marginPx`, `marginPx`), coerced `>= 0`.
3. **Floating Overlay Layout (`view_floating_bus40.xml`) & Drawables:**
   - Root container `LinearLayout` (`@+id/floatingBusRoot`), `width="260dp"`, `height="wrap_content"`, `orientation="vertical"`, `padding="12dp"`, `background="@drawable/bg_floating_bus_card"`.
   - `bg_floating_bus_card.xml`: `<shape android:shape="rectangle">` with solid `#EE1E1E1E`, `16dp` corner radius, `1dp` `#3DFFFFFF` border stroke.
   - Header row:
     - `ImageView` (`@drawable/ic_bus`, `20dp x 20dp`, tint `#FFC107`).
     - `TextView` (`@+id/tvBusTitle`, `"Bus 40 • Aeon Mall"`, `14sp` bold white, `layout_weight="1"`).
     - `ProgressBar` (`@+id/pbBusLoading`, `18dp x 18dp`, `visibility="gone"`).
     - `ImageButton` (`@+id/btnBusRefresh`, `36dp x 36dp` or `40dp x 40dp`, `@drawable/ic_refresh`, `?attr/selectableItemBackgroundBorderless`, tint `#FFFFFF`, `contentDescription="@string/bus_overlay_refresh"`).
     - `ImageButton` (`@+id/btnBusClose`, `36dp x 36dp` or `40dp x 40dp`, `@drawable/ic_close`, `?attr/selectableItemBackgroundBorderless`, tint `#FF6B6B`, `contentDescription="@string/bus_overlay_close"`).
   - Primary vehicle info (`@+id/llBusPrimary`):
     - `TextView` (`@+id/tvBusPrimarySummary`, `20sp` bold, e.g., `"2.8 km • ~7 phút"`).
     - `TextView` (`@+id/tvBusPrimaryMeta`, `13sp`, `#CCCCCC`, e.g., `"Biển số: 29E-957.62"`).
   - Secondary vehicle info (`@+id/tvBusNext`, `12sp`, `#AAAAAA`, `visibility="gone"`, e.g., `"Xe sau: 5.4 km • ~14 phút (29E-112.23)"`).
   - Non-success status text (`@+id/tvBusStatus`, `14sp`, `#DDDDDD`, `visibility="gone"`).
   - Footer timestamp (`@+id/tvBusUpdated`, `11sp`, `#888888`, e.g., `"Cập nhật: 19:45:10"`).

### Non-Functional
- `BusOverlayController` takes `CoroutineScope`, `ITimBusClient`, `ioDispatcher: CoroutineDispatcher`, `pollIntervalMs: Long = 20_000L`, `localTimeProvider`, and `timeLabelProvider` so every scenario runs deterministically under `kotlinx-coroutines-test` virtual time.
- All XML layouts and vector drawables must stay compatible with `minSdk = 24`.

---

## How to Implement

1. **Create `BusOverlayController.kt`:**
   - Implement `class BusOverlayController(...)` with `MutableStateFlow<BusUiState>(BusUiState.Loading)` exposed as `StateFlow<BusUiState>`.
   - Maintain `private var pollingJob: Job? = null`.
   - Implement `fun startPolling()`, `fun refreshNow()`, `fun stop()`, and `private suspend fun fetchOnce()`.
   - Inside `fetchOnce()`:
     - Format timestamp via `timeLabelProvider()`.
     - Check `offHours = TimBusParser.isOffServiceHours(hour, minute)`; if true, update `_uiState.value = BusUiState.OffServiceHours(timestamp)` and return.
     - Execute `withContext(ioDispatcher) { client.fetchStationVehicles(stationId, routeFilter) }`.
     - Map `Result` to `Success` / `Empty` / `Error`.
   - Wrap loop in `while (currentCoroutineContext().isActive) { fetchOnce(); delay(pollIntervalMs) }` so cancellation propagates immediately.

2. **Create `OverlayDragClampHelper.kt`:**
   - Implement `data class DragMoveResult(val x: Int, val y: Int, val isDragging: Boolean)`.
   - Implement `onDown`, `onMove`, `onUp`, plus `companion object` pure functions `clampPosition(...)` and `defaultInitialPosition(...)`.

3. **Create Drawables, Layout XML & Strings:**
   - Add vector icons `ic_bus.xml`, `ic_refresh.xml`, `ic_close.xml` (24dp Material vector paths, `#FFFFFF` fill so `app:tint` / `android:tint` works uniformly).
   - Add shape drawable `bg_floating_bus_card.xml`.
   - Add `app/src/main/res/layout/view_floating_bus40.xml`.
   - Append Bus 40 overlay string resources to `app/src/main/res/values/strings.xml` without altering `app_name`.

---

## Files to Create / Modify

| Action | Path | Purpose |
| :--- | :--- | :--- |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/BusOverlayController.kt` | 20s coroutine polling loop and `StateFlow<BusUiState>` orchestration |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/OverlayDragClampHelper.kt` | Pure-JVM touchSlop drag/click state machine & screen-bounds clamping |
| **Create** | `app/src/main/res/drawable/bg_floating_bus_card.xml` | Dark rounded card background with subtle border stroke |
| **Create** | `app/src/main/res/drawable/ic_bus.xml` | Vector bus icon for overlay header and `CarActivity` button |
| **Create** | `app/src/main/res/drawable/ic_refresh.xml` | Vector refresh icon for overlay manual refresh |
| **Create** | `app/src/main/res/drawable/ic_close.xml` | Vector close icon (`✕`) for dismissing overlay |
| **Create** | `app/src/main/res/layout/view_floating_bus40.xml` | Floating card layout displaying primary + next Bus 40 ETA/distance |
| **Modify** | `app/src/main/res/values/strings.xml` | Add string resources for overlay title, descriptions, and notification text |
| **Create** | `app/src/test/java/com/skul9x/locateshare/bus/BusOverlayEngineAndLayoutTest.kt` | Single comprehensive test file for Phase 02 |

---

## Dependencies

- Phase 01 deliverables (`TimBusModels.kt`, `TimBusParser.kt`, `TimBusClient.kt`).
- Existing `kotlinx-coroutines-android:1.7.3` and `kotlinx-coroutines-test:1.7.3`.

---

## Constraints

- **No `Thread.sleep`:** All timing must use coroutine `delay()` for instant cancellation and virtual-time testing.
- **No Unhandled `CancellationException`:** `BusOverlayController` must never catch and swallow `CancellationException`.
- **View Target Sizes:** Header action buttons (`btnBusRefresh`, `btnBusClose`) must be at least `36dp`–`40dp` inside the compact card so they remain tappable on car displays without inflating card size excessively.

---

## Acceptance Criteria

- [x] `BusOverlayController` fetches immediately on `startPolling()` and re-fetches every `20_000L` ms.
- [x] `refreshNow()` triggers an immediate fetch and resets the 20s countdown.
- [x] `stop()` immediately cancels polling with zero further `ITimBusClient` calls.
- [x] Transient errors transition to `BusUiState.Error` and automatically recover on the next 20s tick.
- [x] Off-service hours (`21:30–05:00`) emit `BusUiState.OffServiceHours` without calling `ITimBusClient`.
- [x] `OverlayDragClampHelper` distinguishes small taps (`<= touchSlopPx`) from drags (`> touchSlopPx`) and clamps coordinates cleanly across portrait/landscape bounds and negative/oversized inputs.
- [x] `view_floating_bus40.xml` and all 4 drawables parse cleanly as valid Android XML with required view IDs.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/bus/BusOverlayEngineAndLayoutTest.kt`

### Required Test Cases
1. `controller_startPolling_fetchesImmediatelyAndEvery20Seconds`: Use `StandardTestDispatcher` + `advanceTimeBy` with fake `ITimBusClient` to verify initial fetch at `t=0`, second fetch at `t=20_000`, third at `t=40_000`, and `BusUiState.Success` containing `primary` and `next` vehicles.
2. `controller_refreshNow_triggersImmediateFetchAndResets20sTimer`: Advance 10s, call `refreshNow()`, verify immediate fetch at `t=10_000`, no duplicate fetch at `t=20_000`, and next automatic poll at `t=30_000`.
3. `controller_stop_cancelsPollingAndPreventsFurtherCalls`: Call `stop()`, advance 60s, verify call count stays frozen.
4. `controller_errorThenRecovery_emitsErrorAndRecoversOnNextTick`: Fake client fails on call 1 and succeeds on call 2; verify `BusUiState.Error` followed by `BusUiState.Success` at `t=20_000`.
5. `controller_emptyListAndOffServiceHours_emitExpectedStates`: Verify `Empty` when client returns `emptyList()`, and `OffServiceHours` at `22:00` with zero client invocations.
6. `dragClampHelper_tapVsDragAndBoundaryClamping`: Verify movement within `touchSlop` keeps `isDragging = false` (`onUp() == true`), movement beyond `touchSlop` sets `isDragging = true` (`onUp() == false`), dragging past `(-50, -30)` clamps to `(0, 0)`, dragging past `(screenW, screenH)` clamps to `(screenW - viewW, screenH - viewH)`, and `clampPosition` handles rotation from portrait (`1080x2400`) to landscape (`2400x1080`) or vice versa.
7. `floatingLayoutXml_andDrawables_containRequiredViewsAndAttributes`: Parse `view_floating_bus40.xml`, `bg_floating_bus_card.xml`, `ic_bus.xml`, `ic_refresh.xml`, and `ic_close.xml` via `DocumentBuilderFactory` and assert all required IDs (`floatingBusRoot`, `tvBusTitle`, `pbBusLoading`, `btnBusRefresh`, `btnBusClose`, `llBusPrimary`, `tvBusPrimarySummary`, `tvBusPrimaryMeta`, `tvBusNext`, `tvBusStatus`, `tvBusUpdated`).
