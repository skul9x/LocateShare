# 💡 BRIEF: Floating Bus 40 Tracker (Aeon Mall Long Biên - 1816)

**Ngày tạo:** 2026-12-08

---

## 1. VẤN ĐỀ CẦN GIẢI QUYẾT
Khi sử dụng LocateShare ở Chế độ Xe Hơi (`CarActivity`, thường kết hợp mở Google Maps), người dùng muốn nhanh chóng biết xe buýt tuyến 40 tại trạm Aeon Mall Long Biên (`StationID = 1816`) hiện còn cách bao nhiêu km và mấy phút nữa thì đến, và giữ thông tin này luôn hiển thị nổi trên màn hình kể cả khi chuyển sang ứng dụng khác cho đến khi tự tắt.

## 2. GIẢI PHÁP ĐỀ XUẤT
- Thêm 1 nút bấm kiểm tra Bus 40 ngay trên màn hình `CarActivity` (`activity_car.xml`).
- Khi bấm nút, mở một **cửa sổ nổi toàn hệ thống (System Overlay)** bằng `WindowManager` (`TYPE_APPLICATION_OVERLAY`) chạy trên nền `LifecycleService` + `ForegroundService` (`specialUse`), kéo thả được vị trí, không cướp focus ứng dụng bên dưới (`FLAG_NOT_FOCUSABLE`).
- Tự động gọi API TimBus (tham khảo từ `osin_bot_tele-main`) mỗi **20 giây**, kèm nút **Làm mới thủ công (`🔄`)** và nút **Đóng (`✕`)** để user tắt hẳn cửa sổ nổi và dừng polling.

## 3. ĐỐI TƯỢNG & NGỮ CẢNH SỬ DỤNG
- **Primary:** Người dùng cá nhân đang dùng `LocateShare` trên màn hình xe Android / điện thoại ở `CarActivity` (`minSdk = 24`, `targetSdk = 35`).

## 4. NGUỒN DỮ LIỆU TIMBUS API (TỪ `osin_bot_tele-main`)
- **Primary URL:** `POST http://timbus.vn/Engine/Business/Vehicle/action.ashx?act=partremained`
- **Fallback URL:** `POST http://timbus.vn/Engine/Business/action.ashx?act=partremained`
- **Headers:**
  - `User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64)`
  - `Referer: http://timbus.vn/`
  - `Content-Type: application/x-www-form-urlencoded; charset=UTF-8`
- **Body:** `act=partremained&State=true&StationID=1816&FleetOver=`
- **Response JSON:**
  ```json
  {
    "dt": [
      {
        "BienKiemSoat": "29E95762",
        "Fleet": "40",
        "FleetCode": "40 (Về Công viên Thống Nhất)",
        "PartRemained": 2800,
        "TimeRemained": 403,
        "Speed": 0
      }
    ]
  }
  ```
- **Quy tắc xử lý:**
  - Lọc tuyến bằng `isMatchingRoute("40")`: khớp `40`, `40CT`, `40A`, `40B` (nhánh/cuối tuần), loại trừ `400`, `140`, `04`, `40-1`.
  - Sắp xếp theo `PartRemained` tăng dần (xe gần nhất lên đầu).
  - Quy đổi hiển thị: `PartRemained` (mét → `X.X km` hoặc `XXX m` khi < 1km), `TimeRemained` (giây → phút; nếu thiếu/≤0 thì ước lượng từ khoảng cách và vận tốc, mặc định 25 km/h).
  - Chuẩn hóa biển số: `29E95762` → `29E-957.62`.
  - Xử lý ngoài giờ chạy (21:30–05:00) hoặc khi không có xe nào đang tới.

## 5. TÍNH NĂNG

### 🚀 MVP (Bắt buộc có):
- [ ] Nút check Bus 40 trên `CarActivity`.
- [ ] Quy trình xin quyền `SYSTEM_ALERT_WINDOW` mượt mà (`Settings.canDrawOverlays` → mở Settings đúng package → quay lại tự mở overlay).
- [ ] Cửa sổ nổi toàn hệ thống (`WindowManager` + `LifecycleService` Foreground Service `specialUse` chuẩn Android 14/15).
- [ ] Kéo thả vị trí tự do + kẹp tọa độ (clamp) khi xoay màn hình ngang/dọc.
- [ ] Hiển thị gọn nhẹ: Xe gần nhất (Khoảng cách km • Phút • Biển số) + dòng phụ cho xe kế tiếp (nếu có nhiều xe 40).
- [ ] Tự động cập nhật mỗi 20 giây (`lifecycleScope` + `Dispatchers.IO` + `delay(20_000)`), nút `🔄` làm mới ngay, nút `✕` đóng cửa sổ nổi và dừng Service hoàn toàn.
- [ ] Xử lý đủ các trạng thái: Đang tải, Có xe, Không có xe / Ngoài giờ, Lỗi mạng (tự thử Fallback URL).
- [ ] Unit tests (JVM) cho `TimBusClient`/`TimBusParser`, logic format khoảng cách/ETA/biển số, lọc tuyến `40`/`40CT`, và logic tính toán clamp tọa độ.

### 🎁 Phase 2 (Làm sau nếu cần):
- [ ] Thu gọn thành bong bóng nổi nhỏ (minimized bubble) khi muốn tiết kiệm diện tích.
- [ ] Cảnh báo âm thanh/đổi màu khi xe cách trạm dưới 1 km (hoặc < 3 phút).
- [ ] Cho phép chọn thêm trạm khác (VD: Bệnh viện K - `176`, hoặc tuyến E01 VinBus).

## 6. BEST PRACTICES & RÀNG BUỘC KỸ THUẬT (ANDROID 14/15 - `targetSdk = 35`)
- **Manifest:** `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` (API 33+), `<service android:foregroundServiceType="specialUse">` kèm `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="..."/>`.
- **ServiceCompat:** Gọi `ServiceCompat.startForeground(...)` với `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE` trên API 34+.
- **Tuân thủ Android 15:** Chỉ start Foreground Service từ hành động user bấm nút trong `CarActivity` (foreground), bọc `try/catch` chống `ForegroundServiceStartNotAllowedException`.
- **WindowManager:** Dùng `FLAG_NOT_FOCUSABLE` trên `WindowManager.LayoutParams` để không chặn tương tác với Google Maps; gọi `windowManager.removeView()` an toàn trong `onDestroy()`.
- **Dependencies:** Tái sử dụng OkHttp có sẵn trong `app/build.gradle.kts`, thêm `androidx.lifecycle:lifecycle-service` nếu cần cho `LifecycleService`.
- **Cleartext HTTP:** `android:usesCleartextTraffic="true"` đã được bật sẵn cho `http://timbus.vn`.

## 7. ƯỚC TÍNH SƠ BỘ & RỦI RO
- **Độ phức tạp:** Trung bình (gồm Networking + System Overlay Service + Android 14/15 compliance + Unit Tests).
- **Rủi ro:**
  - Phụ thuộc API bên thứ 3 (`timbus.vn`) — đã giảm thiểu bằng Fallback URL và parser chịu lỗi kiểu dữ liệu.
  - Quy định Foreground Service trên Android 14/15 — đã xử lý theo chuẩn Google.

## 8. BƯỚC TIẾP THEO
→ Chạy `/plan` để lên thiết kế kỹ thuật chi tiết và danh sách task thực thi.
