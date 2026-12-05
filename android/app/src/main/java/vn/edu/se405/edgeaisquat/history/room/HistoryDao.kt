package vn.edu.se405.edgeaisquat.history.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/** All rows of one session, written together. */
data class SessionRows(
    val session: WorkoutSessionEntity,
    val segments: List<AnalysisSegmentEntity>,
    val repetitions: List<RepetitionResultEntity>,
    val assessments: List<CriterionAssessmentEntity>,
    val feedback: List<FeedbackEventEntity>,
)

/** Blocking DAO: callers run it off the main thread (worker or Dispatchers.IO). */
@Dao
abstract class HistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insertExercise(exercise: ExerciseDefinitionEntity): Long

    @Query("DELETE FROM exercise_definition WHERE exerciseId = :exerciseId")
    abstract fun deleteExercise(exerciseId: String): Int

    /** ABORT on a duplicate id: a template version is never replaced. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertTemplate(template: TemplateVersionEntity)

    @Query("SELECT * FROM template_version WHERE templateVersionId = :id")
    abstract fun template(id: String): TemplateVersionEntity?

    @Query("SELECT * FROM template_version WHERE templateVersionId IN (:ids)")
    abstract fun templates(ids: List<String>): List<TemplateVersionEntity>

    @Query("DELETE FROM template_version WHERE templateVersionId = :id")
    abstract fun deleteTemplate(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertSession(session: WorkoutSessionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertSegments(rows: List<AnalysisSegmentEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertRepetitions(rows: List<RepetitionResultEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertAssessments(rows: List<CriterionAssessmentEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun insertFeedback(rows: List<FeedbackEventEntity>)

    /** CASCADE removes the session's segments, repetitions, assessments and feedback. */
    @Query("DELETE FROM workout_session WHERE sessionId = :sessionId")
    abstract fun deleteSession(sessionId: String): Int

    @Query("SELECT * FROM workout_session ORDER BY startedAtEpochMs DESC LIMIT :limit")
    abstract fun sessions(limit: Int): List<WorkoutSessionEntity>

    @Query("SELECT * FROM analysis_segment WHERE sessionId IN (:ids) ORDER BY sessionId, ordinal")
    abstract fun segments(ids: List<String>): List<AnalysisSegmentEntity>

    @Query("SELECT * FROM repetition_result WHERE sessionId IN (:ids) ORDER BY sessionId, ordinal")
    abstract fun repetitions(ids: List<String>): List<RepetitionResultEntity>

    @Query("SELECT * FROM criterion_assessment WHERE sessionId IN (:ids) ORDER BY sessionId, assessmentId")
    abstract fun assessments(ids: List<String>): List<CriterionAssessmentEntity>

    @Query("SELECT * FROM feedback_event WHERE sessionId IN (:ids) ORDER BY sessionId, requestedOffsetMs, eventId")
    abstract fun feedback(ids: List<String>): List<FeedbackEventEntity>

    /** Saving a session again (pause, then finish) replaces all of its rows atomically. */
    @Transaction
    open fun replaceSession(rows: SessionRows) {
        deleteSession(rows.session.sessionId)
        insertSession(rows.session)
        insertSegments(rows.segments)
        insertRepetitions(rows.repetitions)
        insertAssessments(rows.assessments)
        insertFeedback(rows.feedback)
    }
}
