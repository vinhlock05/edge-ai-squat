# Nguồn tham khảo cho dự án

Ngày đối chiếu nguồn trực tuyến: 21/10/2026. Mỗi lần triển khai cần ghi phiên bản SDK, model, runtime và cấu hình thực tế. Số liệu của tài liệu gốc chỉ mô tả điều kiện tác giả công bố, không thay kết quả trên thiết bị nhóm.

## Tài liệu nội bộ

- SE400 `EDGE_AI_4_GIAI_DOAN/00_BAT_DAU_TU_DAY.md`, cập nhật 20/10/2026: phạm vi Edge Computing with AI và bộ trình bày r4.
- SE400 `EDGE_AI_4_GIAI_DOAN/07_DAC_TA_CHUNG_VA_PHAN_CONG.md`: C1/C2, B0/P1, hợp đồng dữ liệu và vai trò ba thành viên.
- SE400 `EDGE_AI_4_GIAI_DOAN/04_GIAI_DOAN_4_DEMO_DANH_GIA.md`: thiết kế thực nghiệm offline và Android.
- Phản hồi thầy Toàn được bàn giao trong chat đồ án SE405: nghiên cứu phương pháp, phân tích khung xương và nhịp, cải tiến cho thời gian thực trên điện thoại. Các lựa chọn chi tiết trong tài liệu này là kế hoạch nhóm, không phải nguyên văn yêu cầu chấm.

## Nguồn kỹ thuật

1. Google AI Edge. [Pose landmark detection guide](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker). Dùng để tìm hiểu detector, landmarker, các bundle Lite/Full/Heavy và đầu ra.
2. Google AI Edge. [Pose landmark detection guide for Android](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker/android). Dùng cho running mode, timestamp, callback và thiết lập task. Khi triển khai đối chiếu sample hiện hành, không dùng `latest.release` cho bản thực nghiệm đã khóa.
3. Bazarevsky và cộng sự. [BlazePose On device Real time Body Pose tracking](https://arxiv.org/abs/2006.10204), 2020. Nguồn nghiên cứu nền để giải thích kiến trúc và giới hạn; không mặc định mọi chi tiết bài gốc trùng bundle hiện hành.
4. Android Developers. [Image analysis with CameraX](https://developer.android.com/media/camera/camerax/analyze). Nguồn cho backpressure, ảnh đang phân tích và giải phóng ImageProxy.
5. Android Developers. [ImageAnalysis API](https://developer.android.com/reference/androidx/camera/core/ImageAnalysis). Đối chiếu quy tắc KEEP_ONLY_LATEST và BLOCK_PRODUCER.
6. Android Developers. [Thermal API](https://developer.android.com/games/optimize/adpf/thermal). Nguồn cho trạng thái nhiệt và khả năng hỗ trợ của thiết bị.
7. Android Developers. [BatteryManager API](https://developer.android.com/reference/android/os/BatteryManager). Nguồn cho charge counter, energy counter, đơn vị và trường hợp thiết bị không hỗ trợ.

## Quy tắc trích dẫn

Mỗi bảng hoặc số liệu trong báo cáo ghi rõ nguồn công bố hoặc mã lượt thực nghiệm của nhóm. Mỗi phát biểu về hạn chế nhìn nghiêng được phân biệt thành giả thuyết cần kiểm tra, quan sát pilot hoặc kết quả test. Không dùng visibility như xác suất tọa độ khớp chính xác và không dùng độ rung để thay sai số vị trí.

Dataset công khai như MM Fit, RepCount và Fit3D chỉ là nguồn khảo sát bổ sung. Nhóm chưa tải hoặc xác minh giấy phép từng tài sản trong dự án này; trước khi dùng phải ghi nguồn, quyền sử dụng, cấu trúc skeleton và loại nhãn. Không coi nhãn tên bài hoặc số chu kỳ là nhãn đánh giá C1/C2.
