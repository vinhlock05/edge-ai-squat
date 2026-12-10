package vn.edu.se405.edgeaisquat.history

import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.Criteria
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackCommand
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.PipelineOutput
import vn.edu.se405.edgeaisquat.domain.session.RepReport
import vn.edu.se405.edgeaisquat.domain.session.SegmentEndReason
import vn.edu.se405.edgeaisquat.domain.session.SessionEffect
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

/** C04: the recorder links repetitions to segments and feedback to the assessment it came from. */
class RecorderFeedbackTest {
    private val token = SessionToken("s1", "seg-a", 1)
    private var now = 0L

    private fun event(criterion: String, result: AssessmentResult, reason: String) =
        AssessmentEvent("e-$criterion", criterion, AssessmentScope.CYCLE, result, reason, 1, 1, 2, token)

    private fun command(id: String, key: String) = FeedbackCommand(id, token, key, FeedbackPriority.NORMAL, 10_000)

    private fun snapshot(segment: String?) = SessionSnapshot("s1", SessionState.ACTIVE, segment, 1, 0, null)

    private val shallow = RepReport("r1", 1, RepMeasurement("r1", 120.0, 1000, 900),
        event(Criteria.DEPTH, AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW),
        event(Criteria.TEMPO, AssessmentResult.MATCH, AssessmentReasons.OK))

    private fun recorder() = SessionHistoryRecorder("s1", "B0:demo", "NOT_LOCKED", 1, 0,
        SessionRecord.personalTemplate("tpl-1"), "tpl-1") { now }

    @Test fun correctiveCueIsLinkedToTheDeviatingCriterionAndStatusPromptsAreNot() {
        val r = recorder()
        now = 1000
        r.onRepetition(shallow)
        r.deliver(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted("r1", "seg-a"))), snapshot("seg-a"))
        r.onFeedbackRequested(listOf(command("fb-1", "rep_completed:1"), command("fb-2", AssessmentReasons.TOO_SHALLOW)), shallow)
        now = 1200
        r.onPlayback("fb-2", played = true)
        r.onPlayback("fb-1", played = false)
        val record = requireNotNull(r.finish())
        assertEquals("tpl-1", record.templateVersionId)
        val (count, cue) = record.feedback
        assertNull(count.criterionId)
        assertEquals("CANCELLED", count.playbackStatus)
        assertEquals(Criteria.DEPTH, cue.criterionId)
        assertEquals(1, cue.repOrdinal)
        assertEquals("PLAYED", cue.playbackStatus)
        assertEquals(1000L, cue.requestedOffsetMs)
        assertEquals(1200L, cue.startedOffsetMs)
    }

    @Test fun repetitionsKeepTheirSegmentAndSegmentsTheirStart() {
        val r = recorder()
        now = 500
        r.deliver(emptyList(), snapshot("seg-a"))
        now = 2000
        r.deliver(listOf(PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("r1", "seg-a", SegmentEndReason.LOST)),
            PipelineOutput.Effect(SessionEffect.SegmentClosed("seg-a", SegmentEndReason.LOST))), snapshot(null))
        now = 6000
        r.deliver(emptyList(), snapshot("seg-b"))
        now = 8000
        r.deliver(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted("r2", "seg-b"))), snapshot("seg-b"))
        val record = r.current()
        assertFalse(record.finished)
        assertEquals(listOf(1, 2), record.reps.map { it.segmentOrdinal })
        assertEquals(mapOf(1 to 500L, 2 to 6000L), record.segmentStarts)
        assertEquals(listOf(SegmentRecord(1, 2000, "LOST")), record.segments)
        assertTrue(requireNotNull(r.finish()).finished)
    }

    @Test fun chosenSideIsKeptOnTheRecordAndFirstChoiceWins() {
        val r = recorder()
        val right = SideChoice(ObservedSide.RIGHT, SideReason.CLEARER_SIDE, .45, .97, 6)
        r.onSideChosen(right)
        r.onSideChosen(SideChoice(ObservedSide.LEFT, SideReason.CLEARER_SIDE, .97, .45, 6))
        assertEquals(right, r.current().side)
        assertEquals(right, requireNotNull(r.finish()).side)
    }
}
