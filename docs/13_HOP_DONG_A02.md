# Contract và bộ điều khiển phiên A02

Tài liệu triển khai A02, bổ sung cho `03_KIEN_TRUC_ANDROID.md`. Các kiểu nằm trong `android/app/src/main/java/vn/edu/se405/edgeaisquat/domain/contract/`; bộ điều khiển nằm trong `domain/session/`. Đây là logic trong bộ nhớ, chưa kết nối CameraX, MediaPipe, UI, âm thanh hay Room.

## Dữ liệu qua các bước xử lý

`SessionToken` gắn `sessionId`, `segmentId` và `engineGeneration` với công việc khi gửi đi. `FrameMetadata` giữ token, mã khung, timestamp nguồn và timebase, timestamp đưa cho task, mốc nhận ảnh theo đồng hồ monotonic, kích thước ảnh đã xoay và góc xoay. `FramePacket` gồm metadata và `FrameBuffer`; bên nhận ownership phải đóng buffer khi reader cuối cùng thực sự hoàn tất, kể cả lỗi. Không dùng `use` quanh thao tác gửi bất đồng bộ rồi đóng ảnh ngay.

`PoseObservation` gồm metadata ban đầu, mốc callback, kết quả và danh sách khớp bất biến. `MotionObservation` giữ feature có thể thiếu, chất lượng, pha và ranh giới theo đồng hồ nguồn. `AssessmentEvent` giữ mã tiêu chí, scope, kết quả, lý do và mốc bằng chứng/quyết định theo đồng hồ monotonic của app. `FeedbackCommand` giữ token, message key, ưu tiên, hạn phát và trạng thái phát.

Không trừ trực tiếp mốc nguồn với mốc monotonic. Điều kiện hợp lệ của từng kiểu được kiểm tra tại lúc tạo, ví dụ ảnh phải có kích thước dương, giá trị tọa độ phải hữu hạn, callback không trước mốc nhận ảnh và ranh giới pha không lấy frame tương lai. `UNKNOWN`, dữ liệu thiếu và lỗi pose được thể hiện riêng.

## Trạng thái và lệnh

| Trạng thái hiện tại | Lệnh hợp lệ | Kết quả |
|---|---|---|
| PREPARING | `MARK_READY` với token quan sát hiện tại | READY |
| READY | `START` | Đóng segment quan sát với lý do `STARTED_ACTIVE`, vào ACTIVE, mở segment mới và vô hiệu token cũ |
| PREPARING, READY, ACTIVE, RECOVERING | `PAUSE` | PAUSED, đóng segment và vô hiệu token |
| ACTIVE | `REST` | RESTING, đóng segment |
| PAUSED, RESTING | `RESUME` | RECOVERING, mở segment để quan sát |
| READY, ACTIVE, RECOVERING | `TRACKING_LOST` với token hiện tại | LOST, đóng segment |
| LOST | `BEGIN_RECOVERY` | RECOVERING, mở segment để quan sát |
| RECOVERING | `RECOVERY_READY` với token hiện tại | READY; cần `START` để tập tiếp |
| Chưa FINISHED | `FINISH` | FINISHED, đóng segment nếu có |

Lệnh sai trạng thái trả `SessionResult.Rejected` và không thay đổi snapshot. Các lệnh dựa trên kết quả quan sát yêu cầu token còn hiệu lực và được kiểm tra cùng lúc với chuyển trạng thái. Trong PREPARING, READY và RECOVERING có thể quan sát pose; chỉ ACTIVE mới chấp nhận bắt đầu hoặc hoàn thành chu kỳ.

`beginRepetition` và `completeRepetition` kiểm tra token khi cập nhật. Kết thúc chu kỳ hợp lệ tăng số lần một lần và trả `RepetitionCompleted`; pause, nghỉ, mất dấu hoặc kết thúc khi đang có chu kỳ dở trả `RepetitionInterrupted` và `SegmentClosed`, không cộng số lần. Mã chu kỳ đã dùng không được dùng lại trong một controller.

Segment quan sát PREPARING/READY hoặc RECOVERING/READY cũng có ID và được đóng bằng effect `SegmentClosed` khi chuyển sang ACTIVE; `STARTED_ACTIVE` chỉ đánh dấu chuyển sang tập, không phải chu kỳ bị gián đoạn. Caller phải xử lý **mọi effect được trả ra**, không chỉ lấy snapshot mới nhất, để về sau ghi Room và thông báo. `accepts(token)` là kiểm tra tại một thời điểm; thao tác ngoài controller phải được tuần tự hóa hoặc kiểm tra lại token ngay trước khi áp dụng. Controller không tự hủy native inference hay đóng buffer; camera/engine adapter phải làm việc đó đúng hợp đồng.

## Kiểm tra và phần việc tiếp theo

Chạy tại thư mục `android/`:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon
```

Unit test kiểm tra chuyển pha phiên, chu kỳ dở, token cũ, điều kiện ra quyết định và hoàn thành đồng thời. Trên Windows có ký tự ngoài ASCII trong đường dẫn, cấu hình test dùng manifest JAR chứa URI được mã hóa để JVM worker nạp class.

`SessionController` không lưu hoặc khôi phục phiên khi tiến trình chết; việc lưu sự kiện, idempotency, khôi phục, vòng đời camera và tích hợp UI thuộc các task A03/A05/C01/C02. A02 chưa đánh giá kỹ thuật squat và chưa có kết quả AI.
