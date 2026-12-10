# C04: lịch sử phiên tối giản

Phần logic ở `history/SessionHistory.kt`, giao diện ở `ui/history/HistorySection.kt`.

## Cách hoạt động

- **Ghi:** `SessionHistoryRecorder` nhận output của pipeline theo đúng thứ tự (là một `LiveOutputSink`). Nó ghi từng lần hoàn tất hoặc gián đoạn với `ordinal` duy nhất trong phiên, thời điểm offset theo đồng hồ monotonic của app tính từ đầu phiên, và lý do gián đoạn. Nó cũng ghi mỗi lần đóng đoạn.
- **Lưu:** `SessionHistoryStore` lưu mỗi phiên thành một file TSV có version (`session-history-v1`) trong `filesDir/history/`.
  - Ghi vào file tạm rồi đổi tên, nên crash giữa chừng không để lại bản ghi dở.
  - Lưu lại cùng phiên thì thay thế file cũ (idempotent).
  - `sessionId` được kiểm tra để chặn path traversal.
- **Thời điểm lưu:** khi app ra nền (bản tạm), khi bấm "Kết thúc phiên và lưu", và khi đổi phương pháp hoặc thoát màn hình (bản cuối). Chỉ lưu phiên đã có ít nhất một lần hoàn tất hoặc gián đoạn.
- **Màn hình:** danh sách phiên mới nhất trước. Chạm vào một phiên để xem dòng thời gian từng lần squat.
- **Không lưu** ảnh, video hay keypoints. C1/C2 được ghi rõ là `UNKNOWN_NO_VALIDATED_TEMPLATE`.

## Lệch so với thiết kế Room (`docs/10`)

Chưa dùng Room. Room cần thêm dependency và KSP mà build offline hiện chưa có. Schema Room đầy đủ (AnalysisSegment, CriterionAssessment, FK kết hợp…) cũng không cần cho mốc demo khi C1/C2 còn UNKNOWN. Kho file này giữ cùng các thông tin cốt lõi để demo phần lịch sử. Chi tiết ở DV08 trong `DESIGN_DEVIATIONS.md`.

## Kiểm tra

`SessionHistoryTest` gồm:
- Thứ tự, ordinal và đếm kết quả.
- `finish()` chỉ trả bản ghi một lần.
- Lưu rồi đọc lại khớp, sắp xếp mới nhất trước, lưu lại thì thay thế.
- Ký tự tab trong trường bị làm sạch.
- Từ chối id không an toàn, bỏ qua file hỏng.
