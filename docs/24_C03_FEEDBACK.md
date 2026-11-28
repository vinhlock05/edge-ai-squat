# C03: phản hồi trung tính và âm thanh

`feedback/FeedbackController.kt` là phần logic thuần, có test. `feedback/FeedbackPlayer.kt` là phần Android.

## Luật

- **Chỉ phát loại thông điệp sau:** thông báo trạng thái (đã hiệu chỉnh, bắt đầu, mất dấu, tạm dừng) và số lần đã hoàn tất.
- **Không phát gì cho assessment UNKNOWN.** MATCH/DEVIATION chỉ được phát khi mẫu mục tiêu đã kiểm định (`templateValidated`). Hiện chưa có mẫu kiểm định nên không có phản hồi C1/C2.
- **Gap ngắn:** chỉ hiện chữ "UNKNOWN tạm thời" trên màn hình, không phát âm thanh, để tránh nói liên tục.
- **Chống lặp và hết hạn:** mỗi loại thông điệp có cooldown 1,5 s (riêng số đếm thì luôn phát). Mỗi lệnh có `expiresAtMonoMs` (2,5 s) và token của segment.
- **Kiểm tra trước khi phát:** `FeedbackPlayer` kiểm tra lại token còn hiệu lực và lệnh chưa hết hạn **ngay trước khi phát**.
- **Câu chữ trung tính:** không có từ đánh giá như "đúng", "sai", "tốt", "chuẩn". Test `everyKeyHasNeutralText` kiểm tra điều này.

## Âm thanh

- Nếu máy có giọng tiếng Việt offline thì dùng `TextToSpeech` (vi-VN). Nếu không thì phát âm báo ngắn bằng `ToneGenerator`. Mất dấu dùng âm báo khác.
- Gọi API âm thanh **không chứng minh người dùng đã nghe**. Độ trễ âm thanh thực tế cần đo riêng bằng thiết bị ngoài (GĐ4).

## Kiểm tra

`FeedbackControllerTest` gồm:
- Thông báo khi đổi trạng thái.
- Gap ngắn im lặng.
- Mất dấu có ưu tiên HIGH và có hạn.
- Cooldown.
- UNKNOWN không tạo phản hồi.
- Câu chữ trung tính.

**Chưa kiểm:** âm thanh trên điện thoại khi có người tập.
