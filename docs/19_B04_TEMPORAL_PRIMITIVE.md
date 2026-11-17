# B04: thành phần thử nghiệm kiểm tra tính liên tục của pose

Đây là **một phần của P1**, chưa phải P1 hoàn chỉnh hay cấu hình có thể dùng để đánh giá người tập. Mục đích là kiểm tra kỹ thuật với B02/B03 và replay, không sửa B0. Cửa sổ chất lượng W, dwell, nhất quán θK/h, vùng mẫu theo pha, target C1/C2, kiểm chứng bằng nhãn và tích hợp app vẫn chưa hoàn thành.

## Vấn đề và cơ sở

Pilot cho thấy có frame pose bất thường dù visibility qua gate và B03 có thể phát sự kiện rất ngắn. Đây là **một trường hợp cần nghiên cứu**, không đủ để chọn ngưỡng hay chứng minh nguyên nhân. [MediaPipe Pose Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/python) cung cấp landmark và visibility; visibility không thay thế nhãn vị trí khớp. Lọc nhiễu có thể làm trễ phản ứng; [Casiez và cộng sự (2012)](https://gery.casiez.net/publications/CHI2012-casiez.pdf) bàn về đánh đổi jitter/lag. Thành phần ở đây là EMA với hằng số thời gian cố định, **không phải One Euro filter**.

## Cách hoạt động

`P1TemporalGuard` nhận `ExtractedFeatures` B02 theo thứ tự thời gian, token, bên và hình học ảnh ổn định; caller phải quản lý session, token và việc hủy đoạn. Không đọc frame tương lai, không tự xác minh danh tính người hoặc pose đúng. Mọi tham số do caller cấp, không có ngưỡng mặc định:

- `maxAngleVelocityDegPerSecond`: giới hạn tùy chọn của `|θ_t − θ_(t−1)| / Δt`, tính bằng độ/giây trên góc thô B02.
- `maxRelativeLengthRatePerSecond`: giới hạn tùy chọn của `|L_t/L_(t−1) − 1| / Δt`, trong đó L là tổng chiều dài chân chiếu 2D hiện tại, đơn vị 1/giây. Phép chiếu đổi theo góc và che khuất, không phải chiều dài giải phẫu đã hiệu chuẩn. `null` tắt gate tương ứng; cả hai có thể tắt để thử bỏ từng thành phần.
- Khi dữ liệu hợp lệ qua các gate đang bật, tính EMA `α = 1 − exp(−Δt/τ)` với `tauMs` dương do caller cung cấp; `tauMs=null` tắt EMA để thử riêng các gate. Frame đầu sau reset lấy góc hiện tại và được đánh dấu `noPriorComparison`: chưa có frame trước để kiểm tốc độ, **không** xác nhận pose an toàn/đúng. Cờ này chỉ có ý nghĩa cho frame được guard chấp nhận; không coi giá trị `false` ở một frame bị từ chối là đã kiểm qua gate.
- Thiếu/không hợp lệ, gap quá `maxGapMs`, timestamp không hợp lệ hoặc tốc độ vượt gate làm từ chối feature và đóng token; `filteredFeatures` rỗng, caller phải ngắt B03, không nối chu kỳ qua đoạn đó. Callback cũ/khác session/khác segment không được đóng đoạn hiện tại. Việc từ chối có thể bỏ cả chuyển động thật; cần đo coverage, nhãn và độ trễ trên dữ liệu phù hợp.

Trong replay, `temporalGuard` vắng hoặc `null` giữ đường B0 cũ; object cấu hình sẽ chạy guard trước B03. Trong object, từng trường đều phải được cấp, kể cả khi giá trị là `null`; key lạ bị từ chối để tránh chạy nhầm cấu hình. Trace giữ riêng `feature_reason` của B02 và `temporal_reason`, `temporal_accepted`, `temporal_no_prior_comparison`; reason guard không giả thành reason của B02. B03 vẫn có EMA hệ số cố định riêng sau EMA thời gian, nên khi dùng cả hai cần ghi cả hai cấu hình; đặt α B03 là 1 trong ví dụ chẩn đoán để không lọc hai lần. Hai đường có thể tạo generation và UUID khác nhau sau gián đoạn: ghép bằng hash đầu vào + frame/PTS/timebase, không ghép theo UUID.

## Chạy thử lại

Chuẩn bị replay pilot `COMPLETE`, môi trường Android/Gradle và các biến `B03_REPLAY_REPO`, `B03_REPLAY_INPUT`, `B03_REPLAY_RUN_ID` như [hướng dẫn B03](18_B03_REPLAY_BRIDGE.md). Để so hai đường, chạy hai lượt với **cùng input, B02/reference và cấu hình B03**, mỗi lượt ID mới. Ví dụ cấu hình kỹ thuật sau không có căn cứ sinh học hay nhãn để dùng thực tế:

```powershell
$env:B03_REPLAY_CONFIG = '{"emaAlpha":1.0,"standingEnterDeg":160.0,"standingExitDeg":150.0,"reversalEnterDeg":5.0,"reversalExitDeg":8.0,"maxGapMs":200,"minVisibility":0.5,"minPresence":null,"minVectorLengthPx":1.0,"side":"LEFT","referenceLengthPx":300.0,"temporalGuard":{"tauMs":20.0,"maxAngleVelocityDegPerSecond":1000.0,"maxRelativeLengthRatePerSecond":null,"maxGapMs":200}}'
.\gradlew.ps1 :app:testDebugUnitTest --rerun --tests '*B03PilotRunnerTest' --offline --no-daemon
```

Lượt B0 dùng cùng JSON nhưng bỏ `temporalGuard` và dùng `B03_REPLAY_RUN_ID` khác. `300 px` là reference giả định, không xác minh tư thế đứng; các số khác chỉ là ví dụ từ test. Output ở `data/processed/b03_<run-id>/`, Git bỏ qua; manifest ghi cấu hình và trạng thái. Run bị lỗi hoặc thiếu manifest `COMPLETE` không được báo như hoàn thành. Không commit video, pose, nhãn, model hay trace.

## Kiểm thử và giới hạn

Unit test có chuỗi tổng hợp chuyển động bình thường, spike, thay đổi cadence, invalid/gap/timestamp, token cũ và không dùng tương lai; test replay kiểm tra B0 khi tắt guard, spike, mất dấu, phục hồi và đồng bộ ngắt. Dữ liệu giả lập không đo được độ nhạy, specificity hay hiệu quả thực tế. Cần nhãn người được kiểm, cấu hình được xác định bằng tập phát triển phù hợp, cùng B01/B02/reference, rồi so B0 với từng thành phần và báo cả `UNKNOWN`, gián đoạn, trễ và lỗi; chỉ sau đó mới có thể rút kết luận. Không dùng `good/bad` làm C1/C2 hoặc dùng tập test để chỉnh.

### Chạy thử kỹ thuật pilot 17/11/2026

AI triển khai, kiểm thử và review kỹ thuật; Git author chọn theo phân công B04, không khẳng định người được ghi author đã trực tiếp viết code. Với bản thay đổi này, `:app:testDebugUnitTest` thành công: 102 test đạt, một test runner opt-in được bỏ qua; `:app:assembleDebug :app:lintDebug` thành công, lint 0 lỗi/5 cảnh báo. Các test tổng hợp không chứng minh chất lượng trên người thật.

Đã chạy lại **cùng sáu replay pilot B01 hoàn chỉnh**, tổng 2.838 frame, qua bốn cấu hình được ghi trước các lượt chạy: B0, chỉ EMA thời gian, chỉ gate tốc độ góc, và cả hai. Các tham số là ví dụ: B03 α=1; EMA τ=20 ms; gate góc 1.000°/s; gate chiều dài tắt; reference giả định 300 px. Không có căn cứ gọi các số đó là an toàn, hợp sinh học, tối ưu hoặc đã hiệu chỉnh. Đã kiểm tra từng cặp/bộ bốn dùng cùng hash đầu vào, frame/PTS/status và các hash mã nguồn; không dùng nhãn.

| Cấu hình kỹ thuật | Frame `UNKNOWN` | Event hoàn thành của B03 | Frame bị gate góc từ chối |
|---|---:|---:|---:|
| B0 | 1.427 | 36 | Không bật |
| Chỉ EMA thời gian | 1.448 | 33 | Không bật |
| Chỉ gate góc | 1.484 | 30 | 40 |
| EMA + gate góc | 1.504 | 27 | 40 |

Các event là đầu ra thuật toán, **không phải số squat thật**; khác biệt này không cho biết đúng hơn hay ít phản hồi sai hơn. Bản thân `UNKNOWN` có thể cần thiết hoặc có thể bỏ sót chuyển động thật. Cần nhãn được kiểm và phép đo trễ/coverage để đánh giá trade-off. Kết quả/mã chạy đối chiếu cục bộ nằm trong `data/processed/b04_pilot_ablation_summary_20261117_02/` và `.work/`, Git bỏ qua; hash input được tính lại không chứng minh độc lập provenance gốc của B01.

Chưa chạy tập phát triển: split nguồn còn `PROPOSED_NOT_LOCKED`, chưa có pose/nhãn dev được kiểm; kiểm kê cục bộ phát hiện 28 clip dev đề xuất chỉ có 26 hash khác nhau, trong đó có hai cặp trùng byte giữa hai ID nguồn. Chưa xác minh ID là người độc lập hoặc trùng giữa dev và test. Theo protocol cần giải quyết identity/duplicate và chốt split trước trích khớp; không bypass allowlist pilot hoặc mở tập test để chỉnh ngưỡng. Cần nhóm quyết định/quản lý dữ liệu để hoàn tất split, góc quay và các lượt gán/kiểm nhãn độc lập.
