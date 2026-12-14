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
