# A05: bộ điều phối phiên và phân tích

`SessionPipeline` trong `android/app/src/main/java/vn/edu/se405/edgeaisquat/domain/session/` là phần tích hợp độc lập giữa `SessionController` và các interface phân tích/phản hồi. Đây **chưa phải luồng tập hoàn chỉnh**: chưa nối vào camera/PoseEngine A04, giao diện C02, analyzer B02–B04, FeedbackController C03, Room C01/C04 hay log thực nghiệm. Chưa nghiệm thu được một chu kỳ squat thật hoặc phản hồi trên điện thoại.

## API và trách nhiệm

- `MotionAnalyzer.analyze(PoseObservation)` trả danh sách `AnalysisSignal`: bắt đầu chu kỳ, hoàn tất chu kỳ, hoặc một `AssessmentEvent`. `reset()` xóa trạng thái phân tích khi segment thay đổi. Chưa có implementation B0/P1; không suy ra chu kỳ, C1/C2 hay đánh giá từ dữ liệu giả.
- `SessionPipeline.dispatch(command, token)` chuyển lệnh cho `SessionController` và trả `PipelineCommandDelivery`: `result` chứa `SessionResult` còn `analyzerReady` báo reset có thành công hay không. Khi token segment thay đổi, pipeline xóa trạng thái thời gian nguồn và gọi `analyzer.reset()`. Caller phải xử lý **tất cả** `SessionEffect` trong mỗi kết quả `Accepted` theo thứ tự, kể cả `RepetitionInterrupted` và `SegmentClosed`, ngay cả khi `analyzerReady` là false; không chỉ giữ snapshot cuối.
- `observe(observation)` chỉ cho analyzer xử lý trong `ACTIVE` với token còn hiệu lực. Trong một segment, `sourceTimebaseId` phải nhất quán, `sourceTimestampMs` và `frameId` phải tăng nghiêm ngặt; frame trùng, cũ hoặc đổi timebase bị từ chối trước khi vào analyzer. Timestamp nguồn và đồng hồ monotonic của app là hai miền riêng, không trừ lẫn nhau.
- `AnalysisDelivery` có `accepted`, `reason`, `analyzerReady`, danh sách `outputs` và `rejectedSignals`. Duyệt `outputs` theo thứ tự, kể cả khi `accepted` là false, để giữ thứ tự xen kẽ giữa `PipelineOutput.Effect` và `PipelineOutput.Assessment`; `effects` và `assessments` là các danh sách lọc chỉ phục vụ xem riêng, không giữ thứ tự tương đối giữa hai loại. Không được bỏ qua effect/event chỉ vì UI đang bận. Với assessment, token phải hiện tại và cặp frame ID/mốc ingress phải khớp một trong tối đa 256 frame mới nhất đã được nhận trong segment. `decisionMonoMs` không được trước callback pose của frame bằng chứng. Một quyết định đã được tạo hợp lệ có thể được trả sau trong một observation khác. Bằng chứng quá cũ ngoài bộ nhớ giới hạn bị từ chối; kiểm tra này không xác minh đồng hồ thực tại lúc quyết định và không thay thế việc kiểm tra tính đúng của analyzer và nhãn.
- Chưa có API bàn giao hay phát phản hồi. C03 cần kiểm tra event thực sự đến từ luồng được chấp nhận, token, thời hạn, ưu tiên và chống phát trùng, kể cả ngay trước khi phát. Phần này chưa bảo đảm provenance hay chống lặp cho feedback.
- Nếu analyzer ném exception khi phân tích hoặc gửi tín hiệu bắt đầu/kết thúc chu kỳ bị controller từ chối, pipeline ngừng xử lý các tín hiệu sau, chuyển phiên sang `LOST`, trả effects gián đoạn và reset analyzer. Nếu reset lỗi, `analyzerReady` là false và observation tiếp theo bị từ chối cho tới khi reset thành công ở lần đổi segment tiếp theo. Lỗi không được xem là một lần squat hoàn tất; các output hợp lệ đã tạo trước lỗi vẫn phải được xử lý.

## Thứ tự tích hợp dự kiến

1. Tạo `SessionController`, analyzer thật và `SessionPipeline`; chuyển **mọi lệnh thay đổi phiên** qua pipeline. Tất cả lệnh và observation cần được tuần tự hóa trên cùng worker; analyzer phải chạy nhanh, không chặn UI hoặc ghi đĩa trong callback.
2. Chỉ khi caller đã kiểm tra đủ điều kiện đặt máy/quan sát, gửi `MARK_READY` với token hiện tại, rồi `START`. Lưu hoặc chuyển tiếp mọi effect từ cả hai lệnh. Tiêu chí sẵn sàng và hiệu chỉnh chưa được A05 này cài đặt.
3. Chuyển từng `PoseObservation` hợp lệ từ A04 tới `observe`. Duyệt `outputs` theo thứ tự và xử lý `rejectedSignals`; không dùng bộ đệm UI conflation cho các sự kiện này. Chỉ kết nối phản hồi sau khi C03 có cơ chế kiểm provenance, token, TTL và chống lặp.
4. Khi app ra nền, caller phải ngừng nhận frame mới ngay, tuần tự hóa `PAUSE`, vô hiệu callback cũ và xử lý mọi effect, kể cả chu kỳ gián đoạn. Khi mất dấu đủ lâu theo protocol thực tế, gửi `TRACKING_LOST` với token của quan sát hiện tại. A05 chưa tự xác định ngưỡng mất dấu.
5. Sau pause hoặc mất dấu, dùng `RESUME` hoặc `BEGIN_RECOVERY`, kiểm tra phục hồi thực tế rồi `RECOVERY_READY` với token mới; chỉ `START` sau khi sẵn sàng. Không nối chu kỳ cũ qua khoảng gián đoạn. Việc từ chối timestamp cũ không chứng minh đã loại được frame sensor cũ bị giao trễ nhưng mang token mới.

Lệnh không hợp lệ trả `result` là `SessionResult.Rejected`; caller cần xử lý rõ thay vì giả định chuyển trạng thái đã thành công. Việc lưu event, khôi phục sau khi tiến trình bị hủy, chống lặp ở Room, admission lúc lifecycle đổi và việc gọi API theo đúng thứ tự vẫn thuộc tích hợp tiếp theo.

## Kiểm tra đã có

Trong thư mục `android/` trên Windows:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest --no-daemon
```

Trên macOS/Linux dùng `./gradlew :app:testDebugUnitTest --no-daemon`. Test `SessionPipelineTest` dùng **analyzer giả chỉ trong test** để kiểm tra hoàn tất một lần, gián đoạn khi pause/mất dấu, token cũ, thứ tự timestamp/timebase, thứ tự xen kẽ effect/assessment, từ chối assessment không hợp lệ và lỗi analyzer. Chúng kiểm tra điều phối trong JVM; không chứng minh khả năng nhận diện squat, camera, lifecycle Android, audio, lưu trữ, hiệu năng hay B0/P1 trên thiết bị thật.
