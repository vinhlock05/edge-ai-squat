# Dữ liệu và quy trình gán nhãn

**Trạng thái: đề xuất ngày 21/10/2026, chưa thu thập.** Quy mô giúp lập kế hoạch cho ba người, không bảo đảm độ tin cậy thống kê. Phạm vi là squat nhìn nghiêng, đối chiếu mẫu/mục tiêu C1/C2, không chứng nhận an toàn hay đánh giá toàn diện kỹ thuật.

## 1. Những quyết định phải khóa trước khi quay chính

- **C1 — Biên độ theo mẫu:** ghi nguồn mẫu, điều kiện quay, ví dụ phù hợp/lệch và cách xử lý sát ranh giới.
- **C2 — Nhịp theo mục tiêu:** chọn khoảng thời gian pha xuống/lên; đây là mục tiêu phiên tập, không phải khuyến nghị sức khỏe.
- Khóa hướng quay, bên quan sát, mốc pha và phiên bản hướng dẫn. Khoảng mục tiêu có căn cứ; tham số thuật toán chỉ hiệu chỉnh trên tập phát triển.

Gán nhãn từ video gốc và mẫu tham chiếu. Không dùng góc MediaPipe, ngưỡng B0/P1 hoặc kết quả ứng dụng làm ground truth. Dùng pilot để sửa hướng dẫn chưa rõ.

## 2. Quy mô và cách chia

| Đợt | Mục tiêu đề xuất | Mục đích |
|---|---|---|
| Pilot | 3 người, một số clip ngắn | Thử góc quay, cách đặt tên, biểu mẫu và độ rõ của nhãn; không dùng làm test |
| Dữ liệu chính | 8 người × 2 phiên × 4 clip = 64 clip | 5 người phát triển, 3 người test; mỗi người chỉ thuộc một tập |
| Phương án giảm | 6 người: 4 phát triển, 2 test | Chỉ áp dụng nếu thiếu nguồn lực; công bố là nghiên cứu thăm dò quy mô nhỏ |

Mỗi clip dự kiến 4–6 lần nếu thoải mái; khoảng 256–384 lần là ước lượng công quay, không bắt buộc hoàn thành. Cho phép dừng/nghỉ. Pilot dùng mã riêng; người pilot chỉ được tham gia tập phát triển, video pilot vẫn tách riêng.

Chốt danh sách người và split trước khi trích khớp hoặc tạo cửa sổ. Hai phiên của cùng một người phải cùng split. Mọi ảnh cắt, chuỗi khớp và dữ liệu biến đổi kế thừa split của video gốc. Test được giữ kín trong quá trình chỉnh ngưỡng, mẫu và thuật toán. Nếu sau test phải sửa phương pháp, ghi đó là phân tích sau test và cần đợt kiểm thử mới cho kết luận xác nhận.

## 3. Quay dữ liệu

Đặt máy cố định nhìn nghiêng, thấy vai tới cổ chân. Ghi bên gần camera `left`/`right` theo cơ thể, chiều ảnh, rotation/mirror, vị trí máy, ánh sáng và vật cản. Giữ góc quay trong đoạn liên tục.

Mỗi phiên dự kiến bốn clip: biên độ/nhịp gần mẫu; biên độ khác mục tiêu trong phạm vi người tập tự thấy thoải mái; nhịp thay đổi hoặc dừng; tình huống vận hành như bước ra khỏi khung rồi quay lại. Không yêu cầu tạo tư thế có hại để có “lỗi”. Ghi tình huống thực tế, không mặc định chỉ dẫn quay là nhãn cuối cùng. Clip khó quan sát vẫn có giá trị cho nhãn không đủ dữ liệu.

Dùng mã giả; ghi đồng ý về lưu trữ, người được xem và phạm vi báo cáo/demo. Tách thông tin liên hệ khỏi dữ liệu; không công khai video mặc định. Dataset ngoài cần kiểm tra quyền sử dụng và nhãn; không ghép skeleton khác chuẩn trực tiếp.

## 4. Nhãn cần tạo

| Cấp nhãn | Nội dung bắt buộc |
|---|---|
| Đoạn/pha | STANDING, DESCENDING, BOTTOM, ASCENDING, UNKNOWN; thời điểm bắt đầu/kết thúc |
| Chu kỳ | Mã chu kỳ, ranh giới, hoàn thành hoặc gián đoạn; không nối chu kỳ qua mất dấu |
| C1 | MATCH, DEVIATION hoặc UNKNOWN ở cấp chu kỳ; lý do và thời điểm đủ bằng chứng |
| C2 | Nhãn riêng cho pha xuống/lên hoặc tổng hợp có quy tắc; thời lượng thủ công và kết quả đối chiếu mục tiêu |
| Quan sát | Khớp bị che, ra khỏi khung, quay người, bên quan sát không xác định; khoảng thời gian không thể đánh giá |

BOTTOM là khoảng cực tiểu/đổi hướng; nếu không dừng rõ, dùng mốc xuống–lên và dung sai đã thống nhất. Ranh giới theo timestamp video, không giả định FPS đều. Thiếu bằng chứng gán UNKNOWN, không ép thành MATCH/DEVIATION.

`sufficientEvidenceSourceMs` là thời điểm sớm nhất có thể đưa kết luận từ thông tin đã xuất hiện: C1 thường cần thấy cực trị và đổi hướng; kết luận pha quá nhanh cần pha kết thúc; vượt thời gian tối đa có thể xác định khi giới hạn bị vượt. Quy tắc phải giống nhau giữa các phương pháp ở cùng nhiệm vụ. Không lấy mốc quyết định của P1 làm nhãn này.

## 5. Hai người gán nhãn và kiểm tra

Hai thành viên gán nhãn độc lập toàn bộ test và ít nhất 25% clip phát triển, chưa xem dự đoán B0/P1. Người thứ ba phân xử bất đồng bằng video, mẫu và hướng dẫn. Lưu cả nhãn gốc, nhãn đã phân xử và lý do sửa. Pilot dùng để thống nhất cách hiểu; không biến việc thống nhất sau cùng thành bằng chứng hai người ban đầu đồng ý.

Báo tỷ lệ đồng ý C1/C2, ma trận bất đồng và sai lệch ranh giới thời gian giữa hai người. Với trường hợp không thống nhất vì dữ liệu mơ hồ, dùng UNKNOWN hoặc loại khỏi nhiệm vụ tương ứng, đồng thời báo số lượng và nguyên nhân. Chỉ loại theo quy tắc đã chốt, không vì thuật toán làm sai.

## 6. Bàn giao dữ liệu

Giữ video gốc bất biến. Manifest liên kết clip–người–phiên–split–mẫu; nhãn ghi annotator/version. Khớp trích xuất là dữ liệu trung gian có model/config riêng. Bản phát hành có danh sách file, hash và changelog.

Kiểm tra split không trùng người, ID duy nhất, timestamp hợp lệ, chu kỳ gián đoạn không tính hoàn thành, test không xây mẫu. Báo số người/clip/phút/chu kỳ thực tế; giữ “chưa thu thập” tới khi có dữ liệu.
