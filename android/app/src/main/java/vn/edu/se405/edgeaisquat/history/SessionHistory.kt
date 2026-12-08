package vn.edu.se405.edgeaisquat.history

import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import vn.edu.se405.edgeaisquat.domain.assessment.Criteria
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackCommand
import vn.edu.se405.edgeaisquat.domain.contract.PlaybackStatus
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
 * when the session had no template. [segmentOrdinal] is the analysis segment the repetition
 * belongs to (1-based); 0 means unknown (records from the old file format).
 */
data class RepRecord(
    val ordinal: Int,
    val outcome: RepOutcome,
    val offsetMs: Long,
    val reason: String,
    val measurement: RepMeasurement? = null,
    val c1: CriterionRecord? = null,
    val c2: CriterionRecord? = null,
    val segmentOrdinal: Int = 0,
)

/** One segment close. Reason is the SessionController end reason. */
data class SegmentRecord(val ordinal: Int, val offsetMs: Long, val reason: String)

/**
 * One feedback command the session asked to play. [playbackStatus] is a PlaybackStatus name:
 * PENDING until the player reported back, then PLAYED (audio API called) or CANCELLED.
 * [repOrdinal]/[criterionId] link a corrective cue to the C1/C2 assessment it came from;
 * status prompts (tracking lost, paused, counts) have no assessment.
 */
data class FeedbackRecord(
    val eventId: String,
    val messageKey: String,
    val requestedOffsetMs: Long,
    val playbackStatus: String = PlaybackStatus.PENDING.name,
    val startedOffsetMs: Long? = null,
    val repOrdinal: Int? = null,
    val criterionId: String? = null,
)

/**
 * Minimal stored result of a session. No images, video or keypoints. [c1c2Status] says
 * which template (if any) C1/C2 were assessed against; [templateVersionId] is that stored
 * template version, and [template] its content when read back from storage, so an old
 * session keeps showing the version it was assessed with after the active template changes.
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
    val templateVersionId: String? = null,
    val finished: Boolean = true,
    val feedback: List<FeedbackRecord> = emptyList(),
    val segmentStarts: Map<Int, Long> = emptyMap(),
    val template: SquatTemplate? = null,
    /** The leg the session read (DV14). Null for sessions saved before DV14: those read LEFT. */
    val side: SideChoice? = null,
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
    private val templateVersionId: String? = null,
    private val nowMonoMs: () -> Long,
) : LiveOutputSink {
    private val reps = mutableListOf<RepRecord>()
    private val pending = HashMap<String, RepReport>()
    private val segments = mutableListOf<SegmentRecord>()
    private val feedback = mutableListOf<FeedbackRecord>()
    /** Session segment id -> 1-based ordinal, in the order segments were first seen. */
    private val segmentOrdinals = LinkedHashMap<String, Int>()
    private val segmentStarts = LinkedHashMap<Int, Long>()
    /** Pipeline repetition id -> stored ordinal, to link feedback to its repetition. */
    private val repOrdinals = HashMap<String, Int>()
    private var finished = false
    private var side: SideChoice? = null

    private fun offset() = (nowMonoMs() - startedMonoMs).coerceAtLeast(0)

    private fun segmentOrdinal(segmentId: String, offset: Long): Int = segmentOrdinals.getOrPut(segmentId) {
        (segmentOrdinals.size + 1).also { segmentStarts[it] = offset }
    }

    /** The leg is chosen once per session; a later report cannot change it. */
    override fun onSideChosen(choice: SideChoice) {
        if (!finished && side == null) side = choice
    }

    override fun onRepetition(report: RepReport) {
        if (!finished) pending[report.repetitionId] = report
    }

    override fun deliver(outputs: List<PipelineOutput>, snapshot: SessionSnapshot) {
        if (finished) return
        val offset = offset()
        snapshot.segmentId?.let { segmentOrdinal(it, offset) }
        for (output in outputs) {
            val effect = (output as? PipelineOutput.Effect)?.effect ?: continue
            when (effect) {
                is SessionEffect.RepetitionCompleted -> {
                    val report = pending.remove(effect.repetitionId)
                    val ordinal = reps.size + 1
                    repOrdinals[effect.repetitionId] = ordinal
                    reps += RepRecord(ordinal, RepOutcome.COMPLETED, offset, "", report?.measurement,
                        CriterionRecord.of(report?.depth), CriterionRecord.of(report?.tempo),
                        segmentOrdinal(effect.segmentId, offset))
                }
                is SessionEffect.RepetitionInterrupted -> reps += RepRecord(reps.size + 1, RepOutcome.INTERRUPTED, offset,
                    effect.reason.name, segmentOrdinal = segmentOrdinal(effect.segmentId, offset))
                is SessionEffect.SegmentClosed ->
                    segments += SegmentRecord(segmentOrdinal(effect.segmentId, offset), offset, effect.reason.name)
            }
        }
    }

    /**
     * Records feedback commands as they are issued (same worker, after [deliver]). A command
     * whose key is the DEVIATION reason of [lastRep]'s C1 (else C2) is linked to it.
     */
    fun onFeedbackRequested(commands: List<FeedbackCommand>, lastRep: RepReport?) {
        if (finished || commands.isEmpty()) return
        val offset = offset()
        val repOrdinal = lastRep?.let { repOrdinals[it.repetitionId] }
        fun AssessmentEvent?.deviationReason() = this?.takeIf { it.result == AssessmentResult.DEVIATION }?.reason
        for (command in commands) {
            val criterion = when {
                repOrdinal == null -> null
                lastRep.depth.deviationReason() == command.messageKey -> Criteria.DEPTH
                lastRep.tempo.deviationReason() == command.messageKey -> Criteria.TEMPO
                else -> null
            }
            feedback += FeedbackRecord(command.eventId, command.messageKey, offset,
                repOrdinal = repOrdinal.takeIf { criterion != null }, criterionId = criterion)
        }
    }

    /** Player result for one command: [played] means the audio API was called. */
    fun onPlayback(eventId: String, played: Boolean) {
        if (finished) return
        val index = feedback.indexOfFirst { it.eventId == eventId }
        if (index < 0) return
        feedback[index] = feedback[index].copy(
            playbackStatus = (if (played) PlaybackStatus.PLAYED else PlaybackStatus.CANCELLED).name,
            startedOffsetMs = if (played) offset() else null,
        )
    }

    /** True once any repetition (completed or interrupted) was recorded. */
    val hasActivity: Boolean get() = reps.isNotEmpty()

    /** Builds the record once; later calls return null so it is never saved twice. */
    fun finish(): SessionRecord? {
        if (finished) return null
        finished = true
        return build(done = true)
    }

    /** Record so far, e.g. to save when the app goes to background; saving again replaces it. */
    fun current(): SessionRecord = build(done = finished)

    private fun build(done: Boolean) = SessionRecord(
        sessionId, methodId, configStatus, startedWallMs, offset(),
        reps.count { it.outcome == RepOutcome.COMPLETED }, reps.count { it.outcome == RepOutcome.INTERRUPTED },
        reps.toList(), segments.toList(), c1c2Status, templateVersionId, done, feedback.toList(), segmentStarts.toMap(),
        side = side,
    )
}

/**
 * Legacy file store (before Room): one tab-separated file per session in [directory]. The
 * app now stores history in Room (history.room) and only reads these files once to import
 * them; the codec is kept for that import and its tests.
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
