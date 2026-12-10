package vn.edu.se405.edgeaisquat.history

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import vn.edu.se405.edgeaisquat.domain.session.PipelineOutput
import vn.edu.se405.edgeaisquat.domain.session.RepReport
import vn.edu.se405.edgeaisquat.domain.session.SessionEffect
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

/** Synthetic measurements; checks per-rep history (C04) and the template store. */
class TemplateHistoryTest {
    private val snapshot = SessionSnapshot("s1", SessionState.ACTIVE, "seg", 1, 0, null)
    private val token = SessionToken("s1", "seg", 1)

    private fun event(criterion: String, result: AssessmentResult, reason: String) =
        AssessmentEvent("e-$criterion", criterion, AssessmentScope.CYCLE, result, reason, 1, 1, 2, token)

    private fun completedRecord(n: Int): SessionRecord {
        val r = SessionHistoryRecorder("s1", "B0:demo", "NOT_LOCKED", 1, 0, SessionRecord.personalTemplate("tpl-x")) { 100 }
        repeat(n) { i ->
            val id = "r$i"
            r.onRepetition(RepReport(id, i + 1, RepMeasurement(id, 90.0 + i, 1000L + i * 100, 900),
                event("C1", AssessmentResult.MATCH, AssessmentReasons.OK),
                event("C2", AssessmentResult.DEVIATION, AssessmentReasons.DESCENT_TOO_FAST)))
            r.deliver(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted(id, "seg"))), snapshot)
        }
        return requireNotNull(r.finish())
    }

    @Test fun recorderStoresMeasurementAndCriteriaOfEachCompletedRep() {
        val record = completedRecord(2)
        assertEquals("PERSONAL_TEMPLATE:tpl-x", record.c1c2Status)
        val second = record.reps[1]
        assertEquals(91.0, requireNotNull(second.measurement).minKneeDeg, 1e-9)
        assertEquals(CriterionRecord(AssessmentResult.MATCH, AssessmentReasons.OK), second.c1)
        assertEquals(CriterionRecord(AssessmentResult.DEVIATION, AssessmentReasons.DESCENT_TOO_FAST), second.c2)
    }

    @Test fun repWithoutReportKeepsNullMeasurementAndCriteria() {
        val r = SessionHistoryRecorder("s1", "B0:demo", "NOT_LOCKED", 1, 0) { 100 }
        r.deliver(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted("r1", "seg"))), snapshot)
        val rep = requireNotNull(r.finish()).reps.single()
        assertNull(rep.measurement)
        assertNull(rep.c1)
    }

    @Test fun v2RoundTripsAndV1FilesStayReadable() {
        val record = completedRecord(3)
        // The legacy file format has no segment links or segment starts (Room keeps them).
        val legacy = record.copy(reps = record.reps.map { it.copy(segmentOrdinal = 0) }, segmentStarts = emptyMap())
        assertEquals(legacy, SessionHistoryStore.decode(SessionHistoryStore.encode(record)))
        val v1 = "session-history-v1\told\tB0:x\tNOT_LOCKED\t5\t10\t1\t0\tUNKNOWN_NO_VALIDATED_TEMPLATE\n" +
            "rep\t1\tCOMPLETED\t5\t\n"
        val decoded = SessionHistoryStore.decode(v1)
        assertEquals(1, decoded.reps.size)
        assertNull(decoded.reps[0].measurement)
    }

    @Test fun templateNeedsThreeMeasuredRepsAndRoundTripsThroughTheStore() {
        assertNull(TemplateStore.fromSession(completedRecord(2)))
        val template = requireNotNull(TemplateStore.fromSession(completedRecord(3)))
        // Sessions from before DV14 have no stored side: the app always read the left leg then.
        assertEquals(ObservedSide.LEFT, template.side)
        assertEquals(TemplateStatus.PERSONAL, template.status)
        assertEquals(3, template.referenceRepetitions)
        assertEquals("session:s1:B0:demo", template.source)
        val dir = Files.createTempDirectory("tpl").toFile()
        val store = TemplateStore(java.io.File(dir, "template.tsv"))
        assertNull(store.load())
        store.save(template)
        assertEquals(template, store.load())
        java.io.File(dir, "template.tsv").writeText("garbage")
        assertNull(store.load())
        store.clear()
        assertNull(store.load())
        dir.deleteRecursively()
    }

    @Test fun templateTakesTheSideTheSessionWasCalibratedOn() {
        val right = completedRecord(3).copy(side = SideChoice(ObservedSide.RIGHT, SideReason.CLEARER_SIDE, .45, .97, 6))
        assertEquals(ObservedSide.RIGHT, requireNotNull(TemplateStore.fromSession(right)).side)
    }
}
