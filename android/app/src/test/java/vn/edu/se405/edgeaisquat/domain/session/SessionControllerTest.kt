package vn.edu.se405.edgeaisquat.domain.session

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionControllerTest {
    private fun controller(): SessionController {
        var number = 0
        return SessionController("session-1") { "segment-${++number}" }
    }

    private fun accepted(result: SessionResult): SessionResult.Accepted {
        assertTrue("Expected accepted, got $result", result is SessionResult.Accepted)
        return result as SessionResult.Accepted
    }

    private fun active(controller: SessionController) {
        accepted(controller.dispatch(SessionCommand.MARK_READY, requireNotNull(controller.currentToken())))
        accepted(controller.dispatch(SessionCommand.START))
    }

    @Test
    fun preparingAllowsObservationButNotAssessmentAndStartRequiresReady() {
        val controller = controller()
        val token = requireNotNull(controller.currentToken())
        assertTrue(controller.snapshot().canObservePose)
        assertFalse(controller.snapshot().canAssess)
        assertTrue(controller.accepts(token))
        assertTrue(controller.beginRepetition(token, "rep-1") is SessionResult.Rejected)
        assertTrue(controller.dispatch(SessionCommand.START) is SessionResult.Rejected)
        assertEquals(SessionState.PREPARING, controller.snapshot().state)
    }

    @Test
    fun startClosesPreparingObservationSegmentBeforeOpeningActiveSegment() {
        val controller = controller()
        val observation = requireNotNull(controller.currentToken())
        accepted(controller.dispatch(SessionCommand.MARK_READY, observation))
        val start = accepted(controller.dispatch(SessionCommand.START))
        assertEquals(listOf(SessionEffect.SegmentClosed(observation.segmentId, SegmentEndReason.STARTED_ACTIVE)), start.effects)
        assertEquals(SessionState.ACTIVE, start.snapshot.state)
        assertNotEquals(observation.segmentId, start.snapshot.segmentId)
        assertFalse(controller.accepts(observation))
    }

    @Test
    fun startAfterRecoveryClosesRecoveryObservationSegment() {
        val controller = controller()
        active(controller)
        accepted(controller.dispatch(SessionCommand.PAUSE))
        accepted(controller.dispatch(SessionCommand.RESUME))
        val observation = requireNotNull(controller.currentToken())
        accepted(controller.dispatch(SessionCommand.RECOVERY_READY, observation))
        val start = accepted(controller.dispatch(SessionCommand.START))
        assertEquals(listOf(SessionEffect.SegmentClosed(observation.segmentId, SegmentEndReason.STARTED_ACTIVE)), start.effects)
        assertEquals(SessionState.ACTIVE, start.snapshot.state)
        assertNotEquals(observation.segmentId, start.snapshot.segmentId)
        assertFalse(controller.accepts(observation))
    }

    @Test
    fun pauseInterruptsOpenRepetitionInvalidatesTokenAndPreservesCompletedCount() {
        val controller = controller()
        active(controller)
        val old = requireNotNull(controller.currentToken())
        accepted(controller.beginRepetition(old, "completed"))
        val completed = accepted(controller.completeRepetition(old, "completed"))
        assertEquals(listOf(SessionEffect.RepetitionCompleted("completed", old.segmentId)), completed.effects)
        accepted(controller.beginRepetition(old, "unfinished"))
        val pause = accepted(controller.dispatch(SessionCommand.PAUSE))
        assertEquals(SessionState.PAUSED, pause.snapshot.state)
        assertEquals(1, pause.snapshot.completedRepetitions)
        assertNull(pause.snapshot.openRepetitionId)
        assertNull(controller.currentToken())
        assertEquals(
            listOf(
                SessionEffect.RepetitionInterrupted("unfinished", old.segmentId, SegmentEndReason.PAUSED),
                SessionEffect.SegmentClosed(old.segmentId, SegmentEndReason.PAUSED),
            ),
            pause.effects,
        )
        assertFalse(controller.accepts(old))
        assertTrue(controller.completeRepetition(old, "unfinished") is SessionResult.Rejected)
    }

    @Test
    fun resumeMustRecoverBeforeASecondActiveSegmentAndCannotReuseInterruptedId() {
        val controller = controller()
        active(controller)
        val old = requireNotNull(controller.currentToken())
        accepted(controller.beginRepetition(old, "rep-1"))
        accepted(controller.dispatch(SessionCommand.PAUSE))
        accepted(controller.dispatch(SessionCommand.RESUME))
        assertEquals(SessionState.RECOVERING, controller.snapshot().state)
        assertTrue(controller.snapshot().canObservePose)
        assertFalse(controller.snapshot().canAssess)
        assertTrue(controller.dispatch(SessionCommand.START) is SessionResult.Rejected)
        accepted(controller.dispatch(SessionCommand.RECOVERY_READY, requireNotNull(controller.currentToken())))
        val observationToken = requireNotNull(controller.currentToken())
        accepted(controller.dispatch(SessionCommand.START))
        val current = requireNotNull(controller.currentToken())
        assertNotEquals(old, current)
        assertFalse(controller.accepts(observationToken))
        assertTrue(controller.beginRepetition(current, "rep-1") is SessionResult.Rejected)
        accepted(controller.beginRepetition(current, "rep-2"))
        accepted(controller.completeRepetition(current, "rep-2"))
        assertEquals(1, controller.snapshot().completedRepetitions)
    }

    @Test
    fun lossRequiresExplicitRecoveryAndInterruptsOnlyTheOpenRepetition() {
        val controller = controller()
        active(controller)
        val token = requireNotNull(controller.currentToken())
        accepted(controller.beginRepetition(token, "rep-1"))
        val lost = accepted(controller.dispatch(SessionCommand.TRACKING_LOST, token))
        assertEquals(SessionState.LOST, lost.snapshot.state)
        assertEquals(0, lost.snapshot.completedRepetitions)
        assertEquals(SessionEffect.RepetitionInterrupted("rep-1", token.segmentId, SegmentEndReason.LOST), lost.effects.first())
        assertFalse(controller.accepts(token))
        assertTrue(controller.dispatch(SessionCommand.RECOVERY_READY) is SessionResult.Rejected)
        accepted(controller.dispatch(SessionCommand.BEGIN_RECOVERY))
        accepted(controller.dispatch(SessionCommand.RECOVERY_READY, requireNotNull(controller.currentToken())))
        assertEquals(SessionState.READY, controller.snapshot().state)
    }

    @Test
    fun restCanResumeAndPausingBeforeStartInvalidatesObservation() {
        val controller = controller()
        val preparingToken = requireNotNull(controller.currentToken())
        accepted(controller.dispatch(SessionCommand.PAUSE))
        assertFalse(controller.accepts(preparingToken))
        accepted(controller.dispatch(SessionCommand.RESUME))
        accepted(controller.dispatch(SessionCommand.RECOVERY_READY, requireNotNull(controller.currentToken())))
        accepted(controller.dispatch(SessionCommand.START))
        accepted(controller.dispatch(SessionCommand.REST))
        assertEquals(SessionState.RESTING, controller.snapshot().state)
        accepted(controller.dispatch(SessionCommand.RESUME))
        assertEquals(SessionState.RECOVERING, controller.snapshot().state)
    }

    @Test
    fun finishRejectsFurtherActionsAndInvalidatesToken() {
        val controller = controller()
        active(controller)
        val token = requireNotNull(controller.currentToken())
        accepted(controller.beginRepetition(token, "rep-1"))
        val result = accepted(controller.dispatch(SessionCommand.FINISH))
        assertEquals(SessionState.FINISHED, result.snapshot.state)
        assertTrue(result.effects.contains(SessionEffect.RepetitionInterrupted("rep-1", token.segmentId, SegmentEndReason.FINISHED)))
        assertFalse(controller.accepts(token))
        assertTrue(controller.dispatch(SessionCommand.FINISH) is SessionResult.Rejected)
        assertTrue(controller.dispatch(SessionCommand.RESUME) is SessionResult.Rejected)
    }

    @Test
    fun generationRejectsStaleCallbackEvenIfSegmentFactoryRepeatsAnId() {
        val controller = SessionController("session-1") { "same-id" }
        val beforeStart = requireNotNull(controller.currentToken())
        active(controller)
        val afterStart = requireNotNull(controller.currentToken())
        assertEquals(beforeStart.segmentId, afterStart.segmentId)
        assertNotEquals(beforeStart.engineGeneration, afterStart.engineGeneration)
        assertFalse(controller.accepts(beforeStart))
        assertTrue(controller.accepts(afterStart))
        assertTrue(controller.dispatch(SessionCommand.TRACKING_LOST, beforeStart) is SessionResult.Rejected)
        assertEquals(SessionState.ACTIVE, controller.snapshot().state)
    }

    @Test
    fun concurrentCompletionCountsOnce() {
        val controller = controller()
        active(controller)
        val token = requireNotNull(controller.currentToken())
        accepted(controller.beginRepetition(token, "rep-1"))
        val pool = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val calls = (1..2).map { pool.submit<SessionResult> { gate.await(); controller.completeRepetition(token, "rep-1") } }
            gate.countDown()
            val results = calls.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it is SessionResult.Accepted })
            assertEquals(1, results.count { it is SessionResult.Rejected })
            assertEquals(1, controller.snapshot().completedRepetitions)
        } finally {
            pool.shutdownNow()
        }
    }
}
