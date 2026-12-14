package vn.edu.se405.edgeaisquat.ui.live

import org.junit.Assert.assertEquals
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState
import vn.edu.se405.edgeaisquat.history.CriterionRecord

class HudTextTest {
    private fun snapshot(message: LiveMessage) = LiveSnapshot(
        state = SessionState.ACTIVE, phase = MotionPhase.STANDING, completedRepetitions = 0,
        interruptedRepetitions = 0, message = message, methodId = "B0",
    )

    @Test
    fun `no snapshot asks the user to show the joints`() {
        val badge = HudText.status(null)
        assertEquals("Chưa thấy đủ khớp", badge.label)
        assertEquals(Tone.NEUTRAL, badge.tone)
    }

    @Test
    fun `losing track is an alert and says the open rep is not counted`() {
        val badge = HudText.status(snapshot(LiveMessage.RECOVERING))
        assertEquals(Tone.ALERT, badge.tone)
        assertEquals(true, badge.hint!!.contains("không tính"))
    }

    @Test
    fun `every live message has a short label`() {
        LiveMessage.entries.forEach { message ->
            val label = HudText.status(snapshot(message)).label
            assertEquals("label too long for the HUD: $label", true, label.length <= 20)
        }
    }

    @Test
    fun `without a template the chip never claims a result`() {
        val chip = HudText.criterion("Độ sâu", CriterionRecord(AssessmentResult.MATCH, ""), hasTemplate = false)
        assertEquals("Chưa có mẫu", chip.value)
        assertEquals(Tone.NEUTRAL, chip.tone)
    }

    @Test
    fun `deviation chips are relative to the template`() {
        val shallow = HudText.criterion("Độ sâu", CriterionRecord(AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW), true)
        assertEquals("Nông hơn mẫu", shallow.value)
        assertEquals(Tone.WARN, shallow.tone)
        val match = HudText.criterion("Nhịp", CriterionRecord(AssessmentResult.MATCH, ""), true)
        assertEquals(Tone.GOOD, match.tone)
        val unknown = HudText.criterion("Nhịp", null, true)
        assertEquals("Chưa xác định", unknown.value)
    }

    @Test
    fun `seconds use a decimal comma`() {
        assertEquals("1,2 s", HudText.seconds(1_234))
    }
    @Test
    fun `framing is complete when the four joints of one side are visible`() {
        val badge = HudText.framing(setOf(12, 24, 26, 28), side = null)
        assertEquals(Tone.GOOD, badge.tone)
        assertEquals("Đủ khung · bên phải", badge.label)
    }

    @Test
    fun `framing names the joints still missing on the best side`() {
        val badge = HudText.framing(setOf(11, 23), side = null)
        assertEquals(Tone.WARN, badge.tone)
        assertEquals("Chưa thấy: gối, cổ chân", badge.label)
    }

    @Test
    fun `framing follows the calibrated side even if the other side is complete`() {
        val badge = HudText.framing(setOf(11, 23, 25, 27, 12, 24), side = ObservedSide.RIGHT)
        assertEquals("Chưa thấy: gối, cổ chân", badge.label)
    }

    @Test
    fun `framing with no joints says nobody is in the frame`() {
        val badge = HudText.framing(emptySet(), side = null)
        assertEquals(Tone.NEUTRAL, badge.tone)
        assertEquals("Chưa thấy người trong khung", badge.label)
    }
}
