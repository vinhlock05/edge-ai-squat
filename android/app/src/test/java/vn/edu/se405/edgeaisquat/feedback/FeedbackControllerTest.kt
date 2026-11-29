package vn.edu.se405.edgeaisquat.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.domain.session.RepReport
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

    private fun event(result: AssessmentResult, criterion: String, reason: String) =
        AssessmentEvent("e-$criterion", criterion, AssessmentScope.CYCLE, result, reason, 1, 1, 2, token)

    private fun report(id: String, depth: AssessmentResult?, depthReason: String, tempo: AssessmentResult?, tempoReason: String) =
        RepReport(id, 1, null, depth?.let { event(it, "C1", depthReason) }, tempo?.let { event(it, "C2", tempoReason) })

    private fun cueKeys(c: FeedbackController, rep: RepReport?): List<String> {
        c.onSnapshot(snap(LiveMessage.ACTIVE, 0), token, 0)
        return c.onSnapshot(snap(LiveMessage.ACTIVE, 1).copy(lastRep = rep), token, 5000).map { it.messageKey }
    }

    @Test fun oneCorrectiveCuePerRepDepthFirstAndOnlyWhenEnabled() {
        val both = report("r1", AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW,
            AssessmentResult.DEVIATION, AssessmentReasons.DESCENT_TOO_FAST)
        assertEquals(listOf("${FeedbackKeys.REP_COMPLETED}:1", AssessmentReasons.TOO_SHALLOW),
            cueKeys(FeedbackController(assessmentFeedback = true), both))
        assertEquals(listOf("${FeedbackKeys.REP_COMPLETED}:1"), cueKeys(FeedbackController(assessmentFeedback = false), both))
        val tempoOnly = report("r1", AssessmentResult.MATCH, AssessmentReasons.OK,
            AssessmentResult.DEVIATION, AssessmentReasons.ASCENT_TOO_SLOW)
        assertEquals(AssessmentReasons.ASCENT_TOO_SLOW, cueKeys(FeedbackController(assessmentFeedback = true), tempoOnly).last())
        assertEquals("Đứng lên nhanh hơn một chút.", FeedbackMessages.text(AssessmentReasons.ASCENT_TOO_SLOW))
    }

    @Test fun matchAndUnknownAreSilentAndARepIsCuedOnce() {
        val match = report("r1", AssessmentResult.MATCH, AssessmentReasons.OK, AssessmentResult.MATCH, AssessmentReasons.OK)
        assertEquals(listOf("${FeedbackKeys.REP_COMPLETED}:1"), cueKeys(FeedbackController(assessmentFeedback = true), match))
        val unknown = report("r1", AssessmentResult.UNKNOWN, "x", null, "")
        assertEquals(listOf("${FeedbackKeys.REP_COMPLETED}:1"), cueKeys(FeedbackController(assessmentFeedback = true), unknown))
        val c = FeedbackController(assessmentFeedback = true)
        val shallow = report("r1", AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW, null, "")
        cueKeys(c, shallow)
        // Same repetition seen again in a later snapshot: no repeat.
        assertTrue(c.onSnapshot(snap(LiveMessage.ACTIVE, 1).copy(lastRep = shallow), token, 9000).isEmpty())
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
