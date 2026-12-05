package vn.edu.se405.edgeaisquat.history

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.session.LiveOutputSink
import vn.edu.se405.edgeaisquat.domain.session.PipelineOutput
import vn.edu.se405.edgeaisquat.domain.session.RepReport
import vn.edu.se405.edgeaisquat.domain.session.SessionEffect
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot

enum class RepOutcome { COMPLETED, INTERRUPTED }

/** Stored C1 or C2 result of one repetition. */
data class CriterionRecord(val result: AssessmentResult, val reason: String) {
    companion object {
        fun of(event: AssessmentEvent?) = event?.let { CriterionRecord(it.result, it.reason) }
    }
}

/**
 * One repetition outcome. offsetMs is app-monotonic time since the session started.
 * [measurement] (completed reps only) is derived numbers, not keypoints; [c1]/[c2] are null
 * when the session had no template.
 */
data class RepRecord(
    val ordinal: Int,
    val outcome: RepOutcome,
    val offsetMs: Long,
    val reason: String,
    val measurement: RepMeasurement? = null,
    val c1: CriterionRecord? = null,
    val c2: CriterionRecord? = null,
)

/** One segment close. Reason is the SessionController end reason. */
data class SegmentRecord(val ordinal: Int, val offsetMs: Long, val reason: String)

/**
 * Minimal stored result of a session. No images, video or keypoints. [c1c2Status] says
 * which template (if any) C1/C2 were assessed against.
 */
data class SessionRecord(
    val sessionId: String,
    val methodId: String,
    val configStatus: String,
    val startedWallMs: Long,
    val durationMs: Long,
    val completed: Int,
    val interrupted: Int,
    val reps: List<RepRecord>,
    val segments: List<SegmentRecord>,
    val c1c2Status: String = NO_TEMPLATE,
) {
    /** Completed repetitions that carry measurements, usable as template references. */
    val referenceMeasurements: List<RepMeasurement>
        get() = reps.filter { it.outcome == RepOutcome.COMPLETED }.mapNotNull { it.measurement }

    companion object {
        const val NO_TEMPLATE = "UNKNOWN_NO_VALIDATED_TEMPLATE"
        fun personalTemplate(templateId: String) = "PERSONAL_TEMPLATE:$templateId"
    }
}

/**
 * C04: collects effects in order from the ordered pipeline (as a LiveOutputSink) and builds
 * a SessionRecord when the session ends. Effects are counted once each; ordinals are unique
 * per session. Single-threaded (runs on the coordinator worker).
 */
class SessionHistoryRecorder(
    private val sessionId: String,
    private val methodId: String,
    private val configStatus: String,
    private val startedWallMs: Long,
    private val startedMonoMs: Long,
    private val c1c2Status: String = SessionRecord.NO_TEMPLATE,
    private val nowMonoMs: () -> Long,
) : LiveOutputSink {
    private val reps = mutableListOf<RepRecord>()
    private val pending = HashMap<String, RepReport>()
    private val segments = mutableListOf<SegmentRecord>()
    private var finished = false

    override fun onRepetition(report: RepReport) {
        if (!finished) pending[report.repetitionId] = report
    }

    override fun deliver(outputs: List<PipelineOutput>, snapshot: SessionSnapshot) {
        if (finished) return
        val offset = (nowMonoMs() - startedMonoMs).coerceAtLeast(0)
        for (output in outputs) {
            val effect = (output as? PipelineOutput.Effect)?.effect ?: continue
            when (effect) {
                is SessionEffect.RepetitionCompleted -> {
                    val report = pending.remove(effect.repetitionId)
                    reps += RepRecord(reps.size + 1, RepOutcome.COMPLETED, offset, "", report?.measurement,
                        CriterionRecord.of(report?.depth), CriterionRecord.of(report?.tempo))
                }
                is SessionEffect.RepetitionInterrupted -> reps += RepRecord(reps.size + 1, RepOutcome.INTERRUPTED, offset, effect.reason.name)
                is SessionEffect.SegmentClosed -> segments += SegmentRecord(segments.size + 1, offset, effect.reason.name)
            }
        }
    }

    /** True once any repetition (completed or interrupted) was recorded. */
    val hasActivity: Boolean get() = reps.isNotEmpty()

    /** Builds the record once; later calls return null so it is never saved twice. */
    fun finish(): SessionRecord? {
        if (finished) return null
        finished = true
        return current()
    }

    /** Record so far, e.g. to save when the app goes to background; saving again replaces it. */
    fun current(): SessionRecord {
        return SessionRecord(
            sessionId, methodId, configStatus, startedWallMs, (nowMonoMs() - startedMonoMs).coerceAtLeast(0),
            reps.count { it.outcome == RepOutcome.COMPLETED }, reps.count { it.outcome == RepOutcome.INTERRUPTED },
            reps.toList(), segments.toList(), c1c2Status,
        )
    }
}

/**
 * File store: one tab-separated file per session in [directory]. Writes go to a temp file
 * and are renamed, so a crash never leaves a half-written record; saving the same session
 * again replaces it (idempotent). Deviation from the Room design: see DESIGN_DEVIATIONS.
 */
class SessionHistoryStore(private val directory: File) {
    private val idPattern = Regex("[A-Za-z0-9_-]{1,80}")

    fun save(record: SessionRecord) {
        require(record.sessionId.matches(idPattern)) { "unsafe session id" }
        directory.mkdirs()
        val target = File(directory, "${record.sessionId}.tsv")
        val temp = File(directory, "${record.sessionId}.tmp")
        temp.writeText(encode(record), Charsets.UTF_8)
        // Replace in one step; the previous good record is never deleted first.
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Newest first. Unreadable files are skipped, not fatal. */
    fun list(): List<SessionRecord> = (directory.listFiles { f -> f.name.endsWith(".tsv") } ?: emptyArray())
        .mapNotNull { runCatching { decode(it.readText(Charsets.UTF_8)) }.getOrNull() }
        .sortedByDescending { it.startedWallMs }

    fun delete(sessionId: String) {
        if (sessionId.matches(idPattern)) File(directory, "$sessionId.tsv").delete()
    }

    companion object {
        private const val VERSION = "session-history-v2"
        /** v1 files (no measurements, no C1/C2) are still readable. */
        private const val VERSION_V1 = "session-history-v1"
        private const val NONE = "-"

        private fun criterion(c: CriterionRecord?) = c?.let { "${it.result}/${it.reason}" } ?: NONE
        private fun criterion(text: String): CriterionRecord? =
            if (text == NONE) null else CriterionRecord(AssessmentResult.valueOf(text.substringBefore('/')), text.substringAfter('/'))

        private fun repFields(r: RepRecord): List<Any> {
            val m = r.measurement
            return listOf("rep", r.ordinal, r.outcome, r.offsetMs, r.reason, m?.repetitionId ?: NONE,
                m?.minKneeDeg ?: NONE, m?.descentMs ?: NONE, m?.ascentMs ?: NONE, criterion(r.c1), criterion(r.c2))
        }

        private fun decodeRep(f: List<String>): RepRecord {
            val base = RepRecord(f[1].toInt(), RepOutcome.valueOf(f[2]), f[3].toLong(), f.getOrElse(4) { "" })
            if (f.size < 11) return base
            val measurement = if (f[5] == NONE) null else RepMeasurement(f[5], f[6].toDouble(), f[7].toLong(), f[8].toLong())
            return base.copy(measurement = measurement, c1 = criterion(f[9]), c2 = criterion(f[10]))
        }

        private fun clean(value: String) = value.replace('\t', ' ').replace('\n', ' ')

        fun encode(r: SessionRecord): String = buildString {
            appendLine(listOf(VERSION, r.sessionId, r.methodId, r.configStatus, r.startedWallMs, r.durationMs,
                r.completed, r.interrupted, r.c1c2Status).joinToString("\t") { clean(it.toString()) })
            r.reps.forEach { appendLine(repFields(it).joinToString("\t") { v -> clean(v.toString()) }) }
            r.segments.forEach { appendLine(listOf("segment", it.ordinal, it.offsetMs, it.reason).joinToString("\t") { v -> clean(v.toString()) }) }
        }

        fun decode(text: String): SessionRecord {
            val lines = text.lines().filter { it.isNotBlank() }
            val h = lines.first().split('\t')
            require(h.size == 9 && (h[0] == VERSION || h[0] == VERSION_V1)) { "unknown history format" }
            val reps = lines.drop(1).map { it.split('\t') }.filter { it[0] == "rep" }.map(::decodeRep)
            val segments = lines.drop(1).map { it.split('\t') }.filter { it[0] == "segment" }
                .map { SegmentRecord(it[1].toInt(), it[2].toLong(), it.getOrElse(3) { "" }) }
            return SessionRecord(h[1], h[2], h[3], h[4].toLong(), h[5].toLong(), h[6].toInt(), h[7].toInt(), reps, segments, h[8])
        }
    }
}
