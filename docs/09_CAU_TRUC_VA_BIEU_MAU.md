# Cấu trúc dự án và biểu mẫu

## Vị trí tài sản

`android/` dành cho dự án Android sau này; `research/` dành cho pose, B0, P1 và nhánh model có điều kiện. `models/` chứa model cùng hồ sơ nguồn, giấy phép và SHA256. `configs/` lưu cấu hình phương pháp và mẫu tham chiếu có phiên bản.

`data/` tách video gốc, manifest, nhãn, dữ liệu trung gian và split. `experiments/` tách protocol, log từng lượt và kết quả suy ra. `tests/scenarios/` chứa kịch bản và biên bản kiểm thử. `reports/` dành cho báo cáo và demo. Bản Word hiện hành nằm trong `docs/word/`.

Các thư mục mới chỉ có hướng dẫn và mẫu. Những chuỗi tên module trong tài liệu chưa phải mã đã triển khai. `.gitignore` giữ video gốc, dữ liệu trung gian, model và log thô ngoài Git mặc định; cần quản lý sao lưu riêng vì tệp bị ignore không được lưu bằng commit.

## Các mẫu có sẵn

| Mẫu | Mục đích |
|---|---|
| data/manifests/data_manifest.template.csv | Liên kết clip người phiên split mẫu và đồng ý sử dụng |
| data/annotations/annotations.template.csv | Nhãn pha chu kỳ C1 C2 và thời điểm đủ bằng chứng |
| data/annotations/manual_landmarks.template.csv | Nhãn tọa độ khớp 2D bằng tay và trạng thái mơ hồ |
| data/splits/split.template.json | Danh sách mã người pilot phát triển test |
| configs/b0.template.json | Cấu hình B0 và phiên bản model camera |
| configs/p1.template.json | Cấu hình P1 có đơn vị thời gian rõ |
| configs/reference_template.template.json | Mẫu tham chiếu và khoảng mục tiêu có phiên bản |
| experiments/protocols/run_manifest.template.json | Điều kiện thiết bị và cấu hình mỗi lượt |
| experiments/protocols/frame_metrics.template.csv | Log ảnh pose thời gian và tài nguyên |
| experiments/protocols/event_metrics.template.csv | Assessment và ghép sự kiện nhãn dự đoán |
| experiments/results/summary_results.template.csv | Chỉ số tổng hợp kèm đơn vị và số mẫu |
| tests/scenarios/test_cases.template.csv | Mười hai ca kiểm thử đề xuất với trạng thái NOT_RUN |

Mẫu CSV chỉ có header, riêng ca kiểm thử có nội dung đề xuất và trạng thái chưa chạy. Cấu hình có `null` là dữ liệu phải xác định, không phải giá trị mặc định được phép suy diễn. `TEMPLATE_NOT_RUNNABLE` và `NOT_LOCKED` giúp tránh nhầm biểu mẫu với cấu hình thực nghiệm.

## Quy tắc ID và thời gian

Dùng mã giả P001, S001, C001 cho người phiên clip theo quy tắc nhóm thống nhất; mọi biến thể phải truy về clip gốc. ID sự kiện duy nhất trong run và phiên. Mỗi thay đổi nhãn lưu annotatorId cùng version; file phân xử được tạo riêng và không ghi đè nhãn gốc.

`sourceTimestampMs` và `sufficientEvidenceSourceMs` thuộc hệ thời gian video/ảnh. Các trường có hậu tố `MonoMs` thuộc một đồng hồ monotonic của app. `decisionSourceMsAligned` chỉ điền khi đã có ánh xạ được xác minh, đồng thời ghi `clockMappingVersion`; nếu chưa có thì để trống. CSV để trống cho thiếu dữ liệu, không điền số 0 thay cho giá trị không có.

Pin dùng `batteryChargeCounterUah` theo microampere giờ và `batteryEnergyCounterNwh` theo nanowatt giờ. Không đổi hai đại lượng này thành cùng loại số liệu nếu chưa có phương pháp quy đổi phù hợp. PSS trong log dùng kB theo API; báo cáo ghi đúng loại bộ nhớ thực sự đo.

## Xuất tài liệu

`tools/documents/build_documents.py` tạo hai DOCX từ các nguồn Markdown. Script kiểm tra runtime Python đóng gói; không cài thư viện hoặc sửa môi trường hệ thống. Sau xuất cần render và xem lại các trang trước bàn giao. `.work/` chứa PDF và PNG phục vụ kiểm tra nội bộ, không phải kết quả benchmark của dự án.
