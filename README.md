# Edge AI Squat

Ứng dụng Android đếm lượt squat và chấm độ sâu, nhịp tập ngay trên điện thoại, từ camera nhìn nghiêng. App nhắc bằng giọng nói tiếng Việt, chạy được khi tắt mạng, và không lưu ảnh hay video.

Đồ án môn **SE405 – Chuyên đề Mobile và Pervasive Computing**, lớp SE405.R11, giảng viên Nguyễn Tấn Toàn. Phiên bản hiện tại: **1.0.1**.

Mã nguồn: https://github.com/vinhlock05/edge-ai-squat

## Nhóm thực hiện

Nhóm 7, lớp SE405.R11.

| Thành viên | MSSV | Phụ trách |
|---|---|---|
| Tôn Vĩnh Lộc | 23520867 | Kiến trúc, camera, tích hợp, đo hiệu năng |
| Đào Lê Bảo Ngọc | 23521019 | Mô hình pose, phương pháp B0/P1, phân tích kết quả |
| Dương Khánh Ngọc | 23521020 | Giao diện, âm thanh, cơ sở dữ liệu Room |

## App làm được gì

- **Đếm lượt squat** bằng máy trạng thái bốn pha: đứng, xuống, đáy, lên. Lượt dở không được tính.
- **Chấm độ sâu (C1) và nhịp (C2)** so với mẫu của chính người tập, dựng từ một buổi tập chuẩn có ít nhất 3 lượt.
- **Nhắc bằng giọng nói** khi xuống chưa đủ sâu, xuống hoặc lên quá nhanh, quá chậm.
- **Tự nhận lại người tập** khi ra khỏi khung hình rồi quay vào.
- **Lưu lịch sử** từng lượt trên máy.
- **Đổi cấu hình trong ⚙:** phương pháp B0 hoặc P1, mô hình Full hoặc Lite, chạy trên CPU hoặc GPU.

## Cách hoạt động

```
Camera (CameraX, chỉ giữ ảnh mới nhất)
  → chép và xoay ảnh
  → MediaPipe Pose Landmarker (33 điểm khớp)
  → góc gối, làm mượt, máy trạng thái (B0 hoặc P1)
  → so với mẫu cá nhân (C1, C2)
  → giao diện, giọng nói, lịch sử (Room)
```

- **B0** làm mượt góc gối theo từng khung hình.
- **P1** làm mượt theo thời gian thật giữa hai khung hình, thêm kiểm tra chất lượng dữ liệu, thời gian giữ pha và chặn góc nhảy bất thường.

## Môi trường chạy

| Mục | Giá trị |
|---|---|
| Nền tảng | Android, không có bản iOS |
| Phiên bản | Tối thiểu Android 8.0 (API 26), nhắm tới Android 15 (API 35) |
| Máy đã thử | Xiaomi POCO 2511FPC34G, Android 17 |
| Quyền | Chỉ camera. App không có quyền mạng |
| Máy chủ, tài khoản, khóa API | Không có. Không cần file `.env` |

## Cơ sở dữ liệu

App dùng SQLite qua Room, tự tạo file `squat-history.db` trong vùng riêng của app ở lần mở đầu tiên. Không phải cài đặt hay nạp dữ liệu gì thêm.

Bảy bảng: `exercise_definition`, `template_version`, `workout_session`, `analysis_segment`, `repetition_result`, `criterion_assessment`, `feedback_event`. Thiết kế chi tiết: [docs/10_THIET_KE_CSDL.md](docs/10_THIET_KE_CSDL.md).

Chỉ lưu số và chữ, không lưu ảnh hay video. App tắt sao lưu lên đám mây. Muốn xóa lịch sử thì xóa dữ liệu ứng dụng trong cài đặt Android.

## Cài đặt

### Cách 1: cài file APK

Chép file APK trong gói nộp vào điện thoại Android 8.0 trở lên rồi mở để cài, hoặc cắm cáp và chạy:

```powershell
adb install -r edge-ai-squat-v1.0.1.apk
```

File này là bản release, ký bằng khóa thử nghiệm của nhóm. Android có thể hỏi cho phép cài từ nguồn ngoài cửa hàng.

### Cách 2: build từ mã nguồn

**Cần có:** Android Studio (JDK 17 hoặc JBR 21), Android SDK Platform 35, Build Tools 35.0.0.

1. Tải hai mô hình của MediaPipe và đặt vào `android/app/src/main/assets/`. Hai file này không nằm trong Git.

   | File | Nguồn | SHA-256 |
   |---|---|---|
   | `pose_landmarker_full.task` | https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_full/float16/latest/pose_landmarker_full.task | `4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad` |
   | `pose_landmarker_lite.task` | https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task | `59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a` |

2. Mở thư mục `android/` bằng Android Studio, chờ đồng bộ xong rồi bấm Run. Lần đầu cần mạng để tải thư viện.

Hoặc build bằng dòng lệnh trên Windows, trong thư mục `android/`:

```powershell
.\gradlew.ps1 :app:assembleRelease
```

APK tự build được ký bằng khóa thử nghiệm trên máy của bạn, nên phải gỡ bản cài từ gói nộp trước khi cài đè.

Chạy test:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest
```

## Cách dùng

1. Dựng điện thoại đứng, cách người tập khoảng 2–3 m. Đứng **nghiêng** với camera, thấy đủ từ vai tới cổ chân.
2. Mở app, cho phép dùng camera, đứng thẳng và yên tới khi app báo đã hiệu chỉnh.
3. Bấm **Bắt đầu tập** và squat.
4. Bấm **Kết thúc & lưu**, mở **Lịch sử** để xem từng lượt.
5. Muốn app chấm độ sâu và nhịp: tập một buổi chuẩn ít nhất 3 lượt, mở buổi đó trong Lịch sử, chọn **Dùng phiên này làm mẫu**.

## Kết quả chính

Đo trên một máy Xiaomi POCO 2511FPC34G (Android 17), các bản debug dựng trước bản 1.0, một người tập, máy cắm sạc. Bản 1.0.1 chưa được đo lại tốc độ.

**Tốc độ**, mô hình Full, sau khi tối ưu bước chép ảnh, hai lượt mỗi cấu hình:

| | Khung/giây | Độ trễ trung vị | Độ trễ p95 |
|---|---|---|---|
| CPU | 12,7 và 10,4 | 68 và 81 ms | 81 và 101 ms |
| GPU | 15,0 và 14,9 | 59 và 59 ms | 79 và 78 ms |

Độ trễ tính từ lúc app nhận khung hình tới lúc giao diện cập nhật, chưa gồm thời gian của camera. Trước khi tối ưu, GPU có độ trễ khoảng 82 ms nhưng đạt 18,7 khung/giây: bản tối ưu giảm độ trễ và mất khoảng 20% số khung/giây.

**Chấm động tác** trên điện thoại, 26 lượt, phương pháp B0, Full, CPU:

| Đếm lượt | Độ sâu (C1) | Nhịp (C2) |
|---|---|---|
| 26/26 | 23/26 | 17/21 (lượt nhanh chỉ 6/10) |

**Độ chính xác khung xương** so với nhãn tay (PCK@0,10, 62 khung hình): Full 59,7%, Lite 34,9%.

**So sánh B0 và P1:** khi giảm từ 30 xuống 8 khung/giây, góc gối của B0 đổi 12,1–13,7°, của P1 đổi 0,9–1,2°. P1 chưa đếm hay chấm đúng hơn B0.

## Giới hạn

- Chỉ thử với một người tập trên một điện thoại, người tập tự gán nhãn.
- Chưa kiểm thử điều kiện thiếu sáng và bị che khuất.
- Chưa đo mức hao pin khi rút sạc.
- Lượt xuống quá nhanh còn bị bỏ sót.

## Cấu trúc thư mục

| Thư mục | Nội dung |
|---|---|
| `android/` | Mã nguồn ứng dụng (Kotlin, Jetpack Compose) |
| `research/` | Công cụ chạy lại dữ liệu, tính chỉ số, đo hiệu năng (Python) |
| `experiments/` | Quy trình đo, nhãn và kết quả tổng hợp |
| [`docs/`](docs/README.md) | Tài liệu thiết kế và kết quả từng phần |
| `configs/` | Mẫu cấu hình của B0 và P1 |
| `reports/` | Kịch bản demo |

## Thư viện chính

MediaPipe Tasks Vision 1.0.0, CameraX 1.4.2, Jetpack Compose, Room, Kotlin 2.0.21.

Cách nhận việc, tạo nhánh và review: xem [CONTRIBUTING.md](CONTRIBUTING.md).
