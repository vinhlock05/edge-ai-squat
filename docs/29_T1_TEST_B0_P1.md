# T1: B0 so với P1 trên tập test có nhãn (08/12/2026)

**Mục tiêu:** so số lần squat đếm được của B0 (baseline) và P1 (đề xuất) với nhãn tay, trên tập test giữ riêng. Đây là phần "so với phương pháp cơ sở" mà thầy yêu cầu.

**Kết luận ngắn:**
- P1 **không** đếm tốt hơn B0 trên tập test. MAE của P1 là 4,64, của B0 là 4,43.
- Cả hai đều **đếm thiếu**: không video nào bị đếm thừa.
- Nguyên nhân lỗi lớn nhất là **phía chân bị cố định**: 3 video quay phía phải nên cả hai phương pháp đều đếm 0.

## Thiết lập

| Mục | Giá trị |
|---|---|
| Dữ liệu | Multi-View Fitness, góc `side`, subject 018–024 và 026 (split test theo `docs/12`), **14 video**. Danh sách có hash: `experiments/protocols/test_multiview_selection.csv` |
| Loại khỏi test | `subject_023 bad` trùng từng byte với `subject_023 good`; `subject_026 bad` trùng từng byte với `subject_015 good`, mà subject 015 thuộc nhóm dev |
| Nhãn | `experiments/labels/t1_test_rep_counts_20261208.csv`. Một người đếm, ngày 08/12, **trước khi** có kết quả B0/P1 trên test. Tính một lần khi người đứng thẳng trở lại; lần bị cắt ở đầu hoặc cuối video không tính. Tổng 167 lần |
| Khóa tham số | Tag `t1-params-locked-20261205`. Từ tag tới commit chạy (`3b49124`), code phân tích (`domain/`, `pose/`) không đổi dòng nào |
| Pose | B01, Pose Landmarker **Full**, CPU, `b01_test_full_<clip>_20261208_01`, commit `3b49124`, cây sạch |
| Replay | B05 `test_full_20261208_3b49124`. Cùng pose và timestamp cho mọi phương pháp, phía chân **trái** như app (`DemoConfigs.side`) |
| Video | 15 fps; 810×1440 (11 video) hoặc 540×960 (3 video: 023, 024) |

## Kết quả chính (14 video)

| Phương pháp | MAE số lần | Đúng hẳn | Lệch ≤ 1 | Trung vị lệch | Đếm được / 167 | Đếm thừa |
|---|---|---|---|---|---|---|
| **B0** | **4,43** | 2 | 6 | 2,5 | 105 (62,9%) | 0 |
| **P1 đầy đủ** | **4,64** | 1 | 6 | 3,0 | 102 (61,1%) | 0 |
| P1 chỉ EMA Δt | 3,79 | 2 | 8 | 1,0 | 114 (68,3%) | 0 |
| P1 chỉ cửa sổ chất lượng | 4,50 | 2 | 6 | 2,5 | 104 | 0 |
| P1 chỉ dwell | 5,07 | 1 | 5 | 3,0 | 96 | 0 |
| P1 chỉ chặn tốc độ góc | 4,43 | 2 | 6 | 2,5 | 105 | 0 |
| P1 tắt hết (= B0) | 4,43 | 2 | 6 | 2,5 | 105 | 0 |

**So từng cặp với B0** (cùng video; bootstrap 10.000 lần, seed 20261208):
- **P1 đầy đủ − B0:** MAE +0,21 (KTC 95% [0,00; 0,43]). P1 tệ hơn ở 3 video, bằng ở 11, không video nào tốt hơn.
- **P1 chỉ EMA − B0:** MAE −0,64 (KTC 95% [−1,79; 0,00]). Tốt hơn ở 2 video, bằng ở 12, không video nào tệ hơn.
  - Phần lớn chênh lệch đến từ `026 good` (B0 đếm 4, EMA đếm 11, nhãn 12).
  - Biến thể này là **ablation, không phải phương pháp đã khóa**. Vì vậy chỉ ghi nhận là gợi ý, chưa đủ để kết luận; cần một tập kiểm chứng mới.

## Từng video

| Video | Nhãn | B0 | P1 đầy đủ | P1 chỉ EMA | Ghi chú |
|---|---|---|---|---|---|
| 018 bad | 12 | 11 | 11 | 11 | |
| 018 good | 15 | 14 | 14 | 14 | |
| 019 bad | 7 | 7 | 7 | 7 | |
| 019 good | 10 | 6 | 6 | 6 | |
| 020 bad | 12 | 9 | 8 | 11 | 12% frame UNKNOWN |
| 020 good | 15 | 15 | 14 | 15 | |
| 021 bad | 16 | 15 | 15 | 15 | |
| 021 good | 1 | 0 | 0 | 0 | Chỉ 1 lần, ở đầu video |
| 022 bad | 16 | 12 | 12 | 12 | 17% UNKNOWN |
| 022 good | 14 | 12 | 12 | 12 | 13% UNKNOWN |
| 023 good | 16 | **0** | **0** | **0** | Chân trái bị che: 48% frame dùng được, 81% UNKNOWN |
| 024 bad | 11 | **0** | **0** | **0** | Chân trái bị che: 7% frame dùng được |
| 024 good | 10 | **0** | **0** | **0** | Chân trái bị che: 0% frame dùng được, hiệu chỉnh không xong |
| 026 good | 12 | 4 | 3 | 11 | Nhòe chuyển động: 64% frame dùng được, 160 frame không thấy người |

## Phân tích điểm yếu

1. **Phía chân cố định là nguồn lỗi lớn nhất.**
   - Ở 023 và 024, chân phải mới là chân gần camera: visibility gối/cổ chân phải khoảng 0,97, trái chỉ 0,40–0,56.
   - App luôn dùng chân trái, nên 3 video gần như không có frame dùng được, và B0, P1 đều đếm 0. Riêng 3 video này đóng góp 37/62 lần đếm thiếu của B0.
   - Hướng sửa (DV14): tự chọn phía có visibility cao hơn khi hiệu chỉnh. **Chưa làm**, vì sửa sau khi xem test thì phải có tập kiểm chứng mới.
2. **Che khuất và nhòe làm thiếu frame.** Đây là phần P1 nhắm tới.
   - Ở `026 good`, EMA Δt giúp nối được các lần bị nhòe (4 → 11).
   - Cửa sổ chất lượng và dwell lại làm mất thêm lần đếm. Hai thành phần này loại frame nhiễu nhưng cũng loại cả lần thật, và video test chỉ có 15 fps.
3. **Không bao giờ đếm thừa.** Lỗi đều là đếm thiếu: cả hai phương pháp đều thận trọng.

**Phân tích sau khi xem test, không dùng làm kết quả chính.** Bỏ 3 video bị ngược phía (n = 11):
- MAE B0 2,27; P1 đầy đủ 2,55; P1 chỉ EMA 1,45.
- Thứ tự giữa các phương pháp không đổi.

## Hạn chế

- **Nhãn:**
  - Chỉ **một người** gán nhãn, chưa đo độ thống nhất giữa hai người.
  - Nhãn chỉ có **số lần**: chưa có nhãn pha, nên macro F1 pha và ghép sự kiện vẫn `NOT_RUN`.
- **Mẫu và dữ liệu:**
  - Chỉ 14 video của 8 người. Khoảng tin cậy rộng.
  - Chỉ có góc nghiêng, cùng một bộ dữ liệu phòng tập.
- **Thiết lập:**
  - Split vẫn `PROPOSED_NOT_LOCKED`. Danh sách test đã được ghi trước khi chạy.
  - Chạy offline trên PC với pose Full. Chưa đo trên điện thoại.
  - C1/C2 không được đánh giá ở đây, vì replay không có mẫu tham chiếu.

## Tái lập

```
python research/pose/replay_pilot.py --split test --variant full --clip-id <stem> --run-id test_full_<id>_20261208_01 \
  --rotation-degrees 0 --orientation-note "..." --model <pose_landmarker_full.task> --dataset-root <Dataset Subject-wise>
B05_REPLAY_SPLIT=test B05_REPLAY_INPUT_PREFIX=b01_test_full_ B05_REPLAY_RUN_ID=test_full_20261208_3b49124 \
  gradlew :app:testDebugUnitTest --tests "*B05LiveReplayRunnerTest.runPilotWhenExplicitlyRequested" --rerun
python research/metrics/b05_metrics.py data/processed/b05_test_full_20261208_3b49124 \
  --labels experiments/labels/t1_test_rep_counts_20261208.csv
```

Hướng video được kiểm tra trên ảnh ghép frame 240 (frame 90 với `021 good`, vì video chỉ có 181 frame). PyAV báo rotation 0 và không có display matrix.
