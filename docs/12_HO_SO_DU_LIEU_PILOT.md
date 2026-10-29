# Hồ sơ dữ liệu và lựa chọn pilot

Ngày khảo sát: 29/10/2026. Đã kiểm tra cấu trúc và sự tồn tại của các file cục bộ; chưa giải mã video, gán nhãn, trích pose hoặc chạy thực nghiệm. Nhóm xác nhận các dataset công khai đã được xin phép sử dụng. Bản ghi nội dung/điều kiện cụ thể của sự cho phép chưa có trong repo.

## Nguồn đề xuất cho pilot và đánh giá

Thư mục cục bộ: `../dataset/A Multi-View Raw Video Dataset of Seven Fitness Ex/Dataset Subject-wise/`, tính từ gốc repo. Đường dẫn này nằm ngoài repo và có thể khác trên máy thành viên khác.

Tựa và cấu trúc tương ứng với [A Multi-View Raw Video Dataset of Seven Fitness Exercises with Good/Bad Form Labels, Mendeley Data V3](https://data.mendeley.com/datasets/kgbb3yn47p/3), DOI `10.17632/kgbb3yn47p.3`, của Duddela Sai Prashanth và cộng sự (2026). Trang V3 công bố giấy phép CC BY 4.0: khi dùng hoặc chia sẻ kết quả cần ghi nguồn, giấy phép và thay đổi. Nhóm xác nhận đã xin phép; README cục bộ không kèm giấy phép hay mã băm nguồn, nên chưa xác nhận tệp local trùng byte với phiên bản V3. Cần lưu hồ sơ nguồn và bằng chứng được phép phù hợp trước khi phân phối lại tài sản.

README cục bộ mô tả squat và hai loại `good/bad` từ góc `front/side/diagonal`, theo subject. Kiểm tra tên file thấy 25 người có squat (`001–024`, `026`), 150 video squat theo tên và 50 file ở thư mục `side`. Ba cách tổ chức dữ liệu có cùng video theo công bố nguồn và hash mẫu cục bộ; chọn **Subject-wise** làm bản chuẩn, không đếm ba lần.

## Sáu video pilot đã chọn

Các đường dẫn, kích thước và SHA-256 của sáu file thuộc `subject_001`, `subject_002`, `subject_003` được ghi trong [danh sách pilot](../experiments/protocols/pilot_multiview_selection.csv). Đây là lựa chọn thử quy trình và không đưa ba người pilot vào test độc lập. Đã kiểm tra file tồn tại và tính hash. Trạng thái mỗi file là `awaiting_visual_review` và `labels_pending`: chữ `side` là nhãn thư mục, chưa xác nhận góc quay và khả năng thấy khớp bằng mắt.

Nhãn `good/bad` là nhãn chất lượng ở mức video, không mô tả quy tắc biên độ C1 hoặc nhịp C2. Không chuyển nhãn này thành ground truth C1/C2. Cần xem video, thống nhất nhãn pha, chu kỳ, C1/C2 và UNKNOWN theo [protocol](04_DU_LIEU_VA_GAN_NHAN.md), hai người gán độc lập và ghi khác biệt. Không tự đặt giá trị ngưỡng chỉ để làm nhãn trùng output.

## Chia người trước khi phát triển

[Split đề xuất](../experiments/protocols/multiview_split_proposed.json) giữ `001–003` cho pilot; `004–017` dự kiến phát triển; `018–024` và `026` dự kiến test. Tổng 3/14/8 người, không trùng nhau. Đây là phân chia theo tên subject, chưa chốt tới khi kiểm tra tính hợp lệ của video và tài liệu nguồn. Mọi góc quay, chất lượng và bản sao của một subject phải cùng nhóm; không tune bằng người test. Không suy diễn có hai phiên độc lập cho mỗi người.

Kiểm tra lại các file và split trên máy có dataset bằng `python research/pose/verify_pilot_inventory.py` tại gốc repo. Nếu dataset nằm ở chỗ khác, truyền `--dataset-root "<đường dẫn Dataset Subject-wise>"`. Công cụ chỉ đọc file, kiểm tra tồn tại/hash và subject; không giải mã video, trích pose hay kiểm tra nhãn.

Sau khi chốt tập và protocol, giữ tập test kín; nếu sửa phương pháp sau khi xem test, ghi đó là phân tích sau test và chuẩn bị tập kiểm chứng mới trước khi kết luận khẳng định. Video public hỗ trợ kiểm thử nhưng bối cảnh phòng tập và camera có thể khác môi trường gia đình; vẫn cần dữ liệu điện thoại và người mới do nhóm kiểm soát nếu khả thi.

## Những bộ khác đang có trên máy

| Bộ cục bộ | Quan sát | Cách dùng và giới hạn |
|---|---|---|
| `../dataset/mm-fit/` | 21 thư mục `w00–w20`, 281 NPY và 21 CSV; CSV chứa 64 set squat và 639 reps theo kiểm tra cấu trúc | Tham khảo chu kỳ/sensor. Bản local không có video, skeleton 19 điểm 2D/18 điểm 3D không đồng chuẩn 33 điểm MediaPipe; chưa xác minh ánh xạ workout sang người. [Nguồn MM-Fit](https://mmfit.github.io/) |
| `../dataset/Squat/` | 1.739 labeled video, 4.970 unlabeled video; 1.517 ID video xuất hiện trong cả hai. Có nhãn khoảng lỗi gối và dữ liệu ảnh squat nông | Nguồn/phiên bản chính thức chưa xác định từ file local. Chưa xác minh người và góc quay; không dùng split có sẵn để khẳng định test người mới, không trộn bản trùng |

Các con số là kiểm kê file/metadata cục bộ, chưa phải số mẫu hợp lệ cho huấn luyện hay đánh giá. Điều kiện cấp phép chi tiết cho bản local của hai bộ trên cần được ghi bổ sung từ hồ sơ quyền sử dụng của nhóm.

## Pose model cục bộ

`../pose_landmarker_full.task` có 9.398.198 byte; SHA-256 `4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad`. File mở được như model bundle gồm pose detector và landmarker. Đây là khảo sát định dạng, chưa chứng minh inference hoặc tương thích Android. Nguồn cụ thể và phiên bản model chưa được đối chiếu bằng mã băm với bản phát hành chính thức; không đưa model vào Git ở A01. Tham khảo [Google Pose Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker).

## Đầu việc kế tiếp

1. Xem sáu video pilot; ghi góc thực tế, đủ khớp, số chu kỳ, tốc độ và trường hợp không quan sát được.
2. Thống nhất mẫu/nhãn độc lập, quy tắc C1/C2 và ranh giới pha; hai người gán thử và người thứ ba xử lý bất đồng.
3. Chốt split theo người trước trích pose; ghi model/hash/cấu hình và timestamp khi trích lại bằng MediaPipe.
4. Chạy B0 trên dev rồi P1 theo task sau, giữ test độc lập; chưa kết luận chất lượng hay tốc độ khi chưa có số đo.
