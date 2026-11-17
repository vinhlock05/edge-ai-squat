package vn.edu.se405.edgeaisquat.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
        // The next worker observation resets the analyzer before a new START.
        assertFalse(pipeline.observe(observation(requireNotNull(pipeline.currentToken()), 3)).accepted)
        pipeline.dispatch(SessionCommand.RECOVERY_READY, pipeline.currentToken())
        pipeline.dispatch(SessionCommand.START)
        assertFalse(pipeline.observe(observation(old, 3)).accepted)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        // Pause and resume coalesce into one reset on the worker observation.
        assertEquals(1, fake.resets)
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
    fun rejectsOldOrDuplicateFramesBeforeAnalyzerWithoutLosingActiveSegment() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        assertTrue(pipeline.observe(observation(token, 10)).accepted)
        assertEquals("source_timestamp_not_increasing", pipeline.observe(observation(token, 10)).reason)
        assertEquals("source_timestamp_not_increasing", pipeline.observe(observation(token, 9)).reason)
        assertEquals("frame_id_not_increasing", pipeline.observe(observation(token, 11, frame = 10)).reason)
        assertEquals("frame_id_not_increasing", pipeline.observe(observation(token, 11, frame = 10, base = "other")).reason)
        assertEquals(1, fake.calls)
        assertEquals(SessionState.ACTIVE, pipeline.snapshot().state)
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

    @Test
    fun pauseDoesNotWaitForAnalyzerAndOldCompletionIsDiscarded() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newFixedThreadPool(2)
        var calls = 0
        var resets = 0
        val analyzer = object : MotionAnalyzer {
            override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
                calls++
                if (calls == 1) return listOf(AnalysisSignal.BeginRepetition("unfinished"))
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return listOf(AnalysisSignal.CompleteRepetition("unfinished"), AnalysisSignal.Assessment(event(observation.metadata.token)))
            }
            override fun reset() { resets++ }
        }
        try {
            var segment = 0
            val pipeline = SessionPipeline(SessionController("test") { "segment-${++segment}" }, analyzer)
            active(pipeline)
            val old = requireNotNull(pipeline.currentToken())
            pipeline.observe(observation(old, 1))
            val oldDelivery = worker.submit<AnalysisDelivery> { pipeline.observe(observation(old, 2)) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals("analyzer_busy", pipeline.observe(observation(old, 3)).reason)
            val pause = worker.submit<PipelineCommandDelivery> { pipeline.dispatch(SessionCommand.PAUSE) }.get(2, TimeUnit.SECONDS)
            assertEquals(SessionEffect.RepetitionInterrupted("unfinished", old.segmentId, SegmentEndReason.PAUSED),
                (pause.result as SessionResult.Accepted).effects.first())
            pipeline.dispatch(SessionCommand.RESUME)
            val replacement = requireNotNull(pipeline.currentToken())
            pipeline.dispatch(SessionCommand.RECOVERY_READY, replacement)
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Rejected)
            release.countDown()
            val stale = oldDelivery.get(5, TimeUnit.SECONDS)
            assertFalse(stale.accepted)
            assertTrue(stale.outputs.isEmpty())
            assertEquals(0, pipeline.snapshot().completedRepetitions)
            assertEquals(0, resets)
            assertFalse(pipeline.observe(observation(replacement, 4)).accepted)
            assertEquals(1, resets)
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun exceptionFromOldAnalyzerDoesNotLoseRecoveredSession() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val analyzer = object : MotionAnalyzer {
            override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                error("old analyzer failed")
            }
            override fun reset() = Unit
        }
        try {
            val pipeline = SessionPipeline(SessionController("test"), analyzer)
            active(pipeline)
            val old = requireNotNull(pipeline.currentToken())
            val result = worker.submit<AnalysisDelivery> { pipeline.observe(observation(old, 1)) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            pipeline.dispatch(SessionCommand.PAUSE)
            pipeline.dispatch(SessionCommand.RESUME)
            val replacement = requireNotNull(pipeline.currentToken())
            pipeline.dispatch(SessionCommand.RECOVERY_READY, replacement)
            release.countDown()
            assertEquals("inactive_or_stale_token", result.get(5, TimeUnit.SECONDS).reason)
            assertEquals(SessionState.READY, pipeline.snapshot().state)
            pipeline.observe(observation(replacement, 2))
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun supersededResetCannotMakeNewGenerationReady() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newFixedThreadPool(2)
        var resets = 0
        val analyzer = object : MotionAnalyzer {
            override fun analyze(observation: PoseObservation) = emptyList<AnalysisSignal>()
            override fun reset() {
                resets++
                if (resets == 1) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }
        }
        try {
            val pipeline = SessionPipeline(SessionController("test"), analyzer)
            active(pipeline)
            worker.submit<PipelineCommandDelivery> { pipeline.dispatch(SessionCommand.PAUSE) }.get(2, TimeUnit.SECONDS)
            pipeline.dispatch(SessionCommand.RESUME)
            val old = requireNotNull(pipeline.currentToken())
            val resetting = worker.submit<AnalysisDelivery> { pipeline.observe(observation(old, 1)) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            // This lifecycle transition must not wait on analyzer.reset().
            worker.submit<PipelineCommandDelivery> { pipeline.dispatch(SessionCommand.PAUSE) }.get(2, TimeUnit.SECONDS)
            pipeline.dispatch(SessionCommand.RESUME)
            val current = requireNotNull(pipeline.currentToken())
            release.countDown()
            assertEquals("reset_superseded", resetting.get(5, TimeUnit.SECONDS).reason)
            assertFalse(pipeline.dispatch(SessionCommand.RECOVERY_READY, current).analyzerReady)
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Rejected)
            assertFalse(pipeline.observe(observation(current, 2)).accepted)
            assertEquals(2, resets)
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun failedResetBlocksStartUntilLaterSegmentResetSucceeds() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        pipeline.dispatch(SessionCommand.PAUSE)
        pipeline.dispatch(SessionCommand.RESUME)
        val token = requireNotNull(pipeline.currentToken())
        fake.failReset = true
        assertEquals("analyzer_reset_failed", pipeline.observe(observation(token, 1)).reason)
        pipeline.dispatch(SessionCommand.RECOVERY_READY, token)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Rejected)
        assertEquals("inactive_or_stale_token", pipeline.observe(observation(token, 2)).reason)
        pipeline.dispatch(SessionCommand.PAUSE)
        pipeline.dispatch(SessionCommand.RESUME)
        val next = requireNotNull(pipeline.currentToken())
        fake.failReset = false
        pipeline.observe(observation(next, 3))
        pipeline.dispatch(SessionCommand.RECOVERY_READY, next)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
    }

    @Test
    fun excessiveAnalyzerSignalsInterruptWithoutApplyingAny() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        active(pipeline)
        val token = requireNotNull(pipeline.currentToken())
        fake.signals = List(SessionPipeline.MAX_SIGNALS_PER_OBSERVATION + 1) {
            AnalysisSignal.BeginRepetition("rep-$it")
        }
        val result = pipeline.observe(observation(token, 1))
        assertEquals("too_many_analyzer_signals", result.reason)
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        assertTrue(result.effects.none { it is SessionEffect.RepetitionCompleted })
    }
}
