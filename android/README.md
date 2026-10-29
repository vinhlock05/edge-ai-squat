# Android Edge AI Squat

Đây là project Android một module `app` dùng Kotlin và Compose. A03 bổ sung quyền camera, preview CameraX và luồng sao chép, xoay frame trên thiết bị. Nhận diện pose, Room và phân tích động tác thuộc các task tiếp theo.

## Phiên bản công cụ

| Thành phần | Phiên bản |
|---|---|
| Android Gradle Plugin | 8.9.2 |
| Gradle Wrapper | 8.13, có checksum phân phối |
| Kotlin và Compose Compiler plugin | 2.0.21 |
| Compose BOM | 2025.04.01 |
| Activity Compose | 1.10.1 |
| CameraX | 1.4.2 |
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

Sau đó, cùng ngày, đã build riêng đúng commit A01 `245afdb9467b117ff1ad5c704ab295c61b79c1c0`, cài và mở trên Xiaomi model `2511FPC34G`, Android 16 (API 36). UI hierarchy ghi nhận `Edge AI Squat` và thông báo ứng dụng đang được xây dựng. Đây là kiểm tra app khung, không phải kiểm tra camera hay phép đo hiệu năng.

Đặc tả module và contract dự kiến nằm ở [kiến trúc Android](../docs/03_KIEN_TRUC_ANDROID.md).

## Camera A03

Mở app, bấm **Cấp quyền camera** và chấp nhận hộp thoại Android để mở camera sau. Nếu đã từ chối vĩnh viễn, bấm **Mở cài đặt ứng dụng** để đổi quyền. Màn hình cho biết kích thước frame sau xoay và góc xoay đã áp dụng; đây là thông tin camera, không phải kết quả AI. CameraX bind preview và analyzer theo lifecycle, ưu tiên ảnh mới nhất (`KEEP_ONLY_LATEST`), không ghi hình hoặc lưu ảnh vào bộ nhớ bền.

Analyzer nhận RGBA, sao chép theo row/pixel stride, xoay pixel theo `ImageInfo.rotationDegrees` rồi đóng `ImageProxy` trước khi chuyển mảng pixel thuộc app cho consumer đồng bộ. Kích thước frame là kích thước sau xoay. Không giữ `ImageProxy` sau khi đóng; hiện không có hàng đợi ứng dụng hoặc consumer pose. Bấm **So sánh ảnh analyzer** để xem ảnh đã xoay bên cạnh preview; ảnh được lấy mẫu khoảng mỗi giây, chỉ giữ trong RAM và không lưu. Hai ảnh có thể khác vùng nhìn. A04 phải bổ sung admission single-flight, token `SessionToken` và quy tắc sở hữu buffer cho API pose bất đồng bộ; không gắn callback cũ vào phiên mới. Timestamp nguồn camera và mốc `elapsedRealtime` là hai miền đồng hồ riêng.

`PreviewView` dùng `FIT_CENTER` để giữ ảnh trong khung và có thể scale hoặc có dải trống; A03 chưa cung cấp phép đổi tọa độ để vẽ landmark lên preview. Con số frame trên UI chỉ xác nhận consumer đang nhận dữ liệu, không phải phép đo FPS hay benchmark.

Chạy `./gradlew.ps1 :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` trên Windows (hoặc `./gradlew` trên macOS/Linux). Unit test kiểm tra xoay 0/90/180/270 và buffer có padding; test này không thay thế kiểm thử camera. Trên thiết bị thật cần kiểm tra quyền được cấp/từ chối và thu hồi trong Settings, camera sau, ảnh xem trước, thay đổi hướng, ra nền/quay lại và hoạt động lâu. Emulator có thể dùng camera ảo nhưng không chứng minh hành vi trên sensor vật lý.

### Kiểm tra A03 ngày 29/10/2026

- `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon` thành công; 17 unit test gồm 3 test pixel/rotation và 14 test A02. Không coi bộ đếm frame là benchmark.
- Trên emulator Pixel 7a API 36 dùng camera sau `virtualscene`: kiểm tra từ chối và cấp quyền, thấy preview và frame tiếp tục tăng; sau khi đưa app ra nền rồi mở lại vẫn nhận frame. Chuyển preview sang `FIT_CENTER` và giới hạn vùng hiển thị sau khi thấy hình che chữ; ảnh chụp lại ở màn hình dọc cho thấy hình và chữ không chồng nhau.
- Khi dùng lệnh đổi hướng màn hình emulator sang ngang, ứng dụng báo frame `640 × 480` và góc `0°`; cảnh camera ảo quan sát được nằm nghiêng. Thao tác này chỉ đổi hướng màn hình, chưa xác minh được hướng camera/sensor khi xoay thiết bị vật lý. Cần kiểm tra thêm nguyên nhân và hướng ảnh khi xoay điện thoại thật, kể cả so sánh ảnh preview với pixel analyzer.
- Chưa kiểm tra thu hồi quyền trong Settings, hiệu năng dài hạn, camera vật lý hoặc xác nhận callback/buffer với MediaPipe. Chưa có điện thoại thật được kết nối tại thời điểm thử; A03 chưa tích hợp pose.

### Kiểm tra điện thoại thật ngày 29/10/2026

- Máy Xiaomi model `2511FPC34G`, Android 16 / API 36. Đã cài APK debug và mở app; chọn từ chối quyền camera, xác nhận app trở về màn hình xin quyền; sau đó cấp quyền và thấy preview cùng frame tăng. Chưa kiểm tra thu hồi quyền qua Settings.
- Người dùng đưa app ra nền rồi mở lại và xác nhận preview cùng ảnh analyzer xuất hiện lại; UI cho thấy tiếp tục nhận frame. Chưa đo độ ổn định lâu dài hay thử mọi tình huống vòng đời.
- Chế độ so sánh ảnh đã xoay: ở hướng dọc, UI báo `480 × 640`, xoay `90°`; tại một lần xoay ngang thực tế, Android báo rotation 1 và UI báo `640 × 480`, xoay `0°`. Người dùng xác nhận hai ảnh cùng chiều và màu khi xem cả dọc và ngang, kể cả sau khi cài lại bản có sửa xử lý lỗi lifecycle. Đây là kiểm tra trực quan trên một máy, không phải chứng minh mọi sensor/góc quay; preview và analyzer có thể khác vùng nhìn.
- Build/test/lint sau sửa thành công với 18 unit test; chưa đo FPS, độ trễ, bộ nhớ, nhiệt hay pin. A03 chưa chạy MediaPipe hoặc đánh giá động tác.
