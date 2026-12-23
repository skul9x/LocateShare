# 💡 BRIEF: LocateShare v2 — Floating Bus 40 (Mobile + 2 Trạm + OnePlus 13R), Mobile UI/UX Material 3 & Tối ưu Supabase

**Ngày tạo:** 2026-12-23  
**Nền tảng kế thừa (Baseline):** v1 (`CarActivity` + trạm Aeon Mall Long Biên `1816`, Phases 01–04) đã hoàn thành.

---

## 1. VẤN ĐỀ CẦN GIẢI QUYẾT

### (A) Floating Bus 40 chưa đủ cho nhu cầu thực tế trên điện thoại
1. **Thiếu trên giao diện Mobile:** Hiện tại nút mở cửa sổ nổi Bus 40 chỉ có trong `CarActivity`, chưa có trên giao diện điện thoại (`MainActivity` / `PhoneActivity`). Khi đi xe buýt, người dùng phải mở nhầm sang chế độ Xe Hơi chỉ để bật tracker.
2. **Chỉ hỗ trợ 1 trạm cố định:** Hệ thống đang hardcode trạm Aeon Mall Long Biên (`StationID = 1816`), chưa hỗ trợ trạm **BV K Hà Nội (`StationID = 176`)** cho chiều ngược lại / theo dõi cả 2 đầu tuyến.
3. **Chưa tối ưu cho màn hình dọc OnePlus 13R (OxygenOS 15 / Android 15):** Floating window v1 thiết kế ưu tiên màn ngang trên xe (`260dp` cố định, clamp theo raw screen bounds `0..W/H`, khởi tạo `y = 16dp`). Trên OnePlus 13R (6.78" 1.5K 2780×1264, tỉ lệ 19.8:9 hẹp, camera đục lỗ giữa trên, OxygenOS 15 edge-to-edge), overlay dễ đè lên punch-hole / status bar / thanh cử chỉ, xung đột vuốt Back cạnh màn hình hoặc Smart Sidebar, và chiếm nhiều diện tích khi mở song song ứng dụng khác.

### (B) Giao diện Mobile thiếu đồng bộ & chưa thân thiện 1 tay
1. **Thiếu Edge-to-Edge chuẩn Android 15 (`targetSdk = 35`):** `MainActivity` và `PhoneActivity` chưa gọi `enableEdgeToEdge()` / `OnApplyWindowInsetsListener` → dễ bị cấn status bar, camera đục lỗ và thanh cử chỉ dưới đáy trên OnePlus 13R.
2. **Lệch tông Dark/Light giữa các màn hình:** `MainActivity` dùng nền gradient tối, `SettingsActivity` nền dark `#121212`, nhưng `PhoneActivity` (`activity_phone.xml`) lại nền trắng `#F5F5F5` rất chói trên màn AMOLED.
3. **Chưa tối ưu thao tác 1 tay (Thumb-Zone) trên màn 6.78" 19.8:9:** `MainActivity` dùng `Button` + `RadioGroup` cũ, thiếu thẻ trạng thái nhanh (Bus 40 đang bật hay tắt, trạm nào). `PhoneActivity` trống trải khi mở trực tiếp (không dán/gửi link thủ công được, không có nút Bus 40). `SettingsActivity` thiếu nút Paste link nhanh, nút quay lại trên góc trái khó với 1 tay, thiếu loading/empty state.

### (C) Hiệu năng & độ ổn định flow lấy/ghi dữ liệu Supabase còn lỗi
1. **Double-fetch `GET current_location` ngay khi mở `CarActivity`:** `onCreate()` gọi `fetchCurrentLocation()`, ngay sau đó `onResume()` chạy `handleResume()` khi request đầu chưa kịp xong (`lastSuccessfulFetchTime == 0L`) → bắn **2 request song song** mỗi lần mở màn hình.
2. **Thiếu timeout trên `OkHttpClient` (`RetrofitClient` & `LocationParser`):** Đang dùng timeout mặc định (không đặt `callTimeout`, mỗi pha 10s), dễ treo lâu khi mạng 4G/Wi-Fi xe yếu.
3. **Dư payload & nguy cơ leak `ResponseBody`:** Interceptor luôn gắn `Prefer: return=representation` cho mọi request nhưng `PATCH`/`POST`/`DELETE` bỏ qua không đọc/đóng `ResponseBody`; các `GET` vẫn dùng `select=*` thay vì chỉ định cột cần thiết.
4. **Thừa round-trip & thiếu chống double-click trong `SettingsActivity`:** `toggleStar()` gửi 3 request tuần tự (`unstarAll` → `updateFavorite` → `getFavorites`); mọi thao tác thêm/sửa/xóa đều reload lại cả list và không khóa nút khi đang gửi (dễ trùng dữ liệu khi bấm đúp).
5. **Thiếu cache cho `Favorites`:** Mỗi lần mở popup Favorites ở `CarActivity` đều phải chờ mạng mới hiện.
6. **`RetrofitClient` & `AppLogger` chưa an toàn:** `getClient()` check null không đồng bộ, `getApiService()` tạo proxy mới mỗi lần gọi; `AppLogger` dùng `StringBuilder` không khóa và không giới hạn dung lượng bộ nhớ.

---

## 2. GIẢI PHÁP ĐỀ XUẤT

### 2.1. Floating Bus 40 v2 (Mobile + 2 Trạm + Tối ưu OnePlus 13R)
- **Dùng chung trên Mobile UI & Car UI:**
  - Tách logic kiểm tra/xin quyền (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`) và khởi chạy/refresh `Bus40OverlayService` ra helper dùng chung (VD: `Bus40OverlayLauncher`).
  - Gắn nút mở Floating Bus 40 lên cả `MainActivity` (`activity_main.xml`) và `PhoneActivity` (`activity_phone.xml`), giữ nguyên trên `CarActivity` (`activity_car.xml`).
- **Hỗ trợ 2 điểm Bus tuyến 40 (`176` & `1816`):**
  - Định nghĩa model `BusStation`:
    - `BV_K` — `stationId = 176`, tên đầy đủ `"BV K Hà Nội"`, nhãn ngắn `"BV K"`.
    - `AEON_MALL` — `stationId = 1816`, tên đầy đủ `"Aeon Mall Long Biên"`, nhãn ngắn `"Aeon"`.
  - Thêm chip/pill chuyển trạm 1 chạm (`BV K` | `Aeon`) ngay trên Floating Window + lưu trạm chọn gần nhất vào `SharedPreferences`.
  - Cập nhật động tiêu đề, notification và thông báo trạng thái theo trạm đang chọn (bỏ hardcode `"trạm 1816"`).
  - Gắn `stationId` vào `BusUiState` và hủy request cũ ngay khi đổi trạm để tránh race condition hiển thị nhầm dữ liệu.
- **Tối ưu Floating Window cho OnePlus 13R (OxygenOS 15 / Android 15):**
  - *Safe Insets & Display Cutout:* Trên API 30+, lấy safe insets từ `WindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())` để clamp tọa độ khởi tạo & kéo thả (tránh punch-hole giữa trên, status bar, thanh cử chỉ đáy). Đặt `layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (API 28+).
  - *Collapsible Compact Pill (Thu gọn 1 chạm):* Thu gọn thẻ đầy đủ thành viên thuốc nhỏ gọn (VD: `🚌 40 • 3p`, cao khoảng `44–48dp`), chạm 1 lần để bung lại thẻ đầy đủ.
  - *Magnetic Edge Snap (120Hz) & Chống xung đột cử chỉ OxygenOS:* Thả tay sau khi kéo tự hút mượt về cạnh trái/phải gần nhất với lề an toàn `12–16dp` (tránh Back gesture và Smart Sidebar); dùng `SpringAnimation` (hoặc nội suy mượt 120Hz) và `setSystemGestureExclusionRects` (API 29+) giới hạn đúng bounding box overlay.
  - *Responsive Sizing & AMOLED Dark UI:* Độ rộng tự co giãn theo hướng màn hình (dọc điện thoại `~228–240dp`, tối đa `~68%` bề rộng; ngang/Car `260dp`); nền tối AMOLED + viền tương phản cao dễ đọc ngoài trời (1,600 nits HBM); nhớ vị trí kéo thả theo từng hướng màn hình.
  - *Tuân thủ Android 15 & OxygenOS Battery:* Tiếp tục start Foreground Service (`specialUse`) từ Activity foreground với `try/catch` chống `ForegroundServiceStartNotAllowedException`; bổ sung gợi ý/lối tắt mở cài đặt bỏ tối ưu pin để giảm tình trạng OxygenOS/ColorOS kill nền.

### 2.2. Nâng cấp UI/UX Mobile (Material 3 + AMOLED + Android 15 Edge-to-Edge)
- **Đồng bộ AMOLED Dark Theme (Material 3):**
  - Thống nhất bảng màu tối dịu mắt cho cả `MainActivity`, `PhoneActivity`, `SettingsActivity`.
  - Bật `enableEdgeToEdge()` và xử lý đầy đủ `WindowInsetsCompat.Type.systemBars()`, `displayCutout()`, và `ime()` (bàn phím ảo không che ô nhập).
- **`MainActivity` theo bố cục Thumb-Zone (1 tay cho 6.78" 19.8:9):**
  - *Phần trên:* Header gọn + Quick Status Card (hiển thị trạng thái Floating Bus 40 đang bật/tắt & trạm hiện tại `BV K 176` / `Aeon 1816`).
  - *Vùng ngón cái (nửa dưới):* Card/nút Material ≥ `52–56dp`: **🚌 Floating Bus 40**, **📱 Chế độ Điện Thoại**, **🚗 Chế độ Xe Hơi**.
  - Đổi `RadioGroup` auto-launch sang `MaterialButtonToggleGroup` (Segmented Button).
  - Bổ sung lối tắt **Cài đặt / Ưa thích** & **Xem Logs** gọn gàng.
- **`PhoneActivity` hoàn chỉnh cho cả 2 luồng sử dụng:**
  - Giữ luồng **Share-to-Send** từ Google Maps tự động, nhanh gọn, phản hồi trạng thái rõ ràng.
  - Khi **mở trực tiếp:** thêm ô nhập/dán nhanh link từ **Clipboard** & nút **Gửi**, kèm nút **Bật Floating Bus 40**.
- **`SettingsActivity` hiện đại & dễ thao tác:**
  - `MaterialToolbar` chuẩn (hỗ trợ điều hướng gọn), `TextInputLayout` có nút **Paste 1 chạm** cho link Google Maps.
  - Nút lưu có loading state (khóa bấm đúp), và **empty state** rõ ràng khi chưa có địa điểm ưa thích.

### 2.3. Tối ưu Performance & Độ ổn định Flow Supabase
- **Fix double-fetch `CarActivity`:** Bổ sung in-flight `Job` guard / hợp nhất trigger ở 1 điểm lifecycle để không bắn 2 request `GET current_location` song song khi vừa mở màn hình.
- **Cấu hình timeout chặt & dùng chung `OkHttpClient`:**
  - Đặt `connectTimeout(5s)`, `readTimeout(6s)`, `callTimeout(10s)` cho client Supabase.
  - Chia sẻ chung `OkHttpClient` (`ConnectionPool`) với `LocationParser` qua `.newBuilder().followRedirects(false).followSslRedirects(false)`.
- **Giảm payload & tránh leak `ResponseBody`:**
  - Dùng `Prefer: return=minimal` và kiểu trả về `Response<Unit>` cho các lệnh `PATCH`/`POST`/`DELETE` (hoặc cấu hình header per-endpoint thay vì ép `return=representation` toàn cục).
  - Giới hạn cột trong query `GET` (`select=url,name,updated_at` cho `current_location`, `select=url` cho `getStarredFavorite`, `select=id,name,url,is_starred,created_at` cho `getFavorites`).
- **Tối ưu `SettingsActivity`:**
  - Khóa nút & hiện loading trong lúc mutate (chống bấm đúp).
  - Cập nhật danh sách cục bộ (optimistic/local update) sau khi thêm/sửa/xóa/star thành công thay vì bắt buộc reload toàn bộ danh sách mỗi lần; cân nhắc gộp `toggleStar` thành 1 RPC nếu backend hỗ trợ.
- **Cache `Favorites` & tinh gọn Coroutines:**
  - Bổ sung cache ngắn hạn (in-memory hoặc OkHttp disk cache + ETag, invalidate khi mutate ở `SettingsActivity`) để popup Favorites ở `CarActivity` mở tức thì (stale-while-revalidate).
  - Lược bỏ `withContext(Dispatchers.IO)` thừa quanh các lời gọi Retrofit `suspend`.
- **Thread-safety & giới hạn bộ nhớ:**
  - Đổi `RetrofitClient` sang Kotlin `by lazy` thread-safe (tạo singleton `ApiService`).
  - Đổi `AppLogger` sang ring buffer đồng bộ giới hạn (~200 dòng) để tránh race condition và phình RAM.

---

## 3. ĐỐI TƯỢNG & NGỮ CẢNH SỬ DỤNG
- **Primary:** Người dùng cá nhân dùng **OnePlus 13R** (OxygenOS 15 / Android 15, màn hình 6.78" 2780×1264, tỉ lệ 19.8:9) — vừa gửi/quản lý địa điểm qua LocateShare, vừa theo dõi xe buýt tuyến 40 giữa **BV K Hà Nội (`176`)** và **Aeon Mall Long Biên (`1816`)**.
- **Secondary:** Màn hình xe Android ở chế độ `CarActivity` (duy trì tương thích ngược `minSdk = 24`, `targetSdk = 35`).

---

## 4. NGHIÊN CỨU BEST PRACTICES

### 4.1. Thông số màn hình OnePlus 13R & tác động thiết kế
| Thông số | Giá trị | Tác động tới UI & Floating Overlay |
|----------|---------|-------------------------------------|
| Kích thước & độ phân giải | 6.78", 2780 × 1264 (1.5K) | Tỉ lệ cao và hẹp → cần mode thu gọn Pill, rộng dọc `228–240dp`, ưu tiên Thumb-Zone |
| Tỉ lệ màn hình | 19.8:9 | Chiều ngang hẹp → nút chip `BV K` / `Aeon` cùng hàng, đặt action chính ở nửa dưới màn |
| Mật độ điểm ảnh | ~450 PPI | Quy đổi mọi kích thước, margin, snap threshold theo `dp` động |
| Camera trước | Punch-hole giữa phía trên | Bắt buộc tính `displayCutout()` insets cho cả Activity và Overlay |
| Tấm nền & tần số quét | 1–120Hz LTPO ProXDR AMOLED (1,600 nits HBM) | Đồng bộ Dark AMOLED tránh chói; edge snap mượt bằng animation vật lý |
| Hệ điều hành | OxygenOS 15 (Android 15, API 35) | Edge-to-edge mặc định, FGS `specialUse` chặt, tránh Smart Sidebar / Back gesture & kill nền |

### 4.2. Best Practices cho `SYSTEM_ALERT_WINDOW` (Android 15 / OxygenOS 15)
| Hạng mục | Best Practice | Lý do / Lợi ích |
|----------|--------------|-----------------|
| Edge-to-Edge & Insets | Đọc `systemBars() or displayCutout()` từ `WindowMetrics` | Không bị che nút đóng/refresh bởi punch-hole hoặc thanh cử chỉ |
| Foreground Service (API 35) | Start từ Activity foreground, `startForeground()` ngay trong `onStartCommand()` | Tránh `ForegroundServiceStartNotAllowedException` / timeout crash |
| Collapsible Overlay | Thẻ đầy đủ ↔ Compact Pill (`44–48dp`) | Giảm che khuất app khác trên màn điện thoại 19.8:9 |
| Magnetic Edge Snap | Snap mép trái/phải với margin `12–16dp` + `SpringAnimation` | Không lơ lửng giữa màn, không cấn Back gesture / Smart Sidebar |
| Gesture Exclusion | `setSystemGestureExclusionRects()` đúng bounding box (≤ 200dp/cạnh) | Kéo overlay gần cạnh mượt, hạn chế kích hoạt nhầm cử chỉ Back |
| OxygenOS Background Kill | Lối tắt/gợi ý tắt Battery Optimization | Giảm tình trạng OxygenOS/ColorOS tự dừng service chạy nền |

### 4.3. Best Practices cho Mobile UI/UX (Android 15 & Material 3)
| Hạng mục | Best Practice | Lý do / Lợi ích |
|----------|--------------|-----------------|
| Edge-to-Edge toàn app | `enableEdgeToEdge()` + tách nền tràn viền và nội dung có inset | Tuân thủ chuẩn SDK 35, không cắt chữ ở mọi màn (`Main`, `Phone`, `Settings`) |
| Thumb-Zone Ergonomics | Nút chính ≥ `52–56dp` ở nửa dưới; tránh nút nhỏ sát mép trên | Dễ dùng 1 tay trên điện thoại dài 6.78" khi đang di chuyển |
| Input & IME Insets | `TextInputLayout` có nút Paste + padding theo `ime()` | Dán link Maps nhanh 1 chạm, bàn phím không che nút Gửi/Lưu |
| Consistent Dark Surface | Thống nhất Material 3 Dark AMOLED ở mọi màn | Tránh "chớp trắng" khi chuyển từ `MainActivity` sang `PhoneActivity` |

### 4.4. Best Practices cho Supabase PostgREST + OkHttp / Retrofit
| Hạng mục | Best Practice | Lý do / Lợi ích |
|----------|--------------|-----------------|
| Minimal Queries & Headers | `select=` đúng cột cần + `Prefer: return=minimal` cho mutation | Giảm băng thông, bỏ overhead serialize và tránh leak `ResponseBody` |
| Shared OkHttp & Timeouts | 1 `OkHttpClient` dùng chung `ConnectionPool`, timeout chặt `5s/6s/10s` | Kết nối nhanh hơn (tái sử dụng TLS), không treo UI khi mạng xe yếu |
| In-flight Guard & Cache | Guard chống duplicate request + cache ngắn hạn / ETag (`304 Not Modified`) | Popup Favorites mở tức thì, không bắn double-fetch khi mở `CarActivity` |
| Safe Concurrency & Logging | `by lazy` singleton cho Retrofit; ring buffer đồng bộ cho logs | Tránh race condition, không tốn RAM khi chạy lâu |

---

## 5. TÍNH NĂNG

### 🚀 MVP (Bắt buộc có — gồm đủ 3 trụ cột)

**Trụ cột 1 — Floating Bus 40 v2 (Mobile + 2 Trạm + OnePlus 13R):**
- [ ] Helper dùng chung `Bus40OverlayLauncher` + nút mở Floating Bus 40 trên `MainActivity`, `PhoneActivity`, `CarActivity`.
- [ ] Hỗ trợ 2 trạm **BV K Hà Nội (`176`)** & **Aeon Mall Long Biên (`1816`)** với chip chuyển trạm 1 chạm ngay trên Floating Window + nhớ trạm gần nhất.
- [ ] Safe Insets clamping (tránh punch-hole, status bar, thanh cử chỉ trên OnePlus 13R / Android 15).
- [ ] Chế độ thu gọn/bung: Expanded Card ↔ Compact Pill (`🚌 40 • Xp`).
- [ ] Magnetic Edge Snap mượt + lề an toàn `12–16dp` + `setSystemGestureExclusionRects`.
- [ ] Responsive layout dọc 19.8:9 (`228–240dp`) / ngang Car (`260dp`) + nhớ vị trí theo hướng màn hình.

**Trụ cột 2 — Tối ưu UI/UX Mobile (Material 3 + Edge-to-Edge):**
- [ ] Đồng bộ AMOLED Dark Theme Material 3 + `enableEdgeToEdge()` / `WindowInsets` (`systemBars`, `displayCutout`, `ime`) cho `MainActivity`, `PhoneActivity`, `SettingsActivity`.
- [ ] Thiết kế lại `MainActivity` theo Thumb-Zone (Quick Status Card Bus 40/trạm, nút lớn ≥ `52–56dp`, `MaterialButtonToggleGroup` thay `RadioGroup`, lối tắt Settings/Favorites & Logs).
- [ ] Nâng cấp `PhoneActivity`: giữ Share-to-Send tự động + thêm ô dán nhanh từ Clipboard & gửi thủ công + nút Bus 40.
- [ ] Nâng cấp `SettingsActivity`: `MaterialToolbar`, `TextInputLayout` có nút Paste 1 chạm, loading state khóa bấm đúp, empty state danh sách ưa thích.

**Trụ cột 3 — Performance & Độ ổn định Supabase:**
- [ ] Fix double-fetch `CarActivity` (`onCreate` + `onResume`) bằng in-flight `Job` guard / hợp nhất lifecycle.
- [ ] Timeout chặt (`5s/6s/10s`) + shared `OkHttpClient` (`ConnectionPool`) cho `RetrofitClient` & `LocationParser`.
- [ ] Chuyển `PATCH`/`POST`/`DELETE` sang `Prefer: return=minimal` + `Response<Unit>`; thu gọn `select=` các `GET`.
- [ ] Chống double-click + cập nhật list cục bộ (optimistic/local) trong `SettingsActivity`.
- [ ] Cache ngắn hạn cho `Favorites` (invalidate khi mutate) & bỏ `withContext(Dispatchers.IO)` thừa quanh Retrofit `suspend`.
- [ ] `RetrofitClient` dùng `by lazy` thread-safe; `AppLogger` dùng ring buffer đồng bộ (~200 dòng).

**Kiểm thử (JVM Unit Tests):**
- [ ] Unit tests cho `BusStation`, chuyển trạm `BusOverlayController`, safe-insets clamping & edge-snap math trong `OverlayDragClampHelper`, presentation model 2 trạm + Compact Pill.
- [ ] Unit tests cho Supabase in-flight guard, `Favorites` cache & invalidation, `RetrofitClient`/`LocationParser` config, và `AppLogger` ring buffer.
- [ ] Đảm bảo toàn bộ unit tests cũ (`CarActivity`, `Bus40Overlay`, `TimBus`, `DoubleTap`) vẫn pass không regression.

### 🎁 Phase 2 (Làm sau nếu cần)
- [ ] Chế độ xem song song cả 2 trạm cùng lúc trên cùng 1 thẻ (Dual-station compact view).
- [ ] Tự động giảm độ mờ (auto-dim ~65–70%) sau 5–10 giây không chạm để bảo vệ màn hình AMOLED.
- [ ] Kéo thả vào vùng "Thùng rác" đáy màn hình (Drop-to-Dismiss) kèm rung phản hồi (haptic feedback).
- [ ] Nút hướng dẫn tắt Battery Optimization nhanh cho OxygenOS / ColorOS trong màn hình Cài đặt.
- [ ] Gộp `toggleStar` phía backend thành 1 Supabase RPC function (giảm từ 2 request xuống 1 request).

### 💭 Backlog (Cân nhắc)
- [ ] Tự động chọn trạm gần nhất dựa trên GPS hiện tại (`176` hay `1816`).
- [ ] Cảnh báo rung/âm thanh khi xe tuyến 40 cách trạm `< 1 km` hoặc `< 3 phút`.

---

## 6. ƯỚC TÍNH SƠ BỘ & RỦI RO
- **Độ phức tạp:** **Trung bình – Khá** (nên chia rõ thành 3 nhóm/phase độc lập khi `/plan` để dễ kiểm soát, review và test từng phần).
- **Rủi ro & hướng giảm thiểu:**
  1. **OxygenOS 15 kill nền mạnh tay:** Duy trì `specialUse` Foreground Service chuẩn API 35 + bổ sung lối tắt bỏ tối ưu pin ở Phase 2 nếu thực tế bị kill.
  2. **Giới hạn `setSystemGestureExclusionRects` (≤ 200dp chiều cao mỗi cạnh theo Android):** Chỉ đăng ký đúng bounding box của overlay khi thu gọn hoặc sát cạnh.
  3. **Race condition khi đổi trạm Bus liên tục:** Hủy job cũ ngay khi đổi trạm và gắn `stationId` vào `BusUiState` để UI luôn khớp trạm đang chọn.
  4. **Tương thích unit tests `CarActivity` hiện có khi sửa `ApiService`:** Khi đổi `ResponseBody` sang `Response<Unit>` hoặc thay chữ ký hàm `ApiService`, cần cập nhật đồng bộ mock/fake trong `app/src/test/...` để tránh vỡ build test.

---

## 7. BƯỚC TIẾP THEO
→ Chạy `/plan` để lập kế hoạch thiết kế kỹ thuật chi tiết và chia phase thực thi cho cả 3 trụ cột.
