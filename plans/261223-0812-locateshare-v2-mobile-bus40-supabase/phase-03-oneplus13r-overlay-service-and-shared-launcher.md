# Phase 03: OnePlus 13R Overlay Service & Shared Launcher

**Status:** ✅ Completed  
**Dependencies:** [phase-02-bus40-dual-station-and-geometry-engine.md](phase-02-bus40-dual-station-and-geometry-engine.md)  
**Previous Phase:** [phase-02-bus40-dual-station-and-geometry-engine.md](phase-02-bus40-dual-station-and-geometry-engine.md)  
**Next Phase:** [phase-04-mobile-ui-ux-main-and-phone.md](phase-04-mobile-ui-ux-main-and-phone.md)

---

## Objective

Upgrade `Bus40OverlayService` and its floating overlay UI for **OnePlus 13R (OxygenOS 15 / Android 15)** with real safe-inset cutout handling, a one-tap dual-station switcher (`BV K` | `Aeon`), collapsible Compact Pill ↔ Expanded Card mode, smooth high-refresh magnetic edge snapping, bounded system gesture exclusion rects, per-orientation position and station persistence, and a shared overlay permission/launch coordinator adopted by `CarActivity` and ready for mobile screens.

---

## Scope

- **In scope:**
  - `Bus40OverlayService` runtime behavior (safe insets, cutout mode, station switching, Compact Pill toggle, smooth edge snapping, gesture exclusion rects, per-orientation position & station persistence, updated foreground notification copy).
  - Floating overlay layout/resources (`view_floating_bus40.xml`, optional companion pill/chip drawables and strings).
  - Shared `Bus40OverlayPreferences` / state persistence and shared `Bus40OverlayLauncher` coordinator in `com.skul9x.locateshare.bus`.
  - Refactoring `CarActivity` to delegate overlay permission/launch orchestration to the shared coordinator while preserving all existing behavior and test seams.
  - `AndroidManifest.xml` `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` copy updated to reflect dual-station Bus 40 tracking.
  - Optional lightweight animation dependency (e.g., `androidx.dynamicanimation:dynamicanimation`) if Jetpack `SpringAnimation` is used for 120Hz edge snapping.
- **Out of scope:**
  - Redesigning `MainActivity`, `PhoneActivity`, or `SettingsActivity` layouts (Phases 04–05).
  - Supabase networking or caching changes (Phase 01).

---

## Requirements

### Functional
1. **One-Tap Dual-Station Switcher on Overlay:** Display a compact two-option station toggle (`BV K` for `176` | `Aeon` for `1816`) directly inside the expanded floating card with unmistakable active-state highlighting. Selecting a station switches polling immediately, updates card title and ongoing notification text, and persists the selected station for future launches.
2. **Collapsible Compact Pill ↔ Expanded Card Mode:** Provide a one-tap collapse affordance on the expanded card that transitions the overlay into a sleek Compact Pill (~`44–48dp` tall displaying bus icon, concise Route 40 ETA/status badge, and near-arrival urgency accent). Tapping the Compact Pill expands back to the full card while re-clamping position cleanly inside safe bounds.
3. **Real Safe Insets & Display Cutout Compliance (Android 15 / OnePlus 13R):** Read actual screen bounds and safe insets (`systemBars() or displayCutout()`) via `WindowMetrics` on API 30+ (with graceful fallback on API 24–29) and configure `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` on API 28+ so the overlay stays clear of the centered punch-hole camera, status bar, and bottom navigation gesture bar across rotations.
4. **Magnetic Edge Snap (120Hz) & Gesture Exclusion:** When the user releases a drag gesture, smoothly animate the overlay to the nearest safe left/right edge respecting the `12–16dp` safe margin (supporting fluid rendering on 120Hz LTPO displays). On API 29+, apply `setSystemGestureExclusionRects` strictly matching the overlay's bounding box and capped within Android's `200dp` vertical-per-edge limit so dragging near screen edges does not trigger OxygenOS Back gestures or Smart Sidebar.
5. **Responsive Width & Per-Orientation Persistence:** Dynamically size the expanded overlay width at runtime using Phase 02's responsive width logic (compact portrait width on tall `19.8:9` phones; full `260dp` on landscape/Car Mode). Persist the user's last dragged coordinates separately for portrait and landscape orientations and restore them safely clamped to current insets.
6. **Station-Aware Service Intents & Observable State:** Support optional station ID extras on start/switch intents (enabling mobile or car screens to launch directly into `176` or `1816`, or switch station on an already-running overlay) and expose the active station cleanly so mobile dashboards can display current status.
7. **Shared Overlay Permission & Launch Coordinator:** Extract overlay permission verification (`Settings.canDrawOverlays` always re-checked after settings return on Android 11+), non-blocking Android 13+ `POST_NOTIFICATIONS` request, already-running refresh/station-switch dispatch, and Android 15-safe `try/catch` `startForegroundService` launching into a reusable coordinator in `com.skul9x.locateshare.bus`. Adopt this coordinator inside `CarActivity` without altering existing `CarActivity` UX.

### Non-Functional
- **AMOLED Readability & Non-Intrusiveness:** Keep dark high-contrast card styling with subtle border/elevation for outdoor visibility at high brightness, and maintain `FLAG_NOT_FOCUSABLE` so underlying apps retain full touch and keyboard focus.
- **Lifecycle & Resource Cleanup:** Cancel active snap animations, clear gesture exclusion rects, stop polling coroutines, and safely remove the `WindowManager` view in `onDestroy()`.
- **API Compatibility:** Maintain full compatibility from `minSdk = 24` through `targetSdk = 35`.

---

## Constraints

- **Strict Compatibility with `BusOverlayEngineAndLayoutTest`:** In `app/src/main/res/layout/view_floating_bus40.xml`, preserve:
  - Root `LinearLayout` attributes: `android:layout_width="260dp"`, `android:layout_height="wrap_content"`, `android:orientation="vertical"`, `android:background="@drawable/bg_floating_bus_card"`.
  - All existing view IDs and asserted attributes: `floatingBusRoot`, `tvBusTitle`, `pbBusLoading` (`visibility="gone"`), `btnBusRefresh` (`36dp`), `btnBusClose` (`36dp`), `llBusPrimary`, `tvBusPrimarySummary`, `tvBusPrimaryMeta`, `tvBusNext` (`visibility="gone"`), `tvBusStatus` (`visibility="gone"`), `tvBusUpdated`.
  - Apply runtime portrait width adaptation programmatically rather than changing the static XML root width assertion.
- **Strict Compatibility with `Bus40OverlayServiceAndManifestTest` and `CarActivityBus40IntegrationTest`:**
  - Keep `Bus40OverlayService.ACTION_START`, `ACTION_STOP`, `ACTION_REFRESH`, and `isRunning` intact.
  - Keep all required `AndroidManifest.xml` permissions and `.bus.Bus40OverlayService` attributes (`exported="false"`, `foregroundServiceType="specialUse"`, non-blank `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`).
  - Preserve `CarActivity`'s testable seams (`onBus40ButtonClicked`, `handleOverlayPermissionResult`, `pendingBus40LaunchAfterPermission`, and `handleDestroy()` leaving `Bus40OverlayService` running).
- **Gesture Exclusion Cap:** Never register gesture exclusion rects taller than `200dp` on any screen edge.

---

## Dependencies

- [phase-02-bus40-dual-station-and-geometry-engine.md](phase-02-bus40-dual-station-and-geometry-engine.md).
- Existing `androidx.lifecycle:lifecycle-service:2.6.2`, `androidx.core:core-ktx:1.15.0`, `androidx.activity:activity:1.9.3`.
- Optional: `androidx.dynamicanimation:dynamicanimation` if using Jetpack `SpringAnimation` (alternatively, a lightweight `ValueAnimator` with spring/decelerate interpolator requires zero new dependencies).

---

## Acceptance Criteria

- [x] Users can toggle between `BV K (176)` and `Aeon (1816)` in one tap directly on the floating window, with title, notification, and persisted preference updating immediately.
- [x] Users can collapse the floating card into a Compact Pill and expand it back cleanly without clipping outside safe screen bounds.
- [x] The overlay respects real `systemBars()` and `displayCutout()` insets on Android 15 / OnePlus 13R, uses `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` on API 28+, snaps smoothly to safe left/right margins (`12–16dp`) on release, and enforces bounded gesture exclusion rects (`≤ 200dp` tall) on API 29+.
- [x] Expanded width adapts responsively between portrait mobile and landscape/Car Mode, and dragged coordinates persist separately per orientation (clamped safely on restore).
- [x] `Bus40OverlayLauncher` centralizes permission checking, settings return re-check, non-blocking notifications, running-overlay refresh/station-switch dispatch, and safe FGS launch, and is wired cleanly into `CarActivity`.
- [x] `AndroidManifest.xml` `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` accurately describes dual-station Bus 40 tracking (`176` and `1816`).
- [x] All existing Bus 40 and `CarActivity` unit tests continue to pass untouched.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/bus/OnePlus13ROverlayAndLauncherTest.kt`

### Required Verification Scenarios
1. **Floating Layout XML & Drawables Verification:** Parse `view_floating_bus40.xml` (and any companion pill/switcher drawables) to confirm presence of dual-station toggle controls (`BV K` / `Aeon`), collapse/expand controls, accessible content descriptions, and full preservation of all legacy v1 IDs and asserted attributes.
2. **Manifest Compliance Verification:** Confirm `AndroidManifest.xml` retains all required permissions and `specialUse` service attributes while updating `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` to cover both stations (`176` and `1816`).
3. **Intent Contract, Persistence & Exclusion Rect Cap:** Verify station-ID intent extras and helpers, per-orientation saved coordinate restoration clamped to safe insets, selected-station persistence fallback, and gesture-exclusion rect clamping strictly within the `200dp` vertical cap.
4. **Shared `Bus40OverlayLauncher` Flow:** Using fake host/permission collaborators, verify: permission granted starts service with requested station; permission missing sets pending state, launches settings, auto-starts on granted return, and clears/aborts on denied return; already-running overlay dispatches refresh or station-switch; exceptions thrown during `startForegroundService` are caught gracefully without crashing.
