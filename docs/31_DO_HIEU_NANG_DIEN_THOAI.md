# Đo hiệu năng trên điện thoại: protocol (chốt 14/12/2026, trước khi đo)

Trả lời góp ý của thầy SE405: **thời gian xử lý** của mô hình trên điện thoại, so Full với Lite, và một cách tối ưu: chạy pose trên **GPU** thay vì CPU (phần G).

Đánh số trong slide SE400: đây là **T2** (Full/Lite, độ trễ, tài nguyên). `docs/27` cũ gọi độ trễ là "T3"; T3 trong SE400 là độ phân giải/FPS camera, ngoài phạm vi.

Tài liệu này chỉ là protocol. Kết quả ghi ở mục "Kết quả" sau buổi đo, không sửa định nghĩa ở dưới.

## 1. Bản build và thiết bị

| Mục | Giá trị |
|---|---|
| Code | `main` + nhánh `feature/a06-gpu-delegate` tại `328a2ee` (thêm lựa chọn CPU/GPU; giao diện HUD mới: camera một vùng riêng, chữ số ở dải trên/dưới; `domain/` không đổi so với `main` 772b56c nên cách đếm và chấm giữ nguyên), build debug với `-PcollectPoseTrace=true` |
| APK | `app-debug-trace-328a2ee-full-lite.apk`, SHA-256 `c4de1073…5cf1` |
| Model trong APK | Full `4eaa5eb7…c4ad`, Lite `59929e1d…574a` (app tự kiểm hash khi mở trace) |
| Thiết bị | Xiaomi POCO 2511FPC34G, Android 17 (API 37, bản `CP2A.260605.016`, đọc qua `adb` ngày 14/12); duy nhất một máy, không có máy quay thứ hai |
| Suy luận | MediaPipe Tasks 1.0.0, `RunningMode.VIDEO`, CPU (mặc định) hoặc GPU (⚙ → Chạy pose trên); CameraX `STRATEGY_KEEP_ONLY_LATEST` |

**Điều kiện cố định cả buổi:**
- Cùng chỗ đứng, cùng ánh sáng phòng.
- Máy đặt trên giá, **dựng dọc** (giao diện chỉ hoàn thiện cho màn hình dọc), nhìn nghiêng, thấy đủ từ đầu tới bàn chân.
- Tắt app nền, độ sáng màn hình cố định.
- Ghi nhiệt độ phòng nếu biết.
- **scrcpy chiếu màn hình lên laptop** suốt các phần 0, A, B, D, E, F với **cùng một cấu hình** (`--max-size=1024 --max-fps=30 --video-bit-rate=4M`), vì người tập đứng trước camera sau và chỉ nhìn được màn hình qua laptop. scrcpy ghi luôn ra file; ghi file không thêm tải cho điện thoại so với chỉ chiếu.

## 2. Các phần của buổi đo

Ghi giờ bắt đầu/kết thúc từng phần vào `moc-thoi-gian.txt` của buổi.

**Video sạch khi chỉ có một máy.** Trong phần E và F, tắt khung xương (⚙ → Khung xương: Ẩn) trước khi tập; bản ghi scrcpy sau đó được cắt (ffmpeg `crop`) đúng vùng camera của giao diện. Vùng này không có số đếm, chip C1/C2 hay trạng thái, nên dùng được để gán nhãn mù và replay B0/P1. Toạ độ vùng cắt đo một lần từ khung hình đầu của bản ghi và ghi vào `moc-thoi-gian.txt`.

| # | Phần | Cách làm |
|---|---|---|
| 0 | Thử trace | Mở app, chạy 30 s, bấm "Dừng ghi kiểm thử", kéo trace về. Chỉ đo tiếp khi `events.csv` có dữ liệu |
| A | Offline | Bật chế độ máy bay (USB vẫn cắm nên scrcpy vẫn chạy), hiệu chỉnh, tập 5 lần |
| B | Độ trễ, FPS | 4 lượt theo thứ tự **Full → Lite → Full → Lite** |
| C | RAM, nhiệt | `adb_resource_sampler.py` chạy song song từng lượt B |
| C2 | Pin | 1 lượt Full, 1 lượt Lite, mỗi lượt 15 phút, rút cáp (scrcpy tự ngắt; kiểm tra đứng đủ khung trước khi rút) |
| D | Video demo | 4 tình huống, xem `reports/demo/KICH_BAN_DEMO.md` |
| E | C1/C2 | Bỏ mẫu cũ (nếu có), dựng mẫu từ 5 lượt chuẩn, rồi 20 lượt theo thứ tự ở mục 5, khung xương Ẩn |
| F | T4 | Xem `docs/33_T4_ANH_SANG_CHE_KHUAT.md` |
| G | CPU so với GPU | Ngay sau B+C, nghỉ 5'. 4 lượt **GPU**: Full → Lite → Full → Lite, làm y như lượt B (cùng thời lượng, cùng lệnh đo tài nguyên với `--config-id <full|lite>_gpu --model-profile <Full|Lite>_GPU`). So với 4 lượt CPU của phần B |

### Mỗi lượt B

1. Kết thúc phiên đang chạy (nếu có). Chọn model của lượt (nút ⚙ → Mô hình pose); app mở một trace mới cho model đó.
2. Trên laptop, chạy:
   ```
   adb_resource_sampler.py --run-id d14_<full|lite>_<1|2> --config-id <full|lite>_cpu --duration-s 270 --interval-s 5 --model-profile <Full|Lite>_CPU
   ```
3. Bắt đầu phiên, hiệu chỉnh, rồi squat đều liên tục khoảng 4 phút 30 giây (khoảng 1 lượt/3 s, đếm nhịp).
4. Bấm ô đỏ "■ Dừng ghi kiểm thử" trên màn hình. Kéo trace về `trace/d14_<model>_<n>/` bằng `pull_pose_trace.py`.
5. Nghỉ 2 phút rồi sang lượt tiếp.

### Phần G (CPU so với GPU)

- Chọn ⚙ → "Chạy pose trên: GPU" trước mỗi lượt; trace ghi `delegate=GPU` trong `metadata.csv`.
- GPU không khởi tạo được (app báo lỗi "Không khởi tạo được pose …/GPU") thì ghi nguyên văn lỗi, chụp màn hình, bỏ phần G. Kết quả khi đó là "GPU không chạy được trên máy này", không phải thiếu số.
- Cùng chỉ số và cửa sổ đo như phần B (mục 3). Báo thêm: tỉ lệ thời gian pose GPU/CPU (p50) cho từng model.

### Lượt pin (C2)

1. Pin ≥ 60%. Rút cáp, ghi % pin và giờ.
2. App chạy 15 phút: đứng trong khung, mỗi phút squat khoảng 5 lần.
3. Cắm lại, chạy ngay `adb shell dumpsys battery`. Ghi % pin, nhiệt pin, giờ.

## 3. Định nghĩa chỉ số (chốt trước khi đo)

**Cửa sổ đo:**
- Bỏ **60 s đầu** (làm nóng), tính từ `CAMERA_INGRESS` đầu tiên của trace.
- Lấy **180 s** tiếp theo theo đồng hồ app (`elapsedRealtime`).
- Lượt nào ngắn hơn 240 s thì báo đúng thời lượng thật.

| Chỉ số | Định nghĩa |
|---|---|
| Độ trễ toàn luồng p50/p95 (ms) | `CAMERA_INGRESS` → `UI_APPLIED` cùng frame (`summarize_pose_trace.py`, nearest-rank) |
| Thời gian pose p50/p95 (ms) | `POSE_START` → `POSE_END` (thời gian gọi `detectForVideo`) |
| FPS xử lý | Số frame có `UI_APPLIED` trong cửa sổ / thời lượng cửa sổ (s) |
| FPS đầu vào | Số `CAMERA_INGRESS` trong cửa sổ / thời lượng cửa sổ |
| % frame bỏ | Frame đã `CAMERA_INGRESS` nhưng không tới `UI_APPLIED` (có `*_DROPPED`) / tổng `CAMERA_INGRESS`. Frame CameraX bỏ trước khi vào analyzer không thấy được, nên không tính |
| RAM | PSS cao nhất và trung vị của tiến trình app (`dumpsys meminfo`), đổi KiB → MB |
| Nhiệt | Cấp cảnh báo nhiệt của Android (0–6) và nhiệt pin (°C). Không phải nhiệt CPU |
| Pin | % pin tụt sau 15 phút, rút sạc. Không quy ra năng lượng |

**Cách tổng hợp:**
- Báo **từng lượt**, rồi trung bình 2 lượt cùng model.
- Hai lượt cùng model lệch nhau nhiều thì báo cả hai, không gộp.
- Không kết luận Full hay Lite "tốt hơn" chỉ từ tốc độ; đọc cùng PCK (`docs/32`).

## 4. Giới hạn đã biết trước

- Độ trễ tính từ lúc app nhận ảnh, **không phải** lúc cảm biến chụp. `UI_APPLIED` là lúc Compose cập nhật trạng thái, không phải lúc màn hình hiện. Độ trễ không tính tới lúc người nghe câu nhắc.
- 1 máy, 1 người, 2 lượt mỗi model: chỉ mô tả máy này, không suy ra mọi điện thoại.
- Bản debug chậm hơn bản release, và trace thêm chi phí ghi. Số đo là cận trên cho bản phát hành.
- scrcpy bắt điện thoại mã hoá video màn hình suốt phần B/C. Tải này như nhau cho Full và Lite (cùng cấu hình), nhưng số tuyệt đối gồm cả nó; người dùng thật không có tải này.
- Video sạch là bản quay màn hình đã cắt vùng camera: đã bị thu nhỏ theo khung preview và nén lại, không phải ảnh gốc từ camera.
- Một người vừa tập vừa đo vừa gán nhãn.
- Phần G chạy sau phần B nên máy đã ấm hơn; GPU vì vậy bị bất lợi về nhiệt, ghi kèm nhiệt pin đầu mỗi lượt. PCK chỉ đo cho CPU (chạy offline trên PC); độ chính xác điểm khi chạy GPU không được đo riêng.

## 5. Thứ tự 20 lượt phần E (C1/C2)

Sinh một lần bằng `random.Random(20261214).shuffle`, gồm 5 lượt mỗi loại. In ra giấy, tập đúng thứ tự:

1 nhanh · 2 nhanh · 3 nhanh · 4 nông · 5 nhanh · 6 nông · 7 nông · 8 chậm · 9 chuẩn · 10 nông · 11 chuẩn · 12 chậm · 13 chậm · 14 chậm · 15 chuẩn · 16 chuẩn · 17 chậm · 18 nhanh · 19 nông · 20 chuẩn

Đây là thứ tự **dự định**. Nhãn thật gán lại từ video sạch (bản ghi scrcpy đã cắt vùng camera, không thấy kết quả app), vì lượt tập có thể lệch ý định.

## Kết quả (24 và 25/12/2026)

### Khác với quy trình ở trên

- **Nhịp tập:** 1 lượt squat mỗi 30 giây, thay cho khoảng 1 lượt mỗi 3 giây ở mục 2. Đổi trước khi đo, áp dụng cho mọi lượt.
- **Bản app:** GPU đo trên bản đã sửa lỗi lặp nạp model (PR #40), CPU ngày 24/12 đo trên bản trước đó.
- **Không làm:** pin khi rút sạc (C2) và ánh sáng, che khuất (phần F). Máy cắm sạc trong mọi lượt.

### Trước khi tối ưu bước chép ảnh (24/12)

| Lượt | Độ trễ p50 / p95 (ms) | Pose p50 / p95 (ms) | Khung/giây | Khung bỏ | RAM trung vị (MB) | Nhiệt pin (°C) |
|---|---|---|---|---|---|---|
| Full CPU 1 | 118,9 / 136,5 | 66,0 / 79,0 | 10,8 | 50,2% | 272 | 42,1–42,3 |
| Full CPU 2 | 127,9 / 153,6 | 71,9 / 87,6 | 9,9 | 50,8% | 262 | 43,0–43,2 |
| Lite CPU 1 | 96,3 / 116,3 | 44,5 / 54,5 | 11,8 | 45,4% | 245 | 42,9 |
| Lite CPU 2 | 101,2 / 122,4 | 47,2 / 59,3 | 11,2 | 46,4% | 248 | 43,3–43,4 |
| Full GPU 1 | 82,5 / 101,7 | 33,0 / 45,7 | 18,7 | 15,2% | 289 | 42,7 |
| Full GPU 2 | 80,7 / 100,2 | 32,4 / 44,9 | 18,7 | 17,8% | 285 | 41,9–42,3 |
| Lite GPU 1 | 81,7 / 100,0 | 32,6 / 44,2 | 19,0 | 13,4% | 297 | 42,8 |
| Lite GPU 2 | 85,4 / 104,4 | 32,5 / 45,0 | 18,3 | 9,3% | 283 | 42,5–42,6 |

- Full CPU 2 có 2 lần nạp lại model trong cửa sổ đo. Các lượt khác không có.
- Android không báo quá nhiệt ở mẫu nào.
- Chép và xoay ảnh mất 41–45 ms ở mọi cấu hình, lâu hơn cả pose khi chạy GPU.

### Sau khi tối ưu bước chép ảnh (25/12, PR #42, chỉ đo Full)

| Lượt | Chép ảnh p50 (ms) | Độ trễ p50 / p95 (ms) | Pose p50 / p95 (ms) | Khung/giây | Khung bỏ | Nhiệt pin (°C) |
|---|---|---|---|---|---|---|
| Full CPU 1 | 3,7 | 68,0 / 80,8 | 56,6 / 67,4 | 12,7 | 57,5% | 37,4–39,2 |
| Full CPU 2 | 4,4 | 80,9 / 101,3 | 68,8 / 82,0 | 10,4 | 65,3% | 42,8–43,1 |
| Full GPU 1 | 4,7 | 58,6 / 78,6 | 42,1 / 60,6 | 15,0 | 49,8% | 42,2–42,5 |
| Full GPU 2 | 4,8 | 59,3 / 77,7 | 42,8 / 60,6 | 14,9 | 50,3% | 43,3–43,4 |

- **Độ trễ giảm** khoảng 28% trên GPU và 37–43% trên CPU.
- **GPU mất khoảng 20% số khung/giây.** Camera giờ đưa đủ 30 khung/giây, pose mất khoảng 42 ms, nên cứ hai khung thì một khung đến lúc đang bận và bị bỏ. Thời gian pose trên GPU cũng tăng từ 33 lên 42 ms, chưa rõ nguyên nhân.
- Lượt Full CPU 1 đo khi máy còn mát, nên không kết luận tối ưu làm tăng khung/giây trên CPU.
- "Trước" và "sau" đo ở hai ngày khác nhau. Độ chính xác khung xương trên GPU chưa được đo.
