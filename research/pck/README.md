# research/pck: độ chính xác khung xương so với nhãn tay

Trả lời góp ý của thầy SE405: có số liệu về **khả năng xác định bộ khung xương** của Pose Landmarker Full và Lite. Khác `docs/28`: ở đó chỉ so Lite với Full (không có ground truth); ở đây so cả hai với **nhãn tay**.

## Quy tắc (chốt 14/12/2026, trước khi gán nhãn)

**Chọn frame** (`select_frames.py`):
- Không nhìn kết quả pose.
- 5 clip pilot × 20 frame, cộng 2 clip tự quay chân phải × 25 frame, tổng **150 frame**.
- Mỗi clip lấy frame cách đều trong khoảng 5%–95% số frame.
- `frame_id` là thứ tự giải mã, trùng `frame_id` trong `frames.jsonl` của các lượt Full/Lite (`research/pose/replay_pilot.py`, cùng góc xoay 0°).

**Gán nhãn** (`label_keypoints.py`):
- Click hông, gối, cổ chân **phía chân app quan sát**: clip pilot chân trái, clip tự quay chân phải.
- Không thấy hoặc không chắc thì bấm `x`. Khớp đó ghi `NOT_VISIBLE` và không vào mẫu số PCK; số khớp bị loại báo riêng.
- Người gán không xem khung xương của model.
- **Một người gán** (mã `A1`), nên không có độ thống nhất giữa hai người gán; báo cáo ghi rõ giới hạn này.

**Tính PCK** (script tính ở bước sau):
- Khớp được tính là đúng khi khoảng cách tới nhãn ≤ α × chiều dài chân, với α = 0,05 và 0,10. Chiều dài chân = |hông–gối| + |gối–cổ chân| **theo nhãn tay** của chính frame đó.
- Cách chuẩn hóa này giống `docs/28`. Frame thiếu nhãn hông, gối hoặc cổ chân thì không tính được chiều dài chân, nên bị loại.
- Model không phát hiện người, hoặc không trả khớp đó, thì tính là **sai** (không bỏ khỏi mẫu số). Tỉ lệ này báo riêng.
- Báo theo từng model, từng khớp, nhóm clip pilot / tự quay, và sai lệch góc gối (độ) so với góc từ nhãn.

## Chạy

```powershell
$py = "C:\Users\Admin\AppData\Roaming\uv\python\cpython-3.12.13-windows-x86_64-none\python.exe"
$env:PYTHONPATH = "<site-packages của venv B01 (PyAV, Pillow)>"
& $py -X utf8 research\pck\select_frames.py --output-dir <thư mục ảnh mới, ngoài repo> `
  --frames-csv experiments\labels\pck_frames_20261214.csv `
  --own-root <buoi-06-12\own_right\prepared> --pilot-root "<dataset\...\Dataset Subject-wise>"
& $py -X utf8 research\pck\label_keypoints.py --frames-csv experiments\labels\pck_frames_20261214.csv `
  --image-dir <thư mục ảnh> --labels experiments\labels\pck_keypoints_A1.csv --annotator A1
& $py -m unittest discover -s research\pck
```

Ảnh frame có người tập nên **không commit**; chỉ commit danh sách frame và file nhãn tọa độ.

## Kết quả (gán nhãn và tính ngày 17/12/2026)

Nhãn: `A1`, một người gán, 150 frame trong khoảng 9 phút. Pose chạy offline trên PC bằng chính hai file `.task` của app (Full `4eaa5eb7…`, Lite `59929e1d…`), CPU, `RunningMode.VIDEO`, theo thứ tự frame của cả clip (`b01_pilot_{full,lite}_*_20261129_01`). Tóm tắt máy đọc: `experiments/results/pck_A1_pilot_20261217.json` (`compute_pck.py`).

**Frame dùng được: 62/150, đều từ 5 clip pilot.**
- 88 frame bị loại vì có ít nhất một khớp `NOT_VISIBLE`, nên không tính được chiều dài chân (theo quy tắc chốt).
- Cả 50 frame của 2 clip tự quay bị loại: bàn gỗ phía trước che cổ chân ở mọi frame. Vì vậy không có số cho nhóm "tự quay".
- 38 frame pilot bị loại: quần dài tối màu không xác định được gối/hông, che mờ ẩn danh của bộ dữ liệu, mờ do chuyển động.

| Mô hình | PCK@0,05 | PCK@0,10 | Hông @0,10 | Gối @0,10 | Cổ chân @0,10 | Frame không thấy người |
|---|---|---|---|---|---|---|
| Full | **23,7%** (44/186) | **59,7%** (111/186) | 43,5% | 64,5% | 71,0% | 4/62 |
| Lite | 10,8% (20/186) | 34,9% (65/186) | 35,5% | 37,1% | 32,3% | 5/62 |

| Mô hình | Sai lệch góc gối so với nhãn (n) | Trung vị | Trung bình | Lớn nhất |
|---|---|---|---|---|
| Full | 58 frame | 9,6° | 25,5° | 132,8° |
| Lite | 57 frame | 15,1° | 30,8° | 128,6° |

**PCK@0,10 theo clip (Full / Lite):** 001_bad 41,7% / 10,4% · 002_bad 29,2% / 16,7% · 002_good 65,0% / 43,3% · 003_bad 94,4% / 66,7% · 003_good 77,8% / 50,0%. Số frame mỗi clip nhỏ (6–20), chỉ để thấy độ chênh giữa các clip.

**Phân tích thêm sau khi có số (post-hoc, không có trong quy tắc chốt):** đếm frame mà bộ điểm hông–gối–cổ chân của **chân bên kia** nằm gần nhãn hơn chân được chọn, tức model nhầm trái/phải khi quay nghiêng. Full: 6/58 frame (10%); Lite: 13/57 frame (23%). Frame lệch góc gối > 40°: Full 13 (001_bad 7, 002_bad 2, 002_good 4; 4 frame trong đó là nhầm chân), Lite 14 (5 frame là nhầm chân). Phần lớn rơi vào các clip ảnh kém, không chỉ do nhầm chân.

**Đọc kết quả:**
- Trên cùng frame, Full đặt khớp đúng nhiều hơn Lite rõ rệt: PCK@0,10 59,7% so với 34,9%; trung vị sai lệch góc gối 9,6° so với 15,1°.
- Hông kém nhất ở Full. Một phần do định nghĩa: nhãn tay đặt ở mấu chuyển nhìn thấy được, còn điểm hông của MediaPipe là ước lượng tâm khớp háng, nên hai điểm này lệch nhau có hệ thống.
- Clip chất lượng kém (che mờ ẩn danh, người khác đi qua, quần dài tối) có PCK thấp hơn nhiều. Đây là điểm yếu của model khi ảnh không sạch, không phải do cách đếm.

**Giới hạn:**
- Một người gán, gán nhanh, không có người gán thứ hai.
- Đã soát bằng mắt 100 frame pilot (chỉ xem nhãn, không xem kết quả model): 1 frame bấm sai thứ tự (`subject_001_squat_bad_side` #24, bấm gối → cổ chân → hông). Frame này đã được gán lại cùng ngày, trước khi chốt số; bảng trên dùng nhãn đã sửa.
- n nhỏ (62 frame, 5 clip pilot của 3 người), chỉ có góc nghiêng, chỉ đo CPU.
- Ngưỡng α theo chiều dài chân từ nhãn, khác với PCKh chuẩn (theo đầu), nên không so trực tiếp với số công bố của MediaPipe.
