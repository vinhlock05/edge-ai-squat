# B06: so sánh Pose Landmarker Full và Lite

Mục tiêu (góp ý của thầy): có số liệu về khả năng xác định khung xương và thời gian xử lý, so với một phương án phổ biến.
Ở đây phương án so sánh là **Lite**, bản nhẹ hơn của cùng họ BlazePose. Hai bản chạy trên **cùng các frame** của 5 clip pilot.

Trạng thái chung: **DIAGNOSTIC**. Không có keypoint gán nhãn tay, nên chưa có độ chính xác so với ground truth.

## Cách chạy (tái lập được)

1. **Trích pose (B01).** Chạy `research/pose/replay_pilot.py --variant full|lite` cho 5 clip pilot.
   - Run id: `pilot_<variant>_<clip>_20261129_01`.
   - Hash model được ghim:
     - Full: `4eaa5eb7…c4ad`.
     - Lite: `59929e1d…574a`. Hash này ghim từ bản nhóm tải ngày 29/11, chưa đối chiếu với checksum công bố.
   - Thời gian suy luận từng frame trên PC ghi riêng vào `timings.csv`, không nằm trong `frames.jsonl`. Nhờ vậy hash của pose không phụ thuộc thời gian chạy.
2. **Kiểm tra tái lập.** Bản Full trích lại ngày 29/11 **trùng từng byte** với bản ngày 13/11, trên cả 5 clip.
3. **So chất lượng pose (B06).** `research/pose/compare_variants.py --run-id pilot_20261129_7321a7d --input-tag 20261129_01`.
4. **Replay B0/P1 (B05).** Chạy trên pose của từng bản: `B05_REPLAY_INPUT_PREFIX=b01_pilot_lite_` (hoặc `full_`), commit `7321a7d`.
   - Bản Full cho kết quả trùng lượt `56d1636` cũ.

**Môi trường:**
- MediaPipe 1.0.0, PyAV 19.0.2, CPython 3.12.13. Bản 13/11 chạy CPython 3.12.14. Venv cũ mất interpreter, nên lần này dùng lại đúng site-packages cũ với CPython 3.12.13.
- Manifest B01 ghi `dirty: true` tại `0bb90c4` vì lúc chạy script chưa commit. `script_sha256` (`d35065cb…`) trùng với file đã commit ở `58adda2`.

## Kết quả chất lượng pose (5 clip, 2.359 frame, phía trái như app)

| Chỉ số | Full | Lite | Ghi chú |
|---|---|---|---|
| Frame dùng được (4 khớp trái, visibility ≥ 0,5), gộp | 79,9% | 85,4% | Lite cao hơn ở 4/5 clip. Riêng `002_bad`: 43,6% → 63,9% |
| Visibility trung bình 4 khớp trái | 0,79–0,96 | 0,82–0,93 | Lite thấp hơn ở 4/5 clip |
| Gia tốc khớp p50 (tỉ lệ chiều dài chân) | 0,033–0,073 | 0,064–0,136 | Lite **rung hơn**, khoảng 1,6–3 lần |
| Gia tốc góc gối p50 (độ) | 4,3–12,1 | 7,2–16,2 | Lite rung hơn ở cả 5 clip |
| Suy luận trên PC, p50 / p95 (ms) | 13,6–14,3 / 15,8–27,1 | 10,0–10,7 / 13,2–24,4 | **Chỉ là CPU máy tính**, không phải độ trễ trên điện thoại |

**Lite so với Full** trên các frame cả hai đều dùng được. Full chỉ là **tham chiếu giả**, không phải ground truth:

| Clip | Frame | PCK@0,05 | PCK@0,10 | Sai lệch góc gối p50 / MAE (độ) |
|---|---|---|---|---|
| 001_bad | 295 | 0,14 | 0,31 | 12,3 / 28,4 |
| 002_bad | 191 | 0,13 | 0,27 | 15,2 / 28,1 |
| 002_good | 453 | 0,32 | 0,59 | 9,5 / 15,5 |
| 003_bad | 405 | 0,39 | 0,69 | 7,8 / 14,2 |
| 003_good | 405 | 0,25 | 0,55 | 11,1 / 17,7 |

**Diễn giải (không phải kết luận về độ chính xác):**
- Hai bản **lệch nhau nhiều** ở góc nhìn nghiêng: góc gối chênh trung vị khoảng 8–15°.
  - Đã kiểm tra lỗi đổi trái/phải: chỉ giải thích được khoảng 1–10 frame mỗi clip.
  - Chân trái là chân gần camera (z âm hơn), nên app chọn đúng phía.
- Lite thấy người ở nhiều frame hơn nhưng rung hơn. Bộ lọc thời gian của P1 vì vậy quan trọng hơn khi dùng Lite.
- Muốn biết bản nào đúng hơn cần gán nhãn tay keypoint hông, gối, cổ chân trên một tập frame. Khi đó mới tính được PCK thật (**NOT_RUN**).

## Ảnh hưởng tới đếm squat (B05, không có nhãn)

| Phương pháp | Full: hoàn tất / gián đoạn / UNKNOWN | Lite: hoàn tất / gián đoạn / UNKNOWN |
|---|---|---|
| B0 | 23 / 14 / 51,7% | 26 / 12 / 57,7% |
| P1 (đủ thành phần) | 20 / 8 / 45,1% | 18 / 10 / 50,2% |

- Số đếm thay đổi theo model, nhất là `002_bad`: Full không hiệu chỉnh được nên đếm 0, Lite đếm được 5 với B0.
- Đổi model làm thay đổi kết quả đánh giá động tác. Mọi so sánh B0/P1 phải ghi rõ dùng model nào.
- Số đo từng lần (`reps.csv`) cũng lệch theo model. Ví dụ trung vị góc đáy với B0: Full 75,9°, Lite 98,4°. Vì vậy **mẫu C1/C2 phải dựng và dùng với cùng một model**.

## Còn thiếu

1. **Đo trên điện thoại (A06).** App đã có nút chọn Full/Lite. Mỗi model có trace riêng (`COLLECT_POSE_TRACE`). Cần một lượt đo theo `docs/26` mục 5, có người trong khung, đổi thứ tự Full/Lite. Đo p50/p95 callback → pose, FPS, frame bỏ, bộ nhớ, nhiệt.
2. **PCK so với nhãn tay** (cần gán nhãn keypoint).
3. Số clip ít (5) và cùng một bộ dữ liệu; chưa khóa split.
