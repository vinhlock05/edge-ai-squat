# Runbook build, chạy và demo

## 1. Chuẩn bị máy tính (Windows)

- Android Studio (JDK 17+, đã thử JBR 21), Android SDK 35, `adb`.
- File `android/local.properties` trỏ tới SDK. File này không commit.
- Model `pose_landmarker_full.task` đặt trong `android/app/src/main/assets/` (gitignored), SHA-256 `4eaa5eb7…ec4ad`. Nguồn và cách tải ghi ở `models/pose/README.md`.
- Đường dẫn repo có dấu tiếng Việt: dùng `.\gradlew.ps1`, không dùng `gradlew.bat` từ Git Bash.

Chạy trong thư mục `android/`:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline --no-daemon
```

Chạy từ thư mục gốc repo để test các script Python:

```powershell
python -m unittest discover -s research/metrics
```

## 2. Cài lên điện thoại

Bật "Gỡ lỗi USB", cắm cáp, chấp nhận khóa RSA trên máy. Sau đó chạy:

```powershell
adb devices
```

```powershell
adb install -r android\app\build\outputs\apk\debug\app-debug.apk
```

Điện thoại đã thử: Xiaomi 2511FPC34G, Android 16.

## 3. Đặt máy

- Điện thoại dựng đứng, nhìn **nghiêng** người tập, trái hay phải đều được (app tự chọn chân nhìn rõ hơn).
- Thấy rõ vai, hông, gối, cổ chân. Khoảng cách 2–3 m.
- Đủ sáng, nền ít người qua lại.

## 4. Kịch bản demo (khoảng 5 phút)

| Bước | Thao tác | Kết quả mong đợi trên app |
|---|---|---|
| 1 | Mở app, cho phép camera | Preview, khung xương. Trạng thái "UNKNOWN · chưa thấy đủ khớp…" khi chưa có người |
| 2 | Đứng thẳng, yên vài giây | "Đang hiệu chỉnh" rồi "Đã hiệu chỉnh · sẵn sàng". Âm thanh: "Đã hiệu chỉnh…" hoặc âm báo |
| 3 | Bấm "Bắt đầu tập", làm 3 squat chậm | Pha đổi Đứng → Xuống → Đáy → Lên. Số lần tăng 1 → 3, mỗi lần có đọc số hoặc âm báo |
| 4 | Che chân hoặc bước lệch khỏi khung **rất ngắn** (dưới 0,4 s) | "UNKNOWN tạm thời", lần đang tập vẫn được giữ |
| 5 | Đi ra khỏi khung khi đang xuống, chờ khoảng 2 s rồi quay lại ở tư thế ngồi | "Mất dấu…". Số "lần bị gián đoạn" tăng 1, số hoàn tất **không** tăng. Khi đứng dậy, app hiệu chỉnh lại, tự tiếp tục, lần dở không bị cộng |
| 6 | Bấm Home rồi mở lại app | Tạm dừng. Khi quay lại thì hiệu chỉnh lại và tự tiếp tục |
| 7 | Bấm "Kết thúc phiên và lưu", rồi "Xem lịch sử phiên" | Phiên vừa tập: phương pháp, số lần, các lần gián đoạn và thời điểm |
| 8 | Bấm "Đổi sang P1", lặp bước 2–3 | Phiên mới dùng P1 (`P1:demo-p1-v2`). Nút đổi chỉ hiện khi phiên chưa có lần squat nào; nếu đã tập thì phải kết thúc phiên trước, nên không mất phiên vì bấm nhầm |
| 9 | Mở lịch sử, bấm vào phiên có ≥ 3 lần chuẩn, chọn "Dùng phiên này làm mẫu" | Hiện "Mẫu cá nhân (n lần): gối ≤ …° · xuống …s · lên …s". Phiên mới bắt đầu, có mẫu |
| 10 | Tập: 1 lần giống mẫu, 1 lần **nông**, 1 lần **xuống rất nhanh**, 1 lần **đứng lên rất chậm** | Mỗi lần hiện "Lần #k: gối …° · xuống …s · lên …s · C1 … · C2 …". Nói: lần nông → "Xuống sâu hơn."; xuống nhanh → "Xuống chậm lại."; lên chậm → "Đứng lên nhanh hơn một chút."; lần giống mẫu thì không nói gì thêm |

**Thu dữ liệu đánh giá C1/C2 (khi tập thử có chủ đích):** trước mỗi lần, một người khác ghi nhãn dự định (`chuẩn`/`nông`/`nhanh`/`chậm`) vào giấy, không nhìn màn hình. Sau phiên, so nhãn với C1/C2 trong lịch sử. Các lần dùng làm mẫu không được tính vào đánh giá.

**Nói rõ khi trình bày:**
- C1/C2 chỉ có khi đã chọn mẫu, và mẫu là **mẫu cá nhân** (`PERSONAL`, DV12) của chính người tập, chưa kiểm định. Không có mẫu thì C1/C2 là UNKNOWN.
- Ngưỡng là cấu hình demo `NOT_LOCKED`.
- So sánh B0/P1 hiện chỉ là số đếm trên pilot, chưa có độ chính xác vì chưa có nhãn.

**Video dự phòng:** quay màn hình điện thoại khi tập thử (nút ghi màn hình của MIUI). Ghi rõ đó là bản ghi sẵn.

## 5. Đo hiệu năng trên máy (A06)

Dùng các công cụ trong `research/benchmark/` (xem `research/benchmark/README.md`):
- Bản debug có trace: `COLLECT_POSE_TRACE`.
- `pull_pose_trace.py`, `summarize_pose_trace.py`: thời gian từ callback camera tới pose và tới UI, p50/p95, số frame bỏ.
- `adb_resource_sampler.py`: bộ nhớ, pin, trạng thái nhiệt.
- **Full và Lite:** chép `pose_landmarker_lite.task` vào `android/app/src/main/assets/` (file này không có trong Git). App sẽ hiện nút "Đổi pose Lite" khi phiên chưa có lần squat nào. Mỗi model có trace riêng. Đo xen kẽ Full → Lite → Full → Lite, cùng chỗ đứng, cùng ánh sáng.

**Mỗi lượt đo ghi trong `experiments/runs/<run_id>/manifest.json`:**
- Thiết bị và phiên bản Android.
- Commit, model và SHA-256 của model.
- Cấu hình, độ phân giải.
- Thời gian làm nóng, thời lượng đo, điều kiện sáng.
- Có người trong khung hay không.

**Lưu ý:** một lượt trace thử không phải benchmark. Benchmark cần protocol cố định, chạy lặp và đổi thứ tự B0/P1.

## 6. Dữ liệu và quyền riêng tư

App không lưu ảnh, video hay keypoints. Lịch sử chỉ gồm số đếm, thời điểm và lý do. Log thực nghiệm chỉ có id, thời gian và quyết định.
