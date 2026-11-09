# Android Edge AI Squat

Đây là project Android một module `app` dùng Kotlin và Compose. A03 bổ sung quyền camera, preview CameraX và luồng sao chép, xoay frame trên thiết bị. A04 đang thử nghiệm nhận diện pose Full/CPU; Room và phân tích động tác thuộc các task tiếp theo.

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

Mở app, bấm **Cho phép camera** và chấp nhận hộp thoại Android để mở camera sau. Nếu đã từ chối vĩnh viễn, bấm **Mở cài đặt ứng dụng** để đổi quyền. CameraX bind preview và analyzer theo lifecycle, ưu tiên ảnh mới nhất (`KEEP_ONLY_LATEST`), không ghi hình hoặc lưu ảnh vào bộ nhớ bền.

Analyzer nhận RGBA, sao chép theo row/pixel stride, xoay pixel theo `ImageInfo.rotationDegrees` rồi đóng `ImageProxy` trước khi chuyển mảng pixel thuộc app cho consumer đồng bộ. Kích thước frame là kích thước sau xoay. Không giữ `ImageProxy` sau khi đóng. Trong bản debug có bật công cụ kiểm thử, bấm **Thông tin kiểm thử → So sánh ảnh analyzer** để xem ảnh đã xoay bên cạnh preview; ảnh được lấy mẫu khoảng mỗi giây, chỉ giữ trong RAM và không lưu. Hai ảnh có thể khác vùng nhìn. A04 dùng admission single-flight và token `SessionToken`; pose chạy đồng bộ trên worker như mô tả ở mục A04. Timestamp nguồn camera và mốc `elapsedRealtime` là hai miền đồng hồ riêng.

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

## Pose Full/CPU A04 (đang triển khai)

Pose Landmarker dùng `com.google.mediapipe:tasks-vision:1.0.0`, với model Full float16 được Google công bố trong [tài liệu model](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker) và [hướng dẫn Android](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android). Tệp `pose_landmarker_full.task` do nhóm chuẩn bị, không commit binary. Ngày 29/10/2026, bản cục bộ 9.398.198 byte có SHA-256 `4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad`, khớp bản Full tại [URL Google](https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/latest/pose_landmarker_full.task) khi đối chiếu. URL `latest` có thể đổi; dùng đúng hash để tái lập.

Từ `android/` trong PowerShell, nếu file model nằm cạnh repo như máy hiện tại:

```powershell
$sourceModel = '..\..\pose_landmarker_full.task'
Get-FileHash -Algorithm SHA256 -LiteralPath $sourceModel
New-Item -ItemType Directory -Force -Path app\src\main\assets | Out-Null
Copy-Item -LiteralPath $sourceModel -Destination app\src\main\assets\pose_landmarker_full.task
```

Đối chiếu hash trên trước khi sao chép và build lại APK; `*.task` đã được `.gitignore` loại trừ. Nếu không có đúng model trong assets, app sẽ báo lỗi khởi tạo; chỉ build thành công không chứng minh model đã được đóng gói hay chạy. Không đưa file model vào Git.

A04 dùng `RunningMode.VIDEO` chạy đồng bộ trên worker riêng, thay cho `LIVE_STREAM` bất đồng bộ dự kiến ở tài liệu kiến trúc. Chỉ một request được nhận tại một thời điểm; frame đến khi bận bị bỏ. MediaPipe trả kết quả trên worker, app kiểm lại token phiên và vòng đời trước khi hiển thị. Bitmap và MPImage được giữ tới khi lệnh suy luận trả về, sau đó mới giải phóng; khi dừng/đổi phiên, inference cũ không bị giả định là đã hủy. Lần nhận frame sau phục hồi tạo lại engine theo generation. Mỗi engine nạp model vào direct buffer riêng và giữ buffer tới khi engine đóng; cách này tránh [rủi ro cùng ghi lại cache model của nhiều instance](https://github.com/google-ai-edge/mediapipe/issues/6369). Các thao tác native giữa instance được tuần tự hóa trên worker, không chặn UI. Nếu lời gọi native bị treo, worker sẽ vẫn bận và việc đóng engine phải chờ; A04 chưa có cơ chế timeout/reset an toàn. Chưa nối bộ đếm, C1/C2 hay phản hồi; đây không phải benchmark.

Khung xương được phủ trực tiếp lên preview camera; có thể bấm **Ẩn khung xương** để ẩn. CameraX cung cấp phép biến đổi giữa buffer ảnh phân tích và preview qua hệ tọa độ cảm biến; app hoàn tác góc xoay đã áp dụng cho ảnh trước khi ánh xạ các điểm. Kết quả quá 500 ms kể từ lúc nhận ảnh hoặc không còn người được xóa khỏi preview; đây là ngưỡng hiển thị thử nghiệm, không phải phép đo hiệu năng. Khung xương là ước lượng, có thể trễ khi di chuyển và không phải đánh giá kỹ thuật tập. Các điểm dự đoán nằm ngoài ảnh hoặc preview không được vẽ.

Màn hình tập thông thường không hiện các thông số kỹ thuật. Để nhóm kiểm thử, build bản debug bằng `./gradlew.ps1 :app:assembleDebug -PshowPoseDiagnostics=true` trong `android/` (macOS/Linux dùng `./gradlew`). Bản đó có **Thông tin kiểm thử**: bấm **Xem ảnh khớp theo frame** rồi cuộn xuống để kiểm tra điểm trên chính frame được đưa vào pose. Ảnh này được lấy mẫu khoảng một lần mỗi giây, chỉ giữ trong RAM; preview camera phía trên có thể hiển thị thời điểm khác. **So sánh ảnh analyzer** dành cho kiểm tra hướng ảnh. Build thông thường không kèm mục này; bản release không hiện mục này kể cả khi truyền tùy chọn.

Trạng thái nhận diện cũng hết hạn theo tuổi frame 500 ms, kể cả khi đã ẩn khung xương; lỗi pose hiển thị thông báo ngắn trên giao diện thường. Ngưỡng này là lựa chọn hiển thị thử nghiệm: thiết bị xử lý lâu hơn 500 ms có thể luôn hiện đang chờ. Lúc xoay không tái tạo Activity, overlay đã vẽ có thể còn tới khi hết hạn. Nếu native inference treo, trạng thái sẽ trở về chờ nhưng app chưa phát hiện hay tự phục hồi tình huống đó. Chưa có kiểm thử tích hợp tự động camera–pose–UI cho các tình huống này.

Token và epoch được lấy khi analyzer nhận frame, không phải khi sensor chụp. Nếu frame đã chờ trong CameraX được giao sau khi khôi phục hoặc xoay, chưa có bằng chứng chỉ bằng token để loại frame đó. Trước khi phân tích nhịp, downstream cần kiểm tra thứ tự timestamp nguồn và timebase; `taskTimestampMs` được ép tăng để MediaPipe chấp nhận và không thay thế thời gian nguồn.

Ngày 29/10/2026, bản A04 đang phát triển đã build, chạy lint và 18 unit test hiện có (các test A02/A03; chưa có kiểm thử tích hợp riêng cho A04). Trên Xiaomi `2511FPC34G`, Android 16 / API 36, app đã nạp Full/CPU và hiển thị cả trạng thái không thấy người lẫn một lần trả 33 landmark trên bản trước khi bổ sung khóa native. Một tọa độ gối trong lần trả landmark nằm ngoài khung hình; chưa xác nhận được tư thế người hay độ đúng của khớp ở lần đó, nên đây chỉ chứng minh engine trả kết quả, không chứng minh chất lượng nhận diện. Sau khi bổ sung khóa, bản mới được cài lại và trả trạng thái không thấy người. Cần kiểm tra với người toàn thân nhìn rõ, kiểm tra callback cũ và phục hồi trên thiết bị, rồi đánh giá chất lượng pose bằng dữ liệu có nhãn độc lập.

Ngày 09/11/2026, trên cùng model máy và Android: build, lint và 21 unit test thành công; ba test mới kiểm tra ánh xạ điểm lên ảnh có dải trống và bỏ điểm ngoài ảnh, chưa kiểm thử tích hợp PoseEngine. Khi người dùng đứng nhìn nghiêng, app trả 33 điểm; sau khi đưa bản có khung xương ra nền và mở lại, người dùng xác nhận camera hiện lại và app tiếp tục trả 33 điểm. Kiểm tra trực quan một frame đứng cho thấy các điểm vai, hông và gối bám tương đối, nhưng tay/chân có thể chồng nhau và bàn chân gần mép ảnh. Người dùng đã thực hiện squat chậm; preview ghi nhận tư thế hạ người nhưng frame khung xương được quan sát không phải đúng thời điểm thấp nhất do ảnh được lấy mẫu thưa. Chưa xác nhận độ chính xác khớp khi squat, chưa kiểm thử có hệ thống callback cũ/lifecycle lặp, và chưa có số liệu benchmark. Các ảnh màn hình dùng kiểm tra đã được xóa, không lưu vào repo.

Trong lượt thử tiếp theo cùng ngày, bản phủ trực tiếp đã build/lint thành công và 25 unit test đạt. Test mới kiểm tra chuyển tọa độ qua bốn góc xoay; ba test kiểm tra hàng đợi cập nhật giao diện bỏ kết quả khi token phiên hoặc epoch đã cũ, khi đóng, và giới hạn một cập nhật đang chờ. Trên cùng điện thoại, người dùng xác nhận các điểm phủ khá khớp ở tư thế đứng, bám theo người khá mượt khi squat chậm và hiển thị ổn ở hai hướng dọc/ngang. Đây là phản hồi trực quan của một người trên một thiết bị, chưa phải đánh giá sai số hay đo độ trễ. Ảnh chụp tạm để kiểm tra được xóa, không đưa vào repo. Cần thử thêm tình huống che khuất, thay đổi kích thước preview và thiết bị khác; các test hàng đợi không thay cho test tích hợp toàn bộ PoseEngine và camera.

Sau khi thu gọn giao diện theo phản hồi, bản debug mặc định đã được cài và mở trên cùng điện thoại: màn hình hiện camera, trạng thái nhận diện và nút ẩn/hiện khung xương, không hiển thị thông số kỹ thuật. Sau khi đưa app ra nền và mở lại bằng ADB, giao diện camera xuất hiện và pose trả trạng thái không thấy người; đây là một lượt kiểm tra phục hồi, không thay cho test lifecycle lặp. Build/test/lint thành công với 25 unit test, lint 0 lỗi và 11 cảnh báo. Đã build thành công bản debug có `-PshowPoseDiagnostics=true` và kiểm tra cấu hình bật; sau đó build lại bản mặc định với tùy chọn tắt. Chưa kiểm tra giao diện release hoặc toàn bộ thiết bị.

## Trace camera–pose–UI A06 (chỉ kiểm thử, mặc định tắt)

Để chủ động thu trace, build bản **debug** bằng `./gradlew.ps1 :app:assembleDebug -PcollectPoseTrace=true` (macOS/Linux: `./gradlew`). Bản debug thông thường không truyền tùy chọn này không thu trace; bản release không bật trace dù truyền tùy chọn. Cài, mở app và để camera chạy theo kịch bản; sau đó bấm **Dừng ghi kiểm thử** trên bản debug và chờ vài giây. Nút chỉ có ở bản opt-in. Việc khởi động recorder và hash asset chạy nền; frame trước khi recorder sẵn sàng không được ghi.

Log nằm trong `files/pose-traces/<UUID>/` riêng tư của app, gồm `metadata.csv`, `events.csv`, `summary.csv`; không chứa video, ảnh hoặc tọa độ landmark. `summary.csv` chỉ xuất hiện sau khi writer flush thành công. Nếu app chết hoặc bộ ghi chưa dừng xong, summary có thể vắng; không xem run đó là hoàn chỉnh. Danh sách UUID:

```powershell
adb shell run-as vn.edu.se405.edgeaisquat ls files/pose-traces
python research/benchmark/pull_pose_trace.py --run-id <UUID> --destination experiments/runs/<ten-thu-muc-moi>
python research/benchmark/summarize_pose_trace.py experiments/runs/<ten-thu-muc-moi>
```

Hai lệnh Python chạy từ gốc repo; không nhập dấu `<` và `>` trong giá trị thật. Nếu nhiều máy ADB, thêm `--serial <serial>` cho lệnh xuất. Thư mục đích phải chưa tồn tại, script không ghi đè. `experiments/runs/` bị Git bỏ qua; không đưa log lên Git. `run-as` yêu cầu APK debuggable và ADB đã cấp quyền. Bản opt-in tự tạo một run mới khi Activity tái tạo; xem từng run riêng.

Mốc ghi bằng `elapsedRealtimeNanos`: callback CameraX tới analyzer (`CAMERA_INGRESS`), admission/drop, đầu/cuối lệnh đồng bộ `detectForVideo`, callback và cập nhật trạng thái Compose (`UI_APPLIED`). `source_timestamp_ns` thuộc miền nguồn CameraX riêng; không trừ với đồng hồ app khi chưa đồng bộ. `UI_APPLIED` chỉ là cập nhật state, chưa chứng minh pixel được hiển thị. Khoảng `POSE_START` → `POSE_END` xấp xỉ wall time lời gọi `detectForVideo` và còn gồm overhead ghi marker đầu; đây chưa phải suy luận lõi. CameraX `KEEP_ONLY_LATEST` có thể bỏ frame trước analyzer; số đó không được log này quan sát.

Writer dùng hàng đợi hữu hạn, không chặn pipeline chờ I/O. Phải kiểm `dropped_full`, `failed_writes`, `pending`, `writer_failed`; dù các trường không báo lỗi, frame đang chạy tại lúc dừng hoặc xoay có thể thiếu mốc sau cùng (right-censored). Chỉ tính những cặp mốc đầy đủ và hợp lệ, báo số mẫu và unmatched; không suy FPS sensor từ các callback. Ghi nhận overhead của tracing và không gọi thử ngắn là benchmark chính thức. File trace chưa có giới hạn dung lượng tự động: cần chủ động dừng và kiểm tra bộ nhớ trống.

Metadata ghi hash của asset được đọc riêng, cùng hash mong đợi và kết quả so khớp; việc này chưa xác minh byte thật mà MediaPipe tiêu thụ. Tên Full/CPU là cấu hình dự kiến; nếu hash không khớp, không báo kết quả như cấu hình Full đã kiểm chứng. Công cụ tổng hợp không tự đọc metadata; cần xem `asset_matches_expected` và cấu hình trước khi diễn giải. Trace chưa lưu sessionId/segmentId/engine generation hay mốc quyết định/feedback, chưa là benchmark toàn bộ phiên vì A05 và C03/C04 chưa tích hợp.
