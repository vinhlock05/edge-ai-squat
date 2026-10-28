# Kế hoạch triển khai và phân công nhóm 3 người

**Cập nhật: 21/10/2026 · Trạng thái: kế hoạch đề xuất.** Kế thừa vai trò trong SE400, điều chỉnh khối lượng cho một bài squat. Khung 6 tuần tính từ lúc nhóm bắt đầu triển khai; chưa phải lịch hoặc hạn nộp của giảng viên. Giả định lập kế hoạch là khoảng 10–12 giờ/người/tuần, cần thay bằng thời gian thực tế của nhóm.

## 1. Vai trò và review

| Thành viên | MSSV | Trách nhiệm chính | Review chéo |
|---|---|---|---|
| Tôn Vĩnh Lộc | 23520867 | Kiến trúc, tích hợp, CameraX, vòng đời, hiệu năng và log | Phương pháp do Bảo Ngọc phụ trách |
| Đào Lê Bảo Ngọc | 23521019 | Nghiên cứu pose, đặc trưng, B0/P1, phân tích kết quả | UI, dữ liệu và âm thanh do Khánh Ngọc phụ trách |
| Dương Khánh Ngọc | 23521020 | UI, âm thanh, Room, điều phối dữ liệu và nhãn | Camera, hợp đồng dữ liệu và log do Lộc phụ trách |

Cả ba cùng quay, gán nhãn, kiểm nhãn, chạy điện thoại, viết báo cáo và phản biện. Chủ trì bàn giao đầu ra và cách chạy lại; reviewer kiểm tra bằng chứng. Lộc điều phối tích hợp; benchmark và báo cáo chia cho cả nhóm.

## 2. Gói công việc

| Mã | Công việc và đầu ra | Chủ trì; hỗ trợ / reviewer | Phụ thuộc | Điều kiện nghiệm thu |
|---|---|---|---|---|
| WP01 | Khóa phạm vi C1/C2, camera, mẫu; nhật ký quyết định và danh mục câu hỏi thầy | Lộc; cả nhóm / Khánh Ngọc | Bối cảnh đề tài | Cả nhóm giải thích thống nhất mục tiêu, UNKNOWN, giới hạn và phần chưa xác nhận |
| WP02 | Tìm hiểu mô hình pose; mô tả kiến trúc, đầu ra, che khuất, Lite/Full và kế hoạch đo khớp | Bảo Ngọc; Lộc / Lộc | WP01 | Có nguồn gốc tài liệu, giải thích giới hạn và script/ca kiểm tra đầu ra |
| WP03 | Protocol quay/nhãn, mẫu, pilot, manifest và split theo người; kiểm tra độ thống nhất nhãn | Khánh Ngọc; cả nhóm / Bảo Ngọc | WP01 | Chốt nguồn mẫu, số người/video, người kiểm nhãn; video mẫu được hai người gán và xử lý bất đồng |
| WP04 | Công cụ trích khớp, B0 và cấu hình tái lập; kết quả lỗi ban đầu | Bảo Ngọc; Lộc làm trích khớp, Khánh Ngọc kiểm ca / Lộc | WP02, pilot WP03 | Chạy lại được; xử lý gián đoạn; báo cáo pha/chu kỳ/C1/C2 trên dữ liệu phát triển |
| WP05 | P1 cụ thể, cấu hình và thử bỏ từng thành phần | Bảo Ngọc; Lộc kiểm thời gian, Khánh Ngọc kiểm phản hồi / Lộc | WP04, nhãn phát triển | Cùng đầu vào/mẫu với B0; tham số có đơn vị; không dùng dữ liệu tương lai; có bảng so sánh |
| WP06 | Camera–pose–phân tích Android; trạng thái, buffer và mốc log | Lộc; Bảo Ngọc tích hợp analyzer / Khánh Ngọc | Hợp đồng WP01; WP04 | Không tồn đọng vô hạn; chặn callback cũ; pause/mất dấu/phục hồi đúng; log giữ frame và đoạn |
| WP07 | Thiết lập/đặt máy/tập/nghỉ/kết quả/lịch sử; audio, Room và phiên bản mẫu | Khánh Ngọc; Lộc nối module, Bảo Ngọc kiểm nghĩa kết quả / Bảo Ngọc | Hợp đồng WP01; WP06 | Luồng offline hoàn chỉnh; audio có ưu tiên/hạn dùng; lịch sử giữ cấu hình và phiên bản mẫu |
| WP08 | Test đã khóa, benchmark, phân tích, báo cáo và demo tái lập | Lộc điều phối; mỗi người phụ trách nhóm phép đo / review vòng | WP03–WP07 | Có cấu hình, thiết bị, dữ liệu nguồn, kết quả và giới hạn; người khác chạy lại được |

WP05 triển khai EMA theo Δt, cửa sổ chất lượng, xác nhận pha theo thời gian và vùng tham chiếu cùng pha như đặc tả phương pháp. Hiệu quả của từng thành phần phải được đo; các phần không hữu ích được ghi nhận thay vì giữ để tăng số tính năng.

Trong WP08, Bảo Ngọc tổng hợp chất lượng pose, B0/P1 và ablation; Lộc đo camera, độ trễ, bộ nhớ và nhiệt được hỗ trợ; Khánh Ngọc đo phản hồi sai/lặp/chậm, coverage, lưu lịch sử và phối hợp phép đo pin. Mỗi người viết phần phụ trách, sau đó review vòng.

## 3. Sáu tuần và mốc bàn giao

| Tuần | Mốc chung | Lộc | Bảo Ngọc | Khánh Ngọc |
|---|---|---|---|---|
| 1 | M1: phạm vi, protocol và pilot | Cấu trúc, hợp đồng, camera thử | Pose, định nghĩa đặc trưng, nhãn pha | Luồng màn hình, protocol, tổ chức pilot |
| 2 | M2: B0 chạy lại được; xác nhận kế hoạch dữ liệu | Trích khớp, log, Android skeleton | B0, phân tích lỗi | Quay/nhãn đợt chính, Room/UI |
| 3 | M3: P1 và app tích hợp đầu tiên | Camera/pose, lifecycle | P1, kiểm tra từng thành phần | UI/audio, kiểm nhãn, lịch sử |
| 4 | M4: khóa phương pháp và test | Tích hợp, phép đo hiệu năng | Chọn tham số bằng tập phát triển | Khóa nhãn/split, chạy ca phản hồi |
| 5 | M5: hoàn tất test và benchmark | Chạy thiết bị, phân tích độ trễ | B0/P1, pose, ablation | Chạy thiết bị, coverage/audio/pin |
| 6 | M6: bản bàn giao và demo | Đóng gói, kiến trúc, tích hợp báo cáo | Phương pháp/kết quả/giới hạn | Dữ liệu, hướng dẫn, demo và báo cáo |

Ghi giờ thực tế và vướng mắc hàng tuần để cân bằng tải; tuần quay hoặc đo máy có thể hoán đổi hỗ trợ. Không mặc định chuyển việc dang dở sang nhóm trưởng. Ngày lịch chờ hạn môn và lịch thiết bị.

## 4. Điều kiện chốt và kiểm soát phạm vi

Sau pilot chốt người cung cấp/kiểm mẫu, số người/video, quy tắc nhãn, chia tập, thiết bị và phép đo pin/nhiệt khả dụng. Mục tiêu lập kế hoạch trong tài liệu 04 là pilot 3 người, bộ chính 8 người với 64 clip, chia 5 người phát triển và 3 người test; số thực tế được xác nhận tại M1. Số người chưa chốt không phải kết quả hay yêu cầu của thầy. Mẫu nhỏ phải đi cùng kết luận giới hạn.

Khi trễ, cắt trước các bài ngoài squat, chính sách thích ứng tần suất và mô hình nhỏ. Giữ nghiên cứu pose, B0/P1, nhãn độc lập, test người mới và các phép đo cốt lõi. Không bớt đánh giá để giữ màn hình phụ.

Nhánh mô hình nhỏ chỉ mở khi có nhiệm vụ rõ, nhãn phù hợp, thời gian và đường triển khai Android đã kiểm chứng. Khi mở, phải có người chủ trì, mốc dừng, baseline, phép đo và báo cáo riêng; quyết định tại M2, trước khi vượt tải kế hoạch.
