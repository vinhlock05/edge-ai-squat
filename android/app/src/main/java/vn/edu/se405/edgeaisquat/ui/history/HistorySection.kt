package vn.edu.se405.edgeaisquat.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import vn.edu.se405.edgeaisquat.history.RepOutcome
import vn.edu.se405.edgeaisquat.history.SessionRecord

/** Text helpers kept pure so they can be unit-tested. */
object HistoryText {
    fun duration(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun summary(r: SessionRecord): String =
        "${r.methodId} · ${r.completed} lần hoàn tất · ${r.interrupted} lần gián đoạn · ${duration(r.durationMs)}"

    fun repLine(ordinal: Int, outcome: RepOutcome, offsetMs: Long, reason: String): String = when (outcome) {
        RepOutcome.COMPLETED -> "#$ordinal hoàn tất lúc ${duration(offsetMs)}"
        RepOutcome.INTERRUPTED -> "#$ordinal gián đoạn lúc ${duration(offsetMs)} ($reason) · không tính"
    }
}

/** C04: minimal history list; tap a session to see its repetition timeline. */
@Composable
fun HistorySection(records: List<SessionRecord>) {
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("vi-VN"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Lịch sử phiên", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (records.isEmpty()) Text("Chưa có phiên nào được lưu.", style = MaterialTheme.typography.bodyMedium)
        records.forEach { r ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == r.sessionId) null else r.sessionId }) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(dateFormat.format(Date(r.startedWallMs)), fontWeight = FontWeight.SemiBold)
                    Text(HistoryText.summary(r), style = MaterialTheme.typography.bodyMedium)
                    if (expanded == r.sessionId) {
                        Text("Cấu hình ${r.configStatus} · C1/C2: UNKNOWN (chưa có mẫu đã kiểm định)",
                            style = MaterialTheme.typography.bodySmall)
                        r.reps.forEach { Text(HistoryText.repLine(it.ordinal, it.outcome, it.offsetMs, it.reason),
                            style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}
