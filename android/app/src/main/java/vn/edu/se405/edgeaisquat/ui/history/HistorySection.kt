package vn.edu.se405.edgeaisquat.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import vn.edu.se405.edgeaisquat.ui.live.CriterionChip
import vn.edu.se405.edgeaisquat.ui.live.HudText
import vn.edu.se405.edgeaisquat.ui.live.SquatPalette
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
 * C04: history list; tap a session to see its repetition timeline. A session with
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
    val dateFormat = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.forLanguageTag("vi-VN"))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Lịch sử phiên", style = MaterialTheme.typography.titleLarge)
        TemplateCard(activeTemplate, templateLocked, onClearTemplate)
        if (records.isEmpty()) {
            Text("Chưa có phiên nào được lưu.", style = MaterialTheme.typography.bodyMedium, color = SquatPalette.Muted)
        }
        records.forEach { r ->
            val open = expanded == r.sessionId
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SquatPalette.PanelHigh,
                modifier = Modifier.fillMaxWidth().clickable { expanded = if (open) null else r.sessionId },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dateFormat.format(Date(r.startedWallMs)), style = MaterialTheme.typography.titleMedium)
                            Text("${r.methodId} · ${HistoryText.duration(r.durationMs)}",
                                style = MaterialTheme.typography.bodySmall, color = SquatPalette.Muted)
                        }
                        Text("${r.completed}", style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black, color = SquatPalette.Mint)
                        Spacer(Modifier.width(4.dp))
                        Text("lượt", style = MaterialTheme.typography.labelMedium, color = SquatPalette.Muted)
                    }
                    if (r.interrupted > 0) {
                        Text("${r.interrupted} lần gián đoạn (không tính)", style = MaterialTheme.typography.bodySmall,
                            color = SquatPalette.Amber)
                    }
                    if (open) {
                        Detail("Cấu hình ${r.configStatus}")
                        Detail(HistoryText.assessedWith(r))
                        Detail(HistoryText.side(r))
                        HistoryText.feedbackSummary(r)?.let { Detail(it) }
                        val hasTemplate = r.template != null && (r.side == null || r.template.side == r.side.side)
                        r.reps.forEach { RepRow(it, hasTemplate) }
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

@Composable
private fun TemplateCard(template: SquatTemplate?, locked: Boolean, onClear: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = SquatPalette.Mint.copy(alpha = 0.10f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Mẫu C1/C2", style = MaterialTheme.typography.labelLarge, color = SquatPalette.Mint)
            if (template != null) {
                Text(HistoryText.template(template), style = MaterialTheme.typography.bodyMedium)
                if (!locked) TextButton(onClick = onClear) { Text("Bỏ mẫu (C1/C2 về UNKNOWN)") }
            } else {
                Text("Chưa có mẫu: C1/C2 là UNKNOWN. Mở một phiên tập chuẩn (≥ ${TemplateBuilder.MIN_REFERENCE_REPS} lần) và chọn làm mẫu.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = SquatPalette.Muted)
}

@Composable
private fun RepRow(rep: RepRecord, hasTemplate: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(SquatPalette.Panel, RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("#${rep.ordinal}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(36.dp))
        if (rep.outcome == RepOutcome.INTERRUPTED) {
            Text("Gián đoạn lúc ${HistoryText.duration(rep.offsetMs)} · không tính",
                style = MaterialTheme.typography.bodySmall, color = SquatPalette.Amber)
            return@Row
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rep.measurement?.let {
                Text("gối ${it.minKneeDeg.toInt()}° · xuống ${HudText.seconds(it.descentMs)} · lên ${HudText.seconds(it.ascentMs)}",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniChip(HudText.criterion("Độ sâu", rep.c1, hasTemplate))
                MiniChip(HudText.criterion("Nhịp", rep.c2, hasTemplate))
            }
        }
    }
}

@Composable
private fun MiniChip(chip: CriterionChip) {
    val color = SquatPalette.of(chip.tone)
    Text(
        "${chip.name}: ${chip.value}",
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
