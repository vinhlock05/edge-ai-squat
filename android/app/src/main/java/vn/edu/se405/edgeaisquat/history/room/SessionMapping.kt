package vn.edu.se405.edgeaisquat.history.room

import java.security.MessageDigest
import org.json.JSONObject
import vn.edu.se405.edgeaisquat.domain.assessment.Criteria
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import vn.edu.se405.edgeaisquat.history.CriterionRecord
import vn.edu.se405.edgeaisquat.history.FeedbackRecord
import vn.edu.se405.edgeaisquat.history.RepOutcome
import vn.edu.se405.edgeaisquat.history.RepRecord
import vn.edu.se405.edgeaisquat.history.SegmentRecord
import vn.edu.se405.edgeaisquat.history.SessionRecord

/** Template content as stored in template_version.templateJson; derived numbers only. */
object TemplateJson {
    const val SCHEMA = "squat-template-v1"

    fun encode(t: SquatTemplate): String = JSONObject()
        .put("schema", SCHEMA)
        .put("templateId", t.templateId)
        .put("status", t.status.name)
        .put("side", t.side.name)
        .put("maxBottomKneeDeg", t.maxBottomKneeDeg)
        .put("descentMinMs", t.descentMs.first)
        .put("descentMaxMs", t.descentMs.last)
        .put("ascentMinMs", t.ascentMs.first)
        .put("ascentMaxMs", t.ascentMs.last)
        .put("referenceRepetitions", t.referenceRepetitions)
        .put("source", t.source)
        .toString()

    fun decode(json: String): SquatTemplate {
        val o = JSONObject(json)
        require(o.getString("schema") == SCHEMA) { "unknown template schema" }
        return SquatTemplate(
            o.getString("templateId"), TemplateStatus.valueOf(o.getString("status")), ObservedSide.valueOf(o.getString("side")),
            o.getDouble("maxBottomKneeDeg"), o.getLong("descentMinMs")..o.getLong("descentMaxMs"),
            o.getLong("ascentMinMs")..o.getLong("ascentMaxMs"), o.getInt("referenceRepetitions"), o.getString("source"),
        )
    }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

/**
 * SessionRecord <-> Room rows. Row ids are derived from the session id and ordinals, so
 * saving the same session again produces the same ids.
 */
object SessionMapping {
    const val EXERCISE_ID = "squat"
    const val CONFIG_SCHEMA = "session-config-v1"
    const val SCOPE_CYCLE = "CYCLE"
    const val FINISHED = "FINISHED"
    const val IN_PROGRESS = "IN_PROGRESS"

    val squat = ExerciseDefinitionEntity(EXERCISE_ID, "Squat", "SIDE", "squat-side-v1")

    fun segmentId(sessionId: String, ordinal: Int) = "$sessionId:g$ordinal"
    fun repetitionId(sessionId: String, ordinal: Int) = "$sessionId:r$ordinal"
    fun assessmentId(sessionId: String, repOrdinal: Int, criterion: String) = "$sessionId:r$repOrdinal:$criterion"
    fun eventId(sessionId: String, eventId: String) = "$sessionId:$eventId"

    fun templateRow(t: SquatTemplate, createdAtEpochMs: Long): TemplateVersionEntity {
        val json = TemplateJson.encode(t)
        return TemplateVersionEntity(t.templateId, EXERCISE_ID, TemplateJson.sha256(json), json, t.source, createdAtEpochMs)
    }

    /** Segment of a repetition; old records without one use the closes before it. */
    private fun repSegment(rep: RepRecord, closes: List<SegmentRecord>): Int =
        if (rep.segmentOrdinal > 0) rep.segmentOrdinal else 1 + closes.count { it.offsetMs < rep.offsetMs }

    fun toRows(r: SessionRecord): SessionRows {
        val sid = r.sessionId
        val closes = r.segments.associateBy { it.ordinal }
        val repSegments = r.reps.associate { it.ordinal to repSegment(it, r.segments) }
        val segmentCount = maxOf(1, r.segments.maxOfOrNull { it.ordinal } ?: 0, repSegments.values.maxOrNull() ?: 0)
        val segments = (1..segmentCount).map { n ->
            val start = r.segmentStarts[n] ?: closes[n - 1]?.offsetMs ?: 0L
            AnalysisSegmentEntity(segmentId(sid, n), sid, n, start, closes[n]?.offsetMs, closes[n]?.reason)
        }
        val reps = r.reps.map { rep ->
            val m = rep.measurement
            RepetitionResultEntity(repetitionId(sid, rep.ordinal), sid, segmentId(sid, repSegments.getValue(rep.ordinal)),
                rep.ordinal, null, rep.offsetMs, rep.outcome.name, rep.reason, m?.repetitionId, m?.minKneeDeg,
                m?.descentMs, m?.ascentMs)
        }
        val assessments = r.reps.flatMap { rep ->
            listOfNotNull(
                rep.c1?.let { assessment(sid, rep, Criteria.DEPTH, it, rep.measurement?.minKneeDeg, "deg") },
                rep.c2?.let { assessment(sid, rep, Criteria.TEMPO, it, null, null) },
            )
        }
        val assessmentIds = assessments.map { it.assessmentId }.toSet()
        val feedback = r.feedback.map { f ->
            val linked = if (f.repOrdinal != null && f.criterionId != null) assessmentId(sid, f.repOrdinal, f.criterionId) else null
            FeedbackEventEntity(eventId(sid, f.eventId), sid, linked?.takeIf { it in assessmentIds }, f.messageKey,
                f.playbackStatus, f.requestedOffsetMs, f.startedOffsetMs)
        }
        val config = JSONObject()
            .put("schema", CONFIG_SCHEMA)
            .put("exerciseId", EXERCISE_ID)
            .put("methodId", r.methodId)
            .put("configStatus", r.configStatus)
            .put("c1c2Status", r.c1c2Status)
            .apply { r.side?.let { put("observedSide", sideJson(it)) } }
            .toString()
        val session = WorkoutSessionEntity(sid, r.templateVersionId, r.startedWallMs, r.durationMs, config,
            if (r.finished) FINISHED else IN_PROGRESS)
        return SessionRows(session, segments, reps, assessments, feedback)
    }

    /** DV14: the session's leg and why, kept in the config snapshot (no schema change). */
    private fun sideJson(c: SideChoice): JSONObject = JSONObject()
        .put("side", c.side.name)
        .put("reason", c.reason.name)
        .put("leftMeanVisibility", c.leftMeanVisibility ?: JSONObject.NULL)
        .put("rightMeanVisibility", c.rightMeanVisibility ?: JSONObject.NULL)
        .put("frames", c.frames)

    private fun sideFrom(o: JSONObject): SideChoice = SideChoice(
        ObservedSide.valueOf(o.getString("side")), SideReason.valueOf(o.getString("reason")),
        o.optDouble("leftMeanVisibility").takeUnless { it.isNaN() },
        o.optDouble("rightMeanVisibility").takeUnless { it.isNaN() },
        o.getInt("frames"),
    )

    private fun assessment(sid: String, rep: RepRecord, criterion: String, c: CriterionRecord, value: Double?, unit: String?) =
        CriterionAssessmentEntity(assessmentId(sid, rep.ordinal, criterion), sid, repetitionId(sid, rep.ordinal), SCOPE_CYCLE,
            criterion, c.result.name, value, unit, c.reason, null, null)

    fun fromRows(rows: SessionRows, template: SquatTemplate?): SessionRecord {
        val s = rows.session
        val sid = s.sessionId
        val config = JSONObject(s.configSnapshotJson)
        val segmentOrdinals = rows.segments.associate { it.segmentId to it.ordinal }
        val criteria = rows.assessments.filter { it.repetitionId != null }
            .associate { (it.repetitionId!! to it.criterionId) to CriterionRecord(AssessmentResult.valueOf(it.status), it.reason) }
        val reps = rows.repetitions.map { e ->
            val measurement = if (e.sourceRepetitionId != null && e.minKneeDeg != null && e.descentMs != null && e.ascentMs != null) {
                RepMeasurement(e.sourceRepetitionId, e.minKneeDeg, e.descentMs, e.ascentMs)
            } else null
            RepRecord(e.ordinal, RepOutcome.valueOf(e.completionStatus), e.endOffsetMs, e.reason, measurement,
                criteria[e.repetitionId to Criteria.DEPTH], criteria[e.repetitionId to Criteria.TEMPO],
                segmentOrdinals[e.segmentId] ?: 0)
        }
        val repOrdinals = rows.repetitions.associate { it.repetitionId to it.ordinal }
        val assessmentsById = rows.assessments.associateBy { it.assessmentId }
        val feedback = rows.feedback.map { f ->
            val a = f.assessmentId?.let(assessmentsById::get)
            FeedbackRecord(f.eventId.removePrefix("$sid:"), f.messageKey, f.requestedOffsetMs, f.playbackStatus,
                f.startedOffsetMs, a?.repetitionId?.let(repOrdinals::get), a?.criterionId)
        }
        val segments = rows.segments.mapNotNull { g ->
            g.endOffsetMs?.let { SegmentRecord(g.ordinal, it, g.closeReason.orEmpty()) }
        }
        return SessionRecord(
            sid, config.optString("methodId"), config.optString("configStatus"), s.startedAtEpochMs, s.durationMs,
            reps.count { it.outcome == RepOutcome.COMPLETED }, reps.count { it.outcome == RepOutcome.INTERRUPTED },
            reps, segments, config.optString("c1c2Status", SessionRecord.NO_TEMPLATE), s.templateVersionId,
            s.completionStatus == FINISHED, feedback, rows.segments.associate { it.ordinal to it.startOffsetMs }, template,
            config.optJSONObject("observedSide")?.let(::sideFrom),
        )
    }
}
