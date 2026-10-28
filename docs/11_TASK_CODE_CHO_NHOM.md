# Danh sách task code cho nhóm ba người

Ngày lập: 28/10/2026. Đây là backlog để triển khai theo [phân công tổng thể](06_KE_HOACH_VA_PHAN_CONG.md). Các task đều chưa bắt đầu; chưa có issue GitHub, app hoặc thuật toán thực thi được tạo bởi tài liệu này.

## Hợp đồng chung trước khi làm song song

Lộc và Bảo Ngọc thống nhất FramePacket, PoseObservation, MotionObservation và AssessmentEvent theo tài liệu 03. Khánh Ngọc tham gia chốt SessionUiState, dữ liệu lưu và FeedbackCommand. Các kiểu dữ liệu chung chỉ có một nguồn; không để ba người tự định nghĩa ba kiểu kết quả khác nhau.

Chọn chính xác tên package và phiên bản công cụ tại task A01. Các tên class dưới đây là ranh giới trách nhiệm đề xuất, có thể tổ chức trong một Gradle module trước. B0/P1 được thiết kế để phần phân tích chạy được với dữ liệu replay, không buộc phải mở camera mới kiểm tra được.

## Lộc chủ trì camera và tích hợp

| Task | Phần code và đầu ra | Phụ thuộc | Nghiệm thu |
|---|---|---|---|
| A01 | Tạo Android Kotlin Compose project, cấu hình build có phiên bản và hướng dẫn chạy | Phạm vi, thiết bị dev | Build và mở app khung trên máy thật; chưa cần pose |
| A02 | Tạo model/contract chung và SessionController | A01, thống nhất cả nhóm | State và ID đoạn rõ; pause/nghỉ/phục hồi có contract |
| A03 | CameraAdapter: quyền camera, preview, xoay ảnh và backpressure | A01–A02 | Preview dùng được; giải phóng ImageProxy đúng; không queue ảnh vô hạn |
| A04 | PoseEngine: Full/CPU, callback, token và single-flight | A03, hồ sơ model B01 | Nhận khớp kèm timestamp; callback cũ không cập nhật phiên mới |
| A05 | Nối analyzer và feedback, log từng bước, xử lý lifecycle | A04, B02–B04, C02 | Chạy được một chu kỳ; ra nền hoặc mất dấu không đếm nối |
| A06 | Công cụ đo độ trễ, bộ nhớ, nhiệt và đóng gói bản demo | A05, C03–C04 | Log có cấu hình và mốc rõ, có hướng dẫn tái lập |

Khánh Ngọc review camera, state và log. Bảo Ngọc hỗ trợ kiểm tra ý nghĩa timestamp/feature và tích hợp analyzer.

## Bảo Ngọc chủ trì phương pháp và nghiên cứu pose

| Task | Phần code và đầu ra | Phụ thuộc | Nghiệm thu |
|---|---|---|---|
| B01 | Hồ sơ model, thử trích khớp Lite/Full và định dạng replay | Protocol pilot, A02 | Có nguồn/hash/config; dữ liệu trích truy về clip và split |
| B02 | FeatureExtractor: góc gối, hông tương đối, bên quan sát và kiểm dữ liệu | Contract A02, B01 | Tính hình học trên pixel; mất dữ liệu trả trạng thái rõ |
| B03 | B0: EMA, hysteresis, máy trạng thái, chu kỳ và C1/C2 | B02, mẫu phát triển | Xử lý chu kỳ nông, gián đoạn; kết quả replay đối chiếu được |
| B04 | P1: lọc theo delta t, quality window, dwell, nhất quán và vùng mẫu cùng pha | B03, phân tích lỗi dev | Không dùng tương lai; các thành phần bật/tắt được bằng config |
| B05 | Script tính chỉ số, so B0/P1 và thử bỏ từng phần | B03–B04, nhãn được kiểm | Cùng đầu vào/mẫu; tính được chất lượng, coverage và độ trễ quyết định |
| B06 | So chất lượng khớp Lite/Full, tổng hợp thất bại và kết quả | B01, nhãn pose thủ công | Tách coverage/jitter với sai số vị trí, ghi đúng phạm vi nhãn |

Lộc review phương pháp và cách chạy. Khánh Ngọc hỗ trợ nhãn, tình huống phản hồi và kiểm tra kết quả C1/C2.

## Khánh Ngọc chủ trì giao diện âm thanh và database

| Task | Phần code và đầu ra | Phụ thuộc | Nghiệm thu |
|---|---|---|---|
| C01 | Chốt và tạo Room Entity/DAO/Repository theo ERD | A02, tài liệu 10 | Lưu phiên và con, giữ phiên bản mẫu, null đúng và retry không trùng |
| C02 | UI thiết lập/đặt máy/tập/nghỉ; nối SessionUiState | A01–A02 | Dùng dữ liệu giả có gắn nhãn để phát triển UI; không gọi đó là kết quả AI |
| C03 | FeedbackController và tài nguyên audio offline | A02, AssessmentEvent, mục tiêu C1/C2 | Có TTL, priority, cooldown; hủy phản hồi cũ và log trạng thái phát |
| C04 | Kết quả, lịch sử, chi tiết phiên và lỗi lưu | C01, A05 | Mở lại đúng mẫu/config; hiển thị hoàn thành/gián đoạn và UNKNOWN |
| C05 | Công cụ/biểu mẫu hỗ trợ kiểm nhãn, manifest và quản lý split | Protocol dữ liệu | ID và split kiểm được; không dùng output B0/P1 làm nhãn |
| C06 | Test luồng người dùng, phản hồi, coverage và phép đo pin | C02–C04, A06, B05 | Có ca đã chạy và log thật; ghi rõ khả năng hỗ trợ của thiết bị |

Bảo Ngọc review UI, âm thanh và dữ liệu. Lộc hỗ trợ nối DB/state và kiểm tra lỗi tích hợp.

## Thứ tự tích hợp

1. Cả nhóm chốt contract và thiết bị; Lộc làm A01–A02, Bảo Ngọc nghiên cứu B01, Khánh Ngọc chuẩn bị C01/C02/C05.
2. Lộc làm camera/pose; Bảo Ngọc xây B02–B03 trên replay; Khánh Ngọc phát triển UI/DB bằng dữ liệu giả rõ nguồn.
3. Tích hợp B0 thành luồng camera → phân tích → phản hồi → lưu. Giải quyết các lỗi lifecycle và contract trước khi thêm P1.
4. Bảo Ngọc triển khai P1 trên dev; cả nhóm thu/kiểm nhãn và khóa cấu hình trước test.
5. Cả nhóm kiểm thử người mới và thiết bị; mỗi người viết phần code, dữ liệu và phép đo mình phụ trách theo WP08.

Mỗi task bàn giao code, hướng dẫn chạy, cấu hình và bằng chứng kiểm tra phù hợp. Test thuật toán ưu tiên chuỗi đã gán nhãn và tình huống biên; test DB ưu tiên transaction/ràng buộc/retry; test camera và audio cần bổ sung máy thật.

## Theo dõi tiến độ

Khi tạo issue hoặc pull request, dùng task ID trong tiêu đề và liên kết với WP tương ứng. Trạng thái gợi ý: chưa nhận, đang làm, chờ review, cần sửa, hoàn tất. Chỉ chuyển hoàn tất khi đầu ra có thể chạy lại và reviewer đã kiểm tra. Mô hình học bổ sung, thích ứng tần suất và bài khác chỉ được mở sau quyết định phạm vi riêng.
