# Bút Thần (`com.butthan.sothuchi`)

Ứng dụng Android trợ lý giọng nói tiếng Việt giúp bạn đọc nhanh các khoản chi tiêu / thu nhập hằng ngày và **tự động điền vào ứng dụng Sổ Thu Chi (`com.hg.moneymanager.budgetapp`)** thông qua Android `AccessibilityService`.

## Tính năng chính (v1.2)

- **Tự cập nhật ngay trong ứng dụng:** Nút **"Kiểm tra & Cập nhật"** tự kiểm tra GitHub Releases mới nhất, hiển thị tiến trình tải về và mở trình cài đặt Android tự động (không cần tự mở trình duyệt tải file).
- **An toàn hơn với ứng dụng ngân hàng:**
  - **Đã gỡ bỏ hoàn toàn quyền `SYSTEM_ALERT_WINDOW` (Hiện trên ứng dụng khác)** — không còn nút nổi đè lên màn hình ứng dụng ngân hàng.
  - **Giới hạn `AccessibilityService` chỉ riêng cho `com.hg.moneymanager.budgetapp`** (`android:packageNames`).
- **Đánh thức bằng giọng nói offline:** Gọi **"Hey Bút Thần"** hoặc **"Bút Thần ơi"** chạy nền bằng mô hình tiếng Việt `vosk-model-small-vn-0.4` (chỉ nhận đúng 2 cụm 3 từ đã chốt kèm kiểm tra độ tin cậy từng từ).
- **Kích hoạt nhanh không cần quyền hiện đè:**
  - Nút micro lớn trong ứng dụng + ô nhập chữ nhanh.
  - Ô **Bút Thần** trên thanh **Cài đặt nhanh (Quick Settings Tile)** để bấm 1 chạm từ bất kỳ đâu.
  - Nút **"Đọc chi tiêu"** ngay trên thông báo chạy nền.
  - Cửa sổ nghe giọng nói (`VoiceCaptureActivity`) hiển thị gọn gàng dạng Activity trong suốt, không dùng overlay window.
- **Phân tích câu nói nhiều khoản:**
  - **Gemini AI (`gemini-3.5-flash-lite`):** Tùy chọn dán Gemini API Key trong ứng dụng (dự phòng sang `gemini-3.5-flash` → `gemini-2.5-flash`).
  - **Bộ tách tiếng Việt offline:** Hoạt động ngay khi không có API Key hoặc mất mạng.
- **Tự động mở & điền vào Sổ Thu Chi:** Tự chọn tab **Chi tiêu / Thu nhập**, tìm đúng danh mục, nhập số tiền trên bàn phím số, điền ghi chú, tự ẩn bàn phím ảo và bấm **Xong**.

## Cài đặt nhanh từ GitHub Releases

1. Vào mục **Releases** của repository này và tải file **`ButThan.apk`** về điện thoại Android.
2. Mở file APK để cài đặt (cho phép cài đặt từ nguồn không xác định nếu được hỏi).
3. Mở **Bút Thần** và cấp **2 quyền**:
   - **Micro** (nghe giọng nói) & **Thông báo**
   - **Trợ năng (Accessibility):** *Ứng dụng đã tải xuống* → *Bút Thần - Tự điền Sổ Thu Chi* → **Bật**
4. *(Tùy chọn)* Kéo thanh **Cài đặt nhanh** xuống → **Chỉnh sửa** → thêm ô **Bút Thần** để bấm 1 chạm đọc chi tiêu bất kỳ lúc nào.

### Lưu ý giữ chạy nền ổn định trên Xiaomi (MIUI / HyperOS)

1. Trong **Thông tin ứng dụng → Quyền khác:** bật *Mở cửa sổ mới khi chạy trong nền*.
2. Bật **Tự khởi chạy**, và đặt **Pin / Tiết kiệm pin → Không hạn chế**.
3. Tắt **Tạm dừng hoạt động ứng dụng nếu không sử dụng**.
4. Mở màn hình **Đa nhiệm** → nhấn giữ thẻ **Bút Thần** → bấm **Ổ khóa (🔒)** để tránh bị hệ thống tắt ngầm dịch vụ Trợ năng khi dọn RAM.

## Tự biên dịch từ mã nguồn

### Yêu cầu
- **JDK 17**
- **Android SDK** (`platforms;android-34`, `build-tools;34.0.0`)
- **Gradle 8.7**

### Các bước build
1. Tạo file `local.properties` ở thư mục gốc của dự án (file này đã được `.gitignore`), trỏ tới đường dẫn Android SDK của bạn:
   ```properties
   sdk.dir=C\:\\Users\\<TEN_USER>\\AppData\\Local\\Android\\Sdk
   ```
2. Biên dịch bản debug APK:
   ```powershell
   gradle assembleDebug
   ```
3. File APK đầu ra nằm tại `app/build/outputs/apk/debug/app-debug.apk`.
