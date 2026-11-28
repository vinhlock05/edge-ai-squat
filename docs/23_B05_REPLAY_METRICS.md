# B05: replay B0/P1 trên cùng dữ liệu và tính chỉ số

## Replay

- `domain/replay/LiveReplayRunner.kt` đưa chuỗi pose đã trích sẵn (B01) qua **đúng luồng live** (`LiveWorkoutCoordinator`: hiệu chỉnh, chính sách thiếu dữ liệu, B0 hoặc P1, phục hồi).
- Mọi phương pháp dùng cùng pose và cùng timestamp nguồn của video.
- Khi phiên READY, runner tự bấm START, giống người dùng bắt đầu ngay sau khi hiệu chỉnh xong.
- Runner chạy đơn luồng nên kết quả lặp lại được.

Runner pilot chỉ chạy khi bật tay và ghi vào `data/processed/` (gitignored). Chạy trong thư mục `android/`:

```powershell
$env:B05_REPLAY_RUN_ID = "pilot_YYYYMMDD_01"
$env:B05_REPLAY_REPO = (Resolve-Path ..).Path
$env:B05_GIT_COMMIT = (git rev-parse --short HEAD)
.\gradlew.ps1 :app:testDebugUnitTest --offline --no-daemon --tests vn.edu.se405.edgeaisquat.domain.replay.B05LiveReplayRunnerTest
```

Output nằm ở `data/processed/b05_<run_id>/`:
- `<clip>/<method>/frames.csv`: log từng frame gồm frame_id, source_ms, pose_status, trạng thái phiên, pha, thông điệp, số đếm. **Không có ảnh, không có keypoints.**
- `summary.csv`. Cột `frames_not_fed` đếm frame input mà phiên không nhận được (không có token). Lớn hơn 0 nghĩa là lượt đó không xem hết clip: script chỉ số sẽ từ chối tính và báo lỗi, thay vì im lặng dùng số đếm thiếu.
- `manifest.json`: cấu hình, hash frames/model, commit, trạng thái split.

## Chỉ số

Chạy từ thư mục gốc repo:

```powershell
python research/metrics/b05_metrics.py data/processed/b05_<run_id>
python research/metrics/b05_metrics.py data/processed/b05_<run_id> --labels <rep_labels.csv>
```

**Không cần nhãn:**
- Số lần hoàn tất, gián đoạn, còn mở ở cuối input.
- Tỉ lệ frame UNKNOWN, tỉ lệ frame ACTIVE, số frame gap ngắn và frame phục hồi.
- `completed_minus_b0`: chênh lệch số đếm so với B0. **Đây là so sánh giữa hai phương pháp, không phải độ chính xác.**

**Cần nhãn** `clip_id,reference_completed_reps,label_status`:
- Chỉ dòng có `label_status = VALIDATED` được dùng.
- Tính được: `count_mae`, tổng đếm thừa, tổng đếm thiếu.

**Luôn `NOT_RUN` cho tới khi có nhãn tương ứng** (ghi trong `metrics_status.json`):
- Macro F1 pha.
- Ghép sự kiện phản hồi.
- Coverage C1/C2.
- Độ trễ quyết định so với mốc đủ bằng chứng.

Tên clip "good/bad" **không phải** nhãn C1/C2 và không được dùng.

## Lượt chạy chẩn đoán trên pilot (28/11/2026)

- **Run:** `pilot_20261128_dev03`. Chạy lại sau khi sửa theo review: dwell không còn được tính qua gap, và minimum ghi nhận cả trong lúc đang dwell. Bản dev02 trước đó có P1_full = 24/9, P1_dwell = 19/12.
- **Input:** 5 clip pilot nhìn nghiêng, model Full SHA-256 `4eaa5eb7…ec4ad`, split `PROPOSED_NOT_LOCKED`.
- **Cấu hình:** `demo-b0-v2` / `demo-p1-v2`, trạng thái `NOT_LOCKED`.
- **Code:** lượt dev03 chạy trên commit 2825289 cộng thay đổi B04/B05 chưa commit. Đã chạy lại trên commit cố định `56d1636` (cây sạch, run `pilot_20261128_56d1636`, manifest ghi `gitCommit: 56d1636`). Kết quả trùng khớp từng clip và từng phương pháp với dev03, nên bảng dưới dùng được cho commit này.

| Method | Tổng hoàn tất | Tổng gián đoạn | Tỉ lệ frame UNKNOWN TB | MAE số lần |
|---|---|---|---|---|
| B0 | 23 | 14 | 0.517 | NOT_RUN |
| P1_off | 23 | 14 | 0.517 | NOT_RUN |
| P1_ema | 33 | 11 | 0.502 | NOT_RUN |
| P1_quality | 20 | 13 | 0.514 | NOT_RUN |
| P1_dwell | 18 | 10 | 0.461 | NOT_RUN |
| P1_gate | 39 | 10 | 0.368 | NOT_RUN |
| P1_full | 20 | 8 | 0.451 | NOT_RUN |

**Cách đọc bảng:**
- Chưa có nhãn số lần nên **không kết luận phương pháp nào đúng hơn**.
- `P1_off = B0` xác nhận replay đi cùng luồng và cùng input.
- Tỉ lệ UNKNOWN cao vì các clip là squat liên tục, ít khoảng đứng yên. Sau khi mất dấu, phiên chỉ phục hồi khi người tập đứng thẳng ổn định, nên clip kiểu này bị đếm thiếu. Đây là giới hạn thiết kế, cần báo kèm kết quả.

## Bản v1 (lịch sử)

`pilot_20261128_dev01` dùng ngưỡng đứng 160° và 12 mẫu hiệu chỉnh. 4/5 clip không hiệu chỉnh được: góc gối khi đứng trong ảnh 2D chỉ khoảng 150–165°. Vì vậy đổi sang v2 (150°, 6 mẫu); xem DV07.
