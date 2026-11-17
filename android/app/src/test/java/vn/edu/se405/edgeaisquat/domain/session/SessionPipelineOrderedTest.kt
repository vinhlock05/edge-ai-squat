package vn.edu.se405.edgeaisquat.domain.session

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.Collections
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

/** Synthetic analyzer and events only. The queue is not persistent storage. */
class SessionPipelineOrderedTest {
    private class FakeAnalyzer : MotionAnalyzer {
        var signals: List<AnalysisSignal> = emptyList()
        override fun analyze(observation: PoseObservation) = signals
        override fun reset() = Unit
    }

    private fun pipeline(analyzer: MotionAnalyzer, capacity: Int = 2): SessionPipeline {
        var next = 0
        return SessionPipeline(SessionController("synthetic-session") { "segment-${++next}" }, analyzer, orderedCapacity = capacity)
    }

    private fun active(pipeline: SessionPipeline): SessionToken {
        val preparingToken = requireNotNull(pipeline.currentToken())
        val ready = pipeline.dispatch(SessionCommand.MARK_READY, preparingToken).result as SessionResult.Accepted
        assertTrue(ready.effects.isEmpty())
        val started = pipeline.dispatch(SessionCommand.START).result as SessionResult.Accepted
        // In ordered mode command results are snapshots, never another effects channel.
        assertTrue(started.effects.isEmpty())
        val first = requireNotNull(pipeline.peekOrderedBatch())
        assertEquals(listOf(PipelineOutput.Effect(SessionEffect.SegmentClosed(
            preparingToken.segmentId, SegmentEndReason.STARTED_ACTIVE,
        ))), first.outputs)
        assertTrue(pipeline.ackOrdered(first.sequence))
        return requireNotNull(pipeline.currentToken())
    }

    private fun observation(token: SessionToken, time: Long) = PoseObservation(
        FrameMetadata(token, time, time, "synthetic-source", time, time, 640, 480, 0),
        time + 1, listOf(PoseLandmark(0, .5f, .5f, 0f)), PoseStatus.SUCCESS,
    )

    private fun assessment(token: SessionToken, id: String) = AssessmentEvent(
        id, "C1", AssessmentScope.CYCLE, AssessmentResult.UNKNOWN, "test_only", 2, 2, 3, token,
    )

    @Test fun orderedBatchPreservesAssessmentAndCompletionOrderAndRequiresCorrectAck() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val token = active(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        val begin = pipeline.observe(observation(token, 1))
        assertTrue(begin.accepted)
        assertTrue(begin.outputs.isEmpty())
        assertNull(pipeline.peekOrderedBatch())
        val a = assessment(token, "a")
        val b = assessment(token, "b")
        fake.signals = listOf(AnalysisSignal.Assessment(a), AnalysisSignal.CompleteRepetition("rep"), AnalysisSignal.Assessment(b))
        val delivery = pipeline.observe(observation(token, 2))
        assertTrue(delivery.accepted)
        assertTrue(delivery.outputs.isEmpty())
        val batch = requireNotNull(pipeline.peekOrderedBatch())
        assertEquals(listOf(
            PipelineOutput.Assessment(a),
            PipelineOutput.Effect(SessionEffect.RepetitionCompleted("rep", token.segmentId)),
            PipelineOutput.Assessment(b),
        ), batch.outputs)
        val expected = batch.outputs.toList()
        try {
            (batch.outputs as MutableList<PipelineOutput>).clear()
            fail("consumer must not mutate a pending event batch")
        } catch (_: UnsupportedOperationException) {
            // Java unmodifiable view protects the queue from accidental consumer edits.
        } catch (_: ClassCastException) {
            // A truly non-mutable Kotlin collection is also acceptable.
        }
        assertEquals(expected, requireNotNull(pipeline.peekOrderedBatch()).outputs)
        assertEquals(batch, pipeline.peekOrderedBatch())
        assertFalse(pipeline.ackOrdered(batch.sequence + 1))
        assertEquals(batch, pipeline.peekOrderedBatch())
        assertTrue(pipeline.ackOrdered(batch.sequence))
        assertFalse(pipeline.ackOrdered(batch.sequence))
        assertNull(pipeline.peekOrderedBatch())
        assertNull(pipeline.orderedFault())
    }

    @Test fun completionCommittedBeforePauseRemainsBeforeSegmentClose() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake, capacity = 2)
        val token = active(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
        pipeline.observe(observation(token, 1))
        fake.signals = listOf(AnalysisSignal.CompleteRepetition("rep"))
        val complete = pipeline.observe(observation(token, 2))
        assertTrue(complete.accepted)
        assertTrue(complete.outputs.isEmpty())
        val paused = pipeline.dispatch(SessionCommand.PAUSE).result as SessionResult.Accepted
        assertTrue(paused.effects.isEmpty())
        val first = requireNotNull(pipeline.peekOrderedBatch())
        assertEquals(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted("rep", token.segmentId))), first.outputs)
        assertTrue(pipeline.ackOrdered(first.sequence))
        val second = requireNotNull(pipeline.peekOrderedBatch())
        assertTrue(second.sequence > first.sequence)
        assertEquals(listOf(PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.PAUSED))), second.outputs)
        assertTrue(pipeline.ackOrdered(second.sequence))
        assertNull(pipeline.peekOrderedBatch())
        assertEquals(1, pipeline.snapshot().completedRepetitions)
    }

    @Test fun queueUsesCommitOrderWhenCallerReturnsArePublishedInReverse() {
        val committed = CountDownLatch(1)
        val releaseReturn = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        val returnOrder = Collections.synchronizedList(mutableListOf<String>())
        try {
            val fake = FakeAnalyzer()
            val pipeline = pipeline(fake, capacity = 2)
            val token = active(pipeline)
            fake.signals = listOf(AnalysisSignal.BeginRepetition("rep"))
            assertTrue(pipeline.observe(observation(token, 1)).accepted)
            fake.signals = listOf(AnalysisSignal.CompleteRepetition("rep"))
            val observed = workers.submit<AnalysisDelivery> {
                val delivery = pipeline.observe(observation(token, 2))
                committed.countDown() // observe has returned; the test caller delays publishing it.
                check(releaseReturn.await(5, TimeUnit.SECONDS))
                returnOrder.add("observe")
                delivery
            }
            assertTrue(committed.await(5, TimeUnit.SECONDS))
            val paused = workers.submit<PipelineCommandDelivery> {
                val delivery = pipeline.dispatch(SessionCommand.PAUSE)
                returnOrder.add("pause")
                delivery
            }.get(2, TimeUnit.SECONDS)
            assertTrue(paused.result is SessionResult.Accepted)
            assertEquals(listOf("pause"), returnOrder.toList())
            releaseReturn.countDown()
            assertTrue(observed.get(5, TimeUnit.SECONDS).accepted)
            assertEquals(listOf("pause", "observe"), returnOrder.toList())
            val completed = requireNotNull(pipeline.peekOrderedBatch())
            assertEquals(listOf(PipelineOutput.Effect(SessionEffect.RepetitionCompleted("rep", token.segmentId))), completed.outputs)
            assertTrue(pipeline.ackOrdered(completed.sequence))
            val closed = requireNotNull(pipeline.peekOrderedBatch())
            assertTrue(closed.sequence > completed.sequence)
            assertEquals(listOf(PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.PAUSED))), closed.outputs)
            assertTrue(pipeline.ackOrdered(closed.sequence))
            assertNull(pipeline.peekOrderedBatch())
            assertEquals(1, pipeline.snapshot().completedRepetitions)
        } finally {
            releaseReturn.countDown()
            workers.shutdownNow()
        }
    }

    @Test fun trackingLossEnqueuesInterruptionThenCloseOnlyOnce() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake)
        val token = active(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
        assertTrue(pipeline.observe(observation(token, 1)).accepted)
        fake.signals = listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.NO_POSE))
        val loss = pipeline.observe(observation(token, 2))
        assertFalse(loss.accepted)
        assertEquals("analyzer_tracking_lost", loss.reason)
        assertEquals(AnalyzerLossReason.NO_POSE, loss.trackingLossReason)
        assertTrue(loss.outputs.isEmpty())
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        val batch = requireNotNull(pipeline.peekOrderedBatch())
        assertEquals(listOf(
            PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", token.segmentId, SegmentEndReason.LOST)),
            PipelineOutput.Effect(SessionEffect.SegmentClosed(token.segmentId, SegmentEndReason.LOST)),
        ), batch.outputs)
        assertTrue(pipeline.ackOrdered(batch.sequence))
        assertFalse(pipeline.observe(observation(token, 3)).accepted)
        assertNull(pipeline.peekOrderedBatch())
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun pauseDoesNotWaitForAnalyzerAndOldCompletionIsNeverEnqueued() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        val analyzer = object : MotionAnalyzer {
            var calls = 0
            override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
                calls++
                if (calls == 1) return listOf(AnalysisSignal.BeginRepetition("open"))
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return listOf(AnalysisSignal.CompleteRepetition("open"))
            }
            override fun reset() = Unit
        }
        try {
            val pipeline = pipeline(analyzer, capacity = 2)
            val old = active(pipeline)
            assertTrue(pipeline.observe(observation(old, 1)).accepted)
            val pending = workers.submit<AnalysisDelivery> { pipeline.observe(observation(old, 2)) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val pause = workers.submit<PipelineCommandDelivery> { pipeline.dispatch(SessionCommand.PAUSE) }.get(2, TimeUnit.SECONDS)
            assertTrue((pause.result as SessionResult.Accepted).effects.isEmpty())
            assertTrue(pipeline.dispatch(SessionCommand.RESUME).result is SessionResult.Accepted)
            val recoveryToken = requireNotNull(pipeline.currentToken())
            release.countDown()
            val stale = pending.get(5, TimeUnit.SECONDS)
            assertFalse(stale.accepted)
            assertTrue(stale.outputs.isEmpty())
            assertEquals(SessionState.RECOVERING, pipeline.snapshot().state)
            assertFalse(pipeline.observe(observation(recoveryToken, 3)).accepted) // reset in a non-ACTIVE state
            assertTrue(pipeline.dispatch(SessionCommand.RECOVERY_READY, recoveryToken).result is SessionResult.Accepted)
            assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
            val first = requireNotNull(pipeline.peekOrderedBatch())
            assertEquals(listOf(
                PipelineOutput.Effect(SessionEffect.RepetitionInterrupted("open", old.segmentId, SegmentEndReason.PAUSED)),
                PipelineOutput.Effect(SessionEffect.SegmentClosed(old.segmentId, SegmentEndReason.PAUSED)),
            ), first.outputs)
            assertTrue(pipeline.ackOrdered(first.sequence))
            val second = requireNotNull(pipeline.peekOrderedBatch())
            assertTrue(second.sequence > first.sequence)
            assertEquals(listOf(PipelineOutput.Effect(SessionEffect.SegmentClosed(
                recoveryToken.segmentId, SegmentEndReason.STARTED_ACTIVE,
            ))), second.outputs)
            assertTrue(pipeline.ackOrdered(second.sequence))
            assertNull(pipeline.peekOrderedBatch())
            assertEquals(0, pipeline.snapshot().completedRepetitions)
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }

    @Test fun fullQueueRejectsAnalyzerBatchBeforeCountingAndFaultStaysAfterAck() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake, capacity = 1)
        val token = active(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
        assertTrue(pipeline.observe(observation(token, 1)).accepted)
        val evidence = assessment(token, "occupy")
        fake.signals = listOf(AnalysisSignal.Assessment(evidence))
        assertTrue(pipeline.observe(observation(token, 2)).accepted)
        val queued = requireNotNull(pipeline.peekOrderedBatch())
        assertEquals(listOf(PipelineOutput.Assessment(evidence)), queued.outputs)
        fake.signals = listOf(
            AnalysisSignal.Assessment(assessment(token, "not-delivered-before")),
            AnalysisSignal.CompleteRepetition("open"),
            AnalysisSignal.Assessment(assessment(token, "not-delivered-after")),
        )
        val overflow = pipeline.observe(observation(token, 3))
        assertFalse(overflow.accepted)
        assertTrue(overflow.outputs.isEmpty())
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        assertNotEquals(SessionState.ACTIVE, pipeline.snapshot().state)
        val fault = requireNotNull(pipeline.orderedFault())
        assertEquals(OrderedStreamFaultReason.BUFFER_FULL, fault.reason)
        assertTrue(fault.firstUndeliveredSequence > queued.sequence)
        assertEquals(queued, pipeline.peekOrderedBatch())
        assertTrue(pipeline.ackOrdered(queued.sequence))
        assertNull(pipeline.peekOrderedBatch())
        assertEquals(fault, pipeline.orderedFault())
        assertFalse(pipeline.observe(observation(token, 4)).accepted)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Rejected)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun pauseStillClosesSessionWhenQueueIsFullAndSetsIncompleteFault() {
        val fake = FakeAnalyzer()
        val pipeline = pipeline(fake, capacity = 1)
        val token = active(pipeline)
        fake.signals = listOf(AnalysisSignal.BeginRepetition("open"))
        pipeline.observe(observation(token, 1))
        fake.signals = listOf(AnalysisSignal.Assessment(assessment(token, "occupy")))
        pipeline.observe(observation(token, 2))
        val queued = requireNotNull(pipeline.peekOrderedBatch())
        val pause = pipeline.dispatch(SessionCommand.PAUSE)
        assertTrue(pause.result is SessionResult.Accepted)
        assertTrue((pause.result as SessionResult.Accepted).effects.isEmpty())
        assertEquals(SessionState.PAUSED, pipeline.snapshot().state)
        assertNull(pipeline.currentToken())
        assertEquals(OrderedStreamFaultReason.BUFFER_FULL, requireNotNull(pipeline.orderedFault()).reason)
        assertEquals(queued, pipeline.peekOrderedBatch())
        assertTrue(pipeline.ackOrdered(queued.sequence))
        assertNotNull(pipeline.orderedFault())
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }

    @Test fun directModeCannotUseOrderedPeekOrAck() {
        val direct = SessionPipeline(SessionController("direct"), FakeAnalyzer())
        try { direct.peekOrderedBatch(); fail("DIRECT mode must not expose ordered queue") } catch (_: IllegalStateException) { }
        try { direct.ackOrdered(0); fail("DIRECT mode must not acknowledge ordered queue") } catch (_: IllegalStateException) { }
    }

    @Test fun orderedCapacityMustStayWithinDocumentedBound() {
        for (invalid in listOf(-1, 0, 129)) {
            try {
                pipeline(FakeAnalyzer(), invalid)
                fail("invalid ordered capacity accepted: $invalid")
            } catch (_: IllegalArgumentException) { }
        }
        pipeline(FakeAnalyzer(), 1)
        pipeline(FakeAnalyzer(), 128)
    }
}
