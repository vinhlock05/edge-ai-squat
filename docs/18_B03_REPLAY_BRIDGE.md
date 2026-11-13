# B03: chạy thử cầu nối replay B01 → B02 → B03

Công cụ này kiểm tra kỹ thuật bằng replay pose B01 đã lưu, **không phải** đánh giá độ chính xác, benchmark Android hoặc chức năng tập trong app. Chỉ chạy với các clip pilot trong danh sách đã kiểm; không dùng tập test để chỉnh tham số. Nhãn AI hoặc `good/bad` trong tên nguồn không được dùng làm ground truth hay nhãn C1/C2.

## Đầu vào và đầu ra

- Đầu vào: thư mục run B01 `COMPLETE`, gồm `manifest.json` và `frames.jsonl` (xem [B01 replay](17_B01_REPLAY.md)). Bộ đọc xác minh split pilot với danh sách và hash trong repo, status, số frame, thứ tự frame/PTS, timebase, hình học ảnh, landmark và một số metadata. Không tự nội suy frame thiếu. Nó tính hash file frames và manifest khi đọc, nhưng B01 không có hash frames khóa từ lúc xuất: hash mới **không chứng minh** frames thực sự đến từ clip/model được khai. Hash video/model chỉ lấy từ manifest B01, không được đọc lại ở bước này.
- Với từng frame, bridge chuyển dữ liệu sang `PoseObservation`, chạy `FeatureExtractor` B02 và `BaselineEngine` B03 thật. Nó kiểm thứ tự và quy đổi PTS theo timebase; nếu dữ liệu sai, run dừng. Mốc nguồn thuộc video; hai trường đồng hồ bắt buộc của contract lấy từ đồng hồ máy chạy replay và không đại diện mốc CameraX, callback MediaPipe gốc hoặc độ trễ Android.
- Khi đặc trưng không hợp lệ hoặc B03 từ chối frame, đoạn hiện tại được đóng; frame sau dùng generation mới, không nối chu kỳ qua gián đoạn. Cuối dữ liệu, chu kỳ còn mở bị ngắt, không tự chuyển thành hoàn thành. Frame gây lỗi định dạng làm dừng toàn run.
- Chạy thành công tạo `data/processed/b03_<run-id>/` (Git bỏ qua), gồm `manifest.json`, `trace.csv` theo frame và `events.csv` theo thứ tự sự kiện. Trace giữ trạng thái, lý do, pha và token; events giữ mốc ứng viên/xác nhận và các sự kiện chu kỳ. Manifest ghi timebase và hash các file nguồn trước/sau replay để phát hiện nguồn đổi trong lúc chạy; các hash này không tự chứng minh bytecode đã biên dịch tương ứng. Không xuất video hoặc tọa độ landmark. Thư mục đã tồn tại không bị ghi đè; thiếu manifest hoàn tất nghĩa là run dở/lỗi, không dùng như run hoàn chỉnh. ID chu kỳ chứa UUID, vì vậy không so sánh byte toàn bộ event giữa các lần chạy.

B02 cần `L_ref` từ một đoạn đứng và điều kiện camera/bên đã được xác minh. Công cụ này **không tự xác minh** reference. Để kiểm tra kỹ thuật, caller có thể cấp một số `referenceLengthPx` chưa xác minh; số này được gắn lại cho mỗi generation chỉ để chạy chẩn đoán. Nó không phải calibration hợp lệ, và các pha/chu kỳ xuất ra không thể coi là kết quả thực nghiệm hay nhận xét động tác. Đặt `referenceLengthPx` thành `null` để quan sát `MISSING_REFERENCE`: có thể tính được một số góc, nhưng B03 không nhận feature đó là hợp lệ. Ngưỡng confidence và B03 dưới đây là giá trị minh họa từ test, chưa khóa hoặc hiệu chỉnh.

## Chuẩn bị và chạy trên Windows

1. Chuẩn bị Android SDK/JDK và cache dependency như [hướng dẫn Android](../android/README.md); Gson là dependency **chỉ dùng cho test**. Lần đầu có thể cần mạng để tải dependency. Từ gốc repo kiểm tra inventory theo [hướng dẫn B01](17_B01_REPLAY.md), chuẩn bị một run B01 hoàn chỉnh được phép và đọc hồ sơ nguồn/quyền.
2. Mở PowerShell tại thư mục `android/`. Ví dụ dưới đây dùng chính run pilot hiện có trên máy này; đổi đường dẫn nếu run của bạn khác. Dùng ID mới ở mỗi lần chạy. Không dán dữ liệu pose hoặc log lên Git.

```powershell
$env:B03_REPLAY_REPO = (Resolve-Path '..').Path
$env:B03_REPLAY_INPUT = (Resolve-Path '../data/processed/b01_smoke_full_001_20261113_01').Path
$env:B03_REPLAY_RUN_ID = 'diagnostic_example_01'
$env:B03_REPLAY_CONFIG = '{"emaAlpha":1.0,"standingEnterDeg":160.0,"standingExitDeg":150.0,"reversalEnterDeg":5.0,"reversalExitDeg":8.0,"maxGapMs":200,"minVisibility":0.5,"minPresence":null,"minVectorLengthPx":1.0,"side":"LEFT","referenceLengthPx":300.0}'
.\gradlew.ps1 :app:testDebugUnitTest --tests '*B03PilotRunnerTest' --rerun-tasks --offline --no-daemon
```

`300.0` px trong ví dụ chỉ là số giả định để kiểm tra đường đi của code, không phải độ dài đo từ người trong clip. Để chạy trường hợp không có reference, đổi thành `"referenceLengthPx":null` và chọn `B03_REPLAY_RUN_ID` mới. `--offline` chỉ dùng được khi các dependency đã có trong cache; bỏ nó nếu cần tải dependency trong môi trường có mạng. `--rerun-tasks` bảo đảm Gradle thực sự chạy lại test opt-in, không dùng kết quả test cũ. Không đặt `B03_REPLAY_INPUT` khi chạy test thông thường: runner sẽ được bỏ qua; khi đã đặt biến, các biến cấu hình còn lại là bắt buộc. Có thể xóa biến môi trường khỏi phiên PowerShell khi không cần chạy runner.

3. Xem `manifest.json` trước: chỉ đọc run có `status: COMPLETE`; kiểm tra config, provenance và `counts`. Sau đó mở `trace.csv`/`events.csv` tại thư mục output. Ví dụ kiểm tra frame 225–255 (chỉ số bắt đầu từ 0):

```powershell
Import-Csv '../data/processed/b03_diagnostic_example_01/trace.csv' |
    Where-Object { [int]$_.frame_id -ge 225 -and [int]$_.frame_id -le 255 } |
    Select-Object frame_id,source_pts,source_ms,pose_status,feature_reason,phase,baseline_reason
```

`NO_POSE` là trạng thái của pose SDK trong replay, không chứng minh nguyên nhân mất pose hoặc vị trí người; `SUCCESS` không chứng minh model bám đúng người tập. Các event phụ thuộc cấu hình thử và reference chưa xác minh. B03 hiện để C1/C2 `UNKNOWN`; công cụ không so nhãn hay tính accuracy. Muốn đánh giá thật cần reference hợp lệ, nhãn người được kiểm, protocol/split và cấu hình chốt trước khi chạy test.

## Kiểm thử code

Không bật runner khi chạy test tự động bình thường. Từ `android/` chạy:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest --tests '*ReplayBridgeTest' --tests '*B01ReplayInputTest' --offline --no-daemon
```

Test dùng dữ liệu tổng hợp để kiểm tra lỗi frame/PTS, thiếu pose/khớp/reference, khoảng gián đoạn và kết thúc khi còn chu kỳ dở; không phải số liệu người thật. Cũng cần chạy bộ unit test, build và lint theo hướng dẫn Android khi thay code.

## Quan sát pilot ngày 14/11/2026

Đã chạy cục bộ clip pilot `Pilot 71408510`, gồm 479 frame, với chính cấu hình minh họa ở trên, và một lượt cùng cấu hình nhưng không có reference. Đầu vào là replay Full/CPU trên máy tính của B01; model không được chạy lại ở bước này. Cả hai manifest kết thúc `COMPLETE`; file chi tiết nằm trong `data/processed/b03_diagnostic_20261114_final01/` và `data/processed/b03_diagnostic_20261114_no_reference01/`, ngoài Git.

Cầu nối và bộ chạy thử do AI triển khai, kiểm thử và review kỹ thuật trong phiên làm việc này; Lộc đã xem video pilot và phản hồi chung rằng có đoạn bị che. Git author theo phân công B03 không xác nhận người phụ trách trực tiếp viết toàn bộ phần này.

- Trong đoạn 15.000–17.000 giây (frame gốc 225–255), SDK của B01 đã báo `NO_POSE` ở 16/31 frame; với policy visibility minh họa, 3 frame `SUCCESS` khác bị B02 trả `LOW_VISIBILITY`. Không kết luận nguyên nhân hay người được phát hiện từ các trạng thái này.
- Khi bỏ reference, 277 frame trong toàn bộ clip trả `MISSING_REFERENCE` sau khi vượt các bước kiểm trước đó; cả 479 frame có pha `UNKNOWN`, không có sự kiện chu kỳ. Các lý do thiếu pose, visibility thấp và hình học không hợp lệ vẫn được ghi riêng.
- Khi dùng reference giả định 300 px và ngưỡng minh họa, có event kỹ thuật mở lúc 15.266 giây và kết thúc lúc 15.333 giây. Đây là ví dụ vì sao không được coi event đó là một lượt squat thật: configuration, reference và danh tính người chưa được xác minh, và chưa đối chiếu nhãn người độc lập. Không dùng số event này làm accuracy hoặc kết quả B0/P1.
