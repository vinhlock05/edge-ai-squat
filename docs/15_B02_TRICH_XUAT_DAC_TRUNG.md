# B02: trích xuất đặc trưng từ khung xương

`FeatureExtractor` là bộ tính hình học Kotlin thuần từ `PoseObservation`; không chạy model, không nhận biết pha, không đếm squat và không đánh giá C1/C2. Code và test trong `android/app/src/{main,test}/java/vn/edu/se405/edgeaisquat/domain/feature/`. B02 chưa được nối vào luồng tập, chưa được hiệu chỉnh hay kiểm chứng bằng video có nhãn.

## Đầu vào và cấu hình

- Caller cung cấp `PoseObservation`, **bên giải phẫu cố định** `ObservedSide.LEFT` hoặc `RIGHT`, và `StandingReference?`. Trái/phải là nhãn landmark của model, không phải trái/phải trên preview phản chiếu. Extractor là stateless: caller chịu trách nhiệm khóa bên trong từng segment, không tự chuyển sang bên còn lại khi bị che.
- `FrameMetadata.widthPx`, `heightPx` là kích thước ảnh phân tích **sau xoay**; `rotationDegrees` mô tả góc đã áp dụng. Các điểm normalized được đổi thành pixel `x*widthPx`, `y*heightPx` trước khi tính. Không dùng tọa độ màn hình preview hoặc `z` như khoảng cách đã hiệu chuẩn.
- Cần vai, hông, gối, cổ chân cùng bên; index MediaPipe lần lượt trái `11,23,25,27`, phải `12,24,26,28`. Tìm theo index, không phụ thuộc thứ tự list. Cả bốn khớp phải hiện trong miền `[0,1]` của ảnh; điều kiện này là chính sách bảo thủ để phát hiện thiếu người trong khung, không chứng minh khớp chính xác.
- `FeatureQualityConfig` **bắt buộc do caller cấp**: `minVisibility`, `minPresence` trong `[0,1]` hoặc `null` để chủ động tắt gate tương ứng; ít nhất một gate phải bật. `minVectorLengthPx` phải dương, hữu hạn. Chưa có ngưỡng mặc định hay ngưỡng khóa từ tập phát triển. `null` ở một gate không nghĩa confidence của điểm bằng 0 hay đã được xác minh; `VALID` chỉ nghĩa thỏa chính sách đã cấu hình. Chỉ chọn tham số có căn cứ và lưu cấu hình trước thực nghiệm.
- Khi gate được bật, điểm thiếu confidence trả `MISSING_DATA`, confidence dưới ngưỡng trả `LOW_CONFIDENCE`. Không đổi điểm số thành 0 và không xem confidence là sai số vị trí khớp.

## Reference và hình học

`StandingReference` do caller tạo từ một **đoạn đứng hợp lệ đã được xác nhận** với `referenceLengthPx = L_ref`, là ước lượng tổng độ dài chiếu 2D hông–gối và gối–cổ chân. B02 không kiểm tra ai đang đứng, không tự hiệu chỉnh, không coi một frame là đoạn đứng, và không tự cập nhật `L_ref` trong mỗi frame. Đầu ra `projectedLegLengthPx` là độ dài chân chiếu của frame hiện tại, có thể cung cấp cho bộ hiệu chỉnh về sau; bản thân nó không phải calibration.

Reference bất biến chứa token phiên/segment/generation, bên, width, height và rotation. `extract` chỉ dùng reference khi **tất cả khớp chính xác** với frame. A02 đổi token khi `START` mở segment ACTIVE: reference từ READY do đó không tự hợp lệ trong ACTIVE. Phần tích hợp phải thiết kế chuyển reference có kiểm chứng điều kiện camera/bên/hình học và gắn lại đúng token, hoặc hiệu chỉnh lại; chức năng đó chưa được triển khai. Mất dấu, thay góc/thiết bị/vị trí máy, bên hoặc hình học ảnh cần đánh giá lại và hiệu chỉnh theo protocol, không ngầm giữ reference cũ.

Với điểm hợp lệ, `θK` là góc giữa vector gối→hông và gối→cổ chân theo độ, có giới hạn trị cosine để tránh sai số số học. Chiều dài mỗi vector phải đạt `minVectorLengthPx`. `h = (y_ankle − y_hip)/L_ref` theo trục y ảnh. Hai đặc trưng là hình chiếu 2D và phụ thuộc góc quay; không suy ra khớp 3D hoặc kỹ thuật tập đúng/sai.

## Đầu ra và xử lý thiếu dữ liệu

`ExtractedFeatures` giữ metadata gốc, bên, `kneeAngleDeg?`, `relativeHipHeight?`, `projectedLegLengthPx?`, `ObservationQuality` và `FeatureReason`. `toMotionObservation()` giữ quality/metadata và đặt pha `UNKNOWN`; nó không tạo kết luận.

Extractor xử lý từng frame độc lập, không tự kiểm thứ tự timestamp, không từ chối callback cũ và không tự giám sát lifecycle; caller phải kiểm token, timebase và thứ tự ở ranh giới pipeline trước khi sử dụng chuỗi.

| Tình huống | Quality | Reason |
|---|---|---|
| Đủ điểm, qua các gate đang bật và reference hợp lệ | `VALID` | `NONE` |
| Không thấy người; thiếu điểm; điểm ngoài ảnh; thiếu score của gate bật | `MISSING_DATA` | `NO_POSE`, `MISSING_LANDMARK`, `OUT_OF_FRAME`, `MISSING_VISIBILITY` hoặc `MISSING_PRESENCE` |
| Score thấp hơn ngưỡng gate bật | `LOW_CONFIDENCE` | `LOW_VISIBILITY` hoặc `LOW_PRESENCE` |
| Pose error; vector quá ngắn; reference sai token/bên/hình học hoặc quá ngắn; kết quả không hữu hạn | `INVALID_INPUT` | `POSE_ERROR`, `DEGENERATE_LEG`, `REFERENCE_MISMATCH`, `DEGENERATE_REFERENCE` hoặc `NON_FINITE_FEATURE` |
| Chưa có reference | `MISSING_DATA` | `MISSING_REFERENCE` |

Nếu chỉ reference thiếu hoặc không hợp lệ, góc gối và độ dài chiếu hiện tại vẫn được trả nếu đã tính được, nhưng `relativeHipHeight=null` và quality không phải `VALID`. Các lỗi điểm hoặc hình học trước đó không tạo feature giả. Caller không được xem feature riêng lẻ hay quality `VALID` là đánh giá tư thế.

## Kiểm tra

Trên Windows tại thư mục `android/`:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest --tests '*FeatureExtractorTest' --no-daemon
```

Trên macOS/Linux dùng `./gradlew`. Các phép kiểm hình học dùng điểm **giả lập**: khung ảnh không vuông, hai bên và thứ tự index, đối xứng, độ dài vector, reference và chất lượng thiếu/thấp. Giá trị ngưỡng trong test chỉ minh họa, không là cấu hình thí nghiệm. Test hình học không đánh giá chất lượng pose, không thay thế replay B01 hoặc dữ liệu người thật/nhãn độc lập, và không chứng minh khả năng đếm hay nhận xét squat.
