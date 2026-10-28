# Kế hoạch thực nghiệm và chỉ số

**Trạng thái: kế hoạch, chưa có kết quả.** Kiểm tra P1 so với B0 trên người mới và khả năng chạy Android; chưa mặc định P1 tốt hơn. Xem [quy trình dữ liệu](04_DU_LIEU_VA_GAN_NHAN.md).

## 1. Tách ba câu hỏi thực nghiệm

| Nhánh | Giữ cố định | Điều cần trả lời |
|---|---|---|
| Chất lượng pose | Cùng ảnh/video và nhãn tham chiếu | Lite/Full cung cấp khớp đủ dùng và ổn định tới đâu? |
| Phân tích B0/P1 | Cùng chuỗi pose, timestamp, mẫu và mục tiêu | Cải tiến downstream mang lại lợi ích/đánh đổi gì? |
| Toàn hệ thống Android | Kịch bản và điều kiện lượt chạy | Chất lượng, độ trễ, bộ nhớ, nhiệt và pin trên thiết bị thực tế ra sao? |

Trích pose một lần để so B0/P1; hiệu chỉnh cả hai trên dev rồi khóa trước test. Variant/delegate/tần suất thay đầu vào: báo cấu hình toàn hệ thống riêng, không ghép chất lượng Full với tốc độ Lite.

## 2. Chất lượng khung xương

**Coverage đủ khớp:** thời gian đủ vai–hông–gối–cổ chân bên đã chọn / thời gian nhiệm vụ theo nhãn. Ghi ngưỡng presence/visibility chọn trên dev. Báo thêm tỷ lệ toàn video; loại nghỉ/ngoài nhiệm vụ khỏi mẫu số chính có lý do. Confidence không phải xác suất tọa độ đúng.

**Biến thiên khi đứng yên:** chọn đoạn có nhãn đứng yên; đo dịch chuyển khớp giữa ảnh hoặc RMS quanh trung bình, chuẩn hóa kích thước cơ thể. Giữ cùng đoạn/tốc độ lấy mẫu. Chuyển động thật vẫn ảnh hưởng: đây là độ ổn định biểu kiến, không phải độ chính xác.

**Nhãn tọa độ thủ công:** dự kiến 60–100 ảnh từ 3 người test, gồm nhiều pha/điều kiện; chọn ảnh trước khi xem sai số. Hai người gán khớp gần camera độc lập, người thứ ba phân xử. Khóa ngữ nghĩa landmark MediaPipe, hệ pixel, kích thước/rotation và bên cơ thể. Khớp không xác định được đánh dấu mơ hồ; báo tỷ lệ, không phỏng đoán tọa độ.

Dùng NME = khoảng cách pixel dự đoán–nhãn trung bình / kích thước tham chiếu. Chọn kích thước là tổng đùi+cẳng chân chiếu 2D gán tay, chỉ tính khi mốc hợp lệ. PCK = tỷ lệ khớp có sai số < τ × kích thước này; khóa τ trên dev. Báo theo khớp/người/che khuất và bất đồng người gán. Đây là sai số 2D, không suy ra millimet hay độ chính xác 3D.

## 3. Chất lượng phân tích chuyển động

| Nhiệm vụ | Chỉ số và đơn vị |
|---|---|
| Pha | Macro F1, F1 từng pha, ma trận nhầm lẫn; sai lệch ranh giới theo ms |
| Đếm | MAE số chu kỳ/video, đếm thừa, đếm thiếu; chu kỳ dở kiểm riêng |
| C1/C2 | Precision/recall/F1 theo tiêu chí và lớp, cùng scope pha/chu kỳ |
| Phản hồi | Sự kiện đúng, bỏ sót, phản hồi sai/phút và lặp; ghép một–một trong dung sai khóa trên dev |
| Từ chối | Tỷ lệ thời gian UNKNOWN và coverage; tách mất dấu với dữ liệu đủ nhưng phương pháp chưa quyết định |

Báo chất lượng phần có quyết định cùng số UNKNOWN trên dữ liệu có thể đánh giá. Không kết luận tốt hơn chỉ vì từ chối nhiều. So C1 cuối chu kỳ trên cùng chu kỳ; phản hồi sớm P1 là nhiệm vụ riêng. Tổng hợp từng người; các ảnh liên tiếp không là quan sát độc lập.

## 4. Độ trễ và đồng hồ

Log giữ `frameId`, `sessionId`, `segmentId`, timestamp nguồn, mốc nhận ảnh, bắt đầu/kết thúc task pose, quyết định và giao diện. Thời gian task từ gọi đến callback là wall time của task, có thể gồm xử lý nội bộ và chờ; chỉ gọi “thời gian suy luận lõi” khi đã có instrumentation tương ứng.

Đo nhận ảnh → quyết định và nhận ảnh → cập nhật UI; báo p50/p95 và số mẫu. Đây chưa phải sensor phơi sáng → màn hình nếu chưa đo được đầu/cuối vật lý. Mốc gọi âm thanh cũng chưa là thời điểm người tập nghe. FPS gồm tốc độ ảnh nhận, ảnh phân tích và kết quả trả về; ghi ảnh bị bỏ và backlog tối đa.

Đo thêm độ trễ quyết định từ nhãn “đủ bằng chứng” tới kết luận để phản ánh thời gian chờ xác nhận pha. Nhãn video phải được đồng bộ với log. Timestamp ảnh nguồn dùng cho nhịp/Δt; app monotonic dùng cho thời gian xử lý. Không trừ hai hệ đồng hồ trực tiếp khi chưa kiểm chứng ánh xạ. Nếu chưa đồng bộ được, báo giới hạn và chỉ công bố phép đo có mốc hợp lệ.

## 5. Kịch bản thiết bị, tài nguyên và pin

Mục tiêu hai điện thoại; một máy vẫn làm được nhưng phải ghi giới hạn. Mỗi cấu hình ba lượt, luân phiên thứ tự, có làm nóng/nghỉ hồi nhiệt. Cố định độ sáng; ghi ứng dụng nền, Android, model/delegate và chế độ nguồn.

Phiên đo kéo dài khoảng 10 phút gồm đặt máy, các hiệp ngắn, nghỉ, mất dấu/phục hồi; không yêu cầu squat liên tục 10 phút. Lưu PSS/RSS hoặc phép đo bộ nhớ đã chọn, giá trị đầu/cuối/đỉnh, thermal status và cảm biến nhiệt thực sự truy cập được. Nhiệt pin không được gọi là nhiệt CPU; mức sử dụng CPU/GPU không thay thế phép đo năng lượng.

Giữ pin trong kế hoạch: ưu tiên charge counter hoặc energy counter nếu thiết bị hỗ trợ, ghi đơn vị, điện áp khi cần quy đổi và độ phân giải. Có thể bổ sung công cụ đo ngoài. Phần trăm pin chỉ là quan sát thô trong cùng điều kiện; phiên ngắn không cho kết luận tiêu thụ ổn định. Nếu thiết bị không cung cấp phép đo đủ nhạy, báo “chưa định lượng được”, kèm dữ liệu thô và lý do.

## 6. Ma trận so sánh và cách kết luận

Chạy B0, P1 và các bản P1 lần lượt bỏ quality window, EMA theo Δt, xác nhận pha/nhất quán hai đặc trưng hoặc vùng mẫu theo pha. Mọi thay đổi có ID cấu hình; thử trên dev để phát hiện lỗi rồi test cấu hình đã khóa. Lite/Full và chính sách thích ứng, nếu làm, có bảng toàn hệ thống riêng.

Trước test, ghi mục tiêu ưu tiên, dung sai ghép sự kiện và cách xử lý lớp không có mẫu/dự đoán. Bảng kết quả giữ ô “chưa đo” đến khi có log. Kết luận dựa đồng thời trên lỗi, coverage và độ trễ; báo trường hợp P1 kém hơn, quy mô mẫu và giới hạn thiết bị. Đầu ra bàn giao gồm cấu hình, manifest split, nhãn phiên bản, run log, kết quả từng người/lượt và cách tái lập.
