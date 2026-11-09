package vn.edu.se405.edgeaisquat.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** The analyzer below is a test double. Its signals are not pose or squat results. */
class SessionPipelineTest {
    private class FakeAnalyzer : MotionAnalyzer {
        var signals: List<AnalysisSignal> = emptyList()
        var calls = 0
        var resets = 0
        var failAnalyze = false
        var failReset = false
        override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
            calls++
            if (failAnalyze) error("test analyzer failure")
            return signals
        }
        override fun reset() { resets++; if (failReset) error("test reset failure"); signals = emptyList() }
    }

    private fun pipeline(fake: FakeAnalyzer): SessionPipeline {
        var segment = 0
        return SessionPipeline(SessionController("test-session") { "segment-${++segment}" }, fake)
    }

    private fun active(pipeline: SessionPipeline) {
        assertTrue(pipeline.dispatch(SessionCommand.MARK_READY, pipeline.currentToken()).result is SessionResult.Accepted)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
    }

    private fun observation(token: SessionToken, time: Long, frame: Long = time, base: String = "camera"): PoseObservation {
        val metadata = FrameMetadata(token, frame, time, base, time, time, 640, 480, 0)
        return PoseObservation(metadata, time + 1, listOf(PoseLandmark(0, .5f, .5f, 0f)), PoseStatus.SUCCESS)
    }

    private fun event(token: SessionToken, evidenceFrame: Long = 1, id: String = "event") = AssessmentEvent(
        id, "C1", AssessmentScope.CYCLE, AssessmentResult.UNKNOWN, "test_only", evidenceFrame, 1, 2, token,
    )

    @Test
    fun activeRepetitionCompletesOnceAndDuplicateCompletionIsRejected() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        assertTrue(pipeline.observe(observation(token, 1)).accepted)
        fake.signals = listOf(AnalysisSignal.CompleteRepetition("rep"))
        val complete = pipeline.observe(observation(token, 2))
        assertEquals(listOf(SessionEffect.RepetitionCompleted("rep", token.segmentId)), complete.effects)
        val duplicate = pipeline.observe(observation(token, 3))
        assertEquals(listOf("complete_rejected"), duplicate.rejectedSignals)
        assertEquals(1, pipeline.snapshot().completedRepetitions)
    }

    @Test
    fun pauseInterruptsRepAndOldObservationCannotCrossRecovery() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val old = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("unfinished"))
        pipeline.observe(observation(old, 1))
        val paused = pipeline.dispatch(SessionCommand.PAUSE).result as SessionResult.Accepted
        assertEquals(SessionEffect.RepetitionInterrupted("unfinished", old.segmentId, SegmentEndReason.PAUSED), paused.effects.first())
        assertFalse(pipeline.observe(observation(old, 2)).accepted)
        pipeline.dispatch(SessionCommand.RESUME)
        pipeline.dispatch(SessionCommand.RECOVERY_READY, pipeline.currentToken())
        pipeline.dispatch(SessionCommand.START)
        assertFalse(pipeline.observe(observation(old, 3)).accepted)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        assertTrue(fake.resets >= 3)
    }

    @Test
    fun trackingLostRequiresCurrentTokenAndInterruptsOpenRep() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        pipeline.observe(observation(token, 1))
        val lost = pipeline.dispatch(SessionCommand.TRACKING_LOST, token).result as SessionResult.Accepted
        assertEquals(SessionEffect.RepetitionInterrupted("rep", token.segmentId, SegmentEndReason.LOST), lost.effects.first())
        assertFalse(pipeline.observe(observation(token, 2)).accepted)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test
    fun rejectsOutOfOrderDuplicateAndDifferentSourceTimebaseBeforeAnalyzer() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        assertTrue(pipeline.observe(observation(token, 10)).accepted)
        assertEquals("source_timestamp_not_increasing", pipeline.observe(observation(token, 10)).reason)
        assertEquals("source_timestamp_not_increasing", pipeline.observe(observation(token, 9)).reason)
        assertEquals("source_timebase_changed", pipeline.observe(observation(token, 11, base = "other")).reason)
        assertEquals("frame_id_not_increasing", pipeline.observe(observation(token, 11, frame = 10)).reason)
        assertEquals(1, fake.calls)
        assertTrue(pipeline.observe(observation(token, 11)).accepted)
    }

    @Test
    fun assessmentMustBelongToCurrentTokenAndCannotComeFromFutureFrame() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        val currentEvent = event(token)
        val futureEvent = event(token, evidenceFrame = 99, id = "future")
        val foreignEvent = event(token.copy(engineGeneration = token.engineGeneration + 1), id = "foreign")
        val falseIngress = currentEvent.copy(eventId = "wrong-ingress", evidenceIngressMonoMs = 0)
        fake.signals = listOf(AnalysisSignal.Assessment(currentEvent), AnalysisSignal.Assessment(futureEvent), AnalysisSignal.Assessment(foreignEvent), AnalysisSignal.Assessment(falseIngress))
        val delivered = pipeline.observe(observation(token, 1))
        assertEquals(listOf(currentEvent), delivered.assessments)
        assertEquals(listOf("assessment_rejected", "assessment_rejected", "assessment_rejected"), delivered.rejectedSignals)
    }

    @Test
    fun assessmentDecisionCannotPrecedeEvidencePoseCallback() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())

        // Frame 1 arrives at t=1; its pose callback is at t=2.
        fake.signals = listOf(AnalysisSignal.Assessment(event(token).copy(decisionMonoMs = 1)))
        val beforeEvidencePose = pipeline.observe(observation(token, 1))
        assertTrue(beforeEvidencePose.assessments.isEmpty())
        assertEquals(listOf("assessment_rejected"), beforeEvidencePose.rejectedSignals)

        // A decision about frame 1 may be delivered later, as long as it follows frame 1's callback.
        fake.signals = listOf(
            AnalysisSignal.Assessment(event(token, id = "valid-earlier-decision")),
        )
        val afterSecondPose = pipeline.observe(observation(token, 2))
        assertTrue(afterSecondPose.rejectedSignals.isEmpty())
        assertEquals(listOf("valid-earlier-decision"), afterSecondPose.assessments.map { it.eventId })
    }

    @Test
    fun assessmentAndRepetitionEffectsPreserveTheirRelativeOrder() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        val first = event(token, id = "first")
        val second = event(token, id = "second")
        fake.signals = listOf(
            AnalysisSignal.BeginRepetition("rep"),
            AnalysisSignal.Assessment(first),
            AnalysisSignal.CompleteRepetition("rep"),
            AnalysisSignal.Assessment(second),
        )
        val delivery = pipeline.observe(observation(token, 1))
        assertEquals(listOf(
            PipelineOutput.Assessment(first),
            PipelineOutput.Effect(SessionEffect.RepetitionCompleted("rep", token.segmentId)),
            PipelineOutput.Assessment(second),
        ), delivery.outputs)
        assertTrue(delivery.rejectedSignals.isEmpty())
    }

    @Test
    fun analyzerFailureInterruptsRepAndDoesNotReportCompletion() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        pipeline.observe(observation(token, 1))
        fake.failAnalyze = true
        val failed = pipeline.observe(observation(token, 2))
        assertFalse(failed.accepted)
        assertEquals("analyzer_failed", failed.reason)
        assertEquals(SessionEffect.RepetitionInterrupted("rep", token.segmentId, SegmentEndReason.LOST), failed.effects.first())
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test
    fun invalidRepetitionSignalStopsLaterAssessmentAndInterruptsOpenRep() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        pipeline.observe(observation(token, 1))
        fake.signals = listOf(AnalysisSignal.CompleteRepetition("wrong-id"), AnalysisSignal.Assessment(event(token)))
        val failure = pipeline.observe(observation(token, 2))
        assertFalse(failure.accepted)
        assertEquals("invalid_analyzer_signal", failure.reason)
        assertTrue(failure.assessments.isEmpty())
        assertEquals(SessionEffect.RepetitionInterrupted("rep", token.segmentId, SegmentEndReason.LOST), failure.effects.first())
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
    }

    @Test
    fun evidenceOlderThanBoundedHistoryIsRejected() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        for (frame in 1..SessionPipeline.MAX_EVIDENCE_FRAMES + 1) {
            assertTrue(pipeline.observe(observation(token, frame.toLong())).accepted)
        }
        fake.signals = listOf(AnalysisSignal.Assessment(event(token)))
        val delivery = pipeline.observe(observation(token, (SessionPipeline.MAX_EVIDENCE_FRAMES + 2).toLong()))
        assertTrue(delivery.assessments.isEmpty())
        assertEquals(listOf("assessment_rejected"), delivery.rejectedSignals)
    }

    @Test
    fun failedResetIsVisibleEvenWhenPauseProducesEffects() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        pipeline.observe(observation(token, 1))
        fake.failReset = true
        val paused = pipeline.dispatch(SessionCommand.PAUSE)
        assertFalse(paused.analyzerReady)
        assertEquals(SessionEffect.RepetitionInterrupted("rep", token.segmentId, SegmentEndReason.PAUSED),
            (paused.result as SessionResult.Accepted).effects.first())
        assertFalse(pipeline.dispatch(SessionCommand.RESUME).analyzerReady)
    }
}
