# 34. Căn cứ của B0, P1 và cách đọc kết quả "P1 không tốt hơn B0"

**Ngày lập: 16/12/2026. Trạng thái: tài liệu giải thích, không thay kết quả nào ở `docs/29` và `docs/30`.**

Tài liệu trả lời ba câu hỏi:

1. B0 dựa trên nguồn nào, và có nên tìm một baseline khác trên mạng để cài lại không?
2. Từng thành phần của P1 tương ứng với ý tưởng nào trong tài liệu đã công bố?
3. P1 không tốt hơn B0 thì nghĩa là gì, và nhóm nên làm gì trước khi báo cáo?

Mức tin cậy của từng nguồn được ghi ở mục 7. Các nguồn mới đối chiếu qua tóm tắt và trang công bố ngày 16/12/2026; nguồn nào chưa đọc toàn văn được ghi rõ.

---

## 1. Tóm tắt

- **B0 không phải tự nghĩ ra.** Nó là dạng phổ biến nhất của bộ đếm lần lặp dựa trên pose: một tín hiệu một chiều (ở đây là góc gối), làm mượt bằng EMA, rồi đếm bằng máy trạng thái với hai ngưỡng vào/ra khác nhau (hysteresis). Google ML Kit mô tả đúng cơ chế EMA + ngưỡng vào/ra cho bộ đếm lần lặp của họ. LearnOpenCV và nhiều ứng dụng MediaPipe dùng góc khớp + máy trạng thái cho squat.
- **Không cần cài thêm một baseline từ mạng.** Các baseline "lớn" trong tài liệu (RepNet, TransRAC, PoseRAC) là mô hình học sâu cần GPU và dữ liệu huấn luyện, giải bài toán khác (đếm trên video bất kỳ). Chúng thuộc phần **công trình liên quan**, không phải đối thủ so sánh hợp lý cho một bộ đếm chạy trên điện thoại.
- **Việc cần làm là trích dẫn**, để khi hội đồng hỏi "baseline lấy ở đâu" thì nhóm chỉ ra được: B0 = cơ chế ML Kit, thay tín hiệu xác suất k-NN bằng góc gối.
- **P1 không tốt hơn B0 là một kết quả hợp lệ.** Dữ liệu còn chỉ ra *vì sao*: lỗi thực tế là đếm thiếu, trong khi ba trên bốn thành phần của P1 được thiết kế để chặn đếm thừa.
- **Phát hiện mới trong tài liệu này (mục 5.2):** EMA "hệ số cố định" của B0 thực ra *không* cố định theo thời gian. Hằng số thời gian của nó thay đổi theo fps. Ở video test 15 fps, EMA Δt của P1 làm mượt **ít hơn** B0. Vì vậy phần lợi của "P1 chỉ EMA" có thể đến từ việc làm mượt ít hơn, chứ chưa chắc từ việc biết Δt. Cần một phép đối chứng trước khi diễn giải.

---

## 2. B0: cơ chế và nguồn

### 2.1. B0 làm gì (theo code `DemoConfigs.b0`, cấu hình `demo-b0-v2`)

| Bước | B0 | Giá trị demo (`NOT_LOCKED`) |
|---|---|---|
| Tín hiệu | Góc gối θK từ hông–gối–cổ chân cùng bên (2D, pixel) | |
| Làm mượt | EMA mỗi frame: `y = α·x + (1−α)·y_trước` | α = 0,35 |
| Vào đứng | θK ≥ ngưỡng vào | 150° |
| Bắt đầu xuống | θK < ngưỡng ra | 135° |
| Xác nhận đáy / lên | Tăng khỏi cực tiểu ≥ 10° (đáy), ≥ 18° (lên) | 10°, 18° |
| Hoàn tất lần | Đang lên và trở lại ≥ 150° | |
| Mất dấu | Gap > 700 ms thì đóng chu kỳ dở | 700 ms |

Hai ngưỡng 150°/135° khác nhau chính là **hysteresis**: tín hiệu phải đi qua cả một khoảng 15° mới đổi trạng thái, nên rung nhỏ quanh một ngưỡng không tạo ra chu kỳ giả. Trong điện tử đây là ý tưởng của mạch Schmitt trigger.

### 2.2. Nguồn tương ứng

**(a) Google ML Kit: Pose classification options.** Đây là nguồn chính nên trích cho B0.

- Tài liệu chính thức của ML Kit mô tả bộ đếm lần lặp: một bộ phân loại k-NN cho ra xác suất của tư thế (ví dụ tư thế "xuống"). Khi xác suất vượt một ngưỡng lần đầu, tư thế được đánh dấu "đã vào". Khi xác suất rơi xuống dưới ngưỡng, tư thế "đã ra" và bộ đếm cộng một.
- Trang MediaPipe pose classification (bản cũ, cùng nhóm tác giả) nói rõ có làm mượt bằng **EMA** để giảm nhiễu của pose và của bộ phân loại.
- So với B0:

  | | ML Kit | B0 |
  |---|---|---|
  | Tín hiệu một chiều | Xác suất tư thế từ k-NN | Góc gối |
  | Làm mượt | EMA | EMA |
  | Đếm | Ngưỡng vào/ra | Ngưỡng vào/ra + xác nhận đáy |
  | Cần dữ liệu huấn luyện | Có (ảnh mẫu từng tư thế) | Không |

- **Cách nói khi trình bày:** "B0 theo cơ chế đếm của ML Kit (EMA + ngưỡng vào/ra). Nhóm thay xác suất k-NN bằng góc gối vì góc gối đọc được trực tiếp ở góc nhìn nghiêng và không cần tập ảnh huấn luyện."
- **Không nói:** "B0 là bản cài lại của ML Kit". Tín hiệu đầu vào khác, và nhóm chưa đối chiếu giá trị ngưỡng trong mã nguồn mẫu của ML Kit.

**(b) LearnOpenCV: Build an AI Fitness Trainer using MediaPipe for Squat Analysis (2022).**
- Bài hướng dẫn dùng góc giữa các đoạn vai–hông, hông–gối, gối–cổ chân với phương thẳng đứng, ở góc nhìn nghiêng, và một sơ đồ chuyển trạng thái cho squat.
- Đây là blog kỹ thuật, không phải bài báo bình duyệt. Dùng để chứng minh "góc khớp + máy trạng thái là cách làm thông dụng trong ứng dụng thực tế", không dùng để trích số liệu.

**(c) "A Movement Description Language for Functional Training Exercise Analysis", JFMK (MDPI) 11(2):162.**
- Bài báo có bình duyệt, mô tả pha và chuyển pha của bài tập bằng các đại lượng góc từ pose, thử với MediaPipe.
- Nhóm mới đọc tóm tắt, **chưa đọc toàn văn**; chưa trích số liệu độ chính xác của bài. Có thể dùng làm nguồn học thuật cho ý "mô tả bài tập bằng pha và ngưỡng góc".

### 2.3. Có nên tìm và cài một baseline khác?

Không, vì ba lý do:

1. **B0 đã là baseline chuẩn của dòng phương pháp này.** Cài thêm một bộ đếm góc + ngưỡng khác chỉ khác B0 ở giá trị ngưỡng.
2. **Các baseline học sâu không cùng điều kiện.**
   - RepNet (CVPR 2020) và TransRAC (CVPR 2022) chạy trên video, cần GPU, nhắm bài toán đếm lặp tổng quát.
   - PoseRAC (2023) gần hơn vì dùng keypoint BlazePose, nhưng cần nhãn "tư thế nổi bật" để huấn luyện.
   - Kế hoạch dự án (`docs/01`, `docs/06`) chỉ mở nhánh mô hình nhỏ khi có nhãn độc lập và đường đưa lên Android đã kiểm chứng. Bốn ngày trước mốc 20/12 thì không đủ.
3. **Yêu cầu của đề tài là so P1 với phương pháp cơ sở cùng đầu vào.** B0 và P1 dùng cùng pose, cùng timestamp, cùng ngưỡng pha; đây là phép so có kiểm soát. Đổi sang baseline khác sẽ làm mất tính kiểm soát đó.

---

## 3. P1: từng thành phần và nguồn

P1 (`demo-p1-v2`) giữ nguyên ngưỡng pha của B0 và thêm bốn thành phần (DV06):

| Thành phần | Làm gì | Giá trị demo | Ý tưởng gốc | Nguồn nên trích |
|---|---|---|---|---|
| EMA theo Δt | α tính theo khoảng thời gian thật giữa hai frame: `α = 1 − exp(−Δt/τ)` | τ = 120 ms | Bộ lọc thông thấp bậc một rời rạc hóa đúng theo thời gian; họ bộ lọc thích ứng như 1€ | Casiez và cs., 1€ Filter, CHI 2012 |
| Cửa sổ chất lượng | Trong 500 ms gần nhất, phải có ≥ 70% thời gian có khớp hợp lệ | W = 500 ms, 0,7 | Kiểm tra độ tin cậy theo cửa sổ thời gian thay vì từng frame | Tài liệu MediaPipe về `visibility`/`presence` |
| Dwell (duy trì) | Điều kiện chuyển pha phải giữ ≥ 100 ms mới xác nhận | 100 ms | Debounce: bỏ qua thay đổi quá ngắn | (khái niệm kỹ thuật chung, không cần trích bài riêng) |
| Chặn tốc độ góc | Frame có góc đổi > 900°/s bị coi là thiếu | 900°/s | Loại ngoại lai theo giới hạn vật lý của chuyển động | (khái niệm chung) |

### 3.1. Quan hệ giữa EMA Δt và bộ lọc 1€

- **Công thức của nhóm** `α = 1 − exp(−Δt/τ)` là cách rời rạc hóa chính xác bộ lọc thông thấp bậc một có hằng số thời gian τ. Nó cho cùng một mức làm mượt *tính theo giây*, dù frame đến đều hay không đều.
- **Bộ lọc 1€** (Casiez, Roussel, Vogel, CHI 2012) cũng là bộ lọc thông thấp bậc một tính theo Δt, nhưng thêm một ý: **tần số cắt tăng theo tốc độ của tín hiệu**. Khi tín hiệu đứng yên thì lọc mạnh để giảm rung; khi tín hiệu đổi nhanh thì lọc nhẹ để giảm độ trễ. Hai tham số: `fcmin` và `β`.
- **Khác biệt:** EMA Δt của nhóm chỉ thích ứng theo Δt, **không** thích ứng theo tốc độ.
- **Vì sao nên trích:** hội đồng có thể hỏi "sao không dùng 1€ filter?". Câu trả lời trung thực: nhóm chọn dạng đơn giản nhất để tách được tác dụng của riêng Δt; 1€ là hướng mở rộng tự nhiên. Mục 5.3 cho thấy đây cũng có thể là đúng chỗ đang gây lỗi C1.

---

## 4. Bối cảnh học thuật (phần công trình liên quan)

| Công trình | Đầu vào | Cách làm | Vì sao không làm baseline cho dự án này |
|---|---|---|---|
| **RepNet**, Dwibedi và cs., CVPR 2020 ("Counting Out Time") | Video RGB | Ma trận tự tương đồng theo thời gian + mạng dự đoán chu kỳ | Nặng, nhắm đếm lặp tổng quát; không chạy trên điện thoại trong điều kiện của nhóm |
| **TransRAC**, Hu và cs., CVPR 2022 (bộ dữ liệu **RepCount**) | Video RGB | Transformer trên tương quan thời gian nhiều tỉ lệ | Như trên; cần GPU và dữ liệu huấn luyện lớn |
| **PoseRAC**, Yao và cs., 2023 | Keypoint (BlazePose) | Mỗi động tác biểu diễn bằng 2 tư thế nổi bật; mô hình nhẹ | Gần nhất với dự án, nhưng cần nhãn tư thế nổi bật để huấn luyện. Có thể nhắc là hướng phát triển |
| **Fitness-AQA**, Parmar và cs., ECCV 2022 | Video | Học biểu diễn tự giám sát để phát hiện lỗi tư thế (squat, row, press) do huấn luyện viên gán nhãn | Bài toán đánh giá lỗi tư thế, gần C1 hơn là đếm. Giấy phép chỉ phi thương mại |

**Lưu ý khi so số:**
- Trong RepCount/TransRAC, "MAE" là **sai số tương đối** (|đếm − nhãn| / nhãn), và họ báo thêm OBO (tỉ lệ video lệch ≤ 1). MAE của nhóm ở `docs/29` là **sai số tuyệt đối** theo số lần. Không đặt hai con số này cạnh nhau như cùng đơn vị.
- Nếu muốn có một con số cùng thước đo với tài liệu, có thể tính thêm MAE tương đối và OBO trên cùng 14 video. Cột "Lệch ≤ 1" ở `docs/29` chính là OBO tính theo số video (B0: 6/14 ở kết quả khóa).
- Ngay cả trong tài liệu, so sánh giữa các phương pháp cũng nhạy với thiết lập: TransRAC báo RepNet rất kém trên RepCount, rồi chính nhóm TransRAC xác nhận chênh lệch đến từ khác biệt thiết lập đánh giá. Đây là ví dụ tốt để giải thích vì sao nhóm giữ B0 và P1 trên cùng pose, timestamp và ngưỡng.

**Dữ liệu test của nhóm:** Multi-View Raw Video Dataset of Seven Fitness Exercises with Good/Bad Form Labels, Mendeley Data V3, DOI `10.17632/kgbb3yn47p.3` (đã ghi ở `docs/12`). Nhãn good/bad của bộ dữ liệu **không** phải nhãn C1/C2 (`docs/16`).

---

## 5. Vì sao P1 không tốt hơn B0

### 5.1. Lỗi thực tế ngược với lỗi P1 được thiết kế để sửa

Kết quả khóa ở `docs/29`: B0 và P1 **không bao giờ đếm thừa**; toàn bộ lỗi là đếm thiếu.

| Thành phần P1 | Nhắm tới lỗi | Tác động trên test (MAE, khóa) |
|---|---|---|
| Cửa sổ chất lượng | Đếm từ frame nhiễu | 4,50 so với B0 4,43: tệ hơn chút |
| Dwell | Chuyển pha giả do rung | 5,07: tệ nhất |
| Chặn tốc độ góc | Frame nhảy bất thường | 4,43: không đổi |
| EMA Δt | Δt không đều, frame mất | 3,79: tốt hơn (xem 5.2) |

Ba thành phần đầu đều làm app **thận trọng hơn**. Khi B0 vốn đã thận trọng (không đếm thừa), thêm thận trọng chỉ loại thêm lần thật. Video test chỉ 15 fps nên dwell 100 ms đã tương đương khoảng 2 frame; một đáy squat nhanh có thể không giữ đủ lâu.

**Kết luận hợp lệ:** giả thuyết "ổn định thời gian giúp giảm chuyển pha giả" không được kiểm chứng trên dữ liệu này, vì dữ liệu gần như **không có** chuyển pha giả để giảm. Đây là phát biểu về dữ liệu, không phải bào chữa: chính nhóm đã chọn chỉ số MAE đếm trước khi chạy, và P1 thua trên chỉ số đó.

### 5.2. Yếu tố gây nhiễu: "EMA cố định" của B0 không cố định theo thời gian

EMA với α cố định mỗi frame tương đương một bộ lọc có hằng số thời gian `τ = −Δt / ln(1 − α)`. Δt phụ thuộc fps, nên τ của B0 thay đổi theo fps. Ngược lại, P1 cố định τ = 120 ms và để α thay đổi:

| fps | Δt | B0: τ tương đương (α = 0,35) | P1: α tương đương (τ = 120 ms) | Ai làm mượt mạnh hơn |
|---|---|---|---|---|
| 10 | 100 ms | **232 ms** | 0,565 | B0 mạnh hơn nhiều |
| 15 (video test) | 67 ms | **155 ms** | 0,426 | B0 mạnh hơn |
| 30 | 33 ms | **77 ms** | 0,243 | P1 mạnh hơn |

Hệ quả:

- Trên video test 15 fps, "P1 chỉ EMA" làm mượt **ít hơn** B0 (τ 120 ms so với 155 ms). Làm mượt ít hơn thì ít "bào" mất đáy của lần squat nhanh hoặc nhòe hơn.
- Vì vậy phần lợi −0,64 MAE của "P1 chỉ EMA" có hai cách giải thích mà dữ liệu hiện có **chưa tách được**:
  1. Lợi ích đến từ việc tính theo Δt (đúng giả thuyết P1).
  2. Lợi ích chỉ đến từ việc làm mượt nhẹ hơn; một B0 với α ≈ 0,43 cũng sẽ đạt như vậy.
- **Phép đối chứng cần chạy:** B0 với α = 0,426 (bằng đúng α của P1-EMA ở 15 fps) trên cùng 14 video. Video test có fps đều, nên nếu B0-α0,426 đạt gần 3,79 thì lợi ích là do mức làm mượt, không phải do Δt. Phép này rẻ (chỉ replay, không cần quay thêm) nhưng phải ghi là **chẩn đoán sau test**, không thay kết quả khóa.
- Lợi ích riêng của Δt chỉ lộ ra khi fps **không đều** (frame bị bỏ, trên điện thoại). Đó là lý do thật để giữ EMA Δt, và nó cần được đo trên dữ liệu điện thoại, không phải trên video 15 fps đều.

### 5.3. Liên hệ với lỗi C1 trên điện thoại (`docs/30`)

`docs/30` mục 3a ghi: lần squat xuống nhanh có góc gối đáy đo được nông hơn khoảng 8° (77,9° so với 69,5°), làm C1 báo "nông" nhầm. Tài liệu đưa ra hai giả thuyết, trong đó giả thuyết 2 là "đáy chỉ kéo dài vài frame nên app làm mượt mất điểm sâu nhất".

Bảng ở mục 5.2 ủng hộ giả thuyết 2 về mặt cơ chế:

- Buổi 10/12 chạy **B0**. Smoke test 09/11 cho độ trễ toàn luồng p50 khoảng 96 ms; với `KEEP_ONLY_LATEST`, tốc độ xử lý trên máy có thể chỉ quanh 10 fps (**chưa đo**, xem `docs/31`).
- Nếu vậy, B0 trên điện thoại có τ khoảng 230 ms, tức làm mượt mạnh gấp khoảng 1,5 lần so với trên video test, và lần xuống trong khoảng 470 ms có đáy rất ngắn sẽ bị kéo nông lên.
- **Cách kiểm:** trace của buổi đo `docs/31` có thời điểm từng frame. Từ đó tính được fps xử lý thật, rồi so góc gối thô với góc sau EMA ở đáy của từng lần. Nếu chênh lệch ở lần nhanh lớn hơn rõ, giả thuyết 2 được ủng hộ.
- Đây là lập luận cơ chế, **chưa phải kết quả**. Không chỉnh biên 8° của C1 theo 26 lần đã có.

---

## 6. Nhóm nên làm gì

### 6.1. Trước mốc 20/12, theo thứ tự ưu tiên

1. **Buổi đo `docs/31`** (như đã chốt). Ngoài các chỉ số đã định, ghi thêm fps xử lý thật của Full và Lite; con số này cần cho mục 5.2–5.3.
2. **Phép đối chứng B0 với α = 0,426** trên 14 video test (replay, khoảng một giờ). Ghi là chẩn đoán sau test.
3. **Khóa P1′ trước khi quay phần E** nếu muốn có một phép thử độc lập: P1′ = B0 + chỉ EMA Δt (τ = 120 ms), ghi config id và commit vào tài liệu trước buổi đo. Chấm trên các clip mới quay. Chỉ là bằng chứng gợi ý vì một người, vài clip.
4. **Bổ sung nguồn** vào `docs/08` và một đoạn "Căn cứ B0" vào `docs/02`, theo mục 2–4 ở đây.

### 6.2. Không làm

- Chỉnh tham số P1 trên 14 video test rồi báo lại trên chính 14 video đó.
- Đổi chỉ số chính sau khi đã thấy P1 thua. Macro F1 pha vẫn là `NOT_RUN` vì chưa có nhãn pha; nêu nó như hạn chế, không như lý do P1 "thật ra tốt hơn".
- So MAE tuyệt đối của nhóm với MAE tương đối của RepCount/TransRAC.

### 6.3. Câu trả lời mẫu cho hội đồng

- **"Baseline của nhóm lấy từ đâu?"** B0 theo cơ chế đếm của Google ML Kit: EMA làm mượt rồi đếm bằng hai ngưỡng vào/ra. Nhóm thay tín hiệu xác suất từ bộ phân loại bằng góc gối, vì ở góc nghiêng góc gối đọc được trực tiếp và không cần dữ liệu huấn luyện. Cách tiếp cận góc khớp + máy trạng thái cũng là cách phổ biến trong các ứng dụng MediaPipe cho squat.
- **"Sao không so với RepNet hay TransRAC?"** Hai mô hình đó đếm lặp trên video tổng quát, cần GPU và dữ liệu huấn luyện. Đề tài so một cải tiến hậu xử lý với baseline trên cùng chuỗi pose để biết chính cải tiến đó có tác dụng không. Đổi baseline sẽ trộn tác động của mô hình pose với tác động của thuật toán.
- **"P1 không tốt hơn thì đóng góp ở đâu?"** Thứ nhất, phép so có kiểm soát (khóa tham số trước test, cùng pose/timestamp) cho kết quả âm rõ ràng, và ablation chỉ ra thành phần nào gây hại. Thứ hai, phân tích lỗi tìm ra lỗi chọn chân (DV14), sửa xong MAE của B0 giảm từ 4,43 xuống 1,93, có bằng chứng độc lập 19/19 lần trên clip tự quay. Thứ ba, app chạy offline hoàn toàn trên điện thoại (số đo theo `docs/31`).
- **"Sao không dùng 1€ filter?"** Nhóm dùng dạng đơn giản nhất (chỉ thích ứng theo Δt) để tách được tác dụng của Δt. Kết quả cho thấy mức làm mượt ảnh hưởng tới cả đếm lẫn góc đáy, nên 1€ (lọc nhẹ khi chuyển động nhanh) là hướng phát triển hợp lý.

---

## 7. Nguồn và mức tin cậy

| # | Nguồn | Loại | Đã kiểm | Dùng cho |
|---|---|---|---|---|
| 1 | Google ML Kit, [Pose classification options](https://developers.google.com/ml-kit/vision/pose-detection/classifying-poses) | Tài liệu chính thức | Mô tả cơ chế ngưỡng vào/ra | B0 |
| 2 | MediaPipe, [Pose classification](https://chuoling.github.io/mediapipe/solutions/pose_classification.html) (bản lưu tài liệu cũ) | Tài liệu kỹ thuật | Mô tả EMA làm mượt | B0 |
| 3 | LearnOpenCV, [AI Fitness Trainer using MediaPipe: Squat Analysis](https://learnopencv.com/ai-fitness-trainer-using-mediapipe) (2022) | Blog kỹ thuật | Qua kết quả tìm kiếm, chưa đọc toàn bài | B0: tính phổ biến |
| 4 | [A Movement Description Language for Functional Training Exercise Analysis](https://www.mdpi.com/2411-5142/11/2/162), JFMK 11(2):162 | Bài báo bình duyệt | Chỉ tóm tắt | B0: pha và ngưỡng góc |
| 5 | Casiez, Roussel, Vogel. [1€ Filter](https://hal.archives-ouvertes.fr/hal-00670496), CHI 2012, tr. 2527–2530 ([trang tác giả](https://cristal.univ-lille.fr/~casiez/1euro)) | Bài báo hội nghị | Tóm tắt + trang tác giả | P1: EMA Δt |
| 6 | Dwibedi và cs. RepNet, "Counting Out Time", CVPR 2020 | Bài báo hội nghị | Qua trích dẫn ở [ghi chú đánh giá RepNet](https://arxiv.org/abs/2411.08878) | Công trình liên quan |
| 7 | Hu và cs. [TransRAC](https://arxiv.org/abs/2204.01018), CVPR 2022 ([mã nguồn](https://github.com/SvipRepetitionCounting/TransRAC)) | Bài báo hội nghị | Tóm tắt + README | Công trình liên quan; định nghĩa MAE/OBO |
| 8 | Yao, Cheng, Zou. [PoseRAC](https://arxiv.org/abs/2303.08450), 2023 | Preprint | Tóm tắt | Công trình liên quan |
| 9 | Parmar, Gharat, Rhodin. [Fitness-AQA](https://arxiv.org/abs/2202.14019), ECCV 2022 | Bài báo hội nghị | Tóm tắt | Công trình liên quan cho C1 |
| 10 | Duddela Sai Prashanth và cs. [Multi-View Raw Video Dataset](https://data.mendeley.com/datasets/kgbb3yn47p/3), Mendeley V3 | Bộ dữ liệu | Đã dùng (`docs/12`) | Dữ liệu test |

Trước khi đưa vào báo cáo chính thức, người phụ trách phần phương pháp nên mở toàn văn các nguồn 1, 3, 4 và 5 để xác nhận câu trích. Các giá trị ngưỡng cụ thể trong mã mẫu của ML Kit **chưa** được đối chiếu và không được trích.
