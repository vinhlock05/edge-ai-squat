package vn.edu.se405.edgeaisquat.ui.live

import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.history.CriterionRecord

/** Meaning of a HUD element's colour; the colour itself is chosen by the theme. */
enum class Tone { GOOD, WARN, ALERT, INFO, NEUTRAL }

/** Short status for the HUD pill, plus an optional instruction line. */
data class StatusBadge(val label: String, val hint: String?, val tone: Tone)

/** Short C1/C2 chip text; wording stays relative to the personal template, never "right"/"wrong". */
data class CriterionChip(val name: String, val value: String, val tone: Tone)

/** Pure text for the live HUD, kept free of Compose so it can be unit-tested. */
object HudText {
    fun status(snapshot: LiveSnapshot?): StatusBadge = when (snapshot?.message) {
        null, LiveMessage.WAITING_FOR_POSE ->
            StatusBadge("Chưa thấy đủ khớp", "Đứng nghiêng, thấy rõ hông, gối, cổ chân", Tone.NEUTRAL)
        LiveMessage.CALIBRATING -> StatusBadge("Đang hiệu chỉnh", "Đứng thẳng và yên trong khung", Tone.INFO)
        LiveMessage.READY -> StatusBadge("Sẵn sàng", "Bấm Bắt đầu tập", Tone.GOOD)
        LiveMessage.ACTIVE -> StatusBadge("Đang tập", null, Tone.GOOD)
        LiveMessage.SHORT_GAP -> StatusBadge("Thiếu dữ liệu ngắn", "Lần đang tập vẫn được giữ", Tone.WARN)
        LiveMessage.RECOVERING ->
            StatusBadge("Mất dấu", "Đứng thẳng trong khung để tiếp tục · lần dở không tính", Tone.ALERT)
        LiveMessage.PAUSED -> StatusBadge("Tạm dừng", "Lần dở không được tính", Tone.WARN)
        LiveMessage.FAULT -> StatusBadge("Đã dừng đánh giá", "Luồng sự kiện lỗi", Tone.ALERT)
        LiveMessage.FINISHED -> StatusBadge("Đã kết thúc phiên", null, Tone.NEUTRAL)
    }

    fun criterion(name: String, record: CriterionRecord?, hasTemplate: Boolean): CriterionChip = when {
        !hasTemplate -> CriterionChip(name, "Chưa có mẫu", Tone.NEUTRAL)
        record == null || record.result == AssessmentResult.UNKNOWN -> CriterionChip(name, "Chưa xác định", Tone.NEUTRAL)
        record.result == AssessmentResult.MATCH -> CriterionChip(name, "Trong mẫu", Tone.GOOD)
        else -> CriterionChip(name, deviation(record.reason), Tone.WARN)
    }

    fun deviation(reason: String): String = when (reason) {
        AssessmentReasons.TOO_SHALLOW -> "Nông hơn mẫu"
        AssessmentReasons.DESCENT_TOO_FAST -> "Xuống nhanh"
        AssessmentReasons.DESCENT_TOO_SLOW -> "Xuống chậm"
        AssessmentReasons.ASCENT_TOO_FAST -> "Lên nhanh"
        AssessmentReasons.ASCENT_TOO_SLOW -> "Lên chậm"
        else -> "Lệch mẫu"
    }

    /**
     * Whether the four joints the analysis reads (shoulder, hip, knee, ankle) are in the frame.
     * [visible] holds landmark indices inside the preview and above the visibility gate.
     * Before calibration [side] is null and the side with more visible joints is judged.
     */
    fun framing(visible: Set<Int>, side: ObservedSide?): StatusBadge {
        val judged = side ?: ObservedSide.entries.maxBy { s -> chain(s).count { it.first in visible } }
        val seen = chain(judged).filter { it.first in visible }
        val missing = chain(judged).filter { it.first !in visible }.map { it.second }
        return when {
            seen.isEmpty() && side == null -> StatusBadge("Chưa thấy người trong khung", null, Tone.NEUTRAL)
            missing.isEmpty() -> StatusBadge("Đủ khung · ${sideName(judged)}", null, Tone.GOOD)
            else -> StatusBadge("Chưa thấy: ${missing.joinToString(", ")}", null, Tone.WARN)
        }
    }

    private fun chain(s: ObservedSide) = listOf(s.shoulder to "vai", s.hip to "hông", s.knee to "gối", s.ankle to "cổ chân")

    private fun sideName(s: ObservedSide) = if (s == ObservedSide.LEFT) "bên trái" else "bên phải"

    /** "1,2 s" with a Vietnamese decimal comma. */
    fun seconds(ms: Long): String = String.format(java.util.Locale.ROOT, "%.1f s", ms / 1000.0).replace('.', ',')
}
