package vn.edu.se405.edgeaisquat.history.room

import android.database.SQLException
import androidx.test.core.app.ApplicationProvider
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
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
import vn.edu.se405.edgeaisquat.history.SessionHistoryStore
import vn.edu.se405.edgeaisquat.history.SessionRecord
import vn.edu.se405.edgeaisquat.history.TemplateStore

/** C04: the seven tables and their constraints (slide 22), on an in-memory database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryRoomTest {
    private lateinit var db: SquatDatabase
    private lateinit var repo: HistoryRepository
    private val pointer = object : ActiveTemplatePointer {
        var id: String? = null
        override fun get() = id
        override fun set(templateVersionId: String?) { id = templateVersionId }
    }

    private fun template(id: String, maxKnee: Double) =
        SquatTemplate(id, TemplateStatus.PERSONAL, ObservedSide.LEFT, maxKnee, 900L..1500L, 800L..1300L, 3, "session:ref:B0")

    private fun session(id: String, templateId: String?, started: Long = 1_000) = SessionRecord(
        id, "B0:demo", "NOT_LOCKED", started, 9_000, 2, 1,
        reps = listOf(
            RepRecord(1, RepOutcome.COMPLETED, 2_000, "", RepMeasurement("p1", 95.0, 1000, 900),
                CriterionRecord(AssessmentResult.MATCH, AssessmentReasons.OK),
                CriterionRecord(AssessmentResult.DEVIATION, AssessmentReasons.DESCENT_TOO_FAST), segmentOrdinal = 1),
            RepRecord(2, RepOutcome.INTERRUPTED, 3_000, "LOST", segmentOrdinal = 1),
            RepRecord(3, RepOutcome.COMPLETED, 7_000, "", RepMeasurement("p3", 128.0, 1100, 950),
                CriterionRecord(AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW),
                CriterionRecord(AssessmentResult.MATCH, AssessmentReasons.OK), segmentOrdinal = 2),
        ),
        segments = listOf(SegmentRecord(1, 3_000, "LOST")),
        c1c2Status = templateId?.let(SessionRecord::personalTemplate) ?: SessionRecord.NO_TEMPLATE,
        templateVersionId = templateId,
        feedback = listOf(
            FeedbackRecord("fb-1", "tracking_lost_recalibrate", 3_000, "PLAYED", 3_050),
            FeedbackRecord("fb-2", AssessmentReasons.TOO_SHALLOW, 7_000, "PLAYED", 7_020, repOrdinal = 3, criterionId = Criteria.DEPTH),
        ),
        segmentStarts = mapOf(1 to 0L, 2 to 5_000L),
    )

    private fun count(table: String, sessionId: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table WHERE sessionId = ?", arrayOf(sessionId))
            .use { it.moveToFirst(); it.getInt(0) }

    private val childTables = listOf("analysis_segment", "repetition_result", "criterion_assessment", "feedback_event")

    @Before fun setUp() {
        db = SquatDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repo = HistoryRepository(db, pointer) { 42 }
    }

    @After fun tearDown() = db.close()

    @Test fun sessionRoundTripsWithSegmentsCriteriaFeedbackAndTemplate() {
        repo.setActiveTemplate(template("tpl-1", 100.0))
        val saved = session("s1", "tpl-1")
        repo.saveSession(saved)
        val read = repo.listSessions().single()
        assertEquals(saved.copy(template = template("tpl-1", 100.0)), read)
        assertEquals(listOf(2, 3, 4, 2), childTables.map { count(it, "s1") })
    }

    @Test fun savingTheSameSessionAgainReplacesItsRows() {
        repo.saveSession(session("s1", null).copy(finished = false))
        repo.saveSession(session("s1", null))
        assertEquals(listOf(2, 3, 4, 2), childTables.map { count(it, "s1") })
        assertEquals(true, repo.listSessions().single().finished)
    }

    @Test fun deletingASessionCascadesToEveryChildTable() {
        repo.saveSession(session("s1", null))
        repo.saveSession(session("s2", null))
        repo.deleteSession("s1")
        assertEquals(listOf(0, 0, 0, 0), childTables.map { count(it, "s1") })
        assertEquals(listOf(2, 3, 4, 2), childTables.map { count(it, "s2") })
    }

    @Test fun templateUsedByASessionCannotBeDeletedButAnUnusedOneCan() {
        repo.saveTemplate(template("tpl-used", 100.0))
        repo.saveTemplate(template("tpl-unused", 110.0))
        repo.saveSession(session("s1", "tpl-used"))
        assertThrows(SQLException::class.java) { db.historyDao().deleteTemplate("tpl-used") }
        assertEquals(1, db.historyDao().deleteTemplate("tpl-unused"))
    }

    @Test fun exerciseWithTemplatesCannotBeDeleted() {
        repo.saveTemplate(template("tpl-1", 100.0))
        assertThrows(SQLException::class.java) { db.historyDao().deleteExercise(SessionMapping.EXERCISE_ID) }
    }

    @Test fun templateVersionIsImmutable() {
        repo.saveTemplate(template("tpl-1", 100.0))
        assertThrows(SQLException::class.java) {
            db.openHelper.writableDatabase.execSQL("UPDATE template_version SET templateJson = '{}' WHERE templateVersionId = 'tpl-1'")
        }
        assertThrows(IllegalStateException::class.java) { repo.saveTemplate(template("tpl-1", 120.0)) }
        repo.saveTemplate(template("tpl-1", 100.0)) // same content: no-op
    }

    @Test fun repetitionOrdinalIsUniqueWithinASession() {
        repo.saveSession(session("s1", null))
        val duplicate = RepetitionResultEntity("s1:extra", "s1", "s1:g1", 1, null, 9_000, "COMPLETED", "", null, null, null, null)
        assertThrows(SQLException::class.java) { db.historyDao().insertRepetitions(listOf(duplicate)) }
    }

    @Test fun assessmentCannotPointToARepetitionOfAnotherSession() {
        repo.saveSession(session("s1", null))
        repo.saveSession(session("s2", null))
        val crossed = CriterionAssessmentEntity("s2:bad", "s2", "s1:r1", "CYCLE", "C1", "MATCH", null, null, "", null, null)
        assertThrows(SQLException::class.java) { db.historyDao().insertAssessments(listOf(crossed)) }
    }

    @Test fun oldSessionKeepsTheTemplateVersionItWasAssessedWith() {
        repo.setActiveTemplate(template("tpl-old", 100.0))
        repo.saveSession(session("s-old", "tpl-old", started = 1_000))
        repo.setActiveTemplate(template("tpl-new", 85.0))
        repo.saveSession(session("s-new", "tpl-new", started = 2_000))
        repo.setActiveTemplate(null)
        val (newer, older) = repo.listSessions()
        assertEquals(85.0, requireNotNull(newer.template).maxBottomKneeDeg, 1e-9)
        assertEquals(100.0, requireNotNull(older.template).maxBottomKneeDeg, 1e-9)
        assertNull(repo.activeTemplate())
    }

    @Test fun legacyFilesAreImportedOnce() {
        val dir = Files.createTempDirectory("legacy").toFile()
        val tpl = template("tpl-file", 101.0)
        TemplateStore(java.io.File(dir, "c1c2/template.tsv")).save(tpl)
        val legacy = session("old1", null).copy(c1c2Status = SessionRecord.personalTemplate("tpl-file"),
            reps = session("old1", null).reps.map { it.copy(segmentOrdinal = 0) }, feedback = emptyList(), segmentStarts = emptyMap())
        SessionHistoryStore(java.io.File(dir, "history")).save(legacy)
        val marker = java.io.File(dir, "room-import.done")
        assertEquals(1, repo.importLegacyOnce(java.io.File(dir, "history"), java.io.File(dir, "c1c2/template.tsv"), marker))
        assertEquals(0, repo.importLegacyOnce(java.io.File(dir, "history"), java.io.File(dir, "c1c2/template.tsv"), marker))
        val read = repo.listSessions().single()
        assertEquals("tpl-file", read.templateVersionId)
        assertEquals(listOf(1, 1, 2), read.reps.map { it.segmentOrdinal })
        assertEquals(tpl, repo.activeTemplate())
    }

    @Test fun chosenSideIsStoredInTheConfigSnapshotAndReadBack() {
        val choice = SideChoice(ObservedSide.RIGHT, SideReason.SMALL_DIFFERENCE_DEFAULT_LEFT, .91, .95, 6)
        val saved = session("s1", null).copy(side = choice)
        repo.saveSession(saved)
        assertEquals(choice, repo.listSessions().single().side)
        val json = db.openHelper.readableDatabase.query("SELECT configSnapshotJson FROM workout_session WHERE sessionId = ?", arrayOf("s1"))
            .use { it.moveToFirst(); it.getString(0) }
        assertEquals("RIGHT", org.json.JSONObject(json).getJSONObject("observedSide").getString("side"))
    }

    @Test fun sessionsWithoutAStoredSideReadBackWithoutOne() {
        repo.saveSession(session("s1", null))
        assertNull(repo.listSessions().single().side)
    }
}
