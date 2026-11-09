# A06: lấy mẫu tài nguyên qua ADB

Công cụ đọc tài nguyên của tiến trình ứng dụng qua ADB trong khi người dùng tự chạy app.
Đây là **bộ lấy mẫu tài nguyên**, không phải phép đo độ trễ camera–pose–UI, FPS,
độ chính xác, năng lượng tiêu thụ hay bằng chứng A05/C03/C04 đã hoàn thành.
Không điều khiển app, thay đổi cài đặt, đưa app ra nền hoặc tự dừng app.

## Chuẩn bị và chạy

1. Cài Python 3.10 trở lên và Android Platform Tools (`adb` trong PATH), bật USB
   debugging, kết nối và cấp quyền cho máy. Chạy `adb devices`. Nếu có nhiều máy,
   truyền thêm `--serial <serial>`; script không lưu serial đã chọn.
2. Cài bản app muốn quan sát, mở camera và ghi lại điều kiện: thời lượng, cấu hình,
   độ sáng, chế độ nguồn, ứng dụng nền, nhiệt độ phòng và kịch bản. Kiểm tra
   app đang hoạt động trên màn hình; script không xác minh app đang ở foreground.
3. Từ gốc repo, ví dụ kiểm tra công cụ trong thời gian ngắn:

```powershell
python research/benchmark/adb_resource_sampler.py --run-id smoke_01 --config-id full_cpu --duration-s 30 --interval-s 5 --model-profile Full_CPU
```

Mặc định là 600 giây, cách 5 giây. Bấm Ctrl+C để ngừng thu; app vẫn chạy.
Mỗi run ID chỉ được tạo một lần, lệnh từ chối ghi đè. Đầu ra tại
`experiments/runs/<run-id>/`, đã được Git ignore: `manifest.json`, `samples.csv`
và các tệp `raw/` chứa đầu ra gốc (đã thay serial của thiết bị đang chọn).
Muốn chỉ định thư mục khác, dùng `--output-dir` và tự kiểm tra quyền riêng tư.
Không điền serial hay thông tin cá nhân trong `--notes`, ID, model profile;
luôn rà nội dung trước khi chia sẻ. Không đưa log lên Git.

`manifest.json` có số mẫu `attempted/valid/failed` riêng cho PSS, nhiệt và pin.
Một mẫu pin được tính hợp lệ khi đọc được ít nhất một trường pin/nguồn; các trường
khác vẫn có thể trống. Trạng thái là `completed` (có mẫu và cả ba nhóm đều hợp lệ
trên mọi mẫu, exit 0), `completed_with_errors` (có ít nhất một nhóm đo được nhưng
có mẫu thiếu ở một nhóm, exit 3), `failed` (không có bất kỳ nhóm đo được, không có
mẫu hoặc lỗi thực thi, exit 1), hoặc `interrupted` (Ctrl+C, exit 130). Exit 2 là
lỗi tham số/chuẩn bị. Luôn đọc số mẫu hợp lệ từng nhóm và raw, không coi một trạng
thái hoàn tất là bằng chứng cả lượt đo đủ tốt cho nghiên cứu.
Khi dừng bình thường hoặc Ctrl+C, manifest được đối chiếu lại từ các dòng CSV
hoàn chỉnh; dòng cuối bị cắt được đếm trong `invalid_csv_records` và không tính
là mẫu hợp lệ. Nếu máy bị tắt đột ngột hoặc tiến trình bị kill cưỡng bức, thao tác
chốt có thể chưa chạy: phải đối chiếu manifest với CSV và raw thủ công.

`--model-profile` và `--model-sha256` là thông tin người chạy khai báo, được
đánh dấu **chưa xác minh**; chúng không chứng minh model trong APK đã cài.
SHA-256 phải là 64 ký tự hex. Ghi nguồn và đối chiếu APK/model ngoài công cụ trước
khi báo cáo. Git hash và dirty status mô tả checkout đang chạy script, không chứng
minh APK được build từ checkout đó. Phiên bản package được hỏi qua ADB.

## Đọc log và giới hạn

- PSS lấy từ `adb shell dumpsys meminfo <package>`, trường `pss_kib` theo KB
  Android báo (KiB). Chỉ parse một dòng `TOTAL PSS:` duy nhất; bảng `TOTAL` cũ
  và đầu ra nhiều dòng tổng đều để trống kèm lỗi, không suy đoán. App không chạy
  hoặc output không khớp cũng để trống. Chưa theo dõi PID đáng tin cậy: cùng CSV
  có thể chứa mẫu trước và sau khi app khởi động lại, hoặc output nhiều process.
  Rà raw và loại/tách các đoạn không liên tục trước khi tổng hợp.
- Thermal status lấy từ `dumpsys thermalservice`: đây là cấp trạng thái Android,
  **không phải nhiệt độ CPU**. Một số máy/API không cung cấp hoặc định dạng khác:
  ô trống và raw cho phép kiểm tra lại.
- Pin lấy từ `dumpsys battery`, gồm trạng thái nguồn, mức pin, giá trị nhiệt pin
  thô và charge counter thô khi có; không tự chuyển đơn vị hay cho rằng đó là năng
  lượng tiêu thụ. Energy counter chưa được đọc qua công cụ này. USB có thể đang sạc;
  phép lấy mẫu ngắn/cắm sạc không đủ để kết luận mức tiêu thụ. Nếu không hỗ trợ
  hoặc không đủ nhạy, báo **chưa định lượng được**.
- Mỗi lệnh có khoảng bắt đầu/kết thúc theo đồng hồ monotonic của máy tính;
  ba chỉ số một hàng không được đo đồng thời. Khi lệnh chậm hơn chu kỳ, script bỏ
  nhịp đã trễ thay vì lấy mẫu dồn, và ghi lệch lịch. Timeout/lỗi/không nhận diện
  được ghi bằng ô trống và mã lỗi, không thay bằng 0. Các mốc này chưa đồng bộ
  với đồng hồ của app hoặc timestamp camera.
- Thời lượng yêu cầu giới hạn thời điểm bắt đầu mẫu; mẫu đã bắt đầu trước hạn
  được hoàn tất (mỗi lệnh có timeout), nên tổng thời gian có thể dài hơn dự kiến.
  Dùng `sampling_start_utc`/`sampling_end_utc` và mốc host của từng lệnh để
  xem thời gian thực, không giả định mọi mẫu cách đều hoặc kết thúc đúng hạn.
- Một lần smoke test chỉ kiểm tra công cụ. Kế hoạch chính thức trong
  `docs/05_THUC_NGHIEM_VA_CHI_SO.md` dự kiến hai máy, ba lượt mỗi cấu hình,
  khoảng 10 phút/lượt và điều kiện nhất quán; không biến số đo đơn lẻ thành kết luận.
  Theo dõi dung lượng trống vì raw lưu theo từng lượt lấy mẫu.

## Kiểm thử script

```powershell
python -m unittest discover -s research/benchmark -p 'test_*.py' -v
```

Các test dùng output giả lập để kiểm tra parser và xử lý lỗi, không phải số liệu
thiết bị. Khi đo thật, rà `manifest.json`, các dòng CSV và raw, xác nhận nguồn
điện/thiết bị, xem có lỗi hoặc ô trống trước khi phân tích.
