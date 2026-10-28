# Kiến trúc Android và hợp đồng xử lý

Ngày lập: 21/10/2026. Trạng thái: thiết kế dự kiến, chưa có mã app hoặc benchmark. Công nghệ dự kiến: Kotlin, Compose/Material 3, CameraX, MediaPipe Tasks, Coroutines/Flow, Room; tài nguyên model/mẫu/audio đóng gói để dùng offline.

## 1. Module và luồng dữ liệu

`CameraAdapter → PoseEngine → MotionAnalyzer → CriteriaEvaluator → FeedbackController`; `SessionController` điều phối trạng thái. Đây là ranh giới trách nhiệm, chưa bắt buộc tách nhiều Gradle module.

| Thành phần | Trách nhiệm |
|---|---|
| CameraAdapter | CameraX, xoay/chuyển ảnh, admission và quyền sở hữu buffer |
| PoseEngine | Nạp model, gửi suy luận, trả landmarks kèm định danh input |
| MotionAnalyzer | Chất lượng, θK/h, lọc, pha và chu kỳ B0/P1 |
| CriteriaEvaluator | C1/C2 theo TemplateVersion, lý do UNKNOWN |
| FeedbackController | Ưu tiên, TTL, cooldown, trạng thái phát audio |
| SessionController | Nguồn trạng thái phiên, pause/phục hồi và vô hiệu callback cũ |
| Repository/Logger | Room, phiên bản cấu hình, log thực nghiệm riêng |

UI có thể giữ `SessionUiState` mới nhất; sự kiện chu kỳ, assessment và ghi lưu không được conflation làm mất. Phân tích dùng một consumer tuần tự; Room/log không chặn camera.

## 2. Contract tối thiểu

| Dữ liệu | Trường bắt buộc |
|---|---|
| FramePacket | sessionId, segmentId, engineGeneration, frameId, sourceTimestamp/timebaseId, taskTimestampMs, inputReceivedMonoMs, metadata ảnh, buffer owner |
| PoseObservation | Token input, landmarks/chất lượng, callbackMonoMs hoặc lỗi |
| MotionObservation | Token, feature, pha, ranh giới ứng viên/đã xác nhận, chất lượng |
| AssessmentEvent | eventId, criterionId, scope, kết quả/lý do, evidenceFrameId, evidenceIngressMonoMs, decisionMonoMs |
| FeedbackCommand | eventId, token, messageKey, priority, expiresAtMonoMs, trạng thái phát |

Token gồm `sessionId/segmentId/engineGeneration`. Không gắn callback với trạng thái “hiện tại” bằng cách đọc lại biến toàn cục. Frame đã gửi giữ token bất biến; callback phải đối chiếu token còn hiệu lực trước khi cập nhật pha/UI.

## 3. Camera, bất đồng bộ và bộ nhớ

CameraX dùng `STRATEGY_KEEP_ONLY_LATEST` có sẵn. Admission nhận khi đúng lịch lấy mẫu và pose đang rảnh. Trong PREPARING, READY và RECOVERING, chạy pose ở chế độ chỉ quan sát để kiểm tra đặt máy, dữ liệu ổn định và tư thế bắt đầu; chỉ khi ACTIVE mới cập nhật pha, đếm và đánh giá C1/C2. Khi nghỉ hoặc pause có thể dừng suy luận theo chính sách đã chọn. Bỏ frame nếu bận, không thêm queue ảnh. Xem [CameraX Image analysis](https://developer.android.com/media/camera/camerax/analyze).

Thiết kế chọn single-flight: tối đa một request pose. Trước gửi, copy ảnh cần dùng sang buffer thuộc app; đóng `ImageProxy` ngay sau khi copy xong, kể cả nhánh lỗi. Bộ nhớ input/MPImage chỉ giải phóng sau khi API thực tế bảo đảm hết consumer; phải xác minh bằng sample và phiên bản SDK được khóa. Không giữ bitmap từng frame trong lịch sử. [Hướng dẫn MediaPipe Android](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android) mô tả LIVE_STREAM nhận kết quả bất đồng bộ và bỏ input khi bận; app vẫn phải quản lý ownership.

Callback success/error giải phóng đúng request. Khi timeout, chặn admission, vô hiệu generation và reset engine có kiểm soát; không đơn thuần đặt busy=false rồi tái dùng buffer đang bị engine giữ. Callback cũ chỉ cleanup tài nguyên của request cũ, không xóa cờ busy của generation mới. Buffer feature giới hạn theo thời gian và dung lượng.

## 4. Hai đồng hồ và phép đo

`sourceTimestamp/timebaseId` dùng tính Δt và thời lượng pha. `taskTimestampMs` tăng đơn điệu cho MediaPipe; nếu phải ánh xạ, giữ timestamp nguồn riêng. `elapsedRealtimeNanos` hoặc đồng hồ monotonic thống nhất dùng đo ingress/callback/decision/audio. Không trừ hai hệ khi chưa đồng bộ.

Lưu `evidenceOffsetMs = evidenceIngressMonoMs − sessionStartMonoMs` và offset quyết định cùng đồng hồ app. Đây là độ trễ từ tiếp nhận ảnh, chưa bao gồm sensor capture. Đo riêng độ trễ chờ đủ bằng chứng và thời điểm thực sự phát audio; gọi API không đồng nghĩa người dùng đã nghe. Ghi frame bỏ, cấu hình, lỗi, p50/p95 và mốc đầu/cuối phép đo.

## 5. Phiên tập và lifecycle

Trạng thái: `PREPARING, READY, ACTIVE, RESTING, PAUSED, LOST, RECOVERING, FINISHED`. Pha chuyển động chỉ tồn tại trong ACTIVE. Pause/nghỉ/mất dấu dài đóng segment; chu kỳ dở ghi INTERRUPTED, giữ số hoàn thành. RECOVERING chờ khớp ổn định, tư thế đầu và hiệu chỉnh L_ref rồi tạo segment mới, chờ người dùng tiếp tục. Không nối hai đầu khoảng mất dấu.

Ra nền: chặn admission, vô hiệu generation, hủy feedback cũ và dừng camera theo lifecycle. Không giả định hủy coroutine hủy được native inference. Thay cấu hình bài/mẫu tạo phiên mới; tiến trình bị hủy thì lần mở sau đánh dấu phiên dở INTERRUPTED.

## 6. Audio và Room

Audio ngắn đóng gói offline. Mỗi câu có TTL, ưu tiên và cooldown; kiểm tra token/hạn trước khi phát, hủy câu hết ngữ cảnh. FeedbackEvent phân biệt yêu cầu, đã phát, bị hủy hoặc lỗi.

Room dự kiến gồm ExerciseDefinition, TemplateVersion, WorkoutSession, RepetitionResult, CriterionAssessment, FeedbackEvent. Mẫu đã được phiên tham chiếu là bất biến; phiên lưu snapshot method/config/model hash. Ràng buộc cùng session, unique eventId và sessionId/ordinal giúp retry không nhân đôi. Ghi theo batch trên worker; kết thúc phiên bằng transaction. Lỗi lưu hiển thị trạng thái chưa lưu, retry theo sessionId cũ. Xem [Room entities](https://developer.android.com/training/data-storage/room/defining-data).

Pose/feature giữ trong RAM; không lưu video mặc định. Cần kiểm tra ownership SDK, quyền camera, callback trễ, mất dấu, timestamp không đều, audio quá hạn và retry lưu trước benchmark.
