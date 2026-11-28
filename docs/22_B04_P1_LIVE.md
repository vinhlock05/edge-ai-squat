# B04: P1 hoàn chỉnh và chạy live

P1 nằm ở `domain/proposed/P1Engine.kt` và `P1MotionAnalyzer.kt`. Đây là phương pháp cải tiến so với B0 (`BaselineEngine`), chạy được cả trên camera live lẫn replay. B0 giữ nguyên làm baseline.

## Phạm vi P1 đã làm

| Thành phần | Tham số (`configs/p1.template.json`) | Ý nghĩa | Tắt để ablation |
|---|---|---|---|
| EMA theo Δt | `emaTauMs` | α = 1 − exp(−Δt/τ), Δt lấy từ timestamp nguồn | `emaTauMs = null`, dùng `fixedEmaAlpha` |
| Cửa sổ chất lượng | `qualityWindowMs`, `requiredValidTimeRatio`, `maxObservationContributionMs` | Chỉ xác nhận đổi pha khi tỉ lệ thời gian hợp lệ gần đây đủ cao. Mỗi frame đóng góp tối đa `maxObservationContributionMs` | `qualityWindowMs = 0` |
| Dwell | `phaseDwellMs` | Điều kiện đổi pha phải giữ đủ lâu mới xác nhận | `0` |
| Chặn tốc độ góc | `maxAngleVelocityDegPerSecond` | Góc thô nhảy nhanh hơn ngưỡng thì coi là outlier, xử lý như frame thiếu | `null` |

- **Ngưỡng dùng chung với B0:** pha (`standingEnterDeg`, …), chất lượng tối thiểu (`isUsable`), chính sách thiếu dữ liệu 3 mức và hiệu chỉnh.
- **Khi tắt mọi thành phần**, P1 chạy cùng luật pha với B0. Test `withEveryComponentOffP1MatchesB0PhaseEvents` kiểm tra điều này. Replay pilot `P1_off` cũng ra số liệu trùng B0 ở cả 5 clip.
- **Mốc thời gian:** sự kiện pha mang `candidateSourceMs` (lúc điều kiện bắt đầu đúng) tách riêng `confirmedSourceMs` (lúc P1 quyết định). Chênh lệch giữa hai mốc là độ trễ quyết định do dwell và cửa sổ chất lượng gây ra. P1 không dùng frame tương lai.

## Phần P1 chưa làm (ghi trong DESIGN_DEVIATIONS)

- So sự nhất quán giữa θK và h.
- Vùng mẫu theo pha và phản hồi theo pha. Hai phần này cần TemplateVersion đã kiểm định, hiện chưa có.
- C1/C2: cả B0 và P1 đều trả UNKNOWN.

## Cấu hình

`domain/session/DemoConfigs.kt` là nguồn cấu hình duy nhất, dùng chung cho app live và replay. Trạng thái `NOT_LOCKED`: các giá trị được chọn tay cho demo, chưa chọn trên dữ liệu phát triển. `DemoConfigs.p1Ablations` gồm 6 biến thể: `P1_off`, `P1_ema`, `P1_quality`, `P1_dwell`, `P1_gate`, `P1_full`.

## Kiểm tra

Chạy trong thư mục `android/`:

```powershell
.\gradlew.ps1 :app:testDebugUnitTest --offline --no-daemon
```

- `P1EngineTest`:
  - P1 tắt hết thành phần ≡ B0.
  - EMA theo Δt thật.
  - Nhúng ngắn 100 ms: B0 đếm thừa, P1 có dwell thì không.
  - Mốc candidate tách khỏi mốc confirmed.
  - Cửa sổ chất lượng giữ pha khi dữ liệu kém.
  - Phát hiện outlier tốc độ góc.
- `P1MotionAnalyzerTest`: outlier được xử lý như gap ngắn; mất dấu dài dùng cùng chính sách với B0.
- Tất cả là dữ liệu tổng hợp. **Không chứng minh P1 tốt hơn B0 trên dữ liệu thật.** Xem B05 về replay pilot.
