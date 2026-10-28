# Cách làm việc của nhóm

## Nhận việc và tạo nhánh

Đọc [phân công theo gói công việc](docs/06_KE_HOACH_VA_PHAN_CONG.md), [danh sách task code](docs/11_TASK_CODE_CHO_NHOM.md) và đặc tả của module trước khi bắt đầu. Người chủ trì xác nhận task đang nhận trong issue hoặc bảng công việc mà nhóm sử dụng. Danh sách trong tài liệu chưa đồng nghĩa issue đã được tạo trên GitHub.

Tạo nhánh từ `main` mới nhất, dùng tên `codex/<task-id>-<noi-dung>`; ví dụ `codex/a01-android-project`. Mỗi pull request tập trung vào một đầu ra có thể review. Hạn chế sửa đồng thời cùng tệp với người khác; thay đổi contract cần thống nhất với hai phía trước khi sửa.

## Review và tích hợp

- Lộc review phương pháp và thuật toán của Bảo Ngọc.
- Bảo Ngọc review UI, dữ liệu và âm thanh của Khánh Ngọc.
- Khánh Ngọc review camera, contract và log của Lộc.

Pull request mô tả vấn đề, phần thay đổi, cách kiểm tra và giới hạn còn lại. Ghi video/ảnh hoặc log cho hành vi quan sát được khi có điều kiện. Người làm bàn giao cách chạy; reviewer kiểm tra theo điều kiện nghiệm thu, không chỉ xem ảnh màn hình.

Chỉ ghi đã kiểm tra khi đã thực hiện trên code và môi trường tương ứng. Không điền số benchmark vào bảng mẫu để minh họa. Không đưa thay đổi API SDK chưa được kiểm tra tương thích vào cấu hình thực nghiệm đã khóa.

## Tài liệu và dữ liệu

Nguồn Markdown trong `docs/` là nội dung để chỉnh sửa. Khi cập nhật đề cương hoặc bản phân công, xuất lại DOCX và kiểm tra bố cục trước khi bàn giao. Cập nhật README nếu thêm tài liệu hoặc đổi vị trí tệp.

Không commit token, mật khẩu, `.env`, `local.properties`, keystore, video người tham gia hoặc thông tin liên hệ. Dữ liệu thô, model binary và log nằm ngoài Git theo `.gitignore`; nhóm cần sao lưu bằng nơi lưu trữ được thống nhất. Manifest và nhãn được đưa vào repo chỉ khi phù hợp phạm vi đồng ý và không chứa thông tin định danh.

Mẫu `.template.json` và `.template.csv` được giữ để sao chép thành bản có phiên bản khi chạy thật. Giá trị `null`, `NOT_RUN` hoặc `NOT_LOCKED` không phải tham số thực nghiệm đã quyết định.

## Trạng thái ban đầu của repo

Repo ban đầu chứa đề cương, thiết kế, phân công, biểu mẫu và khung thư mục. `android/` chưa là Gradle project; `research/` chưa có pipeline thực nghiệm. Quyền riêng tư của repo không thay cho việc rà file trước khi commit. Chưa có workflow CI chạy build hoặc test ứng dụng.
