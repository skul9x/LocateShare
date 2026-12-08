# Phase 04: CarActivity Integration, Permission UX & Documentation

**Status:** ✅ Completed  
**Dependencies:** [phase-01-timbus-domain-and-client.md](phase-01-timbus-domain-and-client.md), [phase-02-overlay-controller-and-polling-engine.md](phase-02-overlay-controller-and-polling-engine.md), [phase-03-floating-overlay-foreground-service.md](phase-03-floating-overlay-foreground-service.md)  
**Previous Phase:** [phase-03-floating-overlay-foreground-service.md](phase-03-floating-overlay-foreground-service.md)  
**Next Phase:** —

---

## Objective

Add the Bus 40 trigger button to `CarActivity` (`activity_car.xml`), implement the seamless overlay permission (`SYSTEM_ALERT_WINDOW`) + Android 13+ notification permission flow and Android 15-safe `Bus40OverlayService` startup inside `CarActivity.kt`, update `STRUCTURE.md`, and verify zero regressions across all existing `CarActivity` features and tests.

---

## Scope

- `app/src/main/res/layout/activity_car.xml`: Add `@+id/btnBus40` in the top bar without breaking existing constraints or test assertions.
- `app/src/main/java/com/skul9x/locateshare/CarActivity.kt`: Wire `btnBus40`, `ActivityResultLauncher` for overlay & notification permissions, safe `ContextCompat.startForegroundService`, and `ACTION_REFRESH` when overlay is already active.
- `STRUCTURE.md`: Document the `com.skul9x.locateshare.bus` package, resources, and test suite additions.
- Excludes changes to `MainActivity`, `PhoneActivity`, `SettingsActivity`, or Supabase endpoints.

---

## Requirements

### Functional
1. **`activity_car.xml` Top-Bar Button:**
   - Add `ImageButton` `@+id/btnBus40` (`48dp x 48dp`, `android:src="@drawable/ic_bus"`, `background="?attr/selectableItemBackgroundBorderless"`, `app:tint="#FFC107"`, `contentDescription="Kiểm tra Bus 40 - Aeon Mall"`), positioned directly to the left of `@+id/btnWifiSettings` (`app:layout_constraintEnd_toStartOf="@id/btnBus40"` on `@+id/tvTitle`, `app:layout_constraintEnd_toStartOf="@id/btnWifiSettings"` on `@+id/btnBus40`).
   - Preserve `@+id/rootCarLayout`, `android:fitsSystemWindows="true"`, `@+id/btnWifiSettings` (`android:src="@drawable/ic_wifi"`), `@+id/btnSettings`, and bottom 1:2:1 button weights (`btnFavorites`, `btnOpenMap`, `btnReload`).
2. **`CarActivity.kt` Interaction & Permission Flow:**
   - Register `overlayPermissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult())` and `notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission())`.
   - Maintain injectable/overridable seams matching `CarActivity`'s existing testability pattern:
     - `internal var overlayPermissionChecker: (Context) -> Boolean = { OverlayPermissionHelper.canDrawOverlays(it) }`
     - `internal var notificationPermissionChecker: (Context) -> Boolean = { ... }` (checks `POST_NOTIFICATIONS` on API 33+, `true` below API 33)
     - `internal var isBus40OverlayRunning: () -> Boolean = { Bus40OverlayService.isRunning.get() }`
     - `internal var pendingBus40LaunchAfterPermission: Boolean = false`
   - `internal fun onBus40ButtonClicked()`:
     1. If `isBus40OverlayRunning()` is `true` → call `refreshRunningBus40Overlay()` (sends `Bus40OverlayService.createRefreshIntent(this)` via `startService`) and show brief Toast `"Cửa sổ Bus 40 đang mở — đã làm mới"`.
     2. Else if `overlayPermissionChecker(this)` is `true` → request `POST_NOTIFICATIONS` on Android 13+ if not yet granted (non-blocking — overlay starts regardless so notification denial never blocks the floating window) and call `startBus40OverlayService()`.
     3. Else → set `pendingBus40LaunchAfterPermission = true`, show Toast `"Vui lòng bật quyền 'Hiển thị trên ứng dụng khác' cho LocateShare"`, and call `launchOverlayPermissionSettings()`.
   - `internal fun handleOverlayPermissionResult(granted: Boolean)`:
     - If `!pendingBus40LaunchAfterPermission`, return early.
     - Reset `pendingBus40LaunchAfterPermission = false`.
     - If `granted`, call `startBus40OverlayService()`; else show Toast `"Chưa cấp quyền hiển thị cửa sổ nổi"`.
   - `internal open fun startBus40OverlayService()`:
     - Wrap `ContextCompat.startForegroundService(this, Bus40OverlayService.createStartIntent(this))` in `try/catch (e: Exception)`.
     - On exception (e.g., Android 15 `ForegroundServiceStartNotAllowedException` or custom ROM `SecurityException`), log via `AppLogger.log("Bus40Overlay start failed: ${e.message}")` and show non-crashing Toast `"Không thể mở cửa sổ nổi: ${e.message}"`.
   - **Overlay Persistence Rule:** `CarActivity.handleDestroy()` must **NOT** stop `Bus40OverlayService`. The floating Bus 40 window remains visible over Google Maps or other apps until the user explicitly closes it.
3. **Documentation (`STRUCTURE.md`):**
   - Add `bus/` classes (`TimBusModels.kt`, `TimBusParser.kt`, `TimBusClient.kt`, `BusOverlayController.kt`, `OverlayDragClampHelper.kt`, `OverlayPermissionHelper.kt`, `Bus40OverlayService.kt`), `view_floating_bus40.xml`, drawables, and the 4 new test files under Section 1, Section 2, and Section 4.

### Non-Functional
- **Android 15 Safety:** `startBus40OverlayService()` is always triggered from foreground `CarActivity` user interaction (or immediate `ActivityResult` callback) and wrapped in `try/catch`.
- **Zero Regressions:** All existing `CarActivity` tests (`CarLayoutXmlTest`, `CarActivityFloatingCardPopupTest`, `CarActivityAutoDismissWifiTest`, `CarActivityFavoritesInteractionTest`, `CarActivitySupabaseConnectionFailureTest`) must pass untouched.

---

## How to Implement

1. **Modify `app/src/main/res/layout/activity_car.xml`:**
   - Insert `<ImageButton android:id="@+id/btnBus40" ... />` before `btnWifiSettings`, and update `tvTitle`'s `app:layout_constraintEnd_toStartOf="@id/btnBus40"`.
2. **Modify `app/src/main/java/com/skul9x/locateshare/CarActivity.kt`:**
   - Bind `btnBus40` in `onCreate()` (`btnBus40?.setOnClickListener { onBus40ButtonClicked() }`).
   - Add the two `ActivityResultLauncher` registrations, DI seams, `onBus40ButtonClicked()`, `handleOverlayPermissionResult(...)`, `launchOverlayPermissionSettings()`, `startBus40OverlayService()`, and `refreshRunningBus40Overlay()`.
3. **Modify `STRUCTURE.md`:**
   - Document the new `bus` package, resources, and test suite entries.

---

## Files to Create / Modify

| Action | Path | Purpose |
| :--- | :--- | :--- |
| **Modify** | `app/src/main/res/layout/activity_car.xml` | Add `@+id/btnBus40` top-bar icon button and adjust `tvTitle` constraint |
| **Modify** | `app/src/main/java/com/skul9x/locateshare/CarActivity.kt` | Handle `btnBus40` click, overlay/notification permissions, and safe FGS launch |
| **Modify** | `STRUCTURE.md` | Update file tree, component catalog, and test suite documentation |
| **Create** | `app/src/test/java/com/skul9x/locateshare/CarActivityBus40IntegrationTest.kt` | Single comprehensive test file for Phase 04 |

---

## Dependencies

- Phase 01, Phase 02, and Phase 03 deliverables (`Bus40OverlayService`, `OverlayPermissionHelper`, `ic_bus.xml`).
- Existing `androidx.activity:activity` (`1.9.3`) & `androidx.core:core-ktx` (`1.15.0`) in `app/build.gradle.kts`.

---

## Constraints

- **Do Not Break `CarLayoutXmlTest`:** `@+id/rootCarLayout`, `android:fitsSystemWindows="true"`, `@+id/btnWifiSettings`, and `android:src="@drawable/ic_wifi"` must remain intact.
- **Do Not Stop Overlay on `CarActivity` Destroy:** `handleDestroy()` must leave `Bus40OverlayService` running.
- **Do Not Modify Other Activities:** `MainActivity`, `PhoneActivity`, and `SettingsActivity` remain untouched.

---

## Acceptance Criteria

- [x] `activity_car.xml` displays `btnBus40` cleanly next to `btnWifiSettings` without overlapping `tvTitle`, preserving all existing XML attributes.
- [x] Tapping `btnBus40` when permission is granted launches `Bus40OverlayService` safely.
- [x] Tapping `btnBus40` when overlay permission is missing sets pending state, launches `ACTION_MANAGE_OVERLAY_PERMISSION`, and auto-launches the overlay once permission is granted upon return.
- [x] Denying overlay permission clears pending state and does not launch `Bus40OverlayService`.
- [x] Tapping `btnBus40` while overlay is already running triggers `ACTION_REFRESH` instead of recreating the window.
- [x] Exceptions during `startForegroundService` (Android 15 restriction / custom ROM) are caught and logged without crashing `CarActivity`.
- [x] `CarActivity.handleDestroy()` never stops `Bus40OverlayService`.
- [x] `STRUCTURE.md` reflects the updated architecture and tests.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/CarActivityBus40IntegrationTest.kt`

### Required Test Cases
1. `carLayoutXml_containsBus40ButtonAndPreservesWifiAndRootAttributes`: Parse `app/src/main/res/layout/activity_car.xml` via `DocumentBuilderFactory`; verify `btnBus40` `ImageButton` exists with `@drawable/ic_bus`, `tvTitle` constrains end to `@id/btnBus40`, and `btnWifiSettings` / `rootCarLayout` / `fitsSystemWindows="true"` remain intact.
2. `onBus40ButtonClicked_permissionGranted_startsOverlayService`: `TestableCarActivity` with `overlayPermissionChecker = { true }`, `isBus40OverlayRunning = { false }`; invoke `onBus40ButtonClicked()`, verify `startOverlayCalls == 1` and `settingsLaunchCalls == 0`.
3. `onBus40ButtonClicked_permissionMissing_opensSettingsAndAutoStartsOnReturn`: `overlayPermissionChecker = { false }`; click `btnBus40` -> verify `settingsLaunchCalls == 1` and `pendingBus40LaunchAfterPermission == true`; simulate permission granted return -> verify `startOverlayCalls == 1` and `pendingBus40LaunchAfterPermission == false`.
4. `onBus40ButtonClicked_permissionDeniedOnReturn_doesNotStartOverlay`: Simulate permission denied return (`granted = false`) -> verify `startOverlayCalls == 0` and `pendingBus40LaunchAfterPermission == false`.
5. `onBus40ButtonClicked_overlayAlreadyRunning_sendsRefreshOnly`: Set `isBus40OverlayRunning = { true }`; click `btnBus40` -> verify `refreshOverlayCalls == 1` and `startOverlayCalls == 0`.
6. `startBus40OverlayService_exceptionHandledGracefullyAndSurvivesCarDestroy`: Force `startForegroundService` override to throw `IllegalStateException` (simulating Android 15 `ForegroundServiceStartNotAllowedException`) -> verify no uncaught exception; also invoke `handleDestroy()` and verify `stopOverlayCalls == 0` (overlay persists across `CarActivity` close).
