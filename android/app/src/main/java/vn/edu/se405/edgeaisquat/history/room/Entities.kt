package vn.edu.se405.edgeaisquat.history.room

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * C04: the seven Room tables of the stage-2 design (slide 22, docs/10). Offsets are app
 * milliseconds since the session started. No table stores images, video or keypoints.
 * Composite foreign keys (sessionId, childId) make a child row point only to a parent of the
 * SAME session; a nullable part (repetitionId?, assessmentId?) makes the link optional.
 */

/** Exercise and camera profile. RESTRICT: cannot be deleted while a template refers to it. */
@Entity(tableName = "exercise_definition")
data class ExerciseDefinitionEntity(
    @PrimaryKey val exerciseId: String,
    val name: String,
    val cameraView: String,
    val profileVersion: String,
)

/**
 * One template version, immutable once inserted (a trigger rejects UPDATE). RESTRICT: cannot
 * be deleted while a session was assessed with it.
 */
@Entity(
    tableName = "template_version",
    foreignKeys = [ForeignKey(entity = ExerciseDefinitionEntity::class, parentColumns = ["exerciseId"],
        childColumns = ["exerciseId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("exerciseId")],
)
data class TemplateVersionEntity(
    @PrimaryKey val templateVersionId: String,
    val exerciseId: String,
    val contentHash: String,
    val templateJson: String,
    val source: String,
    val createdAtEpochMs: Long,
)

/** A session; [templateVersionId] is null when C1/C2 had no template (all UNKNOWN). */
@Entity(
    tableName = "workout_session",
    foreignKeys = [ForeignKey(entity = TemplateVersionEntity::class, parentColumns = ["templateVersionId"],
        childColumns = ["templateVersionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("templateVersionId"), Index("startedAtEpochMs")],
)
data class WorkoutSessionEntity(
    @PrimaryKey val sessionId: String,
    val templateVersionId: String?,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val configSnapshotJson: String,
    val completionStatus: String,
)

/** A tracking segment; closed by pause, loss or finish. Open segments have no end yet. */
@Entity(
    tableName = "analysis_segment",
    foreignKeys = [ForeignKey(entity = WorkoutSessionEntity::class, parentColumns = ["sessionId"],
        childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["sessionId", "segmentId"], unique = true), Index(value = ["sessionId", "ordinal"], unique = true)],
)
data class AnalysisSegmentEntity(
    @PrimaryKey val segmentId: String,
    val sessionId: String,
    val ordinal: Int,
    val startOffsetMs: Long,
    val endOffsetMs: Long?,
    val closeReason: String?,
)

/**
 * One completed or interrupted repetition. UNIQUE (sessionId, ordinal) and (sessionId,
 * repetitionId). [startOffsetMs] is null: the app records when a repetition ends, and its
 * descent/ascent durations are in video time, not app time.
 */
@Entity(
    tableName = "repetition_result",
    foreignKeys = [
        ForeignKey(entity = WorkoutSessionEntity::class, parentColumns = ["sessionId"],
            childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = AnalysisSegmentEntity::class, parentColumns = ["sessionId", "segmentId"],
            childColumns = ["sessionId", "segmentId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["sessionId", "ordinal"], unique = true),
        Index(value = ["sessionId", "repetitionId"], unique = true),
        Index(value = ["sessionId", "segmentId"]),
    ],
)
data class RepetitionResultEntity(
    @PrimaryKey val repetitionId: String,
    val sessionId: String,
    val segmentId: String,
    val ordinal: Int,
    val startOffsetMs: Long?,
    val endOffsetMs: Long,
    val completionStatus: String,
    val reason: String,
    val sourceRepetitionId: String?,
    val minKneeDeg: Double?,
    val descentMs: Long?,
    val ascentMs: Long?,
)

/** C1/C2 result; [repetitionId] null for a phase/session-scope assessment. */
@Entity(
    tableName = "criterion_assessment",
    foreignKeys = [
        ForeignKey(entity = WorkoutSessionEntity::class, parentColumns = ["sessionId"],
            childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = RepetitionResultEntity::class, parentColumns = ["sessionId", "repetitionId"],
            childColumns = ["sessionId", "repetitionId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index(value = ["sessionId", "assessmentId"], unique = true),
        Index(value = ["sessionId", "repetitionId"]),
    ],
)
data class CriterionAssessmentEntity(
    @PrimaryKey val assessmentId: String,
    val sessionId: String,
    val repetitionId: String?,
    val scope: String,
    val criterionId: String,
    val status: String,
    val measuredValue: Double?,
    val unit: String?,
    val reason: String,
    val evidenceOffsetMs: Long?,
    val decisionOffsetMs: Long?,
)

/** A feedback command; [assessmentId] null for status prompts (tracking lost, counts). */
@Entity(
    tableName = "feedback_event",
    foreignKeys = [
        ForeignKey(entity = WorkoutSessionEntity::class, parentColumns = ["sessionId"],
            childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = CriterionAssessmentEntity::class, parentColumns = ["sessionId", "assessmentId"],
            childColumns = ["sessionId", "assessmentId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["sessionId", "assessmentId"])],
)
data class FeedbackEventEntity(
    @PrimaryKey val eventId: String,
    val sessionId: String,
    val assessmentId: String?,
    val messageKey: String,
    val playbackStatus: String,
    val requestedOffsetMs: Long,
    val startedOffsetMs: Long?,
)
