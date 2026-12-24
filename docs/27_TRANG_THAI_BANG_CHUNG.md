# Trạng thái và bằng chứng (cập nhật 25/12/2026)

## Quy ước trạng thái

- **PASS:** chạy thật và có bằng chứng.
- **PASS-JVM:** đạt bằng unit test với dữ liệu tổng hợp, chưa có bằng chứng trên điện thoại.
- **DIAGNOSTIC:** chạy trên dữ liệu thật nhưng không có ground truth.
- **NOT_RUN:** chưa chạy, hoặc thiếu điều kiện để chạy.
- **NOT_INTEGRATED:** có code nhưng chưa nối vào app.

## Ứng dụng

| Hạng mục | Trạng thái | Bằng chứng / ghi chú |
|---|---|---|
| Build debug, unit test, lint | PASS | 25/12/2026: 256 test, 0 lỗi, 2 skip (runner chỉ chạy khi bật tay); lint 0 lỗi |
| Cài và mở app, preview camera, pose Full/CPU | PASS | Xiaomi 2511FPC34G, Android 16, 28/11/2026. Không có người trong khung thì hiện UNKNOWN |
| Đưa app xuống nền rồi mở lại | PASS | 2 lần, không crash, cùng PID (bản PR #18 và PR #19) |
| Hiệu chỉnh khi có người, đếm squat thật | PASS | Xiaomi 2511FPC34G, 22/12/2026: đếm 26/26 lượt, 1 người. Chạy được ở chế độ máy bay |
| Thiếu dữ liệu 3 mức, phục hồi không nối chu kỳ | PASS-JVM | `LiveWorkoutCoordinatorTest`, `MissingDataPolicyTest`. Chưa có bằng chứng trên điện thoại |
| P1 live (EMA Δt, cửa sổ chất lượng, dwell, chặn tốc độ góc) | PASS-JVM | `P1EngineTest`, `P1MotionAnalyzerTest`. Chọn B0/P1 được trên app |
| Phản hồi trung tính và âm thanh | PASS-JVM | `FeedbackControllerTest`. Có mẫu thì thêm 1 câu sửa độ sâu/nhịp mỗi lần (DV12). Chưa nghe thử khi có người tập |
| Lịch sử phiên | PASS-JVM | Lưu bằng Room từ 05/12. `RecorderFeedbackTest`, `TemplateHistoryTest`, `HistoryRoomTest`: số đo, C1/C2, lời nhắc từng lần. Chưa thử trên máy với phiên có người tập |
| C1/C2 theo mẫu cá nhân | PASS-JVM | `SquatAssessmentTest`, analyzer B0/P1, `LiveWorkoutCoordinatorTest`. Mẫu `PERSONAL` (DV12), chưa kiểm định. Không có mẫu thì vẫn UNKNOWN. Đã chạy trên máy 10/12 (`docs/30`) |
| Room 7 bảng theo slide 22 (`docs/10`) | PASS-JVM | `HistoryRoomTest` (Robolectric, CSDL trong bộ nhớ): CASCADE khi xóa phiên, RESTRICT khi xóa mẫu/bài tập còn được dùng, UNIQUE (sessionId, ordinal), FK kết hợp chặn trỏ sang phiên khác, mẫu bất biến (trigger), phiên cũ giữ bản mẫu cũ, chép lịch sử file một lần. Schema xuất ở `android/app/schemas/`. Chưa chạy trên máy |
| CI | NOT_RUN | Đã cắt khỏi phạm vi mốc demo |

## Thực nghiệm

| Hạng mục | Trạng thái | Ghi chú |
|---|---|---|
| T1: B0 so với P1 trên cùng pose/timestamp | DIAGNOSTIC | B05 `pilot_20261128_56d1636` (commit cố định, trùng dev03), 5 clip pilot. Chỉ có số đếm và tỉ lệ UNKNOWN (`docs/23`) |
| T1 trên tập test có nhãn: MAE số lần | PASS | `docs/29`. 14 video test, 1 người gán nhãn, tham số khóa ở tag `t1-params-locked-20261205`. MAE B0 4,43; P1 4,64 (P1 không tốt hơn B0); chỉ đếm thiếu. 3 video ngược phía chân đều đếm 0 (DV14) |
| T1 sau khi sửa DV14 (post-hoc) | DIAGNOSTIC | `docs/29`, mục post-hoc. Cùng 14 video, cùng pose và nhãn; chỉ đổi cách chọn chân. MAE B0 1,93; P1 2,07: P1 vẫn không tốt hơn B0. Không thay kết quả khóa. Clip tự quay chân phải (bằng chứng độc lập, 10/12): 2 clip chọn đúng RIGHT, đếm 19/19 cho B0 và P1 |
| Macro F1 pha, ghép sự kiện, coverage C1/C2 | NOT_RUN | Chưa có nhãn pha/sự kiện. Split vẫn `PROPOSED_NOT_LOCKED` |
| Độ chính xác C1/C2 (so với nhãn) | DIAGNOSTIC | Buổi 22/12, 1 người, B0, Full/CPU, 26 lượt, người tập tự gán nhãn từ video đã xáo thứ tự và che kết quả: C1 đúng 23/26, C2 đúng 17/21 (nhanh 6/10, chậm 5/5, chuẩn 6/6). Buổi 10/12 (`docs/30`, bản app cũ, mẫu khác): C1 21/26, C2 12/21 |
| T2: Full so với Lite (chất lượng pose) | DIAGNOSTIC | `docs/28` (5 clip, 2.359 frame) và `research/pck` (62 frame có nhãn tay, 1 người gán): PCK@0,10 Full 59,7%, Lite 34,9% |
| T2: Full so với Lite (đếm squat) | DIAGNOSTIC | B05 `pilot_full/lite_20261129_7321a7d`. Bản Full trùng lượt `56d1636`. Chưa có nhãn |
| T3: độ trễ p50/p95, FPS, frame bỏ | PASS | `docs/31`, 24 và 25/12: Full/Lite trên CPU/GPU, trước và sau khi tối ưu bước chép ảnh. 1 máy, bản debug |
| T4: ánh sáng/che khuất → tỉ lệ UNKNOWN | NOT_RUN | Không làm trong đợt này, để lại cho hướng phát triển |
| Bộ nhớ, nhiệt | PASS | `docs/31`. Pin khi rút sạc: NOT_RUN |

## Đối chiếu hash commit (sửa committer 05/12/2026)

Ngày 05/12/2026 nhóm sửa **committer** của mọi commit do Bảo Ngọc và Khánh Ngọc làm author cho trùng với author. Việc sửa làm hai bước: trước trên stack PR #20–#34, sau đó trên `main` (PR #1–#19) cùng toàn bộ stack.
Nội dung file, author và ngày giờ không đổi, nhưng hash commit đổi. Merge commit do GitHub tạo giữ committer `GitHub`.
Run id và manifest ghi trước ngày này vẫn mang hash gốc. Bảng dưới đối chiếu các hash được nhắc trong docs:

| Hash gốc (trong run id, manifest, docs) | Hash hiện tại |
|---|---|
| `2825289` | `1980859` |
| `56d1636` | `7575928` |
| `7321a7d` | `9b23f18` |
| `0bb90c4` | `fb99914` |
| `58adda2` | `7667f63` |

Mỗi cặp có **cùng cây file** (`git rev-parse <hash>^{tree}` trùng nhau), nên chạy lại trên hash hiện tại cho cùng code.
Các hash trung gian của bước đầu (`ced51f7`, `d4153e3`, `aeab695`, `610ce3a`) không còn dùng.
