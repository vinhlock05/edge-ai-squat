# Thiết kế cơ sở dữ liệu Room

Ngày đưa vào dự án: 28/10/2026. ERD dưới đây kế thừa phần mô hình dữ liệu trong tài liệu phân tích GĐ2 của SE400 `EDGE_AI_4_GIAI_DOAN/02_GIAI_DOAN_2_PHAN_TICH.md`, bản nội dung ngày 14/10/2026. Đây là thiết kế logic để triển khai Room, chưa có Entity, DAO hoặc database chạy thật.

## Mục đích lưu trữ

Lưu bài tập, phiên bản mẫu, phiên tập, kết quả từng chu kỳ, đánh giá theo tiêu chí và sự kiện phản hồi. Ảnh, video và tọa độ khớp từng frame không lưu vào Room mặc định. Log nghiên cứu theo frame được xuất riêng theo protocol thực nghiệm.

## Sơ đồ quan hệ

```mermaid
erDiagram
    EXERCISE_DEFINITION ||--o{ TEMPLATE_VERSION : has
    TEMPLATE_VERSION ||--o{ WORKOUT_SESSION : selected_by
    WORKOUT_SESSION ||--o{ REPETITION_RESULT : contains
    WORKOUT_SESSION ||--o{ CRITERION_ASSESSMENT : records
    REPETITION_RESULT o|--o{ CRITERION_ASSESSMENT : optionally_links
    WORKOUT_SESSION ||--o{ FEEDBACK_EVENT : records
    CRITERION_ASSESSMENT o|--o{ FEEDBACK_EVENT : optionally_triggers
    EXERCISE_DEFINITION {
        string exerciseId PK
        string name
        string cameraView
    }
    TEMPLATE_VERSION {
        string templateVersionId PK
        string exerciseId FK
        string source
        string payload
    }
    WORKOUT_SESSION {
        string sessionId PK
        string templateVersionId FK
        long startedAtEpochMs
        string modelVersion
        string methodVersion
        string configSnapshot
    }
    REPETITION_RESULT {
        string repetitionId PK
        string sessionId FK
        string segmentId
        long startOffsetMs
        long endOffsetMs
        string completionStatus
    }
    CRITERION_ASSESSMENT {
        string assessmentId PK
        string sessionId FK
        string repetitionId FK
        string segmentId
        string criterionId
        string scope
        string status
        long evidenceOffsetMs
        long decisionOffsetMs
        string reason
    }
    FEEDBACK_EVENT {
        string eventId PK
        string sessionId FK
        string assessmentId FK
        long requestedOffsetMs
        long startedOffsetMs
        string messageKey
        string playbackStatus
    }
```

## Ý nghĩa và ràng buộc

| Bảng | Nội dung và quan hệ |
|---|---|
| ExerciseDefinition | Định nghĩa bài tập; một bài có nhiều phiên bản mẫu |
| TemplateVersion | Nguồn, điều kiện và dữ liệu mẫu; một phiên tập tham chiếu một phiên bản cụ thể |
| WorkoutSession | Thời điểm bắt đầu, model, phương pháp và snapshot cấu hình; là cha của chu kỳ, đánh giá và phản hồi |
| RepetitionResult | Chu kỳ hoàn thành hoặc gián đoạn; giữ segmentId để không nối qua khoảng mất dấu |
| CriterionAssessment | Kết quả C1/C2 ở scope pha hoặc chu kỳ; có thể có trước khi một chu kỳ hoàn thành |
| FeedbackEvent | Yêu cầu phát và trạng thái phát thực tế; có thể là phản hồi tiêu chí hoặc lời nhắc trạng thái |

`CriterionAssessment.repetitionId`, `FeedbackEvent.assessmentId` và `FeedbackEvent.startedOffsetMs` được phép null. `sessionId` của mọi feedback luôn bắt buộc. Đánh giá gắn chu kỳ phải cùng session và segment; feedback gắn assessment phải cùng session. Lời nhắc chỉnh máy không cần tạo một đánh giá tiêu chí giả.

Giữ nguyên phiên bản mẫu khi lịch sử còn tham chiếu. Cấu hình thay đổi chỉ áp dụng theo ranh giới phiên/đoạn đã thiết kế; lịch sử phải hiển thị đúng ý nghĩa ở thời điểm người dùng tập.

Các offset evidence, decision và playback thuộc cùng đồng hồ monotonic của app tính từ đầu phiên. Epoch dùng hiển thị ngày giờ. Ranh giới pha và timestamp nguồn phục vụ tính nhịp được quản lý riêng theo contract; không trừ trực tiếp timestamp camera với offset app.

## Công việc trước khi code Room

Khánh Ngọc chủ trì Entity, DAO và Repository, Lộc review contract và tích hợp, Bảo Ngọc kiểm tra ý nghĩa C1/C2. Trước khi tạo schema, nhóm chốt trường trạng thái/kết thúc phiên, mục tiêu số lần/hiệp và thời lượng được giữ trong snapshot hay cột riêng; cách lưu payload mẫu; index cho khóa ngoại và lịch sử; thứ tự chu kỳ; quy tắc xóa; migration và transaction.

Mỗi ID sự kiện phải ổn định để retry không nhân đôi. Chức năng lưu phiên và các bản ghi con cần transaction hoặc cơ chế retry có thể kiểm chứng. Không dùng cascade delete mẫu làm mất lịch sử. Các kiểm thử cần có: ghi/mở phiên, đánh giá pha chưa có chu kỳ, feedback không gắn assessment, retry lưu, phiên gián đoạn và lịch sử sau thay mẫu.

Tài liệu này là ERD nền. Các bổ sung vật lý khi triển khai được cập nhật cùng Entity/DAO để sơ đồ không lệch code. Xem [kiến trúc Android](03_KIEN_TRUC_ANDROID.md) và task C01–C04 trong [danh sách task code](11_TASK_CODE_CHO_NHOM.md).
