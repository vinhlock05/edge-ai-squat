package vn.edu.se405.edgeaisquat.domain.session

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** All observations and analyzer signals here are synthetic; no pose model is involved. */
class SessionPipelineAnalyzerLossTest {
    private class FakeAnalyzer : MotionAnalyzer {
        var signals: List<AnalysisSignal> = emptyList()
        var calls = 0
        var resets = 0
        override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
            calls++
            return signals
        }
        override fun reset() { resets++ }
    }

    private fun pipeline(analyzer: MotionAnalyzer): SessionPipeline {
        var id = 0
        return SessionPipeline(SessionController("synthetic-session") { "segment-${++id}" }, analyzer)
    }

    private fun start(pipeline: SessionPipeline): SessionToken {
        assertTrue(pipeline.dispatch(SessionCommand.MARK_READY, pipeline.currentToken()).result is SessionResult.Accepted)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        return requireNotNull(pipeline.currentToken())
    }

    private fun observation(token: SessionToken, time: Long, frame: Long = time, base: String = "synthetic-source"): PoseObservation = PoseObservation(
        FrameMetadata(token, frame, time, base, time, time, 640, 480, 0),
        time + 1, listOf(PoseLandmark(0, .5f, .5f, 0f)), PoseStatus.SUCCESS,
    )

    private fun event(token: SessionToken) = AssessmentEvent(
        "synthetic-event", "C1", AssessmentScope.CYCLE, AssessmentResult.UNKNOWN,
        "test_only", 2, 2, 3, token,
    )

    @Test fun lossWithOpenRepetitionInterruptsThenClosesForEachReason() {
        for (reason in AnalyzerLossReason.entries) {
            val fake = FakeAnalyzer()
            val pipeline = pipeline(fake)
            val token = start(pipeline)
            fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
            assertTrue(pipeline.observe(observation(token, 1)).accepted)
            fake.signals = listOf(AnalysisSignal.TrackingLost(reason))
            val result = pipeline.observe(observation(token, 2))
            assertFalse(result.accepted)
            assertEquals("analyzer_tracking_lost", result.reason)
            assertEquals(reason, result.trackingLossReason)
            assertEquals(listOf(
                PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", token.segmentId, SegmentEndReason.LOST)),
                PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST)),
            ), result.outputs)
            assertFalse(result.analyzerReady)
            assertEquals(SessionState.LOST, pipeline.snapshot().state)
            assertEquals(0, pipeline.snapshot().completedRepetitions)
            assertNull(pipeline.snapshot().openRepetitionId)
            assertTrue(pipeline.observe(observation(token, 3)).outputs.isEmpty())
        }
    }

    @Test fun lossWithoutOpenRepetitionEmitsOnlySegmentClosed() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val token = start(pipeline)
        fake.signals = listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.NO_POSE))
        val result = pipeline.observe(observation(token, 1))
        assertFalse(result.accepted)
        assertEquals("analyzer_tracking_lost", result.reason)
        assertEquals(AnalyzerLossReason.NO_POSE, result.trackingLossReason)
        assertEquals(listOf(PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST))), result.outputs)
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun mixedLossBatchRejectsEntireBatchBeforeCompletionOrAssessment() {
        for (scenario in 0..5) {
            val fake = FakeAnalyzer()
            val pipeline = pipeline(fake)
            val token = start(pipeline)
            fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
            assertTrue(pipeline.observe(observation(token, 1)).accepted)
            val lost = AnalysisSignal.TrackingLost(AnalyzerLossReason.INVALID_FEATURE)
            val completed = AnalysisSignal.CompleteRepetition("open")
            val assessment = AnalysisSignal.Assessment(event(token))
            fake.signals = when (scenario) {
                0 -> listOf(completed, lost)
                1 -> listOf(lost, completed)
                2 -> listOf(assessment, lost)
                3 -> listOf(lost, assessment)
                4 -> listOf(AnalysisSignal.BeginRepetition("other"), lost)
                else -> listOf(lost, lost)
            }
            val result = pipeline.observe(observation(token, 2))
            assertFalse("scenario $scenario", result.accepted)
            assertEquals("invalid_analyzer_signal", result.reason)
            assertEquals(listOf("tracking_loss_mixed_with_other_signals"), result.rejectedSignals)
            assertNull(result.trackingLossReason)
            assertEquals(listOf(
                PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", token.segmentId, SegmentEndReason.LOST)),
                PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST)),
            ), result.outputs)
            assertTrue(result.assessments.isEmpty())
            assertTrue(result.effects.none { it is SessionEffect.RepetitionCompleted })
            assertEquals(0, pipeline.snapshot().completedRepetitions)
            assertEquals(SessionState.LOST, pipeline.snapshot().state)
        }
    }

    @Test fun lossRequiresFreshRecoveryTokenAndAnalyzerResetBeforeNextStart() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val old = start(pipeline)
        fake.signals = listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.TEMPORAL_REJECTED))
        pipeline.observe(observation(old, 1))
        assertTrue(pipeline.dispatch(SessionCommand.BEGIN_RECOVERY).result is SessionResult.Accepted)
        val recovering = requireNotNull(pipeline.currentToken())
        assertNotEquals(old, recovering)
        assertEquals("inactive_or_stale_token", pipeline.observe(observation(old, 2)).reason)
        assertEquals(0, fake.resets)
        val ready = pipeline.dispatch(SessionCommand.RECOVERY_READY, recovering)
        assertTrue(ready.result is SessionResult.Accepted)
        assertFalse(ready.analyzerReady)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Rejected)
        val reset = pipeline.observe(observation(recovering, 3))
        assertFalse(reset.accepted)
        assertTrue(reset.analyzerReady)
        assertEquals(1, fake.resets)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        val fresh = requireNotNull(pipeline.currentToken())
        assertNotEquals(recovering, fresh)
        assertFalse(pipeline.observe(observation(recovering, 4)).accepted)
        fake.signals = emptyList()
        assertTrue(pipeline.observe(observation(fresh, 5)).accepted)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun newFrameFromChangedTimebaseInterruptsOpenRepetitionBeforeAnalyzer() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val token = start(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
        assertTrue(pipeline.observe(observation(token, 10)).accepted)
        fake.signals = listOf(AnalysisSignal.CompleteRepetition("open"))
        val changed = pipeline.observe(observation(token, 11, frame = 11, base = "other-source"))
        assertFalse(changed.accepted)
        assertEquals("source_timebase_changed", changed.reason)
        assertEquals(AnalyzerLossReason.TIMEBASE_CHANGED, changed.trackingLossReason)
        assertEquals(listOf(
            PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", token.segmentId, SegmentEndReason.LOST)),
            PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST)),
        ), changed.outputs)
        assertFalse(changed.analyzerReady)
        assertEquals(1, fake.calls)
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        assertFalse(pipeline.observe(observation(token, 12, base = "synthetic-source")).accepted)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun newFrameWithRepeatedOrReversedTimestampInterruptsOpenRepetition() {
        for (badTime in listOf(10L, 9L)) {
            val fake = FakeAnalyzer()
            val pipeline = pipeline(fake)
            val token = start(pipeline)
            fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
            assertTrue(pipeline.observe(observation(token, 10, frame = 10)).accepted)
            fake.signals = listOf(AnalysisSignal.CompleteRepetition("open"))
            val bad = pipeline.observe(observation(token, badTime, frame = 11))
            assertFalse(bad.accepted)
            assertEquals("source_timestamp_not_increasing", bad.reason)
            assertEquals(AnalyzerLossReason.TIMESTAMP_INVALID, bad.trackingLossReason)
            assertEquals(listOf(
                PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", token.segmentId, SegmentEndReason.LOST)),
                PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST)),
            ), bad.outputs)
            assertEquals(1, fake.calls)
            assertEquals(SessionState.LOST, pipeline.snapshot().state)
            assertEquals(0, pipeline.snapshot().completedRepetitions)
            assertFalse(pipeline.observe(observation(token, 12)).accepted)
        }
    }

    @Test fun staleFrameDoesNotInterruptNewerOpenRepetitionEvenIfTimebaseDiffers() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val token = start(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
        assertTrue(pipeline.observe(observation(token, 10, frame = 10)).accepted)
        fake.signals = listOf(AnalysisSignal.CompleteRepetition("open"))
        val stale = pipeline.observe(observation(token, 11, frame = 10, base = "other-source"))
        assertFalse(stale.accepted)
        assertEquals("frame_id_not_increasing", stale.reason)
        assertNull(stale.trackingLossReason)
        assertTrue(stale.outputs.isEmpty())
        assertEquals(SessionState.ACTIVE, pipeline.snapshot().state)
        assertEquals("open", pipeline.snapshot().openRepetitionId)
        assertEquals(1, fake.calls)
        val complete = pipeline.observe(observation(token, 12, frame = 11))
        assertTrue(complete.accepted)
        assertEquals(listOf(SessionEffect.RepetitionCompleted("open", token.segmentId)), complete.effects)
        assertEquals(1, pipeline.snapshot().completedRepetitions)
    }

    @Test fun lateLossFromOldTokenCannotInterruptRecoveryAfterPause() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val analyzer = object : MotionAnalyzer {
            var calls = 0
            var resets = 0
            override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
                calls++
                if (calls == 1) return listOf(AnalysisSignal.BeginRepetition("open"))
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.POSE_ERROR))
            }
            override fun reset() { resets++ }
        }
        try {
            val pipeline = pipeline(analyzer)
            val old = start(pipeline)
            assertTrue(pipeline.observe(observation(old, 1)).accepted)
            val pending = worker.submit<AnalysisDelivery> { pipeline.observe(observation(old, 2)) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val pause = pipeline.dispatch(SessionCommand.PAUSE).result as SessionResult.Accepted
            assertEquals(SessionEffect.RepetitionInterrupted("open", old.segmentId, SegmentEndReason.PAUSED), pause.effects.first())
            assertTrue(pipeline.dispatch(SessionCommand.RESUME).result is SessionResult.Accepted)
            val recovering = requireNotNull(pipeline.currentToken())
            release.countDown()
            val stale = pending.get(5, TimeUnit.SECONDS)
            assertFalse(stale.accepted)
            assertEquals("inactive_or_stale_token", stale.reason)
            assertNull(stale.trackingLossReason)
            assertTrue(stale.outputs.isEmpty())
            assertEquals(SessionState.RECOVERING, pipeline.snapshot().state)
            assertEquals(recovering, pipeline.currentToken())
            assertEquals(0, pipeline.snapshot().completedRepetitions)
            assertEquals(0, analyzer.resets)
            pipeline.observe(observation(recovering, 3))
            assertEquals(1, analyzer.resets)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }
}
