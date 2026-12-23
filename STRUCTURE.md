# 📁 LocateShare Project Structure & Component Architecture

Tài liệu này mô tả chi tiết toàn bộ cấu trúc mã nguồn, thành phần hệ thống, mối liên kết giữa các class, tài nguyên UI, và bộ kiểm thử (Test Suite) của dự án **LocateShare v2** (Floating Bus 40 Dual Stations & OnePlus 13R Optimization, Material 3 AMOLED Dark Mobile UI/UX, và Supabase Performance & Reliability).

---

## 🏗️ 1. Cấu trúc Cây Thư mục Dự án (Project File Tree)

```
LocateShare-main/
├── README.md                                   # Tài liệu giới thiệu & Hướng dẫn sử dụng chính
├── STRUCTURE.md                                # Tài liệu chi tiết kiến trúc & cấu trúc mã nguồn
├── CHANGELOG.md                                # Lịch sử thay đổi dự án (v1 -> v2)
├── build.gradle.kts                            # Gradle configuration cấp Root
├── settings.gradle.kts                         # Cấu hình Module Gradle
│
├── app/
│   ├── build.gradle.kts                        # Cấu hình dependencies, SDK version (Min: 24, Target/Compile: 35)
│   ├── proguard-rules.pro                      # Quy tắc tối ưu và bảo vệ code khi release
│   │
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml             # Khai báo Permissions, Activities, specialUse FGS (trạm 176 & 1816)
│       │   │
│       │   ├── java/com/skul9x/locateshare/
│       │   │   ├── MainActivity.kt             # Dashboard Mobile AMOLED Dark (Thumb-Zone), Bus 40 quick status/chips, segmented auto-launch
│       │   │   ├── PhoneActivity.kt            # Giao diện Gửi kép: Share-to-Send + dán/gửi link thủ công từ Clipboard + nút Bus 40
│       │   │   ├── CarActivity.kt              # Giao diện Xe: Double-tap Floating Card Popup (85% Blur), Auto Wi-Fi dismiss, nút Bus 40 dùng chung launcher
│       │   │   ├── SettingsActivity.kt         # Cài đặt AMOLED Dark: TextInputLayout + Paste, loading/empty state, mutation guard, shortcut tối ưu pin
│       │   │   │
│       │   │   ├── adapter/
│       │   │   │   ├── FavoriteAdapter.kt      # RecyclerView Adapter danh sách địa điểm ưa thích (hỗ trợ khóa nút khi mutate)
│       │   │   │   └── FavoriteCardAdapter.kt  # RecyclerView Adapter thẻ ô tô (CarActivity Floating Popup)
│       │   │   │
│       │   │   ├── bus/
│       │   │   │   ├── TimBusModels.kt         # Domain models (BusStation: BV_K 176 & AEON_MALL 1816, TimBusVehicle, BusUiState)
│       │   │   │   ├── TimBusParser.kt         # Parser JSON đa hình, bộ lọc Route 40 & formatters tiếng Việt (gồm formatCompactEta)
│       │   │   │   ├── TimBusClient.kt         # OkHttp client gọi TimBus API với cơ chế Primary/Fallback failover
│       │   │   │   ├── BusOverlayController.kt # Coroutine polling engine 20s & switchStation() chống race condition
│       │   │   │   ├── OverlayDragClampHelper.kt # Safe-inset clamping, magnetic edge-snap, responsive width & OverlayExclusionRect (<=200dp)
│       │   │   │   ├── OverlayPermissionHelper.kt# Kiểm tra quyền SYSTEM_ALERT_WINDOW / POST_NOTIFICATIONS & Window/FGS type API 24–35
│       │   │   │   ├── Bus40OverlayPreferences.kt# Lưu trạm đang chọn & tọa độ overlay theo hướng màn hình (Bus40KeyValueStore)
│       │   │   │   ├── Bus40OverlayLauncher.kt # Coordinator dùng chung cho quyền/khởi chạy/refresh/đổi trạm giữa Main, Phone, Car
│       │   │   │   └── Bus40OverlayService.kt  # LifecycleService (specialUse FGS): dual-station switcher, Compact Pill <-> Expanded Card, 120Hz edge snap
│       │   │   │
│       │   │   ├── network/
│       │   │   │   ├── ApiService.kt           # Retrofit APIs (select= projections, Prefer: return=minimal), RetrofitClient (by lazy + shared pool), AppLogger (ring buffer 200)
│       │   │   │   ├── FavoritesCache.kt       # Generation-guarded TTL cache (singleflight Mutex), FavoritesMutationGuard, FavoritesLocalSync
│       │   │   │   └── SupabaseConfig.kt       # Khai báo thông số BASE_URL và ANON_KEY
│       │   │   │
│       │   │   └── util/
│       │   │       ├── BatteryOptimizationHelper.kt # Fallback intent helper mở cài đặt tối ưu pin (OxygenOS 15 / ColorOS an toàn)
│       │   │       ├── DoubleTapHandler.kt     # Handler xử lý phân biệt Chạm đơn (Single) & Chạm đúp (Double)
│       │   │       ├── FavoriteFormValidator.kt# Pure-JVM validator & clipboard normalizer cho form địa điểm ưa thích
│       │   │       ├── LocationParser.kt       # Parser trích xuất tên địa điểm & Resolve short links (dùng chung baseOkHttpClient)
│       │   │       ├── MapsUrlHelper.kt        # Pure-JVM helper trích xuất/xác thực URL Google Maps & chuẩn hóa clipboard
│       │   │       ├── NetworkUtils.kt         # Utility kiểm tra kết nối Internet (Active Network Capabilities)
│       │   │       ├── INetworkConnectivityObserver.kt # Interface theo dõi sự thay đổi trạng thái mạng
│       │   │       ├── NetworkConnectivityObserver.kt   # Implementation theo dõi mạng qua NetworkCallback
│       │   │       └── SupabaseConnectionGuard.kt       # Guard quản lý Cooldown & phòng ngừa spam request
│       │   │
│       │   └── res/
│       │       ├── color/                      # ColorStateLists Material 3 cho station chips & segmented toggle group
│       │       ├── layout/
│       │       │   ├── activity_main.xml       # Layout Dashboard Mobile AMOLED Dark (Thumb-Zone)
│       │       │   ├── activity_phone.xml      # Layout gửi địa điểm kép (Share + Clipboard Paste) AMOLED Dark
│       │       │   ├── activity_car.xml        # Layout màn hình ô tô nhận vị trí
│       │       │   ├── activity_settings.xml   # Layout cài đặt Portrait (Material 3 AMOLED, TextInputLayout, battery shortcut)
│       │       │   ├── dialog_edit_favorite.xml# Layout dialog sửa địa điểm ưa thích (AMOLED Dark + TextInputLayout)
│       │       │   ├── dialog_favorites_card_popup.xml # Layout floating modal popup danh sách ưa thích (Car Mode)
│       │       │   ├── item_favorite.xml       # Layout phần tử địa điểm ưa thích (MaterialCardView AMOLED Dark)
│       │       │   ├── item_favorite_card.xml  # Layout thẻ Card địa điểm ô tô cảm ứng lớn (Car Popup)
│       │       │   └── view_floating_bus40.xml # Layout cửa sổ nổi Bus 40 (Compact Pill <-> Expanded Card + station switcher)
│       │       │
│       │       ├── layout-land/
│       │       │   └── activity_settings.xml   # Layout cài đặt 2 cột Landscape (AMOLED Dark, battery shortcut, scrollable list)
│       │       │
│       │       ├── drawable/                   # Vector icons & shapes (bg_floating_bus_pill*, bg_station_*, bg_status_dot_*, ic_battery_saver, ic_content_paste, ic_arrow_back, ic_bus, ic_car_mode, ic_phone_send, ic_settings, ic_logs, ic_send, ic_collapse, ic_refresh, ic_close...)
│       │       ├── values/                     # colors.xml (AMOLED palette), strings.xml, themes.xml (Theme.Material3.Dark.NoActionBar)
│       │       └── values-night/               # themes.xml đồng bộ Material 3 AMOLED Dark & Theme.LocateShare.FloatingDialog
│       │
│       └── test/java/com/skul9x/locateshare/
│           ├── CarActivityAutoDismissWifiTest.kt        # Test tự động tắt Wi-Fi Dialog khi reconnect
│           ├── CarActivityBus40IntegrationTest.kt       # Test tích hợp nút Bus 40, luồng xin quyền Overlay & khởi chạy FGS
│           ├── CarActivityFavoritesInteractionTest.kt   # Test cử chỉ chạm đúp mở Popup Favorites
│           ├── CarActivityFloatingCardPopupTest.kt      # Test tích hợp Floating Card Popup & 85% Blur trong CarActivity
│           ├── CarActivitySupabaseConnectionFailureTest.kt # Test xử lý khi Supabase lỗi kết nối
│           ├── ExampleUnitTest.kt                       # Sample test
│           ├── MobileMainAndPhoneUiTest.kt              # [v2 Phase 04] Test toàn diện Material 3 AMOLED MainActivity, PhoneActivity & MapsUrlHelper
│           ├── SettingsUxAndInsetsTest.kt               # [v2 Phase 05] Test toàn diện Settings UX, validator, mutation guard, battery helper & docs sync
│           │
│           ├── adapter/
│           │   └── FavoriteCardAdapterTest.kt           # Test RecyclerView Adapter thẻ ô tô cho Floating Popup
│           │
│           ├── bus/
│           │   ├── Bus40DualStationAndGeometryTest.kt   # [v2 Phase 02] Test dual-station (176/1816), race-safe switch, safe insets, edge snap & widths
│           │   ├── Bus40OverlayServiceAndManifestTest.kt# Test Manifest specialUse FGS, permission helper & UI mapper
│           │   ├── BusOverlayEngineAndLayoutTest.kt     # Test vòng lặp polling 20s, logic kéo/clamp & layout XML overlay
│           │   ├── OnePlus13ROverlayAndLauncherTest.kt  # [v2 Phase 03] Test OnePlus 13R overlay XML, gesture exclusion, preferences & shared launcher
│           │   └── TimBusClientAndParserTest.kt         # Test TimBus JSON parser đa hình, lọc tuyến 40 & HTTP failover
│           │
│           ├── layout/
│           │   ├── FloatingCardPopupXmlTest.kt          # Test XML layout dialog popup thẻ & item card ô tô
│           │   ├── SettingsLandscapeLayoutTest.kt       # Test XML layout cài đặt ở chế độ ngang
│           │   ├── SettingsLayoutStructureTest.kt       # Test cấu trúc View của Settings
│           │   ├── SettingsPortraitLayoutTest.kt        # Test XML layout cài đặt ở chế độ dọc
│           │   └── SettingsStatusbarInsetsTest.kt       # Test bù trừ thanh trạng thái (StatusBar Insets)
│           │
│           ├── network/
│           │   ├── SupabaseIntegrationTest.kt           # Test kết nối trực tiếp đến Supabase API
│           │   └── SupabasePerformanceAndReliabilityTest.kt # [v2 Phase 01] Test double-fetch guard, OkHttp pool/timeouts, minimal mutations, FavoritesCache & AppLogger
│           │
│           └── util/
│               ├── CarLayoutXmlTest.kt                  # Test kiểm tra thuộc tính XML của activity_car.xml
│               ├── DoubleTapHandlerTest.kt              # Unit test thuật toán phân tách Single/Double tap
│               ├── LocationParserTest.kt                # Unit test bộ tách tên địa điểm & Redirect resolver
│               ├── ManifestNetworkPermissionTest.kt     # Test kiểm tra khai báo quyền mạng trong Manifest
│               ├── NetworkConnectivityObserverTest.kt   # Test observer lắng nghe thay đổi mạng
│               ├── NetworkUtilsTest.kt                  # Test các hàm helper kiểm tra mạng
│               └── WifiSettingsIntentTest.kt            # Test khởi tạo Intent mở Cài đặt Wi-Fi
```

---

## 🧩 2. Mô tả Chi tiết Các Class Cốt Lõi (Core Components Catalog)

### A. Tầng Giao diện (Activities & UI Layer)
1. **`MainActivity.kt`**:
   - Thiết kế lại theo **Material 3 AMOLED Dark** + **Android 15 Edge-to-Edge** (`enableEdgeToEdge` + `SystemBarStyle.dark` + `WindowInsetsCompat` cho `systemBars`, `displayCutout`, `ime`).
   - Bố cục **Thumb-Zone** cho màn hình dài 19.8:9 (OnePlus 13R): thẻ trạng thái nhanh Bus 40 + chip chọn trạm **BV K (176)** / **Aeon (1816)**, nút lớn mở **Floating Bus 40** / **Chế độ Điện thoại** / **Chế độ Xe hơi**.
   - Thay `RadioGroup` bằng `MaterialButtonToggleGroup` (Segmented Button) lưu `LocateSharePrefs/default_mode` (`none`, `phone`, `car`).
   - Lối tắt nhanh **Cài đặt** và **Xem Logs** (`AppLogger.getLogs()`).
2. **`PhoneActivity.kt`**:
   - Đồng bộ nền **AMOLED Dark** (loại bỏ hoàn toàn flash trắng `#F5F5F5`) và edge-to-edge insets.
   - Hỗ trợ **2 luồng sử dụng**:
     - **Share-to-Send** tự động từ `Intent.ACTION_SEND` (`text/plain`).
     - **Dán & gửi thủ công từ Clipboard** qua `TextInputLayout` (`MapsUrlHelper`), kèm `AtomicBoolean` chống gửi trùng và nút **Floating Bus 40** dùng chung `Bus40OverlayLauncher`.
3. **`CarActivity.kt`**:
   - Bổ sung in-flight `Job` guard loại bỏ double-fetch `GET current_location` khi khởi động (`onCreate` + `onResume`).
   - Tích hợp `DoubleTapHandler` trên `btnFavorites` (chạm đơn mở vị trí mặc định ⭐ qua `FavoritesCache`, chạm đúp mở Floating Card Modal Popup làm mờ 85%).
   - Dùng chung `Bus40OverlayLauncher` để kiểm tra quyền và khởi chạy/refresh `Bus40OverlayService`.
4. **`SettingsActivity.kt`**:
   - Đồng bộ **Material 3 AMOLED Dark** trên cả `layout/activity_settings.xml` (Portrait) và `layout-land/activity_settings.xml` (Landscape) với `enableEdgeToEdge()` và `WindowInsetsCompat` (`systemBars`, `displayCutout`, `ime`).
   - Bao bọc `etFavName` và `etFavUrl` trong `TextInputLayout` kèm nút **Dán từ Clipboard** (1 chạm) và kiểm tra hợp lệ inline bằng `FavoriteFormValidator`.
   - Hiển thị `LinearProgressIndicator` khi tải/mutate, empty-state rõ ràng khi chưa có dữ liệu, khóa nút & thao tác trên `FavoriteAdapter` qua `FavoritesMutationGuard`, đồng bộ cục bộ (`FavoritesLocalSync`) và vô hiệu hóa cache (`FavoritesCache`).
   - Bổ sung thẻ **Ổn định nền cho Floating Bus 40** sử dụng `BatteryOptimizationHelper` để mở cài đặt bỏ tối ưu pin trên OxygenOS 15 / Android một cách an toàn.
   - Giữ nguyên thuộc tính legacy (`fitsSystemWindows="true"`, `rvFavorites.isNestedScrollingEnabled = false`, các ID bắt buộc).
5. **`FavoriteAdapter.kt`**:
   - Adapter AMOLED Dark (`MaterialCardView`) hiển thị địa điểm ưa thích trong `SettingsActivity`, hỗ trợ `setActionsEnabled(Boolean)` để ngăn thao tác xung đột khi đang gửi request Supabase.
6. **`FavoriteCardAdapter.kt`**:
   - Adapter thẻ xe hơi cỡ lớn (Automotive Card UI) trong Floating Modal Popup của `CarActivity`.

### B. Tầng Mạng & Cloud (Network Layer)
1. **`ApiService.kt` & `RetrofitClient` & `AppLogger`**:
   - Tối ưu PostgREST bằng `select=` column projection (`SupabaseSelect`) và `Prefer: return=minimal` trả về `Response<Unit>` kèm extension `ensureSuccessful()` đóng `errorBody()` an toàn.
   - `RetrofitClient` dùng Kotlin `by lazy` thread-safe, timeout chặt (`connectTimeout 5s`, `readTimeout 6s`, `callTimeout 10s`), tách `baseOkHttpClient` không gắn header auth để dùng chung `ConnectionPool` với `LocationParser`.
   - `AppLogger` chuyển sang ring buffer `ArrayDeque` đồng bộ giới hạn `MAX_ENTRIES = 200`.
2. **`FavoritesCache.kt`**:
   - Cache in-memory TTL ngắn hạn (`60s`) có `Mutex` singleflight chống tải trùng, `generation` counter loại bỏ kết quả cũ sau invalidation.
   - Kèm `FavoritesMutationGuard` (`AtomicBoolean`) chống bấm đúp và `FavoritesLocalSync` cập nhật danh sách cục bộ tất định cho `SettingsActivity`.
3. **`SupabaseConfig.kt`**:
   - Chứa hằng số cấu hình `BASE_URL` và `ANON_KEY`.

### C. Tầng Tiện ích & Xử lý Logic (Utilities & Logic Layer)
1. **`MapsUrlHelper.kt`**:
   - Pure-JVM helper (dựa trên `okhttp3.HttpUrl`) trích xuất URL đầu tiên từ văn bản nhiều dòng, loại dấu câu dư, nhận diện domain Google Maps, chuẩn hóa clipboard và phát hiện short link cần giải mã.
2. **`FavoriteFormValidator.kt`**:
   - Pure-JVM validator tái sử dụng `MapsUrlHelper` để kiểm tra tên/URL trong `SettingsActivity` (tạo mới & dialog sửa) và chuẩn hóa URL dán từ clipboard mà không ghi đè tên người dùng đã nhập.
3. **`BatteryOptimizationHelper.kt`**:
   - Helper thuần JVM có thể test được, xây dựng chuỗi fallback intent chuẩn (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` → `ACTION_APPLICATION_DETAILS_SETTINGS` → `ACTION_SETTINGS`) giúp hoạt động an toàn trên OxygenOS 15 / ColorOS mà không cần khai báo quyền hạn chế `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
4. **`LocationParser.kt`**:
   - Phân tích tên địa điểm và giải mã chuyển hướng HTTP short link qua `RetrofitClient.baseOkHttpClient` (dùng chung pool, không rò rỉ auth header).
5. **`DoubleTapHandler.kt`**, **`NetworkUtils.kt`**, **`INetworkConnectivityObserver.kt`**, **`NetworkConnectivityObserver.kt`**, **`SupabaseConnectionGuard.kt`**:
   - Các tiện ích xử lý chạm đúp, theo dõi mạng thời gian thực và chống spam request Supabase.

### D. Tầng Bus 40 Floating Tracker (`bus/`)
1. **`TimBusModels.kt` & `TimBusParser.kt` & `TimBusClient.kt`**:
   - Catalog **`BusStation`** hỗ trợ 2 trạm tuyến 40: **BV K Hà Nội (`176`)** và **Aeon Mall Long Biên (`1816`)**.
   - `BusUiState` gắn thông tin trạm (giữ tương thích ngược `BusUiState.Loading`), `TimBusParser.formatCompactEta` cho Compact Pill, `TimBusClient` gọi API Primary/Fallback.
2. **`BusOverlayController.kt`**:
   - Polling loop 20s phát `StateFlow<BusUiState>`, bổ sung `switchStation()` an toàn trước race condition nhờ kết hợp hủy `Job` và `requestGeneration` counter.
3. **`OverlayDragClampHelper.kt`**:
   - Toán học pure-JVM cho `OverlaySafeInsets` bất đối xứng, magnetic edge-snap (margin `12–16dp`), độ rộng co giãn theo hướng màn hình (portrait `<= 236dp / 68%`, landscape `260dp`) và `OverlayExclusionRect` giới hạn `<= 200dp`/cạnh.
4. **`Bus40OverlayPreferences.kt`**:
   - Lưu trạm được chọn gần nhất và tọa độ kéo thả theo từng hướng màn hình qua `Bus40KeyValueStore` (có thể unit test trên JVM).
5. **`Bus40OverlayLauncher.kt`**:
   - Coordinator dùng chung (`Bus40OverlayHost` / `AndroidBus40OverlayHost`) cho `MainActivity`, `PhoneActivity`, `CarActivity`: kiểm tra `SYSTEM_ALERT_WINDOW`, re-check sau khi quay về từ Settings, xin `POST_NOTIFICATIONS` không chặn, gửi `ACTION_REFRESH` / chuyển trạm hoặc start Foreground Service an toàn.
6. **`OverlayPermissionHelper.kt` & `Bus40OverlayService.kt`**:
   - `LifecycleService` (`specialUse` FGS) hỗ trợ chip đổi trạm `BV K` | `Aeon`, chế độ thu gọn **Compact Pill (`46dp`) ↔ Expanded Card**, đọc `WindowMetrics` insets & `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (API 28+), animation `ValueAnimator` magnetic edge snap 120Hz và `setSystemGestureExclusionRects` (API 29+).

---

## 🔄 3. Cơ chế & Sơ đồ Tương tác Thành phần (Key Flows)

### A. Kiến trúc Dùng chung `Bus40OverlayLauncher` (Mobile + Car)

```
[MainActivity / PhoneActivity / CarActivity]
                     │
                     ▼
        [Bus40OverlayLauncher]
   ├── Overlay đang chạy? ──(Yes)──► ACTION_REFRESH / chuyển trạm (176 ↔ 1816)
   └── Overlay chưa chạy?
         ├── Thiếu quyền Overlay ──► Mở Settings & re-check khi quay lại
         └── Đã có quyền ──────────► startForegroundService (specialUse, try/catch)
                                              │
                                              ▼
                                 [Bus40OverlayService (120Hz)]
                         (Compact Pill ↔ Expanded Card, Safe Insets)
```

### B. Tối ưu Supabase & Đồng bộ Favorites Cache

```
[CarActivity] ──► in-flight Job guard ──► GET current_location (select=url,name,updated_at)
[CarActivity Popup / Star] ──► FavoritesCache (TTL 60s, singleflight Mutex, generation guard)
[SettingsActivity CRUD] ──► FavoritesMutationGuard (AtomicBoolean)
                        ──► PATCH/POST/DELETE (Prefer: return=minimal, Response<Unit>)
                        ──► FavoritesCache.invalidate() + FavoritesLocalSync (cập nhật cục bộ)
```

---

## 🧪 4. Cấu trúc Bộ Kiểm thử (Test Suite Matrix)

Tất cả unit test chạy thuần JVM (`JUnit 4`, `isReturnDefaultValues = true`, `kotlinx-coroutines-test`, `DocumentBuilderFactory` XML parsing — không dùng Robolectric/Mockito).

| Nhóm Kiểm thử | Class Kiểm thử | Mục đích & Chi tiết |
| :--- | :--- | :--- |
| **v2 Supabase Performance & Reliability (Phase 01)** | `SupabasePerformanceAndReliabilityTest` | Double-fetch guard, OkHttp timeouts & shared pool, `select=`/`return=minimal` mutations, `FavoritesCache` coalescing & stale discard, `FavoritesMutationGuard`, `FavoritesLocalSync`, bounded thread-safe `AppLogger`. |
| **v2 Bus 40 Dual-Station & Geometry (Phase 02)** | `Bus40DualStationAndGeometryTest` | Catalog trạm `176` & `1816`, race-safe `switchStation()`, `formatCompactEta`, `OverlaySafeInsets` clamping, magnetic edge-snap & responsive width. |
| **v2 OnePlus 13R Overlay & Launcher (Phase 03)** | `OnePlus13ROverlayAndLauncherTest` | Layout dual-station/Compact Pill, `OverlayExclusionRect` (<=200dp), `Bus40OverlayPreferences`, `Bus40OverlayLauncher` & tích hợp `CarActivity`. |
| **v2 Mobile UI/UX (Phase 04)** | `MobileMainAndPhoneUiTest` | Theme Material 3 AMOLED Dark, edge-to-edge wiring `MainActivity` & `PhoneActivity`, `MapsUrlHelper`, Thumb-Zone layout & duplicate-submit guard. |
| **v2 Settings UX & Docs (Phase 05)** | `SettingsUxAndInsetsTest` | Layout portrait/landscape `TextInputLayout` & legacy IDs, `FavoriteFormValidator`, clipboard normalization, mutation guard, `BatteryOptimizationHelper` fallback & đồng bộ `STRUCTURE.md`/`CHANGELOG.md`. |
| **Gesture & Floating Popup (Car Mode)** | `DoubleTapHandlerTest` <br/> `CarActivityFloatingCardPopupTest` <br/> `FavoriteCardAdapterTest` <br/> `FloatingCardPopupXmlTest` | Chạm đơn/đúp, floating card popup 85% blur, adapter thẻ ô tô và cấu trúc XML. |
| **Network, Guard & Parser** | `NetworkConnectivityObserverTest` <br/> `NetworkUtilsTest` <br/> `CarActivityAutoDismissWifiTest` <br/> `CarActivitySupabaseConnectionFailureTest` <br/> `LocationParserTest` <br/> `SupabaseIntegrationTest` | Lắng nghe mạng, tự động ẩn dialog Wi-Fi, lỗi kết nối Supabase, giải mã short link và kiểm thử API Supabase. |
| **Legacy Bus 40 & Layout/Manifest** | `TimBusClientAndParserTest` <br/> `BusOverlayEngineAndLayoutTest` <br/> `Bus40OverlayServiceAndManifestTest` <br/> `CarActivityBus40IntegrationTest` <br/> `CarLayoutXmlTest` <br/> `SettingsLayoutStructureTest` <br/> `SettingsPortraitLayoutTest` <br/> `SettingsLandscapeLayoutTest` <br/> `SettingsStatusbarInsetsTest` <br/> `ManifestNetworkPermissionTest` <br/> `WifiSettingsIntentTest` | Đảm bảo tương thích ngược toàn bộ Bus 40 v1, quyền Manifest, Wi-Fi intent và cả 4 test layout Settings cũ. |

---

## 📄 Bản quyền (License)

Copyright © 2026 Nguyễn Duy Trường (skul9x).
