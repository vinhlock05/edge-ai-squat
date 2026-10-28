# Đề cương dự án Android phân tích squat bằng Edge AI

## Thông tin dự án

**Tên đề xuất:** Nghiên cứu và cải tiến phương pháp phân tích động tác squat từ khung xương người triển khai thời gian thực trên Android.

**Môn triển khai:** SE405 Chuyên đề Mobile và Pervasive Computing. Hướng nghiên cứu liên quan là Edge Computing with AI trong seminar SE400. Ngày lập tài liệu 21/10/2026, phiên bản 1.0.

Nhóm phát triển ứng dụng hỗ trợ người tập tại nhà theo dõi biên độ và nhịp squat theo mẫu hoặc mục tiêu đã xác định. Điện thoại thu hình, suy luận pose, phân tích chuyển động và phát phản hồi tại máy. Phạm vi đầu tiên là một người, một bài squat và góc quay nhìn nghiêng có hướng dẫn.

| Thành viên | MSSV | Trách nhiệm chính |
|---|---|---|
| Tôn Vĩnh Lộc | 23520867 | Kiến trúc, camera, tích hợp và hiệu năng |
| Đào Lê Bảo Ngọc | 23521019 | Nghiên cứu pose và phương pháp B0/P1 |
| Dương Khánh Ngọc | 23521020 | Giao diện, âm thanh, lưu trữ và dữ liệu |

Nhóm tập trung vào chất lượng phân tích chuyển động và khả năng vận hành trên điện thoại. Tài liệu xác định nội dung sẽ triển khai và cách kiểm chứng; các giá trị hiệu năng và chất lượng được điền sau khi có phép đo. Vai trò được kế thừa từ SE400, còn lịch triển khai và quy mô dữ liệu dưới đây là phương án lập kế hoạch của nhóm.

## Mục tiêu và phạm vi sản phẩm

Người dùng chọn mục tiêu, đặt điện thoại theo hướng dẫn, tập với phản hồi âm thanh và xem kết quả. Luồng tập luyện hoạt động offline. Ứng dụng không cần backend trong bản đầu và không lưu video mặc định; video nghiên cứu được quản lý riêng với sự đồng ý của người tham gia.

**Mục tiêu sản phẩm** là giúp người tập bớt nhìn màn hình, tự đếm và ghi chép. Phản hồi mô tả sự phù hợp với mẫu hoặc mục tiêu đã xác định trong điều kiện quay được kiểm thử. Các mục tiêu biên độ và thời gian chưa được diễn giải thành kết luận sức khỏe hoặc chuẩn kỹ thuật chung.

| Mã | Nội dung triển khai | Đầu ra cho người dùng |
|---|---|---|
| F01 | Thiết lập số lần, số hiệp, nghỉ và nhịp mục tiêu | Cấu hình phiên tập có thể xem lại |
| F02 | Hướng dẫn đặt máy và kiểm tra các khớp cần dùng | Sẵn sàng hoặc yêu cầu chỉnh lại |
| F03 | Theo dõi pha và chu kỳ squat | Pha hiện tại, số lần hoàn thành, thời gian |
| F04 | Đánh giá biên độ C1 và nhịp C2 | Phù hợp, lệch mục tiêu hoặc thiếu dữ liệu |
| F05 | Phát phản hồi hình ảnh và âm thanh offline | Thông báo có ưu tiên và thời hạn |
| F06 | Xử lý nghỉ tạm dừng mất dấu và phục hồi | Trạng thái rõ ràng không đếm nối chu kỳ dở |
| F07 | Lưu kết quả và lịch sử | Kết quả gắn đúng phiên bản mẫu và cấu hình |

Mở rộng thêm bài tập, nhận dạng giọng nói, backend, cảm biến ngoài, mô hình tự huấn luyện và thích ứng tần suất được xét sau khi phần bắt buộc có kết quả. Đầu ra đầu tiên không phụ thuộc các nhánh này.

## Hai tiêu chí đánh giá chuyển động

**C1 Biên độ theo mẫu.** Nhóm dùng góc gối và một đặc trưng dịch chuyển hông tương đối để mô tả mức di chuyển trong chu kỳ. Kết quả được đối chiếu với khoảng tham chiếu của mẫu cùng điều kiện quan sát. Giá trị khoảng tham chiếu được xây và kiểm tra trên dữ liệu phát triển, lưu với TemplateVersion.

**C2 Nhịp theo mục tiêu.** Nhóm đo thời gian pha xuống và pha lên bằng timestamp nguồn. Thời gian được đối chiếu với mục tiêu đã lựa chọn. Có thể kết luận đã vượt giới hạn thời gian tại thời điểm vượt; kết luận quá nhanh cần chờ pha kết thúc. C2 phải giữ thời gian thật, kể cả khi dùng chu kỳ đã chuẩn hóa để xem lại.

Pha chuyển động gồm đứng, xuống, đáy và lên. Mỗi đánh giá trả MATCH, DEVIATION hoặc UNKNOWN kèm lý do. UNKNOWN dùng khi các khớp bắt buộc hoặc điều kiện quan sát không đủ; ứng dụng nhắc chỉnh máy thay vì phát kết luận động tác.

Mẫu tham chiếu gồm nhiều chu kỳ đã được kiểm tra khả năng quan sát, nhãn pha và điều kiện quay. Mẫu cá nhân chỉ trở thành mục tiêu phù hợp sau quy trình xác nhận đã định nghĩa; việc người dùng tự quay không làm động tác đó mặc nhiên trở thành chuẩn.

Phản hồi gắn với thời điểm đủ bằng chứng. Với C1, bản đề xuất có thể kết luận ở lúc xác nhận chuyển lên sau cực trị; bản cơ sở kết luận cuối chu kỳ. Kết quả chính được so trên cùng chu kỳ, còn lợi ích phản hồi sớm được đánh giá bằng phép đo riêng.

## Nghiên cứu mô hình AI nền

Nhóm dùng MediaPipe Pose Landmarker và phải giải thích được vai trò detector, landmarker, tracking, đầu ra tọa độ ảnh và world landmarks. Nguồn nghiên cứu gồm tài liệu chính thức Google AI Edge và bài BlazePose. Chi tiết bài nghiên cứu gốc được đối chiếu với bundle thực tế, không coi hai phiên bản hoàn toàn giống nhau.

Nội dung nghiên cứu bao gồm đường dữ liệu từ ảnh đến các khớp, ảnh hưởng của tiền xử lý và tỷ lệ ảnh, ý nghĩa visibility và presence, cùng các tình huống nhìn nghiêng có khớp bị che hoặc hai bên chồng nhau. Đây là các yếu tố cần thử nghiệm chứ chưa phải kết quả của nhóm.

Nhóm bắt đầu bằng Full trên CPU để có cấu hình tái lập và so với Lite cùng điều kiện. Bảng so sánh ghi SDK, model hash, delegate, số pose, độ phân giải camera, chế độ chạy và phần cứng. Độ phân giải camera và kích thước tensor của model được phân biệt. Thay model có thể thay cả chất lượng đầu vào cho phần phân tích.

**Đầu ra nghiên cứu bắt buộc** gồm sơ đồ giải thích mô hình nền, hồ sơ phiên bản, tập tình huống thất bại và bảng chất lượng khớp so với thời gian xử lý. Việc dùng mô hình có sẵn được ghi rõ; đóng góp tự xây của nhóm nằm ở phân tích chuỗi chuyển động và cách triển khai.

Một mô hình nhỏ trên keypoints chỉ được mở khi có nhiệm vụ cụ thể, nhãn độc lập, đủ dữ liệu phát triển, bộ test chưa dùng và đường đưa lên Android đã kiểm chứng. Nếu làm, mô hình được so với cả B0 và P1; kết quả train không tự chứng minh tốt hơn.

## Phương pháp cơ sở và cải tiến đề xuất

**B0** kiểm tra dữ liệu khớp tối thiểu, lọc EMA góc gối, nhận biết pha bằng máy trạng thái có hysteresis và xử lý gián đoạn cơ bản. Sau chu kỳ hoàn thành, B0 so góc gối, đặc trưng hông và thời gian pha với cùng khoảng mục tiêu C1 C2. Hysteresis dùng các ngưỡng vào ra khác nhau để hạn chế đổi trạng thái quanh ranh giới.

**P1** giữ cùng model pose và mục tiêu, bổ sung bằng chứng theo thời gian và đối chiếu diễn biến cùng pha. Nhóm đặt ba giả thuyết: ổn định thời gian giúp giảm chuyển pha giả; kết hợp hai đặc trưng giúp giảm nhận nhầm; đối chiếu theo pha hỗ trợ phản hồi khi đủ bằng chứng với độ trễ đo được.

| Thành phần | B0 | P1 đề xuất |
|---|---|---|
| Lọc nhiễu | EMA hệ số cố định được hiệu chỉnh | EMA theo khoảng thời gian thực giữa các ảnh |
| Dữ liệu hợp lệ | Kiểm tra khớp và khoảng mất dấu cơ bản | Thêm cửa sổ chất lượng theo thời gian |
| Xác nhận pha | Máy trạng thái và hysteresis | Thêm khoảng duy trì và nhất quán góc gối với hông |
| So mẫu | Đại lượng tổng hợp cuối chu kỳ | Thêm vùng tham chiếu tương ứng thời gian trong pha |
| Đánh giá | Cùng C1 C2 và mẫu | Cùng C1 C2 có thể phát theo pha khi đủ bằng chứng |

B0 phải được hiệu chỉnh nghiêm túc; không loại bỏ các yêu cầu đúng đắn cơ bản để P1 dễ thắng. Các cấu hình đều chọn trên dữ liệu phát triển và khóa trước test.

## Đặc tả kỹ thuật cho P1

Góc gối được tính từ hông, gối và cổ chân cùng bên. Tọa độ ảnh chuẩn hóa được đổi về pixel theo chiều rộng và cao ảnh trước tính hình học. Đặc trưng hông h dùng chênh lệch chiều cao cổ chân và hông chia cho độ dài chân chiếu tham chiếu cố định của đoạn. Hai đặc trưng này mô tả phép chiếu 2D ở góc đã chọn.

**Lọc phụ thuộc thời gian.** Đặt alpha bằng 1 trừ exp của âm delta t chia tau; giá trị lọc mới bằng alpha nhân giá trị hiện tại cộng 1 trừ alpha nhân giá trị lọc trước. Delta t và tau cùng đơn vị. Khoảng mất dấu dài mở đoạn mới, không dùng phép lọc nối hai đoạn. Tau được hiệu chỉnh trên dữ liệu phát triển.

**Cửa sổ chất lượng.** Trong một khoảng thời gian W, tính phần thời gian có đủ khớp bắt buộc và theo dõi khoảng mất dữ liệu liên tục. Khi không đáp ứng điều kiện, trả UNKNOWN. W, ngưỡng visibility presence, tỷ lệ hợp lệ và giới hạn khoảng trống được chọn bằng pilot và tập phát triển.

**Xác nhận chuyển pha.** Điều kiện góc và xu hướng hông phải nhất quán trong thời gian duy trì quy định. Lưu riêng mốc ứng viên chuyển pha và mốc xác nhận; thời gian chờ xác nhận được báo là độ trễ quyết định. Thuật toán chỉ dùng dữ liệu hiện tại và quá khứ.

**So đường mẫu.** Mỗi pha lưu vùng thấp cao của đặc trưng theo thời gian đã trôi qua. Vùng được xây bằng các chu kỳ phát triển phù hợp mục tiêu, có khoảng hỗ trợ và phiên bản. Sai lệch đường mẫu chỉ là bằng chứng hỗ trợ; không kết luận thiếu biên độ khi người tập vẫn đang xuống. Không dùng căn chỉnh toàn chu kỳ cần ảnh tương lai để gọi là phản hồi trực tuyến.

Thực nghiệm thử bỏ cửa sổ chất lượng, thay EMA theo thời gian bằng EMA cố định, bỏ điều kiện nhất quán và bỏ đối chiếu theo pha. Mỗi lượt giữ các yếu tố còn lại cố định; báo cả chất lượng, coverage và độ trễ.

## Kiến trúc Android và vận hành

Luồng xử lý gồm CameraX, PoseEngine, FeatureExtractor, MotionAnalyzer, CriteriaEvaluator, FeedbackController và SessionRepository. Giao diện Compose nhận trạng thái phiên; Room lưu phiên, chu kỳ, đánh giá, phản hồi và phiên bản mẫu. Coroutines Flow tổ chức xử lý bất đồng bộ; logic chuyển động được cập nhật tuần tự.

Camera ưu tiên ảnh mới nhất và giới hạn một tác vụ pose đang chạy theo thiết kế. Bước đặt máy và phục hồi vẫn chạy pose ở chế độ quan sát; chỉ ACTIVE mới cập nhật pha, đếm và đánh giá C1 C2. Quyền sở hữu bộ đệm và thời điểm giải phóng phải tuân theo API thực tế. Tác vụ cần bản sao ảnh phải hoàn thành sao chép trước khi đóng ảnh nguồn; tránh vừa sử dụng vừa giải phóng. Không thêm hàng đợi coroutine không giới hạn phía sau CameraX.

Mỗi kết quả mang sessionId, segmentId, engineGeneration, frameId và timestamp. Khi pause, mất dấu dài, đổi cấu hình hoặc tạo phiên mới, đóng đoạn hiện tại; callback cũ bị loại. Khi phục hồi, chờ dữ liệu ổn định và tư thế bắt đầu trước khi mở chu kỳ mới.

Thời gian ảnh nguồn dùng cho delta t và pha; thời gian monotonic của app dùng cho tiếp nhận, callback, quyết định và phát. Không trừ hai hệ thời gian khi chưa xác minh ánh xạ. Log giữ định danh ảnh bằng chứng và thời điểm đủ điều kiện quyết định.

Âm thanh dùng tệp đóng gói, hàng đợi có giới hạn, ưu tiên và thời hạn. Phản hồi hết hạn hoặc thuộc đoạn cũ bị hủy. Bản ghi lưu cả yêu cầu phát và trạng thái thực tế, phân biệt gọi API với âm thanh thật sự được nghe.

## Kế hoạch dữ liệu và gán nhãn

Pilot dự kiến ba người để kiểm tra cách đặt máy, khả năng gán nhãn, chi phí thao tác và tương thích thiết bị. Người pilot không được dùng cho test độc lập nếu dữ liệu của họ đã ảnh hưởng tới lựa chọn phương pháp.

Mục tiêu bộ chính đề xuất là tám người, mỗi người hai phiên và mỗi phiên bốn clip, tổng 64 clip. Mỗi clip khoảng bốn đến sáu chu kỳ tùy khả năng thoải mái của người tham gia. Đây là quy mô lập kế hoạch, không phải ngưỡng đảm bảo đủ thống kê. Dự kiến năm người phát triển và ba người test, tách trước khi trích đặc trưng hoặc tạo cửa sổ.

Clip bao gồm các biến thể biên độ và nhịp trong khả năng thoải mái, dừng giữa chừng và tình huống thiếu quan sát. Không yêu cầu người tham gia cố thực hiện tư thế có hại. Ghi mã người, phiên, điều kiện camera, kịch bản, mục tiêu và trạng thái đồng ý; thông tin định danh cá nhân được giữ ngoài kho mã nguồn.

Nhãn gồm ranh giới pha, chu kỳ hoàn thành hoặc gián đoạn, C1 C2 theo mục tiêu, UNKNOWN và thời điểm sớm nhất đủ bằng chứng. Hai người gán nhãn độc lập toàn bộ test và một phần phát triển; người thứ ba xử lý bất đồng, giữ lại bản gốc và bản phân xử. Không dùng output của B0 P1 tạo ground truth.

Một tập ảnh nhỏ khoảng 60 đến 100 frame được chọn theo quy tắc trước từ các người test để gán tọa độ khớp bằng tay, phục vụ sai số 2D. Chỉ số dùng tỷ lệ theo kích thước cơ thể; không diễn giải thành sai số mm hoặc chính xác 3D. Nếu phải giảm còn sáu người, ghi rõ đánh giá thăm dò và giữ nguyên nguyên tắc tách người.

## Chỉ số chất lượng và thực nghiệm

Thực nghiệm offline trích xuất pose một lần rồi cho B0 P1 chạy trên cùng dữ liệu, timestamp, độ tin cậy và mẫu. So kết quả C1 C2 trên cùng đơn vị chu kỳ; phản hồi pha và lợi ích ra quyết định sớm được báo riêng. Các lượt dùng Lite hoặc Full là so sánh model đầu vào hoặc toàn hệ thống, không gộp với phép so downstream đã kiểm soát.

| Nhóm đánh giá | Chỉ số chính | Điều kiện diễn giải |
|---|---|---|
| Khớp đủ dùng | Tỷ lệ thời gian đủ các khớp bắt buộc khoảng mất dấu | Không thay cho độ chính xác tọa độ |
| Khớp ổn định | Độ rung chuẩn hóa trên đoạn đứng yên | Không đo trên chuyển động thật để gọi là nhiễu |
| Sai số khớp 2D | NME và PCK so nhãn tay | Cùng schema khớp tỷ lệ ảnh và quy tắc khớp bị che |
| Pha và tiêu chí | Precision recall F1 theo lớp ma trận nhầm lẫn | Báo đơn vị pha chu kỳ và cách xử lý UNKNOWN |
| Đếm chu kỳ | MAE từng video đếm thừa và thiếu | Không chỉ cộng tổng dễ triệt tiêu lỗi |
| Phản hồi | Báo đúng bỏ sót báo sai và lặp | Ghép sự kiện một đối một với dung sai đã khóa |
| Khả năng đánh giá | Coverage và tỷ lệ từ chối theo lý do | Đọc cùng chất lượng trên phần được đánh giá |

NME là sai lệch vị trí khớp chuẩn hóa theo kích thước cơ thể; PCK là tỷ lệ khớp nằm trong ngưỡng sai lệch đã xác định. Ngưỡng được chọn trước test. Nhãn tay chỉ được coi là tham chiếu theo quy trình và có báo bất đồng người gán nhãn.

Nhóm báo kết quả theo người và video, không coi hàng nghìn frame của cùng clip là hàng nghìn người độc lập. Chỉ kết luận P1 có lợi khi đạt mục tiêu đã chọn và công khai đánh đổi về độ trễ, coverage hoặc sai số.

## Hiệu năng tài nguyên và pin

Đo trên ít nhất một điện thoại thật; mục tiêu là hai thiết bị khác cấu hình nếu nhóm có thể bố trí. Ghi model máy, Android, phiên bản app, bundle pose và toàn bộ cấu hình. Khi chỉ có một máy, giới hạn kết luận theo máy đó.

Mốc đo gồm tiếp nhận ảnh, gửi pose, callback pose, kết thúc phân tích, phát quyết định và cập nhật UI. Báo median và p95 cho các bước cùng số ảnh được xử lý và bị bỏ. Thời gian từ gửi task tới callback là thời gian quan sát của task, chưa gọi là thời gian kernel thuần. Độ trễ từ lúc đủ bằng chứng theo nhãn đến quyết định cần log và video được đồng bộ.

Phép đo nhận ảnh tới quyết định được gọi đúng tên; chỉ dùng tên từ camera chụp tới phản hồi khi đã xác minh timestamp nguồn và mốc hiển thị. Độ trễ âm thanh thật cần thu bên ngoài hoặc cơ chế đo riêng, không lấy thời điểm gọi API làm thời điểm người dùng nghe.

Phiên thử tài nguyên dự kiến khoảng mười phút, có tập và nghỉ theo kịch bản, làm nóng và chạy lặp ba lượt cho mỗi cấu hình khi khả thi. Đổi thứ tự B0 P1, giữ độ sáng, ứng dụng nền, môi trường, mức pin và điều kiện phục hồi tương đương. Theo dõi bộ nhớ, crash, camera dừng và trạng thái nhiệt được API hỗ trợ.

Pin vẫn nằm trong kế hoạch. Ưu tiên charge counter hoặc energy counter khi thiết bị hỗ trợ; ghi đơn vị và thời lượng. Nếu chỉ có phần trăm pin, báo phép đo thô và giới hạn phân giải, không kết luận tiết kiệm từ chênh lệch nhỏ một lượt. Thiết bị không hỗ trợ được ghi rõ cùng lý do và dữ liệu thay thế.

## Kế hoạch nhóm và sản phẩm bàn giao

Kế hoạch dự kiến sáu tuần tương đối kể từ khi bắt đầu triển khai, cần điều chỉnh theo lịch nộp chính thức. Tuần đầu chốt pilot, tiêu chí và khả năng chạy pose; tuần hai xây nhãn và B0; tuần ba phân tích lỗi và P1; tuần bốn tích hợp app; tuần năm khóa cấu hình và đo; tuần sáu xử lý kết quả, sửa lỗi và hoàn thiện demo. Giao diện và nghiên cứu model có thể thực hiện song song với phương pháp.

Lộc chủ trì camera, kiến trúc, log và tích hợp. Bảo Ngọc chủ trì nghiên cứu pose, B0 P1 và phân tích chất lượng. Khánh Ngọc chủ trì UI, âm thanh, Room và điều phối dữ liệu. Cả ba cùng quay, gán nhãn, kiểm thử, viết phần phụ trách và review chéo; chi tiết nghiệm thu trong tài liệu phân công.

Sản phẩm bàn giao gồm app Android chạy offline, nguồn và cấu hình có phiên bản, hồ sơ model, mẫu tham chiếu, protocol dữ liệu và nhãn được phép dùng, script thực nghiệm, log kết quả, báo cáo so sánh, video demo và hướng dẫn chạy lại. Phần có dữ liệu cá nhân không mặc nhiên đưa vào repo hoặc bản công khai.

SE400 dùng case squat để nghiên cứu Edge Computing with AI qua nền tảng, phân tích, thiết kế và demo. SE405 tập trung phương pháp phân tích động tác và kỹ thuật vận hành ứng dụng. Hai báo cáo giải thích đóng góp theo môn; seminar AR SE405 vẫn là phần riêng. Việc dùng chung kết quả và mức cải tiến cần được xác nhận theo yêu cầu giảng viên thực tế.

Rủi ro chính là thiếu nhãn đáng tin cậy, phạm vi AI chưa khớp kỳ vọng, giới hạn góc quay, thiếu thiết bị và trễ tích hợp. Nhóm ưu tiên bảo toàn dữ liệu test độc lập, B0 P1, nghiên cứu pose và phép đo. Khi giảm phạm vi, cắt bài khác, thích ứng tần suất và mô hình bổ sung trước. Sau pilot cần chốt mẫu, số người, máy thử, ngưỡng và tiêu chí chấp nhận; hiện chưa có kết quả để cam kết độ chính xác hoặc tốc độ.

Nguồn chi tiết và vị trí tài liệu SE400 nằm trong `08_NGUON_THAM_KHAO.md`. Tài liệu kỹ thuật, dữ liệu, thực nghiệm và phân công trong cùng thư mục là phần hướng dẫn thực hiện của đề cương.
