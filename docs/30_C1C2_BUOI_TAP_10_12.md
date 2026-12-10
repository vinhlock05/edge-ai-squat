# 30. Độ chính xác C1/C2 trên điện thoại (buổi tập 10/12)

Trạng thái: **DIAGNOSTIC**. Một người tập, một buổi, nhãn do chính người tập gán. Đây là lần đầu C1/C2 được chạy trên máy với người thật, không phải kết quả kiểm định.

## 1. Cách làm

- **Máy và bản app:** Xiaomi 2511FPC34G, Android 16, APK `app-debug-room-trace-75c8f6e`, pose Full, phương pháp `B0:demo-b0-v2`, cấu hình `NOT_LOCKED`.
- **Mẫu:** mẫu cá nhân `PERSONAL` (DV12), dựng từ 5 lần squat chuẩn của Lộc trong cùng buổi, chân trái. Các lần dùng làm mẫu không được tính vào đánh giá.

  | Tiêu chí | Ngưỡng của mẫu | Cách tính (`SquatTemplate.fromReference`) |
  |---|---|---|
  | C1 độ sâu | gối đáy ≤ 77,0° | lần nông nhất của mẫu (69,0°) + 8° |
  | C2 xuống | 477–1.485 ms | lần nhanh nhất × 0,65 … lần chậm nhất × 1,35 |
  | C2 lên | 562–1.485 ms | như trên |

- **Phiên tập:** 26 lần hoàn tất, gồm 20 lần theo kế hoạch (`chuẩn`/`nông`/`nhanh`/`chậm` xếp ngẫu nhiên) và 6 lần tập thêm hoặc làm lại. App lưu số đo, C1 và C2 của từng lần vào Room. Bản sao CSDL lấy qua `run-as`.
- **Nhãn:** màn hình điện thoại được quay lại bằng scrcpy. Sau đó dựng một video xem lại chỉ có khung camera, đã cắt dòng C1/C2 và bỏ tiếng câu nhắc, có số thứ tự từng lần. Lộc xem video đó và ghi kiểu thật của từng lần, đánh dấu các lần làm lại.
- **Khác với protocol ở `docs/26` mục 4:**
  - Nhãn do chính người tập gán sau buổi, không phải người thứ hai ghi trước mỗi lần.
  - Video xem lại không có kết quả của app, nhưng Lộc đã nghe câu nhắc lúc tập, nên nhãn không hoàn toàn độc lập.
  - Nhãn là kiểu nhìn thấy, không phải kiểu dự định: có lần định tập "chậm" nhưng thực tế làm nhanh.
- **Đối chiếu:** `experiments/labels/c1c2_own_loc_20261210.csv`, một dòng cho mỗi lần.
  - Kết quả mong đợi: `nông` → C1 `too_shallow`; `nhanh` → C2 `fast`; `chậm` → C2 `slow`; `chuẩn` → C1 và C2 đều MATCH.
  - Lần `nông` không được dùng để chấm C2, vì squat nông tự nhiên ngắn hơn.

## 2. Kết quả

| Tập | C1 đúng | C1 "nông": TP / FN / FP / TN | C2 đúng (bỏ lần nông) |
|---|---|---|---|
| Cả 26 lần | 21/26 | 5 / 0 / 5 / 16 | 12/21 |
| 20 lần theo kế hoạch | 15/20 | 4 / 0 / 5 / 11 | 9/16 |

**C2 theo từng nhãn, cả 26 lần:**

| Nhãn | n | C2 đúng | Sai thành |
|---|---|---|---|
| nhanh | 11 | 5 (`fast`) | 6 MATCH |
| chậm | 4 | 3 (`slow`) | 1 MATCH (lần 7: 1.367/1.400 ms) |
| chuẩn | 6 | 4 (MATCH) | 1 `fast` (lần 22), 1 `slow` (lần 8: xuống 1.634 ms) |

**Đọc kết quả:**
- **C1 bắt được mọi lần nông** (5/5, gối 100–131°), nhưng cũng báo nông nhầm ở 5 lần không nông. Precision chỉ 50%.
- **C2 bỏ sót hơn một nửa số lần nhanh** (6/11).
- **Chậm bắt được 3/4.**

## 3. Điểm yếu tìm thấy

**a) Xuống nhanh thì góc gối đáy đo được nông hơn.**
- 5 lần báo nông nhầm có gối 77,1–80,5°, chỉ vượt ngưỡng 77,0° từ 0,1 đến 3,5°.
- 4 trong 5 lần là lần `nhanh`; lần còn lại (lần 22, nhãn `chuẩn`) cũng xuống nhanh, 466 ms.
- Trong 21 lần không có nhãn `nông`:
  - xuống < 500 ms (n=6): gối đáy trung bình **77,9°**;
  - xuống ≥ 500 ms (n=15): trung bình **69,5°**.
- Có hai cách giải thích, dữ liệu hiện có chưa tách được:
  1. Khi tập nhanh, Lộc thật sự xuống nông hơn vài độ, và mắt không thấy được khi xem video.
  2. Đáy của lần nhanh chỉ kéo dài vài frame, nên app lấy mẫu hoặc làm mượt mất điểm sâu nhất.
- Muốn tách, cần lưu keypoint từng frame của phiên trên máy rồi replay, hoặc đo góc gối bằng một cách độc lập.
- **Hệ quả:** biên 8° của C1 quá sát cho người tập nhanh. Nếu dùng ngưỡng theo nhịp, phải kiểm lại trên dữ liệu mới, không chỉnh theo 26 lần này.

**b) Biên nhịp ±35% quá rộng so với cách Lộc tập "nhanh".**
- C2 chỉ báo nhanh khi nhanh hơn **lần nhanh nhất của mẫu** 35% (xuống < 477 ms).
- 6 lần `nhanh` bị bỏ sót có thời gian xuống 500–666 ms và lên 633–900 ms, đều nằm trong khoảng cho phép.
- Kế hoạch là "nhanh gấp đôi". Thực tế các lần này chỉ xuống nhanh hơn lần nhanh nhất của mẫu (734 ms) khoảng 9–32%.
- Khoảng cho phép còn rộng vì 5 lần của mẫu có nhịp khác nhau: xuống từ khoảng 0,73 s đến 1,1 s.

**c) Thứ tự ưu tiên khi gộp.** Nếu gộp C1 và C2 thành một "kiểu" (ưu tiên C1), chỉ 13/26 lần khớp nhãn. Nguyên nhân chính là điểm (a): lần nhanh bị báo nông nên bị gộp thành "nông". App không gộp; mỗi lần hiển thị cả C1 và C2.

## 4. Giới hạn

- 1 người, 1 buổi, 1 điện thoại, 1 mẫu, chỉ B0. Không so sánh B0 với P1 ở đây.
- Nhãn do người tập tự gán, sau buổi, và người tập đã nghe câu nhắc của app (mục 1).
- Ngưỡng 8° và 35% là cấu hình demo `NOT_LOCKED`. Không chỉnh theo kết quả này rồi báo lại trên cùng 26 lần.
- Video, ảnh và bản sao CSDL nằm ngoài repo. Repo chỉ có bảng đối chiếu từng lần.
