# Android Edge AI Squat

Đây là project Android một module `app` cho A01. App hiện hiển thị màn hình khởi đầu bằng Kotlin và Compose Material 3. Camera, nhận diện pose, Room và phân tích động tác sẽ được thực hiện trong các task tiếp theo.

## Phiên bản công cụ

| Thành phần | Phiên bản |
|---|---|
| Android Gradle Plugin | 8.9.2 |
| Gradle Wrapper | 8.13, có checksum phân phối |
| Kotlin và Compose Compiler plugin | 2.0.21 |
| Compose BOM | 2025.04.01 |
| Activity Compose | 1.10.1 |
| Compile SDK / Target SDK | 35 / 35 |
| Min SDK | 26 |
| Java bytecode | 17; dùng JDK 17 hoặc Android Studio JBR 21 để chạy Gradle |

Namespace và application ID: `vn.edu.se405.edgeaisquat`.

## Mở và build

1. Cài Android Studio, SDK Platform 35 và Build Tools 35.0.0; chọn JDK 17 hoặc Android Studio JBR 21 cho Gradle. Máy phát triển đã kiểm thử bằng JBR 21.
2. Mở **thư mục `android/`** bằng Android Studio và chờ Gradle sync. Lần đầu cần mạng để tải dependency nếu chưa có trong cache. Android Studio tự tạo `local.properties` theo máy; không commit file này.
3. Trong PowerShell tại `android/`, chạy:

   ```powershell
   .\gradlew.ps1 :app:assembleDebug :app:lintDebug
   ```

   Trên macOS/Linux dùng `./gradlew :app:assembleDebug :app:lintDebug`. `gradlew.ps1` vẫn dùng Gradle Wrapper chính thức nhưng dùng classpath tương đối để tránh lỗi `gradlew.bat` với đường dẫn Windows có dấu. `android.overridePathCheck=true` cho phép thử build tại đường dẫn này; không đảm bảo mọi công cụ Windows xử lý Unicode đúng. APK nằm ở `app/build/outputs/apk/debug/app-debug.apk`.
4. Kết nối điện thoại Android 8.0 trở lên, bật USB debugging và xác nhận quyền trên thiết bị. Chọn thiết bị trong Android Studio rồi nhấn Run, hoặc dùng:

   ```powershell
   adb devices -l
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   adb shell am start -n vn.edu.se405.edgeaisquat/.MainActivity
   ```

   Nếu có nhiều thiết bị, chọn bằng `adb -s <serial>` hoặc chọn trong Android Studio. Không dùng điện thoại nếu chưa được chủ thiết bị cho phép.

## Phạm vi kiểm thử A01

`assembleDebug` kiểm tra biên dịch và đóng gói; `lintDebug` kiểm tra lint. Chỉ xác nhận app chạy trên thiết bị khi đã cài, mở và quan sát thực tế. Việc build APK không chứng minh camera, pose hoặc offline hoạt động vì các phần đó chưa được triển khai.

Ngày 29/10/2026, trên Windows với Android Studio JBR 21 và SDK 35:

- `./gradlew.ps1 :app:assembleDebug :app:lintDebug --no-daemon` thành công. Lint có 0 lỗi và 4 cảnh báo: target SDK, phiên bản Activity Compose, cấu hình backup và icon ứng dụng.
- Đã cài APK debug và mở `MainActivity` trên emulator Pixel 7a API 36; UI hierarchy ghi nhận tên ứng dụng và thông báo đang xây dựng. Đây là kiểm thử emulator, không phải điện thoại vật lý.
- `adb devices -l` không ghi nhận điện thoại vật lý kết nối tại thời điểm kiểm thử. Nghiệm thu trên điện thoại thật vẫn cần thực hiện.

Đặc tả module và contract dự kiến nằm ở [kiến trúc Android](../docs/03_KIEN_TRUC_ANDROID.md).
