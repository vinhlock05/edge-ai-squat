package vn.edu.se405.edgeaisquat.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

class FeedbackControllerTest {
    private val token = SessionToken("s", "seg", 1)
    private fun snap(message: LiveMessage, completed: Int = 0, state: SessionState = SessionState.ACTIVE) =
        LiveSnapshot(state, MotionPhase.UNKNOWN, completed, 0, message, "B0:test")

    private fun keys(c: FeedbackController, vararg steps: Pair<LiveSnapshot, Long>) =
        steps.flatMap { (s, t) -> c.onSnapshot(s, token, t) }.map { it.messageKey }

    @Test fun neutralPromptsOnTransitionsAndRepCount() {
        val c = FeedbackController()
        val k = keys(c, snap(LiveMessage.CALIBRATING) to 0, snap(LiveMessage.READY) to 100,
            snap(LiveMessage.ACTIVE) to 2000, snap(LiveMessage.ACTIVE, 1) to 4000)
        assertEquals(listOf(FeedbackKeys.CALIBRATED, FeedbackKeys.STARTED, "${FeedbackKeys.REP_COMPLETED}:1"), k)
    }

    @Test fun shortGapIsSilentAndReturnToActiveIsNotAStart() {
        val c = FeedbackController()
        val k = keys(c, snap(LiveMessage.ACTIVE) to 0, snap(LiveMessage.SHORT_GAP) to 100, snap(LiveMessage.ACTIVE) to 200)
        assertTrue(k.isEmpty())
    }

    @Test fun trackingLossIsHighPriorityAndExpires() {
        val c = FeedbackController(ttlMs = 2500)
        c.onSnapshot(snap(LiveMessage.ACTIVE), token, 0)
        val cmd = c.onSnapshot(snap(LiveMessage.RECOVERING, state = SessionState.RECOVERING), token, 1000).single()
        assertEquals(FeedbackKeys.TRACKING_LOST, cmd.messageKey)
        assertEquals(FeedbackPriority.HIGH, cmd.priority)
        assertEquals(3500, cmd.expiresAtMonoMs)
        assertEquals(token, cmd.token)
    }

    @Test fun resumeAfterPauseIsNotAnnouncedAsTrackingLoss() {
        val c = FeedbackController()
        val k = keys(c, snap(LiveMessage.ACTIVE) to 0, snap(LiveMessage.PAUSED, state = SessionState.PAUSED) to 100,
            snap(LiveMessage.RECOVERING, state = SessionState.RECOVERING) to 5000)
        assertEquals(listOf(FeedbackKeys.PAUSED), k)
    }

    @Test fun cooldownSuppressesRepeatedStatusButNotCounts() {
        val c = FeedbackController(cooldownMs = 1500)
        val k = keys(c, snap(LiveMessage.ACTIVE) to 0, snap(LiveMessage.RECOVERING) to 100,
            snap(LiveMessage.ACTIVE) to 200, snap(LiveMessage.RECOVERING) to 300,
            snap(LiveMessage.RECOVERING, 1) to 350, snap(LiveMessage.RECOVERING, 2) to 400)
        assertEquals(listOf(FeedbackKeys.TRACKING_LOST, FeedbackKeys.STARTED,
            "${FeedbackKeys.REP_COMPLETED}:1", "${FeedbackKeys.REP_COMPLETED}:2"), k)
    }

    @Test fun unknownAssessmentNeverProducesFeedback() {
        fun event(result: AssessmentResult) = AssessmentEvent("e", "C1", AssessmentScope.CYCLE, result,
            "target_not_configured", 1, 1, 2, token)
        assertNull(FeedbackController(templateValidated = true).onAssessment(event(AssessmentResult.UNKNOWN), 0))
        assertNull(FeedbackController(templateValidated = false).onAssessment(event(AssessmentResult.DEVIATION), 0))
        assertEquals("c1_deviation", FeedbackController(templateValidated = true).onAssessment(event(AssessmentResult.DEVIATION), 0)?.messageKey)
    }

    @Test fun everyKeyHasNeutralText() {
        listOf(FeedbackKeys.CALIBRATED, FeedbackKeys.STARTED, FeedbackKeys.TRACKING_LOST, FeedbackKeys.PAUSED)
            .forEach { assertTrue(FeedbackMessages.text(it)!!.isNotBlank()) }
        assertEquals("3", FeedbackMessages.text("${FeedbackKeys.REP_COMPLETED}:3"))
        val all = listOf(FeedbackKeys.CALIBRATED, FeedbackKeys.STARTED, FeedbackKeys.TRACKING_LOST, FeedbackKeys.PAUSED)
            .joinToString(" ") { FeedbackMessages.text(it)!! }.lowercase()
        listOf("đúng", "sai", "tốt", "chuẩn").forEach { assertTrue("no judgement word '$it'", it !in all) }
    }
}
