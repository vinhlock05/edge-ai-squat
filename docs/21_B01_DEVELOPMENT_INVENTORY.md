# B01: kiểm kê ứng viên phát triển, chưa trích pose

`research/pose/inventory_development.py` tạo hồ sơ **kiểm kê byte** cho các clip development được đề xuất. Công cụ không khóa split, không giải mã video, không trích pose và không đánh giá chất lượng. Theo [quy trình dữ liệu](04_DU_LIEU_VA_GAN_NHAN.md), nhóm cần chốt split theo người trước khi trích khớp cho tập phát triển.

AI triển khai, kiểm thử và review kỹ thuật công cụ; Git author theo phân công không chứng minh người được ghi author trực tiếp viết toàn bộ code.

## Ranh giới dữ liệu

- Tool chỉ dùng metadata ID test trong `multiview_split_proposed.json` để kiểm tra nhóm không chồng lấn và từ chối đường dẫn root nêu ID test. Trong phạm vi dataset root hợp lệ và không bị thay đổi đồng thời, tool chỉ xây dựng/duyệt đường dẫn dev; không mở, hash hoặc giải mã video test. Tool từ chối root có suffix video và các thành phần symlink/junction được phát hiện trước khi mở dữ liệu. Không thể bảo đảm root tùy ý không chứa bản sao test được đổi tên hoặc filesystem không bị thay đổi trong một race. Chưa kiểm soát bản sao dev–test ở cấp nội dung. Kiểm hash test sau này cần quy trình riêng đã được phép; hash không phát hiện bản sao đã mã hóa lại hay chứng minh danh tính người.
- Split bắt buộc giữ trạng thái `PROPOSED_NOT_LOCKED`, tập development đúng allowlist đã review, và fingerprint canonical JSON đã ghim trong code. Canonical hóa cho phép khác khoảng trắng/ký tự xuống dòng, nhưng thay đổi giá trị phải dừng để review. Manifest ghi cả SHA-256 file split gốc lẫn fingerprint canonical.
- Kiểm metadata danh sách pilot và so với hash **được manifest pilot khai**, không tự đọc video pilot. Không dùng `good/bad` của nguồn làm nhãn pha, C1/C2 hoặc ground truth. Bản local chưa được chứng minh trùng byte bản V3; nhóm đã báo được phép sử dụng, còn hồ sơ quyền chi tiết và phạm vi phân phối cần giữ riêng.
- Chỉ kiểm byte của hai clip side theo mỗi ID dev, kiểm sha256 hai lần trên cùng file handle và đối chiếu metadata. Symlink, junction/reparse point, hardlink hoặc file không xác định được danh tính bị từ chối; cần filesystem cung cấp file ID và link count tin cậy. Đây là kiểm tra thận trọng, không bảo đảm nguồn dữ liệu đáng tin hoặc nhận diện bản sao re-encode.

## Cách chạy

Từ gốc repo trên Windows, dùng Python 3.10+ có Git trên PATH:

```powershell
python research/pose/inventory_development.py --run-id inventory_moi_01
```

Đường dẫn mặc định là thư mục `Dataset Subject-wise` nằm cạnh repo. Nếu khác, thêm `--dataset-root '<đường dẫn thư mục Dataset Subject-wise>'`. Đặt `--run-id` mới mỗi lượt. Output được tạo tại `data/manifests/dev_inventory_<run-id>/manifest.json`; CLI kiểm tra đường dẫn bị Git bỏ qua trước khi ghi, không ghi đè thư mục đã có. Không commit manifest đã điền, video, pose hay nhãn. Nếu lệnh dừng trước khi ghi file hợp lệ, giữ thư mục dở để điều tra và dùng run ID mới; không xem nó là kết quả hoàn chỉnh.

Manifest hợp lệ sau khi chạy có `inventoryStatus: COMPLETE` và `status: PROPOSED_NOT_LOCKED`. Các trường gồm fingerprint split, hash manifest pilot, mã/hash/size clip dev, nhóm trùng byte, hash code và version Python. `candidateRepresentative` là lựa chọn xác định theo thứ tự tên cho từng nhóm byte trùng; không tự thay đổi split hoặc chứng minh hai ID là cùng một người. Hash video/metadata và source label trong manifest chỉ phục vụ truy vết: để manifest ở nơi nhóm đã thống nhất, không gửi cho người cần gán nhãn mù.

## Kiểm tra và giới hạn

```powershell
python -m unittest discover -s research/pose -p 'test_inventory_development.py' -v
```

Test dùng dữ liệu giả và kiểm ranh giới truy cập, không dùng test video thật. Kết quả kiểm kê chỉ cho biết file/hash theo tên nguồn; không chứng minh số người độc lập, hướng quay, người được chọn trong frame hay chất lượng nhãn. Chưa có tập development được chốt, nhãn người đã kiểm, reference hợp lệ hoặc kết luận B0/P1 từ công cụ này.

Ngày 17/11/2026, bộ test Python trong `research/pose/` chạy 29 ca: 26 đạt, ba ca tạo symlink thật bị bỏ qua vì Windows không cấp đặc quyền. Test mô phỏng symlink/reparse và hardlink thật đã đạt; không coi đó là đã kiểm symlink thật trên máy này. Lượt kiểm kê cục bộ `data/manifests/dev_inventory_20261117_verified03/manifest.json` hoàn tất với 28 file dev đề xuất, 26 hash khác nhau, hai nhóm trùng byte giữa ID nguồn `subject_005` và `subject_006`; không thấy hash nào trùng sáu hash được manifest pilot khai. Không đọc video test, không kiểm trùng nội dung dev–test và không suy hai ID trùng là cùng một người. Manifest vẫn `PROPOSED_NOT_LOCKED`.
