# Phase 03: Floating Overlay Foreground Service & Manifest Compliance

**Status:** ✅ Completed  
**Dependencies:** [phase-01-timbus-domain-and-client.md](phase-01-timbus-domain-and-client.md), [phase-02-overlay-controller-and-polling-engine.md](phase-02-overlay-controller-and-polling-engine.md)  
**Previous Phase:** [phase-02-overlay-controller-and-polling-engine.md](phase-02-overlay-controller-and-polling-engine.md)  
**Next Phase:** [phase-04-car-activity-integration.md](phase-04-car-activity-integration.md)

---

## Objective

Implement the Android 14/15 (`targetSdk = 35`) compliant `Bus40OverlayService` (`LifecycleService` + `specialUse` Foreground Service), `OverlayPermissionHelper`, `WindowManager` overlay attachment/dragging/orientation re-clamping, notification channel with quick-close action, and `AndroidManifest.xml` / `app/build.gradle.kts` configuration.

---

## Scope

- `app/build.gradle.kts` (`androidx.lifecycle:lifecycle-service:2.6.2`).
- `AndroidManifest.xml` permissions and `<service>` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` declaration.
- `OverlayPermissionHelper.kt` for overlay & notification permission checks and SDK-gated window/service type resolution.
- `Bus40OverlayService.kt` managing `WindowManager`, foreground notification, `BusOverlayController` UI binding, dragging, orientation change clamping, and clean teardown.
- Excludes `CarActivity` UI button and launcher integration (covered in Phase 04).

---

## Requirements

### Functional
1. **Gradle Dependency:**
   - Add `implementation("androidx.lifecycle:lifecycle-service:2.6.2")` to `app/build.gradle.kts` (aligned with existing `androidx.lifecycle:lifecycle-runtime-ktx:2.6.2`).
2. **AndroidManifest.xml Compliance (API 24–35):**
   - Declare permissions:
     - `android.permission.SYSTEM_ALERT_WINDOW`
     - `android.permission.FOREGROUND_SERVICE`
     - `android.permission.FOREGROUND_SERVICE_SPECIAL_USE`
     - `android.permission.POST_NOTIFICATIONS`
   - Preserve existing `INTERNET`, `ACCESS_NETWORK_STATE`, and `android:usesCleartextTraffic="true"`.
   - Declare service inside `<application>`:
     ```xml
     <service
         android:name=".bus.Bus40OverlayService"
         android:exported="false"
         android:foregroundServiceType="specialUse">
         <property
             android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
             android:value="Displays a user-initiated persistent floating window tracking live Bus 40 arrival distance and ETA at Aeon Mall Long Bien station (1816) over navigation apps until dismissed by the user." />
     </service>
     ```
3. **`OverlayPermissionHelper`:**
   - `canDrawOverlays(context: Context): Boolean` → delegates to `Settings.canDrawOverlays(context)`.
   - `createOverlayPermissionIntent(packageName: String): Intent` → `Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))`.
   - `needsNotificationPermission(sdkInt: Int = Build.VERSION.SDK_INT): Boolean` → `sdkInt >= Build.VERSION_CODES.TIRAMISU`.
   - `resolveOverlayWindowType(sdkInt: Int = Build.VERSION.SDK_INT): Int` → `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY` for API 26+, `WindowManager.LayoutParams.TYPE_PHONE` for API 24–25.
   - `resolveForegroundServiceType(sdkInt: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE): Int` → `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE` for API 34+, `0` otherwise.
4. **`Bus40OverlayService : LifecycleService()`:**
   - Actions & Intent Factories in `companion object`:
     - `ACTION_START`, `ACTION_STOP`, `ACTION_REFRESH`
     - `val isRunning = AtomicBoolean(false)`
     - `createStartIntent(context)`, `createStopIntent(context)`, `createRefreshIntent(context)`
   - **Foreground Promotion:**
     - Create `NotificationChannel("bus40_overlay_channel", "Bus 40 Floating Tracker", NotificationManager.IMPORTANCE_LOW)` on API 26+.
     - Build `NotificationCompat.Builder` with small icon `R.drawable.ic_bus`, title `"Bus 40 • Aeon Mall (1816)"`, content `"Đang hiển thị cửa sổ theo dõi xe buýt"`, `setOngoing(true)`, and an `"Đóng"` action button using `PendingIntent.getService(..., ACTION_STOP, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)`.
     - Promote using `ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, OverlayPermissionHelper.resolveForegroundServiceType(Build.VERSION.SDK_INT))`.
   - **Permission & Idempotency Guards:**
     - In `onStartCommand`:
       - If `intent?.action == ACTION_STOP`: call `stopSelf()` and return `START_NOT_STICKY`.
       - If `!OverlayPermissionHelper.canDrawOverlays(this)`: log via `AppLogger.log`, call `stopSelf()`, and return `START_NOT_STICKY`.
       - Attach overlay view if not already attached (idempotent on repeated `ACTION_START`).
       - If `intent?.action == ACTION_REFRESH`: call `controller.refreshNow()`.
       - Otherwise start/ensure `controller.startPolling()`.
       - Return `START_NOT_STICKY`.
   - **WindowManager Attachment & Dragging:**
     - Inflate `R.layout.view_floating_bus40` using `ContextThemeWrapper(this, R.style.Theme_LocateShare)`.
     - Configure `WindowManager.LayoutParams` with `WRAP_CONTENT`, `WRAP_CONTENT`, `resolveOverlayWindowType()`, `FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN`, `PixelFormat.TRANSLUCENT`, `Gravity.TOP or Gravity.START`, initial `(x, y)` from `OverlayDragClampHelper.defaultInitialPosition(...)`.
     - Attach `OnTouchListener` on the root view delegating to `OverlayDragClampHelper(ViewConfiguration.get(this).scaledTouchSlop)` and calling `windowManager.updateViewLayout(overlayView, layoutParams)` inside `try/catch (IllegalArgumentException)`.
     - Wire `btnBusRefresh.setOnClickListener { controller.refreshNow() }` and `btnBusClose.setOnClickListener { stopSelf() }`.
   - **Configuration / Orientation Change Handling:**
     - Override `onConfigurationChanged(newConfig)`: compute current screen bounds (`windowManager.currentWindowMetrics.bounds` on API 30+, `resources.displayMetrics` on API 24–29), clamp `(layoutParams.x, layoutParams.y)` via `OverlayDragClampHelper.clampPosition(...)`, and call `windowManager.updateViewLayout(...)` safely.
   - **UI State Rendering (`renderUiState`):**
     - Extract pure formatting/mapping helper (`OverlayUiPresentation` data class + `toPresentation(state: BusUiState)`) so text/visibility formatting is testable on JVM without inflating Android `View`s:
       - `Loading` → `pbBusLoading` visible, `tvBusStatus = "Đang tải dữ liệu Bus 40..."`, primary/next hidden.
       - `Success` → `tvBusPrimarySummary = "${formatDistance(primary.distanceMeters)}  •  ${formatEta(...)}"`, highlight `#FFC107` when `distanceMeters < 1000.0` else `#FFFFFF`, `tvBusPrimaryMeta = "Biển số: ${primary.plate}  (${primary.route})"`, `tvBusNext` visible only when `next != null` showing `"Xe sau: ${formatDistance(next.distanceMeters)} • ${formatEta(...)} (${next.plate})"`, `tvBusUpdated = "Cập nhật: ${state.updatedAtFormatted}"`.
       - `Empty` → `tvBusStatus = "Hiện chưa có xe tuyến 40 đang tới trạm 1816"`.
       - `OffServiceHours` → `tvBusStatus = "Ngoài giờ hoạt động (21:30 - 05:00)"`.
       - `Error` → `tvBusStatus = state.message`.
   - **Safe Teardown (`onDestroy`):**
     - Set `isRunning.set(false)`.
     - Call `controller?.stop()`.
     - Remove `overlayView` via `try { windowManager.removeView(view) } catch (_: IllegalArgumentException) {}` and null out reference.

### Non-Functional
- `NotificationManager.IMPORTANCE_LOW` avoids intrusive notification sounds/popups every time the overlay launches.
- Zero leaked window tokens or running coroutines after `onDestroy()`.

---

## How to Implement

1. **Modify `app/build.gradle.kts`:**
   - Add `implementation("androidx.lifecycle:lifecycle-service:2.6.2")` under `dependencies`.
2. **Modify `app/src/main/AndroidManifest.xml`:**
   - Add the 4 required `<uses-permission>` entries and `<service>` entry with `specialUse` and `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" .../>`.
3. **Create `OverlayPermissionHelper.kt`:**
   - Implement SDK-version-parameterized helpers so all branching logic is directly unit-testable on JVM.
4. **Create `Bus40OverlayService.kt`:**
   - Implement `LifecycleService`, foreground notification setup, `WindowManager` lifecycle, `OverlayDragClampHelper` touch listener, `onConfigurationChanged` re-clamping, `lifecycleScope` collection of `controller.uiState`, and `OverlayUiPresentation` mapper.

---

## Files to Create / Modify

| Action | Path | Purpose |
| :--- | :--- | :--- |
| **Modify** | `app/build.gradle.kts` | Add `androidx.lifecycle:lifecycle-service:2.6.2` |
| **Modify** | `app/src/main/AndroidManifest.xml` | Declare overlay/FGS/notification permissions and `Bus40OverlayService` (`specialUse`) |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/OverlayPermissionHelper.kt` | Overlay permission checks, Settings Intent builder, API-level window/FGS type helpers |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/Bus40OverlayService.kt` | `LifecycleService` + `specialUse` FGS + `WindowManager` overlay & presentation mapper |
| **Create** | `app/src/test/java/com/skul9x/locateshare/bus/Bus40OverlayServiceAndManifestTest.kt` | Single comprehensive test file for Phase 03 |

---

## Dependencies

- Phase 01 (`TimBusClient`, `TimBusModels`, `TimBusParser`) & Phase 02 (`BusOverlayController`, `OverlayDragClampHelper`, `view_floating_bus40.xml`, drawables, strings).
- `androidx.lifecycle:lifecycle-service:2.6.2`.

---

## Constraints

- **Android 14/15 Strictness:** Never start foreground without `foregroundServiceType="specialUse"` and `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`; always call `ServiceCompat.startForeground(...)`.
- **Android 15 Overlay Exemption:** Never call `windowManager.addView` unless `OverlayPermissionHelper.canDrawOverlays(this)` is `true`.
- **Existing Tests Integrity:** Must preserve `INTERNET` and `ACCESS_NETWORK_STATE` permissions so `ManifestNetworkPermissionTest` continues passing.

---

## Acceptance Criteria

- [x] `app/build.gradle.kts` includes `androidx.lifecycle:lifecycle-service:2.6.2`.
- [x] `AndroidManifest.xml` declares `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, and `Bus40OverlayService` with `exported="false"`, `foregroundServiceType="specialUse"`, and `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`.
- [x] `OverlayPermissionHelper` resolves `TYPE_PHONE` for API 24–25, `TYPE_APPLICATION_OVERLAY` for API 26+, `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` for API 34+, and `needsNotificationPermission` for API 33+.
- [x] `Bus40OverlayService` promotes to foreground immediately, prevents crashes when overlay permission is missing, attaches/drags/clamps view cleanly, refreshes on `ACTION_REFRESH`, and stops cleanly on `ACTION_STOP` or `btnBusClose`.
- [x] Pure-JVM presentation mapper formats all 5 `BusUiState` variants accurately (including `< 1000m` highlight flag).

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/bus/Bus40OverlayServiceAndManifestTest.kt`

### Required Test Cases
1. `manifest_declaresOverlayAndSpecialUseForegroundServicePermissionsAndProperty`: Parse `AndroidManifest.xml` with `DocumentBuilderFactory`; verify `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, preserved `INTERNET` & `ACCESS_NETWORK_STATE`, and `<service android:name=".bus.Bus40OverlayService">` with `exported="false"`, `foregroundServiceType="specialUse"`, and `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE">` having a non-blank `android:value`.
2. `buildGradle_declaresLifecycleServiceDependency`: Read `app/build.gradle.kts` and verify `androidx.lifecycle:lifecycle-service` is declared.
3. `overlayPermissionHelper_resolvesWindowTypeNotificationAndFgsTypeAcrossApiLevels`: Test API `24`, `25`, `26`, `30`, `33`, `34`, `35` for `resolveOverlayWindowType`, `needsNotificationPermission`, and `resolveForegroundServiceType`.
4. `overlayService_intentConstantsAndPresentationMapper_allUiStates`: Verify `ACTION_START`, `ACTION_STOP`, `ACTION_REFRESH` constants and `Bus40OverlayService.toPresentation(state)` outputs for `Loading`, `Success` (near `< 1000m` highlight vs `>= 1000m`, single vs two buses), `Empty`, `OffServiceHours`, and `Error`.
