# Các điểm lệch thiết kế so với GĐ2/GĐ3

File này liệt kê những chỗ code khác hoặc cụ thể hơn đặc tả GĐ2/GĐ3 của SE400 (`07_DAC_TA_CHUNG_VA_PHAN_CONG.md`, `02_...`, `03_...`). Mục đích là để báo cáo và slide cập nhật đúng.
- Mỗi dòng ghi: điểm lệch, lý do, ảnh hưởng tới kết quả và trạng thái.
- "Cụ thể hóa" nghĩa là đặc tả chưa nói chi tiết; code chọn một cách làm cụ thể.
- **Mọi ngưỡng** có trạng thái `NOT_LOCKED` cho tới khi được chọn trên dữ liệu phát triển và khóa trước khi chạy test.

| ID | Điểm lệch / cụ thể hóa | Lý do | Ảnh hưởng | Trạng thái |
|---|---|---|---|---|
| DV01 | Domain (feature, B0, P1, session) là package trong module `:app`, không tách Gradle module | GĐ3 mục 1 cho phép. Repo SE405 đã tổ chức sẵn như vậy | Không ảnh hưởng thuật toán. Replay vẫn chạy chính code Kotlin này trên JVM | Đã áp dụng |
| DV02 | Thiếu dữ liệu 3 mức nằm ở tầng analyzer (`MissingDataPolicy`) và tầng phiên (`LiveWorkoutCoordinator`). Gap ngắn: frame là UNKNOWN, không cập nhật bộ lọc/pha. Gap dài: LOST và đóng đoạn. Phục hồi: đoạn mới sau khi hiệu chỉnh tư thế đứng ổn định | Đặc tả yêu cầu "mất dấu đủ dài mới đóng đoạn" nhưng chưa nêu ngưỡng hay cơ chế | B0 và P1 dùng chung chính sách và ngưỡng. Ngưỡng demo `maxTolerableGapMs = 400` | Đã áp dụng. Ngưỡng `NOT_LOCKED` |
| DV03 | Hiệu chỉnh L_ref chỉ nhận frame có góc gối thô ≥ ngưỡng đứng (`standingEnterDeg` của B0), độ dài chân dao động ≤ 15%, 12 frame liên tiếp | Tránh L_ref sai khi người dùng chưa đứng thẳng | Tiêu chí "tư thế bắt đầu" dùng chung cho chuẩn bị và phục hồi | Đã áp dụng. Ngưỡng `NOT_LOCKED` |
| DV04 | Tầng phân tích live bỏ pose mới khi worker còn bận (tối đa 1 việc chờ). Lệnh phiên thì luôn xếp hàng | Cùng tinh thần "giữ ảnh mới nhất / single-flight" của GĐ3, áp thêm cho tầng phân tích | Frame bị bỏ tạo khoảng trống thời gian. Khoảng trống này do `maxGapMs` và chính sách DV02 xử lý | Đã áp dụng |
| DV05 | Sau khi phục hồi từ LOST hoặc pause, nếu người dùng đang tập thì phiên tự `START` lại sau hiệu chỉnh. Nút "Dừng tập" thì chờ người dùng bấm bắt đầu | Đặc tả nói "phục hồi bắt đầu đoạn mới, đợi dữ liệu ổn định và tư thế bắt đầu" nhưng không nói ai kích hoạt | Không đếm nối chu kỳ dở. Số lần đã hoàn tất được giữ | Đã áp dụng |
| DV06 | Phạm vi P1 trong bản demo: EMA theo Δt, cửa sổ chất lượng theo thời gian, dwell xác nhận pha, chặn tốc độ góc. **Chưa có:** so nhất quán θK/h, vùng mẫu theo pha, phản hồi theo pha | Nhóm chốt phạm vi P1 cho mốc 20/12. Vùng mẫu và phản hồi theo pha cần TemplateVersion đã kiểm định, hiện chưa có | Slide P1 phải ghi đúng các thành phần đã làm. Ablation chỉ gồm 4 thành phần trên | Đã áp dụng |
| DV09 | Outlier tốc độ góc của P1 được xử lý như frame thiếu (có thể dẫn tới gap ngắn hoặc dài), không đóng đoạn ngay như primitive B04 cũ (`P1TemporalGuard`) | Một frame nhiễu không nên làm mất cả lần squat. Nhiễu kéo dài vẫn đóng đoạn qua DV02 | Primitive B04 cũ vẫn còn trong code cho replay chẩn đoán cũ, không dùng trên luồng live | Đã áp dụng |
| DV10 | Phản hồi âm thanh: TTS tiếng Việt nếu máy có sẵn offline, nếu không thì âm báo. Chỉ có thông báo trạng thái và số lần, không có MATCH/DEVIATION | Chưa có mục tiêu C1/C2 đã kiểm định. Không phát thông điệp khẳng định khi UNKNOWN | Demo âm thanh chỉ chứng minh luồng phản hồi, không chứng minh đánh giá kỹ thuật | Đã áp dụng |
