package vn.edu.se405.edgeaisquat.ui.session

import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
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
