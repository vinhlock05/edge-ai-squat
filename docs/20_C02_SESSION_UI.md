# C02: khung giao diện phiên tập

Đây là **khung giao diện và ánh xạ trạng thái**, chưa phải luồng squat hoàn chỉnh và chưa thay màn hình camera hiện tại trong `MainActivity`. Chưa gắn B02/B03/B04, calibration, feedback hoặc Room; không công bố số lần, nhận xét C1/C2 hay kết quả tập khi chưa có backend thật. AI triển khai, kiểm thử và review kỹ thuật phần này; Git author thể hiện phân công, không chứng minh người được ghi author trực tiếp viết toàn bộ code. Lộc đã góp ý mong muốn giao diện gọn ở các lượt trước, chưa kiểm tra bản C02 mới này.

## Thành phần

- `SessionUiMapper` ánh xạ `SessionSnapshot` cùng các capability do host cung cấp thành `SessionUiState` và danh sách `SessionUiAction`. Mặc định mọi khả năng bên ngoài đều tắt; mapper không tự chuyển trạng thái hoặc xác nhận pose hợp lệ. Số chu kỳ chỉ hiển thị khi host báo có bộ đếm thật.
- `MARK_READY`, `RECOVERY_READY` và `START` chỉ bật khi có camera, pose mới thuộc token/frame hiện tại và bằng chứng vị trí đã được host kiểm trên đúng token/frame. `START` còn cần analyzer sẵn sàng và đường tập thật khả dụng. `PoseStatus.SUCCESS` một mình không đủ. Nút lấy quyền/mở cài đặt camera là action UI riêng, không phải `SessionCommand`.
- `SessionScreen` là Compose stateless. Host sở hữu camera trong slot, session và vòng đời; slot camera được giữ trong composition khi state đổi và chuyển qua `movableContentOf` khi đổi bố cục trong cùng composition. Activity bị tạo lại vẫn cần host quản lý. UI phát action kèm bằng chứng, không tự dispatch vào controller. Nội dung giữ gọn: camera, hướng dẫn, trạng thái và thao tác; màn ngang đặt camera bên trái, điều khiển có thể cuộn bên phải; các trạng thái nghỉ/dừng không giả báo đang nhận diện.
- `SessionMockActivity` và manifest riêng chỉ trong `src/debug`: mô phỏng bố cục và action, banner **MÔ PHỎNG**, không dùng camera/model, không tạo số lần hay nhận xét giả. Activity được export trong debug để ADB gọi; bản release manifest không chứa activity đó. Fixture không chứng minh camera, pose hay session thật hoạt động.

## Ràng buộc khi nối app thật

Chỉ một owner dùng `SessionPipeline`/`SessionController`; mọi lệnh đổi phiên đi qua pipeline. Trước khi dispatch, host phải kiểm lại token **và frame/thời điểm** còn hiện tại, điều kiện camera/vị trí/calibration và khả năng analyzer; action do UI đưa ra chỉ là snapshot có thể cũ. Khi START, token segment đổi: reference ở READY không tự hợp lệ trong ACTIVE. Cần chính sách hiệu chỉnh lại hoặc chuyển reference đã được xác minh, đồng bộ với analyzer và không nhận callback cũ.

Pause/nghỉ/mất dấu cần xử lý đầy đủ effect chu kỳ dở, chặn callback/feedback cũ và chỉ phục hồi qua `RECOVERING → READY → START`. `SessionPipeline` hiện chưa tự biến mọi lỗi timestamp/mất pose thành LOST và chưa có sink sự kiện bounded theo thứ tự; không nối hoặc hiển thị số đếm thực cho tới khi phần đó có chủ sở hữu và được kiểm thử. Giữ camera/overlay và tọa độ xoay đúng khi thay state, ra nền, thu hồi quyền và thay Activity.

## Kiểm thử

Trên Windows, tại `android/`:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:processReleaseMainManifest --offline --no-daemon
```

Unit test kiểm các state, quyền/capability thiếu, bằng chứng cũ cùng hoặc khác token, hành động phục hồi, số đếm không có nguồn và controller đổi token khi START. Với bản này, 110 test đạt và một test replay opt-in bỏ qua; build/lint thành công, lint 0 lỗi/5 cảnh báo. Đã kiểm tra manifest release không có `SessionMockActivity`. Các test này không phải nghiệm thu UI/session trên điện thoại thật.

Khi có emulator, cài APK debug và mở một scenario mô phỏng:

```powershell
adb -s <serial-emulator> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial-emulator> shell am start -n vn.edu.se405.edgeaisquat/.ui.session.SessionMockActivity --es scenario PREPARING
```

Có thể thay `PREPARING` bằng `READY`, `ACTIVE`, `RESTING`, `PAUSED`, `LOST`, `RECOVERING` hoặc `FINISHED`. Banner mô phỏng và camera giả phải luôn rõ ràng. Kiểm trực quan thiết bị nhỏ/ngang, cuộn và nút; không xem thao tác trong fixture là chạy squat thật.

Ngày 17/11/2026, AI kiểm tra fixture trên emulator Pixel 7a/API 36 riêng: màn PREPARING hiển thị ở dọc và ngang; ở ngang có thể cuộn cột điều khiển tới nút kết thúc. Ở dọc, đã thao tác chuỗi giả lập PREPARING → READY → ACTIVE → PAUSED → RECOVERING và xác nhận nhãn từng màn; banner mô phỏng xuất hiện. Chưa kiểm camera thật, lifecycle/slot với CameraX, thay quyền, mọi trạng thái hoặc máy thật. Ảnh kiểm tra để trong `.work/`, không phải ảnh người tập.
