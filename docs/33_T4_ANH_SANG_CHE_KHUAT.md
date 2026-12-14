# T4: ánh sáng và che khuất (protocol chốt 14/12/2026, trước khi quay)

**Câu hỏi:** khi thiếu sáng hoặc bị che một phần chân, app chuyển sang UNKNOWN (từ chối đánh giá) nhiều hơn bao nhiêu, và còn đếm đúng không.

**Phạm vi:** đây là phép thử nhỏ, chỉ mô tả, không phải đánh giá tổng quát. Kết quả ghi ở cuối file sau khi đo.

## Điều kiện

| Mã | Điều kiện | Cách tạo |
|---|---|---|
| T4_SANG | Đủ sáng (chuẩn) | Đèn phòng như phần B của buổi đo |
| T4_TOI | Thiếu sáng | Tắt đèn chính, chỉ để một đèn phụ hoặc ánh sáng từ cửa; không tắt hẳn |
| T4_CHE | Che một phần chân | Đặt ghế giữa máy và người, che khoảng nửa dưới cẳng chân phía camera; hông và gối vẫn thấy |

Danh sách điều kiện và số lần tập dự định nằm trong `experiments/protocols/t4_conditions.csv`.

## Cách quay

- Cùng máy, cùng vị trí giá như buổi đo; pose **Full**, phương pháp **B0**, đã hiệu chỉnh ở điều kiện đủ sáng.
- Mỗi điều kiện 1 clip khoảng 1 phút, squat đều đúng **10 lần**.
- Quay màn hình (scrcpy, cùng cấu hình với `docs/31`) để có số app đếm và trạng thái từng lúc. Chỉ có một máy: tắt khung xương (⚙ → Ẩn) trước mỗi clip; video sạch là bản ghi đó cắt đúng vùng camera.
- Thứ tự cố định: SÁNG → TỐI → CHE.

## Chỉ số (chốt trước khi đo)

| Chỉ số | Định nghĩa |
|---|---|
| Tỉ lệ UNKNOWN | Thời gian app ở trạng thái mất dấu hoặc chất lượng thấp / thời lượng clip, đọc từ log phiên hoặc trace |
| Số lần app đếm | So với 10 lần dự định; số thật đếm lại từ video sạch (bản ghi scrcpy đã cắt vùng camera) |
| Trạng thái C1/C2 | Số lần MATCH / DEVIATION / UNKNOWN (nếu có mẫu) |

Không so với P1 trong T4; chỉ mô tả hành vi bản demo.

## Giới hạn

1 người, 1 phòng, 1 lần mỗi điều kiện; mức sáng không đo bằng lux.

## Kết quả

Chưa đo.
