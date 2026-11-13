# B01: trích pose pilot trên máy tính

Đây là công cụ thử quy trình và dữ liệu trung gian **Full/CPU trên máy tính**, chưa hoàn thành B01 so Lite/Full và chưa phải phép đo độ chính xác hay độ trễ Android. Sáu clip `subject_001–003` trong `pilot_multiview_selection.csv` là pilot; split theo người `3/14/8` vẫn `PROPOSED_NOT_LOCKED`. Test độc lập không được đọc/chỉnh bằng công cụ này. Nhãn nguồn `good/bad` chỉ ở mức video, không phải nhãn pha, chu kỳ hay C1/C2. Không tạo ground truth từ pose hay output B0/P1.

Nguồn dữ liệu được nhóm ghi là [Mendeley V3, DOI 10.17632/kgbb3yn47p.3](https://data.mendeley.com/datasets/kgbb3yn47p/3), trang nguồn ghi CC BY 4.0; nhóm xác nhận đã xin phép. Bản local chưa được chứng minh trùng byte toàn bộ với V3. Ghi nguồn/giấy phép khi sử dụng; giữ video gốc bất biến và ngoài Git. Tham khảo [hồ sơ pilot](12_HO_SO_DU_LIEU_PILOT.md), bao gồm giới hạn review và nhãn.

## Môi trường và kiểm tra trước khi chạy

- Candidate đã smoke: Windows x86-64, Python 3.12.14, `mediapipe==1.0.0`, `av==19.0.2`. File [requirements-replay.txt](../research/pose/requirements-replay.txt) cố định hai dependency chính; [requirements-replay-win-py312.lock](../research/pose/requirements-replay-win-py312.lock) ghi các phiên bản đã cài trong smoke, **chưa khóa hash wheel** và chưa chứng minh tái lập trên hệ khác. Cài trong venv riêng, không thay môi trường Python toàn cục. Trước khi dùng cho nghiên cứu, khóa đầy đủ wheel/hash và kiểm tra lại `pip check`.
- Model Full `../pose_landmarker_full.task` được đọc một lần vào bộ nhớ, kiểm tra SHA-256 `4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad`, rồi dùng chính bytes này khởi tạo MediaPipe. Không commit `.task`; URL Google `latest` có thể thay đổi. Xem [hồ sơ model](../models/pose/README.md) để kiểm tra nguồn và quyền phân phối.
- Chạy `python research/pose/verify_pilot_inventory.py` tại gốc repo. Script B01 cũng chỉ chấp nhận một ID clip nằm trong manifest pilot, subject thuộc pilot, split không trùng, file nằm trong dataset root, có size/hash trùng manifest. Không dùng file giống tên nhưng hash khác.
- **Phải xác minh hướng ảnh giải mã trước:** xem ảnh decode theo frame/timestamp, so với video nguồn và mô tả trong `--orientation-note`; tự chọn `--rotation-degrees` chiều kim đồng hồ. Không coi `side` trong tên file là xác nhận hướng ảnh hay người tập xuyên suốt. Note không chứa thông tin định danh. CLI lưu xác nhận do người chạy cung cấp, không tự chứng nhận toàn video; frame có rotation metadata khác 0 hoặc display matrix sẽ dừng vì chưa hỗ trợ kiểm chứng xoay/lật. Không tự suy mirror từ metadata.
- Nhiều clip có người khác ở nền. `num_poses=1` chỉ là giới hạn số pose; `SUCCESS` **không chứng minh pose thuộc người tập mục tiêu** hay là ground-truth coverage. Cần review độc lập trước đánh giá. Ảnh bị che, ánh sáng, độ sâu, góc chiếu và chọn nhầm người đều ảnh hưởng.

Ví dụ tạo một venv **mới** nếu Windows đã có CPython 3.12 trong Python Launcher:

```powershell
py -3.12 -m venv .work\b01-venv
.\.work\b01-venv\Scripts\python.exe -m pip install -r research/pose/requirements-replay-win-py312.lock
.\.work\b01-venv\Scripts\python.exe -m pip check
```

Nếu `py -3.12` không tồn tại, dùng đường dẫn tới executable CPython 3.12 đã cài hoặc runtime phù hợp của máy. Không ghi đè venv đã có; chọn đường dẫn mới và thay đường dẫn trong các lệnh. Ghi lại phiên bản Python/dependency đã chạy trong manifest. Ví dụ sau dùng venv riêng của máy phát triển, không mặc nhiên có sẵn ở máy khác.

## Lệnh smoke

Từ gốc repo PowerShell, sau khi đã tạo venv và xác minh hướng clip cụ thể:

```powershell
$env:PYTHONUTF8 = '1'
.\.work\b01-venv-py312-20261113\Scripts\python.exe -m unittest discover -s research/pose -p 'test_*.py' -v
.\.work\b01-venv-py312-20261113\Scripts\python.exe research/pose/replay_pilot.py --clip-id subject_001_squat_good_side --run-id smoke_moi_01 --rotation-degrees 0 --orientation-note 'Ghi cach kiem tra huong anh da decode' --max-frames 30
```

Tên venv và vị trí dataset/model có thể khác trên máy khác; truyền `--dataset-root` và `--model` nếu cần. Mỗi `run-id` tạo một thư mục mới `data/processed/b01_<run-id>/`; nếu đã tồn tại, lệnh từ chối ghi đè. `--max-frames` luôn đánh dấu `SMOKE_PARTIAL`, không tuyên bố đã decode hết clip. Muốn decode tới EOF, bỏ tùy chọn sau khi kiểm tra clip; `COMPLETE` chỉ nghĩa decoder kết thúc không báo lỗi và hash file vẫn khớp, **không phải** toàn bộ video, nhãn, danh tính hay chất lượng pose đã được kiểm chứng.

## Dữ liệu xuất và đồng hồ

Trong thư mục bị Git bỏ qua có `manifest.json` và `frames.jsonl`; không ghi ảnh/video. Run ghi `RUNNING`, `SMOKE_PARTIAL`, `COMPLETE`, `FAILED` hoặc `INTERRUPTED`. Giữ thư mục lỗi/ngắt để truy vết, **không dùng dữ liệu dở làm run hợp lệ**. Mất điện/kill cưỡng bức có thể để `RUNNING`; kiểm status và đối chiếu số dòng trước dùng. Không chạy đè hoặc chép video/model vào Git.

Mỗi dòng gồm `frame_id`, `source_pts`, `source_time_base_num/den`, `source_relative_ms` tính từ PTS đầu, `task_timestamp_ms`, kích thước ảnh sau xoay, `SUCCESS`/`NO_POSE`/`ERROR` và danh sách landmark normalized 33 điểm hoặc rỗng. Visibility/presence có thể null; z là tọa độ do model định nghĩa, không phải khoảng cách đã hiệu chuẩn. Mọi frame đã decode được xử lý tuần tự, một engine VIDEO mới cho mỗi clip; không tự động tạo nhãn. Bản ghi `ERROR` được ghi nếu inference hoặc xác thực danh sách landmark lỗi rồi run dừng. PTS/timebase thiếu, lặp/lùi/đổi timebase, hai PTS rơi vào cùng mili giây, frame corrupt, hướng không hỗ trợ hoặc decoder lỗi làm run dừng `FAILED`; frame gây lỗi này có thể **không có dòng JSONL**. Không nội suy theo FPS hay âm thầm ép tăng timestamp nguồn.

Manifest giữ hash video trước/sau, hash model và script, Git revision + dirty, phiên bản Python/package/FFmpeg, tùy chọn SDK, timebase, note hướng, split và trạng thái nhãn. Ba confidence mặc định của SDK được ghi theo options thực tế nhưng **chưa khóa/tune** cho thí nghiệm. Không xem số `pose_detected` là accuracy hay coverage có nhãn. Python/desktop và Android có thể khác API/ABI/hành vi dù cùng số phiên bản; không suy latency điện thoại từ thời gian replay PC.

Trong smoke 30 frame ngày 13/11/2026, MediaPipe ghi cảnh báo feedback tensor và `NORM_RECT without IMAGE_DIMENSIONS`; cần điều tra tác động trước khi dùng kết quả làm bằng chứng chất lượng, không khẳng định pose đúng chỉ vì suy luận trả kết quả. Lưu lại log và phiên bản runtime khi chạy lại; không chép thông tin nhận dạng hoặc ảnh vào Git.

## Ghi nhận một lượt pilot

Ngày 13/11/2026, lượt cục bộ `data/processed/b01_smoke_full_001_20261113_01/` decode tới EOF của clip `subject_001_squat_good_side`, ghi 479 frame: 294 `SUCCESS`, 185 `NO_POSE`, 0 lỗi inference. Model Full hash khớp; Python MediaPipe 1.0.0, PyAV 19.0.2, NumPy 2.5.4, CPU và xoay 0°. Ba confidence là mặc định SDK 0,5, chưa khóa hoặc tune. PTS được ghi theo timebase nguồn `1/15360` và tăng trong lượt này. Chỉ mới đối chiếu ảnh decode tại frame 30 và 240 về hướng đứng; chưa xem toàn clip để xác nhận góc, mức che khuất hoặc danh tính chủ thể. Log nằm trong thư mục Git bỏ qua, không commit video hay output khớp.

Ở **một trường hợp đơn lẻ**, ảnh decode frame ID 240 (`PTS=245760`, khoảng 16 giây tương đối từ frame đầu) được quan sát có người đang squat, nhưng output VIDEO mode tại frame đó là `NO_POSE`. Chưa xác định nguyên nhân; không suy ra sai số, accuracy hay tỷ lệ bỏ sót trên tập dữ liệu từ quan sát này. Ở các frame `SUCCESS`, danh tính người được model chọn vẫn chưa xác minh. Ảnh trích tạm phục vụ kiểm tra đã được xóa. Trong các lượt thử, MediaPipe cũng phát cảnh báo feedback tensors và `NORM_RECT without IMAGE_DIMENSIONS`; tác động chưa được đánh giá. Bước tiếp theo là xem liên tục, kiểm bên/che khuất/người nền và gán nhãn độc lập trước khi so chất lượng pose hay đánh giá C1/C2.

## Sáu lượt replay pilot Full/CPU

Ngày 13/11/2026, đã replay mỗi clip pilot một lần tới EOF bằng cùng script SHA-256 `d8a2475054b59cd20f8fd2bb508c58d6f2f30f63d1f0e03ff58937e4ac264bfa`, model Full có hash nêu trên và môi trường Windows/Python trong manifest. Các ảnh frame 240 đã được xem để kiểm tra hướng dựng đứng; riêng clip đầu còn xem frame 30. Đây là kiểm tra vài frame, không xác nhận hướng quay, danh tính người hay che khuất xuyên suốt. Ảnh tạm đã xóa. `SUCCESS` và `NO_POSE` dưới đây là trạng thái trả về của SDK, **không phải accuracy hay coverage có nhãn**.

| Clip ID | Thư mục cục bộ dưới `data/processed/` | Frame | SUCCESS | NO_POSE | ERROR |
|---|---|---:|---:|---:|---:|
| `subject_001_squat_good_side` | `b01_smoke_full_001_20261113_01` | 479 | 294 | 185 | 0 |
| `subject_001_squat_bad_side` | `b01_pilot_full_001_bad_20261113_01` | 485 | 374 | 111 | 0 |
| `subject_002_squat_good_side` | `b01_pilot_full_002_good_20261113_01` | 467 | 460 | 7 | 0 |
| `subject_002_squat_bad_side` | `b01_pilot_full_002_bad_20261113_01` | 479 | 386 | 93 | 0 |
| `subject_003_squat_good_side` | `b01_pilot_full_003_good_20261113_01` | 458 | 425 | 33 | 0 |
| `subject_003_squat_bad_side` | `b01_pilot_full_003_bad_20261113_01` | 470 | 425 | 45 | 0 |

Đã kiểm status `COMPLETE`, số dòng, thứ tự `frame_id`/PTS/task timestamp, cấu trúc landmark và hash video trước/sau cho từng lượt; file dẫn xuất bị Git bỏ qua. Cảnh báo MediaPipe nêu trên được quan sát trên console khi chạy, nhưng console log chưa được lưu thành file. Các lượt đầu và sau có Git revision khác nhau vì script được commit giữa hai lần; hash script giống nhau, working tree được manifest ghi `dirty`. Chưa so Lite, chưa gán nhãn độc lập và chưa xác minh model theo đúng người tập ở mọi frame. Không dùng các số này để chọn ngưỡng hoặc kết luận tốt/xấu.
