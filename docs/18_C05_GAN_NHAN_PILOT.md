# C05: xem video gốc và ghi nhãn pilot

Đây là công cụ **hỗ trợ người xem tự ghi bản nháp**, không gán nhãn tự động, không đọc pose/B0/P1 và không tính độ đồng thuận. Phạm vi hiện chỉ gồm sáu clip pilot trong manifest đã đề xuất; split vẫn `PROPOSED_NOT_LOCKED`, protocol và mục tiêu C1/C2 chưa khóa. Các quyết định trong [protocol dữ liệu](04_DU_LIEU_VA_GAN_NHAN.md) vẫn cần nhóm thống nhất trước khi dùng nhãn cho thực nghiệm. Bản dự thảo `experiments/protocols/pilot_labeling_draft.md` có thể đang được giữ riêng trên máy phát triển, chưa chắc có trong Git.

## Chuẩn bị

1. Giữ video gốc tại `../dataset/.../Dataset Subject-wise/` như [hồ sơ dữ liệu](12_HO_SO_DU_LIEU_PILOT.md). Công cụ chỉ mở clip có trong manifest pilot; kiểm 3 subject, 6 clip, split không trùng và SHA-256/size của clip trước khi mở. Không tự dùng video test hoặc sửa manifest để qua bước kiểm.
2. Trên Windows, dùng CPython 3.13 có Tk hoạt động và tạo **venv mới**, không ghi đè môi trường đã có. [requirements.txt](../tools/labeling/requirements.txt) ghim PyAV 19.0.2 và Pillow 13.0.0; chưa khóa wheel/hash hay bảo đảm trên nền tảng khác. Môi trường B01 Python 3.12 trên máy phát triển import được `tkinter` nhưng `Tk()` lỗi thiếu `init.tcl`; không mặc định dùng môi trường đó cho GUI.

   Từ gốc repo trong PowerShell, với `python` trỏ tới CPython 3.13 có Tk:

   ```powershell
   python --version
   if (Test-Path .work\c05-venv) { throw 'Chọn tên venv mới, không ghi đè venv hiện có.' }
   python -m venv .work\c05-venv
   .\.work\c05-venv\Scripts\python.exe -m pip install -r tools/labeling/requirements.txt
   .\.work\c05-venv\Scripts\python.exe -m pip check
   .\.work\c05-venv\Scripts\python.exe -c "import tkinter; r=tkinter.Tk(); r.withdraw(); r.update(); r.destroy(); print('Tk OK')"
   ```

   Nếu `python` trên PATH không phải bản phù hợp, thay bằng đường dẫn executable CPython 3.13 có Tk của máy. Máy phát triển đã tạo riêng `.work/c05-venv-py313-20261113/`; môi trường này không tự tồn tại trên máy khác.
3. Chạy công cụ từ gốc repo bằng venv vừa tạo:

   ```powershell
   .\.work\c05-venv\Scripts\python.exe tools/labeling/pilot_viewer.py
   ```

   Công cụ không tải model và không cần MediaPipe. Nếu không mở được clip, kiểm tra hash, split, môi trường và hướng ảnh; không đổi dữ liệu nguồn để ép chạy.

## Xem và đánh dấu

1. Chọn mã `Pilot ...` và bấm **Mở clip**. GUI che tên `good/bad`, xáo thứ tự danh sách và không hiển thị pose. Việc này chỉ làm mù **trong GUI**: người gán vẫn có thể biết thông tin qua nội dung video, file nguồn hoặc thông tin đã xem trước đó. Không mở CSV/manifest output hoặc bảng ánh xạ nguồn trước khi hoàn thành lượt gán mù; các file đó giữ `clipId` thật chứa `good/bad` để truy xuất nguồn. Không khẳng định hai lượt độc lập chỉ vì dùng hai mã.
2. Phát hoặc bước từng frame để xem toàn clip gốc. Dừng phát và chờ frame hiển thị ổn định trước khi bấm **Lấy frame đầu** và **Lấy frame cuối**. Frame trên giao diện đánh số từ 1; CSV giữ index từ 0. Hai đầu khoảng đều **bao gồm** frame đã chọn; hai khoảng pha hoặc hai chu kỳ không được chồng frame. `PTS` và timebase được lấy từ video gốc, không suy ra từ FPS. Milli giây xuất ra là `floor((PTS − PTS đầu) × timebase × 1000)`; làm tròn và độ phân giải frame giới hạn độ chính xác. `endSourceMs` là PTS của frame cuối được chọn, chưa phải cuối khoảng hiển thị của frame đó; không tự dùng `endSourceMs - startSourceMs` làm thời lượng chuẩn hay C2 khi chưa chốt quy tắc biên. Nếu phát chậm, đọc timestamp nguồn, không ước lượng C2 bằng tốc độ hình ảnh cảm nhận.
3. Chủ động chọn **loại nhãn** và **nội dung**: pha (`STANDING`, `DESCENDING`, `BOTTOM`, `ASCENDING`, `UNKNOWN`); chu kỳ (`COMPLETED`, `INTERRUPTED`, `UNKNOWN`); cờ quan sát hoặc ghi chú. Nhãn `UNKNOWN`, chu kỳ gián đoạn và cờ `OTHER` cần lý do do người gán tự nhập. Không đưa tên/thông tin nhận dạng vào ghi chú.
4. Tự nhập một mã như `R01` cho mỗi chu kỳ; không dùng cùng mã cho hai chu kỳ. Với pha thuộc chu kỳ, nhập cùng mã: khi lưu, pha phải nằm trong khoảng của chu kỳ đã khai. Có thể để trống mã pha đứng ngoài chu kỳ; manifest đếm số pha chưa liên kết, nên kiểm lại trước khi đánh giá. Cờ quan sát và ghi chú không gắn mã chu kỳ trong bản này. Một chu kỳ `COMPLETED` không được chồng pha `UNKNOWN` hoặc bất kỳ cờ quan sát nào; dùng `INTERRUPTED`/`UNKNOWN` và ghi lý do khi thiếu quan sát. Đây là quy tắc bảo thủ của công cụ, không chứng minh các khoảng không gắn cờ là quan sát được.
5. Nhập **mã giả người gán** và phiên bản hướng dẫn (chữ không dấu, số, `_`, `-`), rồi bấm **Lưu bản nhãn riêng**. Không nhập email/tên thật vào mã. C1/C2 không có giao diện nhập: manifest ghi mục tiêu `NOT_LOCKED` và tiêu chí `NOT_ANNOTATED`; công cụ không tự tạo `MATCH`, `DEVIATION` hay nhãn `UNKNOWN` thay người gán. Muốn chỉnh sau khi lưu, tạo lượt xuất mới và giữ bản cũ; không ghi đè bản trước.

## File đầu ra và kiểm tra

Mỗi lượt tạo thư mục ngẫu nhiên `data/annotations/pilot_<UUID>/` bị Git bỏ qua, gồm `annotations.csv` và `manifest.json`. Bản nháp giữ ID clip và annotator do người dùng nhập, frame đầu/cuối, PTS/timebase, mili giây, mã sự kiện, liên kết chu kỳ, lý do, hash video và CSV, phiên bản decoder và hash file core. Không chứa ảnh/video hay kết quả model. Hai người gán cần tạo hai lượt riêng, không xem nhau; người thứ ba phân xử cần dùng bản riêng và ghi rõ nguồn. Độc lập và review được ghi `NOT_VERIFIED`, không phải kết luận hai người đã đồng thuận.

GUI hiện **chưa có trường riêng** cho bên cơ thể đang quan sát, chiều mirror của ảnh hay phiên bản mẫu/mục tiêu C1/C2. Người gán cần ghi rõ thông tin quan sát được trong ghi chú thủ công theo protocol, dùng `UNKNOWN` nếu không xác định; không tự giả định giá trị còn thiếu. Manifest ghi mục tiêu chưa khóa, không thay cho hồ sơ mẫu/target sau này. Vì các trường và các lượt review còn thiếu, output hiện chỉ là bản nháp pilot, chưa đủ để khóa tập nhãn hoặc làm kết quả đánh giá.

Nếu lỗi khi ghi, thư mục có thể chỉ chứa một phần hoặc manifest chưa hợp lệ; **không coi là lượt đã lưu** và không xóa/ghi đè âm thầm. Sau khi kết thúc lượt gán mù, có thể kiểm tra tính toàn vẹn (thay `<thu_muc_run>` bằng tên thực tế):

```powershell
.\.work\c05-venv\Scripts\python.exe -c "import sys; from pathlib import Path; sys.path.insert(0, 'tools/labeling'); from pilot_core import verify_saved_run; print(verify_saved_run(Path('data/annotations/<thu_muc_run>')))"
```

Kiểm tra này đối chiếu schema, SHA-256 và số dòng CSV; không chứng minh nhãn đúng, đã review hoặc hai người gán độc lập. Giữ file nhãn và metadata ở nơi nhóm đã thống nhất, không đưa lên Git mặc định.

## Kiểm tra đã thực hiện và phần còn lại

Chạy test bằng `python -m unittest discover -s tools/labeling -p 'test_*.py' -v` với venv C05. Để chạy thêm smoke GUI ẩn cần màn hình hoạt động và biến `$env:C05_GUI_SMOKE='1'`; test tạo dữ liệu giả lập chỉ trong thư mục tạm, không phải nhãn dự án. Đã chạy 24 test, gồm smoke mở, đánh dấu và lưu bằng backend giả. Trên Windows đã mở GUI với clip thật, thử bước frame, phát và dừng; chưa lưu nhãn thật qua GUI. Với sáu clip pilot thật, đã đối chiếu frame `0`, `30`, `240` và cuối của từng clip: 24/24 frame đọc bằng seek khớp PTS và hash pixel RGB với decode tuần tự trong bộ nhớ; không lưu ảnh hoặc nhãn. Việc lấy mẫu này không chứng minh mọi frame, tốc độ phát hay tính đúng của nhãn.

Chưa có mẫu C1, khoảng mục tiêu C2, quy tắc ranh giới pha hoặc split chính thức được khóa; chưa có hai lượt gán nhãn độc lập hay phân xử và chưa có kết luận B0/P1. Cần thực hiện và kiểm tra các lượt gán thật theo protocol trước khi xem output như dữ liệu phát triển có nhãn.
