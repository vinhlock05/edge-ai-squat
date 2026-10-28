# Liên kết seminar SE400 và đồ án SE405

**Cập nhật: 21/10/2026 · Trạng thái: phân định đóng góp đề xuất.** Dùng chung case squat nối nghiên cứu với triển khai; việc dùng chung tài sản/kết quả vẫn cần xác nhận với từng giảng viên.

## 1. Hai mục tiêu

**SE400:** seminar về **Edge Computing with AI — Điện toán biên kết hợp trí tuệ nhân tạo**. Nhóm trình bày nền tảng, kiến trúc device/gateway/cloud, huấn luyện và suy luận, lợi ích có điều kiện, đánh đổi và cách đánh giá. App squat là tình huống nghiên cứu về on-device AI, không thay toàn bộ nội dung công nghệ.

**SE405:** đồ án **phân tích squat từ khung xương và phản hồi thời gian thực trên Android**. Nhóm tập trung phương pháp pose và phân tích chuỗi, B0/P1, nhịp độ, camera, concurrency/lifecycle/memory, âm thanh và bằng chứng trên điện thoại. Thiết kế của seminar là đầu vào; mã chạy và kết quả đo là đầu ra phải thực hiện.

**Seminar AR của SE405 vẫn là phần riêng.** Thư mục này dành cho đồ án squat; không đổi tên, sửa hoặc thay thế tài liệu/mã AR cũ.

## 2. Mạch bốn giai đoạn sang ứng dụng

| Giai đoạn SE400 | Nội dung nghiên cứu/trình bày | Tài sản chuyển sang SE405 | Bằng chứng triển khai cần bổ sung |
|---|---|---|---|
| GĐ1 — Nền tảng | Edge/AI, vị trí xử lý, use case và đánh đổi | Lý do chọn on-device, phạm vi, giới hạn claim | Đo thực tế điều kiện offline và độ trễ; không suy kết quả từ lý thuyết |
| GĐ2 — Phân tích | Pose, C1/C2, B0/P1, dữ liệu, nhãn và chỉ số | Đặc tả phương pháp, mẫu/target có phiên bản, protocol | Dữ liệu được phép dùng, nhãn đã kiểm, cấu hình được chọn trên tập phát triển |
| GĐ3 — Thiết kế | Module, trạng thái, thời gian, buffer, UI/audio/Room | Hợp đồng dữ liệu, kiến trúc, ca kiểm thử | Code tích hợp, xử lý callback cũ và tình huống gián đoạn |
| GĐ4 — Demo/đánh giá | Thực nghiệm và giải thích kết quả | Công cụ đo, app và bộ kết quả tái lập | B0/P1 trên người mới, pose Lite/Full, hiệu năng Android và giới hạn |

Bốn giai đoạn là cách tổ chức SE400. Khung trình bày 45 phút và lịch SE400 không được chuyển thành yêu cầu SE405. Kế hoạch sáu tuần trong tài liệu 06 là lịch triển khai tương đối của nhóm, cũng chưa phải lịch giảng viên.

## 3. Dùng chung có truy vết

Tài sản chung gồm đặc tả, code, video được đồng ý sử dụng, nhãn, mẫu, cấu hình và log. Kết quả ghi phiên bản code/model/template/config, split và thiết bị. Thay đổi giả định phải ghi lý do và cập nhật nơi sử dụng.

Báo cáo SE400 nhấn mạnh công nghệ, kiến trúc và đánh đổi. Báo cáo SE405 nhấn mạnh hiện thực phương pháp, Android, kiểm thử và số liệu. Bảng dùng ở cả hai phải ghi nguồn; đóng góp từng người/từng môn phải nhận diện được.

## 4. Trạng thái và bước xác nhận

Căn cứ là `EDGE_AI_4_GIAI_DOAN/07_DAC_TA_CHUNG_VA_PHAN_CONG.md` phiên bản 2 ngày 14/10/2026 và `00_BAT_DAU_TU_DAY.md` ngày 20/10/2026 trong SE400. Ba giai đoạn đầu là nền tảng/phân tích/thiết kế; app và benchmark còn cần triển khai. Tài liệu dự án chưa xác nhận P1 tốt hơn B0.

Nhóm cần xác nhận với thầy SE405 phạm vi squat, C1/C2, cải tiến sau pose và kỳ vọng về mô hình. Thầy đã chấp nhận hướng, chưa duyệt chi tiết. Cần xác nhận dùng chung tài sản hai môn; chốt mẫu/nhãn và thiết bị trước khi cam kết số liệu.
