# Phase 02: Bus 40 Dual-Station & Geometry Engine

**Status:** ✅ Completed  
**Dependencies:** None (can execute in parallel with Phase 01)  
**Previous Phase:** [phase-01-supabase-performance-and-reliability.md](phase-01-supabase-performance-and-reliability.md)  
**Next Phase:** [phase-03-oneplus13r-overlay-service-and-shared-launcher.md](phase-03-oneplus13r-overlay-service-and-shared-launcher.md)

---

## Objective

Extend the pure-JVM Bus 40 domain models, polling controller, presentation mapper, and overlay geometry math to support two selectable stations (**BV K Hà Nội — `176`** and **Aeon Mall Long Biên — `1816`**), race-safe station switching, station-dynamic and Compact Pill presentation models, OnePlus 13R safe-inset clamping, responsive width calculation, and magnetic edge-snap math.

---

## Scope

- **In scope:**
  - Pure-JVM Bus 40 station catalog and station-aware UI state models in `com.skul9x.locateshare.bus`.
  - Dynamic, race-safe station switching inside `BusOverlayController`.
  - Pure-JVM `OverlayUiPresentation` extensions covering dynamic station copy and Compact Pill badge formatting.
  - Pure-JVM `OverlayDragClampHelper` extensions for asymmetric safe-inset clamping, magnetic edge snapping, and responsive overlay width computation.
- **Out of scope:**
  - Android `WindowManager` view inflation, `SpringAnimation`, `View.setSystemGestureExclusionRects`, XML layouts, manifest edits, and shared Activity launcher (Phase 03).
  - Mobile Activity UI redesigns (Phases 04–05).

---

## Requirements

### Functional
1. **Dual Bus Station Catalog:** Provide a typed catalog representing the two supported Route 40 stations:
   - **BV K Hà Nội** (`stationId = 176`, concise pill label e.g. `"BV K"`).
   - **Aeon Mall Long Biên** (`stationId = 1816`, concise pill label e.g. `"Aeon"`).
   - Support lookup by `stationId` with safe fallback to the default station (`1816`) for unrecognized IDs.
2. **Station-Aware `BusUiState` & Race-Safe Switching:**
   - Associate every emitted `BusUiState` with its active station identity so rendered data never mismatches the currently selected station.
   - Allow `BusOverlayController` to switch stations dynamically at runtime, immediately canceling any active request or delay for the previous station, updating the active station identity, emitting a station-tagged loading state, fetching the new `stationId`, and resetting the 20-second polling interval from the switch moment.
   - Ignore or cancel stale in-flight results when the user switches stations rapidly.
3. **Station-Dynamic & Compact Pill Presentation Model:**
   - Derive title, empty-state copy, and contextual status messages dynamically from the active station (eliminating hardcoded `"1816"` copy when station `176` is active).
   - Derive a concise Compact Pill summary string (combining route `40` with compact ETA or state indicator, e.g., `40 • ~3p`, `40 • <1p`, `40 • ...`, `40 • Trống`, `40 • Nghỉ`, `40 • Lỗi`) alongside the existing near-arrival highlight signal (`distanceMeters < 1000.0`).
4. **Safe-Inset Clamping (OnePlus 13R Cutout & Gesture Bar Safety):**
   - Extend `OverlayDragClampHelper` to accept asymmetric safe insets (`insetLeft`, `insetTop`, `insetRight`, `insetBottom`) so initial placement, dragging, and orientation re-clamping keep the overlay strictly within the unobstructed region below the top status bar/centered punch-hole camera, above the bottom navigation gesture bar, and clear of horizontal display cutouts in landscape.
5. **Magnetic Edge-Snapping & Responsive Width Math:**
   - Provide pure-JVM edge-snap calculation choosing the nearest safe left or right edge based on the overlay's horizontal center relative to the usable screen width, preserving a configurable safe margin (`12–16dp` equivalent in pixels) so the widget avoids resting flush at `0px` inside OxygenOS Back-gesture or Smart Sidebar zones.
   - Provide pure-JVM responsive expanded-width calculation adapting to screen width, orientation, and density (narrower portrait width around `228–240dp` capped at roughly `68%` of usable width on tall `19.8:9` phones like the OnePlus 13R, and full `260dp` in landscape/Car Mode).

### Non-Functional
- **Pure JVM Testability:** Keep all station models, controller logic, presentation mapping, and geometry calculations free of `android.*` dependencies so they execute deterministically on JVM with `StandardTestDispatcher`.
- **Cancellation Safety:** Preserve structured coroutine cancellation; never swallow `CancellationException` during polling or station switches.
- **Degenerate Bounds Resilience:** Geometry calculations must never produce negative dimensions or inverted ranges when insets exceed view or screen bounds.

---

## Constraints

- **Strict Backward Compatibility with Existing v1 Tests:**
  - Retain `STATION_AEON_MALL = 1816` and `ROUTE_40 = "40"` constants unchanged.
  - Keep existing `BusUiState` constructors source-compatible via default parameters so existing test invocations (`BusUiState.Empty("22:00:00")`, `BusUiState.OffServiceHours("22:00:00")`, `BusUiState.Success(primary, next, totalCount, updatedAtFormatted)`, `BusUiState.Error(msg, ts)`) remain unchanged and green.
  - Preserve `"Hiện chưa có xe tuyến 40 đang tới trạm 1816"` as the `Empty` presentation text when the default station (`1816`) is active so `Bus40OverlayServiceAndManifestTest` passes untouched.
  - Keep existing `OverlayDragClampHelper.clampPosition(x, y, viewW, viewH, screenW, screenH)`, `defaultInitialPosition(screenW, overlayW, marginPx)`, and `onMove(...)` signatures intact via default parameters or overloads.
- **No Unnecessary Dependencies:** Do not add new Gradle dependencies in this phase.

---

## Dependencies

- Completed v1 Bus 40 foundation (`TimBusModels.kt`, `TimBusParser.kt`, `TimBusClient.kt`, `BusOverlayController.kt`, `OverlayDragClampHelper.kt`, `Bus40OverlayService.kt`).
- Existing `kotlinx-coroutines-test:1.7.3` and JUnit 4.

---

## Acceptance Criteria

- [x] Both stations (`176` BV K Hà Nội and `1816` Aeon Mall Long Biên) are represented in a typed catalog with safe fallback lookup for unknown IDs.
- [x] Switching stations cancels any prior in-flight request/delay, prevents stale data emission during rapid switches, queries the newly selected `stationId`, tags emitted states with that station, and resets the 20-second poll schedule.
- [x] Presentation mapping produces accurate dynamic station copy and concise Compact Pill labels across all 5 `BusUiState` variants (including near vs. far arrival highlight).
- [x] Safe-inset clamping and initial positioning keep the overlay cleanly inside OnePlus 13R-like portrait (`1264 × 2780`) and landscape (`2780 × 1264`) safe zones with asymmetric insets.
- [x] Magnetic edge-snap resolves left/right midpoint accurately with `12–16dp` safe margin and handles narrow/oversized views gracefully.
- [x] Responsive width calculation scales down appropriately for portrait `19.8:9` mobile widths and preserves `260dp` in landscape/Car Mode.
- [x] All existing Bus 40 tests (`TimBusClientAndParserTest`, `BusOverlayEngineAndLayoutTest`, `Bus40OverlayServiceAndManifestTest`) continue to pass untouched.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/bus/Bus40DualStationAndGeometryTest.kt`

### Required Verification Scenarios
1. **Station Catalog & Fallback:** Verify lookup for `176` (BV K Hà Nội), `1816` (Aeon Mall Long Biên), short pill labels, and fallback to default `1816` for unknown IDs.
2. **Race-Safe Station Switching:** Using virtual time and a controlled fake `ITimBusClient`, verify switching `1816` → `176` and rapid switching `1816` → `176` → `1816` cancels stale requests, never emits previous-station data, tags `BusUiState` with the active station, and resets the 20-second interval.
3. **Dual-Station & Compact Pill Presentation Mapping:** Verify `toPresentation` for both station `176` and station `1816` across `Loading`, `Success` (`< 1000m` near and `>= 1000m` far), `Empty`, `OffServiceHours`, and `Error`, asserting dynamic station labels (no `"1816"` leakage on `176`), default `1816` compatibility, and Compact Pill text formatting.
4. **OnePlus 13R Safe-Inset Geometry:** Verify `clampPosition`, `defaultInitialPosition`, drag clamping, and portrait ↔ landscape re-clamping under simulated `1264 × 2780` portrait (top punch-hole/status inset, bottom gesture inset) and `2780 × 1264` landscape (horizontal cutout inset) bounds, plus degenerate-inset safety.
5. **Magnetic Edge Snap & Responsive Width:** Verify left/right snap target X around midpoint with configured `12–16dp` safe margin and asymmetric insets, and verify responsive width adapts cleanly between portrait mobile screens and landscape/Car Mode displays.
