package vn.edu.se405.edgeaisquat.ui.session

import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.domain.session.RepReport
import vn.edu.se405.edgeaisquat.history.CriterionRecord
import vn.edu.se405.edgeaisquat.ui.history.HistoryText

/**
 * Neutral status text. Missing or unreliable data is always shown as UNKNOWN with an
 * instruction; nothing here claims the movement was correct or incorrect.
 */
fun liveStatusText(snapshot: LiveSnapshot?): String = when (snapshot?.message) {
    null, LiveMessage.WAITING_FOR_POSE -> "UNKNOWN · chưa thấy đủ khớp. Đứng nghiêng, thấy rõ hông, gối, cổ chân."
    LiveMessage.CALIBRATING -> "Đang hiệu chỉnh · đứng thẳng và yên trong khung."
    LiveMessage.READY -> "Đã hiệu chỉnh · sẵn sàng bắt đầu."
    LiveMessage.ACTIVE -> "Đang tập."
    LiveMessage.SHORT_GAP -> "UNKNOWN tạm thời · thiếu dữ liệu ngắn, lần đang tập vẫn được giữ."
    LiveMessage.RECOVERING -> "Mất dấu · đứng thẳng trong khung để tiếp tục. Lần dở không được tính."
    LiveMessage.PAUSED -> "Tạm dừng · lần dở không được tính."
    LiveMessage.FAULT -> "UNKNOWN · luồng sự kiện lỗi, đã dừng đánh giá."
    LiveMessage.FINISHED -> "Đã kết thúc phiên."
}

fun phaseText(phase: MotionPhase?): String = when (phase) {
    MotionPhase.STANDING -> "Đứng"
    MotionPhase.DESCENDING -> "Xuống"
    MotionPhase.BOTTOM -> "Đáy"
    MotionPhase.ASCENDING -> "Lên"
    MotionPhase.UNKNOWN, null -> "UNKNOWN"
}

/**
 * Last completed repetition on the live screen: measured depth/tempo, then C1/C2 against the
 * personal template. Without a template C1/C2 stay UNKNOWN (said explicitly).
 */
fun lastRepText(rep: RepReport?, hasTemplate: Boolean): String {
    val criteria = if (!hasTemplate) "C1/C2 UNKNOWN (chưa có mẫu)" else listOf(
        HistoryText.criterion("C1", CriterionRecord.of(rep?.depth)) ?: "C1 UNKNOWN",
        HistoryText.criterion("C2", CriterionRecord.of(rep?.tempo)) ?: "C2 UNKNOWN",
    ).joinToString(" · ")
    val m = rep?.measurement ?: return if (hasTemplate) "Chưa có lần hoàn tất · đánh giá theo mẫu cá nhân" else criteria
    return "Lần #${rep.ordinal}: gối ${m.minKneeDeg.toInt()}° · xuống ${HistoryText.seconds(m.descentMs)} · " +
        "lên ${HistoryText.seconds(m.ascentMs)} · $criteria"
}

fun legName(side: ObservedSide): String = when (side) {
    ObservedSide.LEFT -> "trái"
    ObservedSide.RIGHT -> "phải"
}

private fun visibility(v: Double?): String = v?.let { "%.2f".format(java.util.Locale.ROOT, it).replace('.', ',') } ?: "?"

/** Which leg the session reads (DV14) and why, chosen once at calibration. */
fun sideText(choice: SideChoice?): String {
    if (choice == null) return "Chân đang đọc: chưa chọn (chọn lúc hiệu chỉnh)"
    val leg = legName(choice.side)
    val values = "trái ${visibility(choice.leftMeanVisibility)} · phải ${visibility(choice.rightMeanVisibility)}"
    return when (choice.reason) {
        SideReason.FIXED -> "Chân đang đọc: $leg (cố định)"
        SideReason.CLEARER_SIDE -> "Chân đang đọc: $leg (rõ hơn: $values)"
        SideReason.SMALL_DIFFERENCE_DEFAULT_LEFT -> "Chân đang đọc: $leg (hai bên rõ gần như nhau: $values)"
    }
}

/**
 * A template built on the other leg is not scored (CycleAssessor gives no C1/C2); say so
 * instead of leaving C1/C2 silently UNKNOWN. Null when there is nothing to block.
 */
fun templateSideBlockText(template: SquatTemplate?, sessionSide: ObservedSide?): String? {
    if (template == null || sessionSide == null || template.side == sessionSide) return null
    return "Mẫu C1/C2 dựng từ chân ${legName(template.side)}, phiên này đọc chân ${legName(sessionSide)}: " +
        "không chấm C1/C2. Quay đúng phía của mẫu, hoặc dựng mẫu mới từ một phiên quay phía này."
}
