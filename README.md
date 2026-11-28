# Dự án Android phân tích squat bằng Edge AI

Nhóm xây dựng ứng dụng phân tích biên độ và nhịp squat từ camera nhìn nghiêng, suy luận tại điện thoại và phản hồi bằng hình ảnh, âm thanh. Dự án dùng chung hướng nghiên cứu với seminar SE400 về Edge Computing with AI và phát triển phần ứng dụng cho SE405.

**Ngày khởi tạo tài liệu: 21/10/2026.**

**Cập nhật 28/11/2026:**
- App đã có luồng live camera → MediaPipe Full/CPU → hiệu chỉnh → B0 hoặc P1 → phản hồi trung tính và âm thanh → lịch sử phiên.
- Có chính sách thiếu dữ liệu 3 mức, phục hồi không nối chu kỳ dở, và replay B0/P1 trên cùng dữ liệu.
- **Chưa có:** C1/C2 (luôn UNKNOWN), nhãn để tính độ chính xác, benchmark chính thức, mô hình tự huấn luyện.

## Demo nhanh

- [Runbook build, chạy và demo](docs/26_RUNBOOK_DEMO.md)
- [Trạng thái và bằng chứng](docs/27_TRANG_THAI_BANG_CHUNG.md): PASS / NOT_RUN / DIAGNOSTIC
- [Các điểm lệch thiết kế so với GĐ2/GĐ3](docs/DESIGN_DEVIATIONS.md)
- Tài liệu từng task:
  - [A05 điều phối và thiếu dữ liệu](docs/14_A05_DIEU_PHOI.md)
  - [B04 P1 live](docs/22_B04_P1_LIVE.md)
  - [B05 replay và chỉ số](docs/23_B05_REPLAY_METRICS.md)
  - [C03 phản hồi](docs/24_C03_FEEDBACK.md)
  - [C04 lịch sử](docs/25_C04_HISTORY.md)

## Bắt đầu đọc

1. [Đề cương dự án](docs/01_DE_CUONG_DU_AN.md): mục tiêu, phạm vi, đóng góp và sản phẩm.
2. [Phương pháp AI](docs/02_PHUONG_PHAP_AI.md): nghiên cứu pose, B0, P1 và giới hạn kết luận.
3. [Kiến trúc Android](docs/03_KIEN_TRUC_ANDROID.md): module, thời gian, camera, trạng thái và phản hồi.
4. [Dữ liệu và gán nhãn](docs/04_DU_LIEU_VA_GAN_NHAN.md): cách quay, chia người, gán nhãn và kiểm tra.
5. [Thực nghiệm và chỉ số](docs/05_THUC_NGHIEM_VA_CHI_SO.md): chất lượng khớp, phân tích động tác, độ trễ, pin và nhiệt.
6. [Kế hoạch và phân công](docs/06_KE_HOACH_VA_PHAN_CONG.md): nhiệm vụ ba thành viên, đầu ra và nghiệm thu.
7. [Liên kết SE400 và SE405](docs/07_LIEN_KET_SE400_SE405.md): tái sử dụng nghiên cứu, phân biệt báo cáo hai môn.
8. [Nguồn tham khảo](docs/08_NGUON_THAM_KHAO.md): tài liệu chính thức và cách dùng nguồn.
9. [Cấu trúc và biểu mẫu](docs/09_CAU_TRUC_VA_BIEU_MAU.md): vị trí lưu dữ liệu, cấu hình và log.
10. [Thiết kế CSDL và ERD](docs/10_THIET_KE_CSDL.md): sáu bảng Room, khóa, quan hệ và ràng buộc trước khi code.
11. [Task code cho nhóm](docs/11_TASK_CODE_CHO_NHOM.md): công việc A01–A06, B01–B06, C01–C06, phụ thuộc và nghiệm thu.
12. [Hồ sơ dữ liệu pilot](docs/12_HO_SO_DU_LIEU_PILOT.md): nguồn, quyền sử dụng, sáu video ứng viên và split theo người đang đề xuất.
13. [Contract và bộ điều khiển phiên A02](docs/13_HOP_DONG_A02.md): trạng thái, token và trách nhiệm của các module khi tích hợp.
14. [Giao diện phiên tập C02](docs/20_C02_SESSION_UI.md): khung giao diện, fixture mô phỏng và các phần chưa nối vào app thật.
15. [Công cụ gán nhãn pilot C05](docs/18_C05_GAN_NHAN_PILOT.md): xem video gốc và ghi bản nháp riêng.
16. [Cầu nối replay B03](docs/18_B03_REPLAY_BRIDGE.md) và [thành phần thời gian B04](docs/19_B04_TEMPORAL_PRIMITIVE.md): cách chạy chẩn đoán và giới hạn.
17. [Kiểm kê ứng viên development B01](docs/21_B01_DEVELOPMENT_INVENTORY.md): truy vết file đề xuất và kiểm tra trùng byte trước khi chốt split.

Bản Word để nhóm đọc và trao đổi nằm trong `docs/word/`: [đề cương](docs/word/DE_CUONG_DU_AN_EDGE_AI_SQUAT.docx) và [phân công](docs/word/KE_HOACH_VA_PHAN_CONG_NHOM_3_NGUOI.docx). Nguồn Markdown trong `docs/` phục vụ chỉnh sửa và quản lý phiên bản. Khi đổi nội dung đề cương hoặc phân công, cập nhật nguồn trước và xuất lại Word để hai bản thống nhất. ERD và backlog task là tài liệu bổ sung ngày 28/10/2026.

## Thành viên

| Thành viên | MSSV | Trách nhiệm chính |
|---|---|---|
| Tôn Vĩnh Lộc | 23520867 | Kiến trúc, camera, tích hợp và đo hiệu năng |
| Đào Lê Bảo Ngọc | 23521019 | Mô hình pose, B0/P1 và phân tích kết quả |
| Dương Khánh Ngọc | 23521020 | Giao diện, âm thanh, Room và điều phối dữ liệu |

Cả ba cùng thu thập, gán nhãn, kiểm thử và viết báo cáo. Phân công chi tiết nằm trong tài liệu 06.

## Cấu trúc thư mục

```text
edge-ai-squat/
  docs/                  Đề cương và đặc tả nguồn
    word/                Hai bản Word để đọc và bàn giao
  android/               Project Android Kotlin Compose A01
  research/              Thực nghiệm pose và thuật toán phân tích
    pose/ baseline/ proposed/ optional-model/
  configs/               Cấu hình có phiên bản và mẫu tham chiếu
  data/                  Dữ liệu quản lý theo participant và session
    manifests/ raw/ annotations/ processed/ splits/
  models/                Model và hồ sơ nguồn, giấy phép, mã băm
    pose/ custom/
  experiments/           Protocol, log từng lượt và kết quả tổng hợp
    protocols/ runs/ results/
  assets/                Âm thanh và tư liệu tham chiếu
    audio/ reference/
  tests/scenarios/       Kịch bản kiểm thử và biên bản
  reports/               Báo cáo, bảng số liệu và tài liệu demo
  tools/documents/       Công cụ xuất lại tài liệu Word
  .work/                 Bản render và kiểm tra nội bộ
```

`android/` chứa project Gradle và hướng dẫn build; `research/pose/` có công cụ replay pilot, còn phương pháp và luồng tập vẫn đang phát triển. README tại từng thư mục nêu đầu vào và đầu ra cần tạo. Không chuyển mã AR cũ vào đây.

## Làm việc trên GitHub

Đọc [CONTRIBUTING.md](CONTRIBUTING.md) để nhận task, tạo nhánh và review. Repo ban đầu chỉ có tài liệu, thiết kế, biểu mẫu và khung thư mục. Chưa có CI build app hoặc issue tự động; các task được theo dõi từ tài liệu 11 cho tới khi nhóm tạo bảng công việc.

## Bước tiếp theo

Thực hiện pilot nhỏ để kiểm tra góc quay, tiêu chí, khả năng gán nhãn và thiết bị. Sau pilot, khóa phiên bản protocol, danh sách người phát triển/test và cấu hình trước khi thu bộ chính. Các giá trị chưa có cơ sở được giữ `null` trong mẫu cấu hình; không chạy mẫu như cấu hình đã hiệu chỉnh.
