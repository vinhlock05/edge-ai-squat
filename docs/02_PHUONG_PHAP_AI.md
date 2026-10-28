# Phương pháp AI và phân tích động tác

Ngày lập: 21/10/2026. Trạng thái: thiết kế dự kiến; chưa triển khai, tải mô hình, có số đo hoặc được giảng viên duyệt mọi chi tiết.

## 1. Bài toán và mô hình nền

Phạm vi đầu tiên: một người squat, camera nhìn nghiêng, khóa bên quan sát trong mỗi đoạn liên tục. C1 đánh giá biên độ so với mẫu/mục tiêu; C2 đánh giá thời gian xuống/lên. Đếm chu kỳ hỗ trợ hai tiêu chí. Kết quả gồm `MATCH`, `DEVIATION`, `UNKNOWN`; không đủ bằng chứng phải trả `UNKNOWN`.

Pose Landmarker dùng mô hình phát hiện người rồi mô hình định vị khớp; đầu ra gồm tọa độ ảnh và tọa độ thế giới. Nhóm cần giải thích detector tạo vùng quan sát thế nào, landmarker ước lượng khớp ra sao và tracking hỗ trợ chuỗi video như thế nào. Đọc [tổng quan mô hình](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker) và [BlazePose](https://arxiv.org/abs/2006.10204), đối chiếu với bundle thực sự sử dụng.

Cấu hình xuất phát là Full/CPU; so Lite sau. Ghi phiên bản thư viện và hash model. Khảo sát che khuất, góc quay lệch, thiếu sáng, ra khỏi ảnh và mất tracking. Visibility/presence không phải sai số tọa độ. B0/P1 xử lý sau pose model, chưa cải tiến trọng số MediaPipe; chưa kết luận cấu hình tốt nhất.

## 2. Đặc trưng và mẫu

Lấy vai, hông, gối, cổ chân cùng bên. Đổi `x,y` chuẩn hóa thành pixel của ảnh phân tích đã xử lý xoay trước khi tính hình học; tính góc trực tiếp trên hai trục chuẩn hóa của ảnh không vuông có thể sai tỷ lệ. Overlay dùng phép biến đổi hiển thị riêng.

- `θK`: góc hông–gối–cổ chân, đơn vị độ; kiểm tra vector có độ dài hợp lệ.
- `h = (y_ankle − y_hip)/L_ref`: chiều cao hông tương đối. `L_ref` là tổng độ dài hông–gối và gối–cổ chân chiếu 2D, ước lượng từ đoạn đứng hợp lệ, giữ cố định trong đoạn.

Đây là đặc trưng chiếu 2D, phụ thuộc điều kiện quay. Đổi bên/vị trí máy yêu cầu hiệu chỉnh lại. `TemplateVersion` chứa điều kiện quay, nguồn, nhãn pha, vùng θK/h theo thời gian pha, khoảng biên độ và thời lượng mục tiêu. Mẫu phải được kiểm tra độc lập; chưa có mẫu/nhãn thì chưa mở đánh giá. Nhãn tham chiếu không được sinh bằng chính ngưỡng đang kiểm chứng.

## 3. B0: phương pháp nền đủ chức năng

B0 kiểm tra khớp tối thiểu, lọc θK bằng EMA hệ số cố định, dùng hysteresis và máy trạng thái `STANDING → DESCENDING → BOTTOM → ASCENDING → STANDING`. Thời gian pha dùng timestamp nguồn. Cuối chu kỳ, so biên độ θK/h và thời gian với cùng mục tiêu C1/C2.

B0 phải xử lý mất dấu, chu kỳ dở và dữ liệu không đủ. Squat nông vẫn có thể hoàn thành chu kỳ nhưng C1 lệch mục tiêu. Hysteresis dùng ngưỡng vào/ra khác nhau để hạn chế chuyển trạng thái qua lại. Chọn ngưỡng trên dữ liệu phát triển, khóa trước test.

## 4. P1: cải tiến đề xuất

P1 giữ cùng pose input, mẫu và tiêu chí, bổ sung:

1. **Lọc theo thời gian thật:** `α = 1 − exp(−Δt/τ)`; `s_t = αx_t + (1−α)s_prev`. `Δt` và `τ` cùng đơn vị. Timestamp lỗi/không tăng bị loại; khoảng đứt dài làm reset lọc.
2. **Cửa sổ chất lượng W mili giây:** theo dõi thời gian có khớp hợp lệ, giới hạn khoảng đóng góp của mỗi quan sát; không cho một frame đại diện cả khoảng mất ảnh dài. Giới hạn cả thời gian và bộ nhớ; không thay W bằng số frame cố định.
3. **Dwell time:** điều kiện đổi pha phải đủ ổn định trong khoảng xác nhận. Giữ mốc ứng viên chuyển pha và mốc quyết định riêng; dùng mốc chuyển động ước lượng tính nhịp, báo thời gian chờ là độ trễ quyết định.
4. **Nhất quán θK/h:** pha xuống cần diễn biến gập gối và hạ hông phù hợp; dùng dung sai khi gần cực trị. Mâu thuẫn kéo dài làm giảm khả năng đánh giá hoặc trả UNKNOWN. Ngưỡng phải kiểm chứng, không tự suy ra nhiều đặc trưng luôn tốt hơn.
5. **Vùng mẫu theo pha:** tại thời gian đã trôi qua của pha, so đặc trưng hiện tại với vùng tham chiếu tương ứng. Chỉ dùng hiện tại/quá khứ; ngoài miền mẫu trả UNKNOWN cho phép so đó. Không dùng DTW toàn chu kỳ hoặc frame tương lai cho phản hồi trực tuyến.

## 5. Khi nào được phản hồi?

Chưa kết luận thiếu biên độ khi người tập vẫn xuống. P1 có thể kết luận C1 sau khi xác nhận chuyển lên và cực trị; B0 đánh giá cuối chu kỳ. C2 quá nhanh chỉ biết khi pha kết thúc; quá thời lượng có thể báo lúc vượt giới hạn. Chuẩn hóa toàn chu kỳ để xem lại phải ghi là phân tích sau chu kỳ, giữ thời gian thật cho C2.

## 6. Kiểm chứng và tham số còn mở

So B0/P1 trên cùng chuỗi pose/timestamp/mẫu; tổng hợp về cùng chu kỳ, phản hồi sớm đánh giá riêng. Đo lỗi pha, sai số đếm, phản hồi sai, coverage và độ trễ. Thử bỏ từng thành phần P1 để xác định tác dụng; P1 có thể chậm hơn hoặc UNKNOWN nhiều hơn.

Cần hiệu chỉnh: ngưỡng chất lượng, W, τ, dwell, hysteresis, dung sai nhất quán, khoảng gián đoạn và vùng mẫu. Tự train là mở rộng khi có nhiệm vụ, nhãn và đường triển khai phù hợp.
