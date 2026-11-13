# B03: lõi baseline thử nghiệm

`BaselineEngine` là lõi Kotlin độc lập dùng đặc trưng B02, **chưa nối camera, SessionPipeline, UI hay feedback**. B03 chưa nghiệm thu bằng replay có nhãn, chưa có độ chính xác hoặc ngưỡng được khóa. Các ngưỡng trong unit test chỉ là dữ liệu giả lập; `configs/b0.template.json` vẫn chưa chạy được.

## Cấu hình và đầu vào

Caller bắt buộc cung cấp `configId`, EMA `emaAlpha`, `standingEnterDeg`, `standingExitDeg`, `reversalEnterDeg`, `reversalExitDeg` và `maxGapMs`; không có ngưỡng mặc định. Các giá trị chỉ được dùng trong thực nghiệm sau khi nhóm hiệu chỉnh trên tập phát triển và lưu phiên bản/căn cứ. Constructor kiểm tra quan hệ và đơn vị, không xác nhận ngưỡng có phù hợp con người/video hay không.

Mỗi `observe(ExtractedFeatures)` nhận góc gối và chiều cao hông từ B02. Chỉ `quality=VALID`, `reason=NONE` và hai đặc trưng hữu hạn mới được phân tích. Caller phải khóa bên, góc/quy cách camera, chính sách chất lượng và standing reference trong một đoạn; B03 kiểm token, side và kích thước/rotation, nhưng `ExtractedFeatures` **không mang ID hay giá trị L_ref**, nên B03 không tự phát hiện việc caller thay reference giữa đoạn. Đổi reference hoặc vị trí máy phải đóng đoạn và hiệu chỉnh lại. Reference của B02 gắn token: không tự chuyển từ đoạn chuẩn bị sang đoạn tập.

Lõi này chỉ xử lý tuần tự từ một worker; caller phải kiểm token với SessionController, đặc biệt trước khi chấp nhận token generation lớn hơn. Mỗi instance ràng với một session; tạo engine mới cho session khác. Không dùng timestamp nguồn để trừ với đồng hồ monotonic của app.

## Logic pha và sự kiện

- EMA góc gối dùng α cố định; `UNKNOWN` chờ góc đạt `standingEnterDeg` trước khi vào `STANDING`. Xuống qua `standingExitDeg` mở chu kỳ và vào `DESCENDING`.
- Trong pha xuống, lưu cực tiểu EMA và timestamp nguồn. Tăng khỏi cực tiểu ít nhất `reversalEnterDeg` xác nhận `BOTTOM`; tăng đủ `reversalExitDeg` vào `ASCENDING`. Nếu vượt cả hai trong một frame, hai sự kiện được phát theo thứ tự, cùng mốc xác nhận. Mốc ứng viên `candidateSourceMs` là frame cực tiểu đã thấy; `confirmedSourceMs` là frame xác nhận hiện tại. Không lấy frame tương lai.
- Sau xác nhận đảo chiều, nếu góc giảm trở lại so với đỉnh hồi phục ít nhất `reversalEnterDeg`, engine gián đoạn bảo thủ với lý do `DIRECTION_REVERSED`, không coi pha vẫn đang lên hay hoàn tất chu kỳ. Dao động nhỏ hơn ngưỡng không gây gián đoạn; chính sách này cũng cần kiểm chứng thực tế. Khi `ASCENDING` trở lại `standingEnterDeg`, chu kỳ hoàn tất. Một squat nông có thể đếm nếu vượt ngưỡng bắt đầu và đảo chiều; không có ngưỡng độ sâu C1 nào dùng để quyết định có đếm hay không. Ngưỡng nhận biết vẫn có thể bỏ sót chu kỳ quá nông và cần kiểm chứng.
- Kết quả chu kỳ giữ token, source timebase, mốc bắt đầu, cực tiểu, xác nhận và kết thúc, cùng góc EMA nhỏ nhất và chiều cao hông tương đối nhỏ nhất. Cả **C1 và C2 luôn UNKNOWN**, mỗi tiêu chí có mã lý do `target_not_configured`, vì chưa có mẫu/mục tiêu đã kiểm; không sinh `AssessmentEvent` hoặc phản hồi thật.

`startSourceMs` và `endSourceMs` là frame EMA vượt ngưỡng, không phải mốc sinh học hay nhãn thủ công; EMA và ngưỡng có thể làm lệch thời lượng ước lượng. Ngay cả mốc cực tiểu cũng là cực tiểu của EMA đã quan sát, cần đối chiếu video/nhãn độc lập trước khi dùng đánh giá C2 hoặc độ trễ.

## Gián đoạn và giới hạn

Caller phải gọi `interrupt()` khi pause/nghỉ/mất dấu. Chất lượng không hợp lệ, gap vượt `maxGapMs`, timestamp/frame ID không tăng, đổi timebase hoặc geometry cũng đóng chu kỳ dở và phát `RepetitionInterrupted` đúng một lần. Token generation mới làm gián đoạn segment cũ và frame đầu bị loại; caller phải xử lý hiệu ứng rồi gửi frame sau. Sau gián đoạn, generation đã đóng không được mở lại: frame cũ hoặc session khác bị từ chối mà không can thiệp chu kỳ hiện tại. Engine xóa trạng thái pha/EMA và không nối chu kỳ qua mất dấu.

Chính sách timestamp/frame ID không tăng trong **cùng token** là bảo thủ: dù là callback trùng, engine vẫn gián đoạn chu kỳ và yêu cầu segment mới. Callback thuộc generation cũ hoặc session khác bị từ chối trước khi đọc chất lượng và không làm gián đoạn chu kỳ token hiện tại; cùng generation nhưng khác segment trả `TOKEN_CONFLICT`, cũng không đổi state. `TOKEN_CHANGED` dành cho generation mới hơn làm đóng segment cũ. Caller phải phân biệt các trường hợp này khi xử lý reason.

`SessionPipeline.MotionAnalyzer` hiện chưa có signal interruption: caller tích hợp sau này phải đóng segment/dispatch LOST khi B03 báo gián đoạn và xử lý toàn bộ effects theo thứ tự. B03 không tự nhận diện ngưỡng mất dấu theo thời gian, không đóng CameraX/native, không đảm bảo event sink hoặc tự phục hồi analyzer treo. Ranh giới C1/C2 và nhãn tham chiếu phải được xác định độc lập với chính B0; nhãn `good/bad` của nguồn không phải C1/C2.

## Kiểm tra

Từ `android/`, chạy `./gradlew.ps1 :app:testDebugUnitTest --tests '*BaselineEngineTest' --no-daemon` trên Windows; macOS/Linux dùng `./gradlew`. Unit test dùng dữ liệu tổng hợp để kiểm chu kỳ, squat nông, hai ngưỡng cùng frame, extrema/confirmation, EMA, mất dấu/gián đoạn và callback cũ. Chúng không chứng minh thuật toán đúng trên video thật, không thay B01 replay hay nhãn kiểm độc lập, và không cho phép kết luận so B0/P1.
