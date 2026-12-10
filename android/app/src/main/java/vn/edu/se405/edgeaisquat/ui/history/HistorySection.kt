package vn.edu.se405.edgeaisquat.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateBuilder
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.PlaybackStatus
import vn.edu.se405.edgeaisquat.history.CriterionRecord
import vn.edu.se405.edgeaisquat.history.RepOutcome
import vn.edu.se405.edgeaisquat.history.RepRecord
import vn.edu.se405.edgeaisquat.history.SessionRecord
import vn.edu.se405.edgeaisquat.ui.session.legName
import vn.edu.se405.edgeaisquat.ui.session.sideText

/** Text helpers kept pure so they can be unit-tested. */
object HistoryText {
    fun duration(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun seconds(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000.0)

    fun summary(r: SessionRecord): String =
        "${r.methodId} · ${r.completed} lần hoàn tất · ${r.interrupted} lần gián đoạn · ${duration(r.durationMs)}"

    /** Neutral wording relative to the template, never "correct"/"wrong". */
    fun criterion(label: String, c: CriterionRecord?): String? = when {
        c == null -> null
        c.result == AssessmentResult.MATCH -> "$label trong mẫu"
        c.result == AssessmentResult.UNKNOWN -> "$label chưa xác định"
        else -> "$label ${reasonText(c.reason)}"
    }

    fun reasonText(reason: String): String = when (reason) {
        AssessmentReasons.TOO_SHALLOW -> "nông hơn mẫu"
        AssessmentReasons.DESCENT_TOO_FAST -> "xuống nhanh hơn mẫu"
        AssessmentReasons.DESCENT_TOO_SLOW -> "xuống chậm hơn mẫu"
        AssessmentReasons.ASCENT_TOO_FAST -> "lên nhanh hơn mẫu"
        AssessmentReasons.ASCENT_TOO_SLOW -> "lên chậm hơn mẫu"
        else -> "lệch mẫu"
    }

    fun repLine(rep: RepRecord): String = when (rep.outcome) {
        RepOutcome.INTERRUPTED -> "#${rep.ordinal} gián đoạn lúc ${duration(rep.offsetMs)} (${rep.reason}) · không tính"
        RepOutcome.COMPLETED -> buildList {
            add("#${rep.ordinal} hoàn tất lúc ${duration(rep.offsetMs)}")
            rep.measurement?.let {
                add("gối ${it.minKneeDeg.toInt()}° · xuống ${seconds(it.descentMs)} · lên ${seconds(it.ascentMs)}")
            }
            criterion("C1", rep.c1)?.let(::add)
            criterion("C2", rep.c2)?.let(::add)
        }.joinToString(" · ")
    }

    fun template(t: SquatTemplate): String =
        "Mẫu cá nhân (${t.referenceRepetitions} lần): gối ≤ ${t.maxBottomKneeDeg.toInt()}° · " +
            "xuống ${seconds(t.descentMs.first)}–${seconds(t.descentMs.last)} · lên ${seconds(t.ascentMs.first)}–${seconds(t.ascentMs.last)}"

    /** The template version this session was assessed with, even if the active one changed since. */
    fun assessedWith(r: SessionRecord): String = when {
        r.template != null && r.side != null && r.template.side != r.side.side ->
            "Mẫu dựng từ chân ${legName(r.template.side)}, phiên đọc chân ${legName(r.side.side)}: không chấm C1/C2"
        r.template != null -> "Chấm theo ${template(r.template).replaceFirstChar { it.lowercase() }}"
        r.c1c2Status == SessionRecord.NO_TEMPLATE -> "Không có mẫu: C1/C2 là UNKNOWN"
        else -> "C1/C2: ${r.c1c2Status}"
    }

    /** Sessions saved before DV14 have no stored side; they always read the left leg. */
    fun side(r: SessionRecord): String = r.side?.let(::sideText)?.replace("Chân đang đọc", "Chân đã đọc")
        ?: "Chân đã đọc: trái (cố định, trước khi tự chọn bên)"

    fun feedbackSummary(r: SessionRecord): String? = if (r.feedback.isEmpty()) null else
        "${r.feedback.size} lời nhắc · ${r.feedback.count { it.playbackStatus == PlaybackStatus.PLAYED.name }} đã phát"
}

/**
 * C04: minimal history list; tap a session to see its repetition timeline. A session with
 * enough measured repetitions can become the PERSONAL C1/C2 template (not a validated one).
 * Template buttons are hidden while [templateLocked] (a session with repetitions is open).
 */
@Composable
fun HistorySection(
    records: List<SessionRecord>,
    activeTemplate: SquatTemplate? = null,
    templateLocked: Boolean = false,
    onUseAsTemplate: (SessionRecord) -> Unit = {},
    onClearTemplate: () -> Unit = {},
) {
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("vi-VN"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Lịch sử phiên", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (activeTemplate != null) {
            Text(HistoryText.template(activeTemplate), style = MaterialTheme.typography.bodySmall)
            if (!templateLocked) TextButton(onClick = onClearTemplate) { Text("Bỏ mẫu (C1/C2 về UNKNOWN)") }
        } else {
            Text("Chưa có mẫu: C1/C2 là UNKNOWN. Chọn một phiên tập chuẩn (≥ ${TemplateBuilder.MIN_REFERENCE_REPS} lần) làm mẫu.",
                style = MaterialTheme.typography.bodySmall)
        }
        if (records.isEmpty()) Text("Chưa có phiên nào được lưu.", style = MaterialTheme.typography.bodyMedium)
        records.forEach { r ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == r.sessionId) null else r.sessionId }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(dateFormat.format(Date(r.startedWallMs)), fontWeight = FontWeight.SemiBold)
                    Text(HistoryText.summary(r), style = MaterialTheme.typography.bodyMedium)
                    if (expanded == r.sessionId) {
                        Text("Cấu hình ${r.configStatus}", style = MaterialTheme.typography.bodySmall)
                        Text(HistoryText.assessedWith(r), style = MaterialTheme.typography.bodySmall)
                        Text(HistoryText.side(r), style = MaterialTheme.typography.bodySmall)
                        HistoryText.feedbackSummary(r)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        r.reps.forEach { Text(HistoryText.repLine(it), style = MaterialTheme.typography.bodySmall) }
                        if (!templateLocked && r.referenceMeasurements.size >= TemplateBuilder.MIN_REFERENCE_REPS) {
                            OutlinedButton(onClick = { onUseAsTemplate(r) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Dùng phiên này làm mẫu (${r.referenceMeasurements.size} lần)")
                            }
                        }
                    }
                }
            }
        }
    }
}
