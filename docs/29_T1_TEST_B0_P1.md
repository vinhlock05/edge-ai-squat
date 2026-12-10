# T1: B0 so với P1 trên tập test có nhãn (08/12/2026)

**Mục tiêu:** so số lần squat đếm được của B0 (baseline) và P1 (đề xuất) với nhãn tay, trên tập test giữ riêng. Đây là phần "so với phương pháp cơ sở" mà thầy yêu cầu.

**Kết luận ngắn:**
- P1 **không** đếm tốt hơn B0 trên tập test. MAE của P1 là 4,64, của B0 là 4,43.
- Cả hai đều **đếm thiếu**: không video nào bị đếm thừa.
- Nguyên nhân lỗi lớn nhất là **phía chân bị cố định**: 3 video quay phía phải nên cả hai phương pháp đều đếm 0.
- Sau đó lỗi này đã được sửa (DV14). Kết quả chạy lại nằm ở mục *Kết quả sau khi phân tích lỗi (post-hoc)*, tách riêng với kết quả khóa ở đây.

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
   - Hướng sửa (DV14): tự chọn phía có visibility cao hơn khi hiệu chỉnh. Đã làm **sau** T1, xem mục post-hoc. Các số ở mục này vẫn là kết quả khóa.
2. **Che khuất và nhòe làm thiếu frame.** Đây là phần P1 nhắm tới.
   - Ở `026 good`, EMA Δt giúp nối được các lần bị nhòe (4 → 11).
   - Cửa sổ chất lượng và dwell lại làm mất thêm lần đếm. Hai thành phần này loại frame nhiễu nhưng cũng loại cả lần thật, và video test chỉ có 15 fps.
3. **Không bao giờ đếm thừa.** Lỗi đều là đếm thiếu: cả hai phương pháp đều thận trọng.

**Phân tích sau khi xem test, không dùng làm kết quả chính.** Bỏ 3 video bị ngược phía (n = 11):
- MAE B0 2,27; P1 đầy đủ 2,55; P1 chỉ EMA 1,45.
- Thứ tự giữa các phương pháp không đổi.

## Kết quả sau khi phân tích lỗi (post-hoc, 09/12/2026)

**Mục này không thay kết quả chính ở trên.** Cách sửa được nghĩ ra sau khi đã xem lỗi trên test, nên tập test không còn giữ riêng đối với bản sửa. Các số dưới đây chỉ cho thấy lỗi DV14 đã được gỡ; bằng chứng độc lập là các clip tự quay ở mục kế tiếp.

**Thay đổi duy nhất: chọn chân lúc hiệu chỉnh (DV14).**
- Trong `CALIBRATION_SAMPLES` = 6 frame pose đầu tiên, so visibility trung bình của hông, gối, cổ chân giữa hai bên, rồi chọn bên rõ hơn.
- Nếu hai bên chênh dưới 0,10 thì giữ chân trái và ghi lý do `SMALL_DIFFERENCE_DEFAULT_LEFT`.
- Bên đã chọn được giữ suốt phiên. Dừng, tạm dừng hay mất dấu chỉ làm lại cửa sổ đứng thẳng, không chọn lại bên.
- Trong lúc chọn bên, chiều dài chân được đo song song cho cả hai bên, nên hiệu chỉnh không chậm hơn bản cũ.
- Tham số B0/P1, pose B01 và nhãn đều không đổi.
- Commit `4c63a31`, run `test_full_20261209_4c63a31_posthoc`. Bên được chọn của từng clip nằm trong `sides.csv` của run.

**Bên được chọn:**
- 11 video chọn chân trái, 3 video chọn chân phải (`023 good`, `024 bad`, `024 good`). Cả 3 video sau là đúng những video bị đếm 0 ở T1.
- Mọi video đều được chọn vì một bên rõ hơn hẳn; không video nào phải dùng lựa chọn mặc định (chân trái).
- Chênh lệch nhỏ nhất là 0,17, ở `020 bad` (trái 0,58, phải 0,41), nên ngưỡng 0,10 không quyết định video nào.

| Phương pháp | MAE số lần | Đúng hẳn | Lệch ≤ 1 | Trung vị lệch | Đếm được / 167 | Đếm thừa | MAE khóa (để so) |
|---|---|---|---|---|---|---|---|
| **B0** | **1,93** | 3 | 9 | 1,0 | 140 (83,8%) | 0 | 4,43 |
| **P1 đầy đủ** | **2,07** | 3 | 9 | 1,0 | 138 (82,6%) | 0 | 4,64 |
| P1 chỉ EMA Δt | 1,36 | 3 | 10 | 1,0 | 148 (88,6%) | 0 | 3,79 |
| P1 chỉ cửa sổ chất lượng | 2,00 | 3 | 9 | 1,0 | 139 | 0 | 4,50 |
| P1 chỉ dwell | 2,50 | 3 | 8 | 1,0 | 132 | 0 | 5,07 |
| P1 chỉ chặn tốc độ góc | 1,86 | 4 | 9 | 1,0 | 141 | 0 | 4,43 |
| P1 tắt hết (= B0) | 1,93 | 3 | 9 | 1,0 | 140 | 0 | 4,43 |

| Video | Nhãn | B0 | P1 đầy đủ | P1 chỉ EMA | Frame UNKNOWN (B0) |
|---|---|---|---|---|---|
| 023 good | 16 | 0 → 15 | 0 → 16 | 0 → 14 | 81% → 4% |
| 024 bad | 11 | 0 → 11 | 0 → 11 | 0 → 11 | 58% → 0% |
| 024 good | 10 | 0 → 9 | 0 → 9 | 0 → 9 | hiệu chỉnh không xong → 0% |

**Các video khác và so sánh theo cặp:**
- Với 11 video còn lại, số đếm của **mọi** phương pháp giống hệt kết quả khóa.
- **P1 đầy đủ − B0:** MAE +0,14 (KTC 95% [−0,14; 0,43]). P1 tệ hơn ở 3 video, bằng ở 10, tốt hơn ở 1 (`023 good`).
- **P1 chỉ EMA − B0:** MAE −0,57 (KTC 95% [−1,71; 0,14]).
- Cách tính giống mục chính: bootstrap 10.000 lần, seed 20261208. Chạy lại cách tính này trên run khóa cho ra đúng các số ở mục chính.

**Diễn giải:**
- Sửa DV14 gỡ được nguồn lỗi lớn nhất: số lần đếm thiếu của B0 giảm từ 62 xuống 27.
- Kết luận chính của T1 **không đổi**: P1 đầy đủ vẫn không tốt hơn B0.
- Lỗi còn lại đến từ nhòe và che khuất (`026 good`, `019 good`) và video chỉ có 15 fps.

**Lần chạy post-hoc đầu tiên bị bỏ** (commit `ba5b6be`, run `test_full_20261209_ba5b6be_posthoc`).
- Bản đó chờ chọn xong bên rồi mới đo chiều dài chân, nên lần hiệu chỉnh đầu chậm khoảng 5 frame. Ví dụ ở `021 bad`, lần vào ACTIVE đầu tiên lùi từ 333 ms xuống 2.000 ms.
- Hậu quả là mất 1 lần đếm ở `021 bad` và 1 lần ở `022 bad`. Với bản đó, MAE B0 là 2,07.
- Commit `4c63a31` sửa lỗi này bằng cách đo cả hai chân trong lúc chọn bên. Sau đó 11 video chân trái trở về đúng kết quả khóa.

### Bằng chứng độc lập: clip tự quay chân phải (PASS, 2 clip)

Phần này dùng 2 clip Lộc quay ngày 10/12, với **chân phải hướng về camera**. Các clip này nằm ngoài bộ Multi-View và chưa từng được dùng khi thiết kế bản sửa.

**Kết quả** (run `own_full_20261210_27cf5dc`, pose Full, commit `27cf5dc`):

| Clip | Độ dài | Visibility trái / phải | Bên chọn | Đếm tay | B0 | P1 (cả 6 biến thể) |
|---|---|---|---|---|---|---|
| `own_loc_right_01` | 27 s, 809 frame | 0,65 / 0,94 | RIGHT, `CLEARER_SIDE` | 7 | 7 | 7 |
| `own_loc_right_02` | 48 s, 1.440 frame | 0,60 / 0,93 | RIGHT, `CLEARER_SIDE` | 12 | 12 | 12 |

- **Tổng:** 19/19 lần, MAE 0 cho B0 và mọi biến thể P1. Không có lần gián đoạn; tỉ lệ frame UNKNOWN trung bình 0,7%.
- **Nhãn:** Lộc đếm tay trên video gốc **trước** khi chạy replay (`experiments/labels/own_right_rep_counts_20261210.csv`). Hash hai clip nằm trong `experiments/protocols/own_side_selection.csv`; video không có trong repo.
- **Giới hạn:** chỉ 2 clip, một người, một phòng, góc nghiêng rõ. Chênh visibility hai chân (0,29 và 0,34) lớn hơn nhiều so với ngưỡng 0,10, nên clip này chưa kiểm được ngưỡng ở vùng sát ranh giới. Kết quả cho thấy bản sửa chọn đúng bên ở trường hợp điển hình, không chứng minh P1 tốt hơn B0 (hai bên bằng nhau).

Lưu ý: APK của buổi đo (`app-debug-room-trace-75c8f6e`) là bản **trước** khi sửa, nên trên điện thoại app vẫn đọc chân trái. Các clip chỉ được chạy qua bản đã sửa bằng replay trên PC.

**Các bước:**
1. **Quay:** điện thoại đặt ngang hông, quay nghiêng, chân phải gần camera. Đứng thẳng yên khoảng 2 s, tập 8–12 lần, rồi đứng thẳng ở cuối. Chép file gốc ra ngoài repo.
2. **Đếm tay trước khi chạy replay.** Ghi vào `experiments/labels/own_right_rep_counts_<ngày>.csv`, cột `clip_id,reference_completed_reps,label_status`.
3. **Dựng thẳng video.** Lệnh dưới tạo bản H.264 đã xoay đúng chiều, ảnh `<own_root>/<clip>_still.png`, và thêm một dòng có hash vào `experiments/protocols/own_side_selection.csv`.
   - Nếu ảnh still không đứng thẳng: xóa file vừa tạo và dòng vừa thêm, rồi chạy lại với góc khác.
4. **Chạy B01, B05 và metric** như lệnh dưới. Kết quả mong đợi: `sides.csv` báo `RIGHT`, `CLEARER_SIDE`.

```
python research/pose/prepare_own_clip.py --input <clip_goc>.mp4 --own-root <own_root> \
  --subject own_loc --name own_loc_right_01 --rotation-degrees <0|90|180|270>
python research/pose/replay_pilot.py --split own --variant full --clip-id own_loc_right_01 \
  --run-id own_full_loc_right_01_<ngày>_01 --rotation-degrees 0 --orientation-note "..." \
  --model <pose_landmarker_full.task> --dataset-root <own_root>
B05_REPLAY_SPLIT=own B05_REPLAY_INPUT_PREFIX=b01_own_full_ B05_REPLAY_RUN_ID=own_full_<ngày>_<commit> \
  gradlew :app:testDebugUnitTest --tests "*B05LiveReplayRunnerTest.runPilotWhenExplicitlyRequested" --rerun
python research/metrics/b05_metrics.py data/processed/b05_own_full_<ngày>_<commit> \
  --labels experiments/labels/own_right_rep_counts_<ngày>.csv
```

Chuỗi lệnh đã được chạy thử trên một clip của bộ dữ liệu (`024 good`, mã hóa lại). Kết quả: chọn chân phải, đếm 9 lần, giống run test. Dữ liệu chạy thử đã được xóa.

### Hạn chế của bản sửa

- **Ngưỡng và phạm vi test:**
  - Ngưỡng 0,10 được đặt tay **sau khi** xem visibility của test. Nó chưa quyết định video nào, nhưng cũng chưa được kiểm trên tập mới.
  - Kết quả trên test là post-hoc. Bằng chứng độc lập hiện có 2 clip tự quay (19/19 lần, chọn đúng chân phải); cả hai đều có chênh visibility lớn, nên ngưỡng 0,10 chưa được kiểm ở vùng sát ranh giới.
- **Cách chọn bên:**
  - Bên được chọn từ 6 frame đầu và giữ suốt phiên. Nếu người tập quay sang hướng khác giữa phiên, app vẫn đọc bên cũ. Đây là chủ ý, để không đổi bên theo từng frame.
  - Visibility là điểm tự báo của MediaPipe, không phải xác suất đã hiệu chuẩn. Nếu hai chân bị che như nhau, app vẫn đọc chân trái.
- **Mẫu C1/C2:** một mẫu được dựng trên chân này thì không dùng để chấm phiên đọc chân kia. App báo rõ điều này trên màn hình thay vì chấm.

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
