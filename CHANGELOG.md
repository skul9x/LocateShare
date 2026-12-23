# Changelog

## [2026-12-23] — LocateShare v2
### Added
- **Phase 01 — Supabase Performance & Reliability:** Added generation-guarded `FavoritesCache` (60s TTL, singleflight `Mutex`), `FavoritesMutationGuard`, `FavoritesLocalSync`, explicit PostgREST `select=` projections, `Prefer: return=minimal` `Response<Unit>.ensureSuccessful()` mutations, thread-safe `by lazy` `RetrofitClient` with bounded timeouts (`5s/6s/10s`) and shared auth-free `baseOkHttpClient` pool for `LocationParser`, `CarActivity` in-flight fetch guard, bounded synchronized `AppLogger` ring buffer (200 entries), and comprehensive test suite `SupabasePerformanceAndReliabilityTest.kt`.
- **Phase 02 — Bus 40 Dual-Station & Geometry Engine:** Added `BusStation` catalog supporting **BV K Hà Nội (`176`)** and **Aeon Mall Long Biên (`1816`)**, race-safe `BusOverlayController.switchStation()` (Job cancellation + generation counter), `TimBusParser.formatCompactEta`, dynamic `OverlayUiPresentation` with compact pill text, `OverlaySafeInsets` clamping, magnetic edge-snap math (`12–16dp` safe margin), responsive portrait/landscape widths, and `Bus40DualStationAndGeometryTest.kt`.
- **Phase 03 — OnePlus 13R Overlay Service & Shared Launcher:** Upgraded `Bus40OverlayService` with dual-station switcher chips (`BV K` | `Aeon`), collapsible Compact Pill (`46dp`) ↔ Expanded Card mode, `WindowMetrics` systemBars/displayCutout insets with `SHORT_EDGES` cutout mode (API 28+), 120Hz `ValueAnimator` magnetic edge snapping, bounded `OverlayExclusionRect` (`<=200dp`/edge, API 29+), per-orientation persistence via `Bus40OverlayPreferences`, shared `Bus40OverlayLauncher` / `AndroidBus40OverlayHost` adopted by `CarActivity`, updated `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, and `OnePlus13ROverlayAndLauncherTest.kt`.
- **Phase 04 — Mobile UI/UX (`MainActivity` & `PhoneActivity`):** Unified Material 3 AMOLED Dark theme tokens (`values` & `values-night`, preserving `Theme.LocateShare.FloatingDialog`), Android 15 `enableEdgeToEdge()` + `systemBars`/`displayCutout`/`ime` insets, pure-JVM `MapsUrlHelper`, Thumb-Zone `MainActivity` dashboard (Bus 40 status card, station quick-select chips, `MaterialButtonToggleGroup` segmented auto-launch), dual-flow dark AMOLED `PhoneActivity` (eliminating `#F5F5F5` flash, adding manual clipboard paste-and-send workspace with duplicate-submit guard), and `MobileMainAndPhoneUiTest.kt`.
- **Phase 05 — Settings UX Upgrade & Documentation:** Upgraded `SettingsActivity` portrait & landscape layouts to cohesive Material 3 AMOLED Dark (preserving all legacy root attributes, required IDs, and `rvFavorites.isNestedScrollingEnabled = false`), added `TextInputLayout` wrappers around `etFavName`/`etFavUrl`, one-tap clipboard paste, `FavoriteFormValidator`, loading indicator (`LinearProgressIndicator`), empty state, `FavoriteAdapter.setActionsEnabled`, AMOLED `item_favorite.xml` and `dialog_edit_favorite.xml`, safe `BatteryOptimizationHelper` fallback shortcut for OxygenOS 15 / Android, synchronized `STRUCTURE.md` and `CHANGELOG.md`, and added `SettingsUxAndInsetsTest.kt`.

### Changed
- Removed redundant `withContext(Dispatchers.IO)` wrappers around Retrofit `suspend` calls and updated `CarActivityFloatingCardPopupTest` and `SupabaseIntegrationTest` for `Response<Unit>` mutations.

## [2026-12-08]
### Added
- **Floating Bus 40 Tracker (v1, Phases 01–04):** Implemented TimBus domain models (`TimBusModels.kt`), polymorphic Gson parser & Route 40/40CT matcher (`TimBusParser.kt`), primary/fallback OkHttp client (`TimBusClient.kt`), polling controller & drag clamp helper, `Bus40OverlayService` (`specialUse` FGS), and `CarActivity` integration.

## [2026-03-30]
### Added
- Khởi tạo hệ thống quản lý kiến thức `.brain/` (brain.json, session.json).
- Cấu trúc thư mục tài liệu `docs/`.

### Info
- Phân tích và hiểu cấu trúc dự án LocateShare.
- Chức năng: Chia sẻ địa điểm từ Google Maps lên màn hình ô tô Android.
