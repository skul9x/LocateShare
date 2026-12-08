# Plan: Floating Bus 40 Tracker Overlay (Aeon Mall Long Biên — Station 1816)

**Created:** 2026-12-08 19:51  
**Status:** ✅ Completed  
**Target Project:** `LocateShare` (`com.skul9x.locateshare`, `minSdk = 24`, `compileSdk = 35`, `targetSdk = 35`)  
**Reference Data Source:** `osin_bot_tele-main` (`src/timbus/client.rs`, `src/services/bus_watcher.rs`, `src/telegram/dispatcher.rs`)  
**Source Brief:** [BRIEF.md](../../docs/BRIEF.md)

---

## Overview

Add a one-tap **Bus 40 Tracker** button to `CarActivity` (`LocateShare` Car Mode) that opens a persistent, draggable, system-wide floating overlay window displaying live arrival distance (`km` / `m`) and ETA (`phút`) for **Bus Route 40** approaching **Aeon Mall Long Biên (`StationID = 1816`)**.

The floating window renders over all applications (including Google Maps) using Android `WindowManager` (`TYPE_APPLICATION_OVERLAY`), refreshes automatically every **20 seconds** via a lifecycle-aware coroutine loop inside an Android 14/15-compliant `specialUse` Foreground Service, supports manual refresh (`🔄`), and remains active until the user explicitly dismisses it (`✕` button or notification action).

---

## Architecture & Component Flow

```mermaid
flowchart TD
    A[CarActivity: btnBus40 tap] --> B{Overlay running?}
    B -- Yes --> C[Send ACTION_REFRESH to Bus40OverlayService]
    B -- No --> D{OverlayPermissionHelper.canDrawOverlays?}
    D -- No --> E[Open Settings ACTION_MANAGE_OVERLAY_PERMISSION via ActivityResultLauncher]
    E --> F{Permission granted on return?}
    F -- Yes --> G[Start Bus40OverlayService via ContextCompat.startForegroundService]
    D -- Yes --> G
    G --> H[Bus40OverlayService: LifecycleService + specialUse FGS]
    H --> I[WindowManager: attach view_floating_bus40.xml with FLAG_NOT_FOCUSABLE]
    H --> J[BusOverlayController: 20s polling loop on Dispatchers.IO]
    J --> K{Off-service hours 21:30-05:00?}
    K -- Yes --> L[Emit BusUiState.OffServiceHours]
    K -- No --> M[TimBusClient: POST primary -> fallback URL]
    M --> N[TimBusParser: filter Route 40/40CT, sort by PartRemained]
    N --> O[Emit BusUiState.Success / Empty / Error to StateFlow]
    O --> I
    I -->|Drag gesture > scaledTouchSlop| P[OverlayDragClampHelper: clamp to WindowMetrics bounds]
    I -->|Tap btnBusClose or Notification Close| Q[stopSelf -> cancel polling & removeView safely]
```

---

## Concrete Architectural Decisions

1. **Package Organization:** Place all Bus 40 feature classes in `com.skul9x.locateshare.bus` to stay cleanly decoupled from the existing Supabase sync code (`com.skul9x.locateshare.network`).
2. **SDK & Dependencies:**
   - Baseline: `minSdk = 24`, `compileSdk = 35`, `targetSdk = 35` (Android 15).
   - Reuse existing `com.squareup.okhttp3:okhttp:4.12.0` and `com.google.code.gson:gson` (already bundled via `retrofit2:converter-gson:2.9.0`).
   - Reuse `android:usesCleartextTraffic="true"` already declared in `app/src/main/AndroidManifest.xml` for `http://timbus.vn`.
   - Add `androidx.lifecycle:lifecycle-service:2.6.2` (matching existing `lifecycle-runtime-ktx:2.6.2`) for `LifecycleService` + `lifecycleScope`.
3. **Android 14/15 Foreground Service Compliance:**
   - Declare `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, and `POST_NOTIFICATIONS` in `AndroidManifest.xml`.
   - Declare `<service android:name=".bus.Bus40OverlayService" android:exported="false" android:foregroundServiceType="specialUse">` with mandatory `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" ... />`.
   - Call `ServiceCompat.startForeground(...)` with `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on API 34+.
   - Always launch the service from direct user interaction inside foreground `CarActivity`, wrapped in `try/catch` to handle `ForegroundServiceStartNotAllowedException` gracefully on Android 15+.
4. **WindowManager Overlay & Drag Behavior:**
   - Use `TYPE_APPLICATION_OVERLAY` on API 26+ (fallback `TYPE_PHONE` on API 24–25) with `FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_IN_SCREEN` so Google Maps retains touch and keyboard focus.
   - Disambiguate drag vs. click using `ViewConfiguration.get(context).scaledTouchSlop` inside `OverlayDragClampHelper`.
   - Clamp coordinates against `WindowManager.currentWindowMetrics.bounds` (API 30+) or `DisplayMetrics` (API 24–29) during drag and `onConfigurationChanged`.
5. **Overlay Persistence Rule:** `CarActivity.onDestroy()` / `handleDestroy()` must **not** stop `Bus40OverlayService`. The overlay persists across screen transitions and app switches until the user taps `✕` or the notification **Đóng** action.
6. **Testing Strategy (Matches Existing Repo Pattern):**
   - Pure-JVM JUnit 4 (`testOptions.unitTests.isReturnDefaultValues = true`), `kotlinx-coroutines-test`, fake interfaces, and `javax.xml.parsers.DocumentBuilderFactory` XML verification (no Robolectric or Mockito needed).
   - Exactly **one comprehensive test file per phase**, preserving all 86 existing unit tests with zero regressions.

---

## Phases

| Phase | Name | Scope Summary | Status | File |
| :--- | :--- | :--- | :--- | :--- |
| **01** | TimBus Domain & HTTP Client | Pure-Kotlin models, polymorphic parser, route-40 filter, formatters, OkHttp primary/fallback client | ✅ Completed | [phase-01-timbus-domain-and-client.md](phase-01-timbus-domain-and-client.md) |
| **02** | Overlay Controller & Polling Engine | 20s `StateFlow` polling controller, drag/clamp math helper, dark-mode floating overlay XML & drawables | ✅ Completed | [phase-02-overlay-controller-and-polling-engine.md](phase-02-overlay-controller-and-polling-engine.md) |
| **03** | Floating Overlay Foreground Service | `LifecycleService` + `specialUse` FGS, `WindowManager` lifecycle/drag/orientation, `OverlayPermissionHelper`, Manifest & Gradle | ✅ Completed | [phase-03-floating-overlay-foreground-service.md](phase-03-floating-overlay-foreground-service.md) |
| **04** | CarActivity Integration | `btnBus40` in `activity_car.xml`, overlay & notification permission flow, safe FGS launch, `STRUCTURE.md` update | ✅ Completed | [phase-04-car-activity-integration.md](phase-04-car-activity-integration.md) |
