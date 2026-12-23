# Plan: LocateShare v2 — Floating Bus 40 (Mobile + Dual Stations + OnePlus 13R), Mobile Material 3 UI/UX & Supabase Performance

**Created:** 2026-12-23 08:12  
**Status:** ✅ Completed  
**Target Project:** `LocateShare` (`com.skul9x.locateshare`, `minSdk = 24`, `compileSdk = 35`, `targetSdk = 35`)  
**Target Device Focus:** OnePlus 13R (`6.78"`, `2780 × 1264`, `19.8:9`, centered punch-hole, `1–120Hz` LTPO AMOLED, OxygenOS 15 / Android 15) with full Car Mode backward compatibility  
**Source Brief:** [BRIEF.md](../../docs/BRIEF.md)

---

## Overview

LocateShare v2 builds on the completed v1 Floating Bus 40 Tracker (Phases 01–04 for `CarActivity` and Aeon Mall station `1816`) by delivering three cohesive pillars:

1. **Supabase Performance & Reliability:** Eliminate the `CarActivity` startup double-fetch, enforce bounded OkHttp timeouts with shared connection pooling across Supabase and `LocationParser`, trim PostgREST payloads (`select=` projections and `Prefer: return=minimal` mutations), introduce short-lived favorites caching with mutation invalidation, guard `SettingsActivity` against duplicate concurrent mutations, make `RetrofitClient` thread-safe, and convert `AppLogger` into a thread-safe bounded ring buffer.
2. **Floating Bus 40 v2 (Mobile + Dual Stations + OnePlus 13R Optimization):** Add dual-station tracking for **BV K Hà Nội (`176`)** and **Aeon Mall Long Biên (`1816`)** with race-safe switching and persistence, optimize the floating overlay for OnePlus 13R (safe-inset clamping avoiding punch-hole/status/gesture bars, collapsible Compact Pill ↔ Expanded Card, smooth magnetic edge snapping with `12–16dp` safe margin, bounded `setSystemGestureExclusionRects`, responsive portrait/landscape widths, and per-orientation position persistence), and extract a shared permission/launch coordinator reusable across `CarActivity`, `MainActivity`, and `PhoneActivity`.
3. **Mobile Material 3 AMOLED Edge-to-Edge UI/UX:** Unify `MainActivity`, `PhoneActivity`, and `SettingsActivity` under a cohesive Material 3 AMOLED Dark theme with Android 15 edge-to-edge inset compliance (`systemBars`, `displayCutout`, `ime`), one-handed thumb-zone ergonomics for tall `19.8:9` screens, direct Bus 40 controls and station quick-selection on mobile, a manual clipboard paste-and-send workflow in `PhoneActivity`, and modernized `SettingsActivity` forms with loading/empty states and an OxygenOS/Android battery-optimization settings shortcut.

---

## Dependency Flow

```mermaid
flowchart TD
    P1["Phase 01: Supabase Performance & Reliability"]
    P2["Phase 02: Bus 40 Dual-Station & Geometry Engine"]
    P3["Phase 03: OnePlus 13R Overlay Service & Shared Launcher"]
    P4["Phase 04: Mobile UI/UX (MainActivity & PhoneActivity)"]
    P5["Phase 05: Settings UX Upgrade & Documentation"]

    P2 --> P3
    P1 --> P4
    P3 --> P4
    P1 --> P5
    P4 --> P5
```

- **Phase 01** and **Phase 02** have no mutual dependencies and can be executed in parallel.
- **Phase 03** builds on Phase 02's dual-station models, race-safe controller, presentation mapping, and safe-inset/edge-snap geometry math.
- **Phase 04** builds on Phase 01's optimized networking/`LocationParser` and Phase 03's shared Bus 40 launcher and station state.
- **Phase 05** builds on Phase 01's favorites cache/mutation guards and Phase 04's Material 3 AMOLED design tokens and URL/clipboard helpers.

---

## Phases

| Phase | Name | Scope Summary | Dependencies | Status | Comprehensive Test File | File |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **01** | Supabase Performance & Reliability | Double-fetch guard, bounded timeouts & shared OkHttp pool, minimal PostgREST queries/mutations, favorites cache, mutation guard, thread-safe client & bounded logger | None | ✅ Completed | `app/src/test/java/com/skul9x/locateshare/network/SupabasePerformanceAndReliabilityTest.kt` | [phase-01-supabase-performance-and-reliability.md](phase-01-supabase-performance-and-reliability.md) |
| **02** | Bus 40 Dual-Station & Geometry Engine | Pure-JVM dual-station catalog (`176` & `1816`), race-safe switching, compact pill & dynamic station presentation, safe-inset clamping, magnetic edge-snap & responsive width math | None | ✅ Completed | `app/src/test/java/com/skul9x/locateshare/bus/Bus40DualStationAndGeometryTest.kt` | [phase-02-bus40-dual-station-and-geometry-engine.md](phase-02-bus40-dual-station-and-geometry-engine.md) |
| **03** | OnePlus 13R Overlay Service & Shared Launcher | Overlay dual-station switcher, Compact Pill ↔ Expanded Card, real safe insets & cutout handling, 120Hz edge snap, gesture exclusion rects, per-orientation persistence, shared launcher & `CarActivity` adoption | Phase 02 | ✅ Completed | `app/src/test/java/com/skul9x/locateshare/bus/OnePlus13ROverlayAndLauncherTest.kt` | [phase-03-oneplus13r-overlay-service-and-shared-launcher.md](phase-03-oneplus13r-overlay-service-and-shared-launcher.md) |
| **04** | Mobile UI/UX (`MainActivity` & `PhoneActivity`) | Unified Material 3 AMOLED Dark tokens, Android 15 edge-to-edge insets, thumb-zone `MainActivity` with Bus 40 quick status & segmented auto-launch, dual-flow `PhoneActivity` with manual paste-and-send & Bus 40 launch | Phases 01, 03 | ✅ Completed | `app/src/test/java/com/skul9x/locateshare/MobileMainAndPhoneUiTest.kt` | [phase-04-mobile-ui-ux-main-and-phone.md](phase-04-mobile-ui-ux-main-and-phone.md) |
| **05** | Settings UX Upgrade & Documentation | Material 3 `TextInputLayout` with paste trigger, mutation loading/empty states, IME/inset handling across portrait & landscape, battery-optimization shortcut, `STRUCTURE.md` & `CHANGELOG.md` sync | Phases 01, 04 | ✅ Completed | `app/src/test/java/com/skul9x/locateshare/SettingsUxAndInsetsTest.kt` | [phase-05-settings-ux-upgrade-and-docs.md](phase-05-settings-ux-upgrade-and-docs.md) |

---

## Cross-Cutting Best-Practice Guardrails

- **Android 15 (`targetSdk = 35`) Compliance:** Mandatory edge-to-edge via `enableEdgeToEdge()` and dynamic `WindowInsetsCompat` (`systemBars`, `displayCutout`, `ime`); `specialUse` Foreground Service launched only from foreground user interactions with graceful exception handling; bounded `setSystemGestureExclusionRects` respecting the 200dp-per-edge system cap.
- **OxygenOS 15 / OnePlus 13R Ergonomics:** Safe margins (`12–16dp`) away from edge Back gestures and Smart Sidebar, centered punch-hole clearance, AMOLED dark surface contrast, and optional user-initiated battery-optimization settings shortcut.
- **PostgREST & OkHttp Efficiency:** Explicit `select=` column projection, `Prefer: return=minimal` for mutations with safe response closing, finite timeouts, shared `ConnectionPool`, and short-lived invalidatable favorites caching.
- **Testing Discipline:** Follow the repository's pure-JVM JUnit 4 convention (`isReturnDefaultValues = true`), `kotlinx-coroutines-test`, fake collaborators, and `DocumentBuilderFactory` XML verification (no Robolectric or Mockito). Each phase introduces **exactly one** comprehensive test file while maintaining zero regressions across all existing unit tests.
- **Separation of Plan and Implementation:** Each phase defines objectives, scope, requirements, constraints, dependencies, acceptance criteria, and its single test file so the implementing agent can choose idiomatic implementation details within the existing architecture.
