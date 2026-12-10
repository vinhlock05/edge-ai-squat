package vn.edu.se405.edgeaisquat.ui.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import vn.edu.se405.edgeaisquat.history.SessionRecord
import vn.edu.se405.edgeaisquat.ui.history.HistoryText

class SideTextTest {
    private fun template(side: ObservedSide) =
        SquatTemplate("tpl", TemplateStatus.PERSONAL, side, 100.0, 900L..1500L, 800L..1300L, 3, "unit")

    @Test fun templateFromTheOtherSideIsBlockedWithAReason() {
        val text = requireNotNull(templateSideBlockText(template(ObservedSide.LEFT), ObservedSide.RIGHT))
        assertTrue(text, text.contains("chân trái") && text.contains("chân phải") && text.contains("không chấm C1/C2"))
    }

    @Test fun nothingToSayWhenSidesMatchOrAreUnknown() {
        assertNull(templateSideBlockText(template(ObservedSide.LEFT), ObservedSide.LEFT))
        assertNull(templateSideBlockText(template(ObservedSide.LEFT), null))
        assertNull(templateSideBlockText(null, ObservedSide.RIGHT))
    }

    @Test fun sideTextSaysWhichLegAndWhy() {
        assertEquals("Chân đang đọc: chưa chọn (chọn lúc hiệu chỉnh)", sideText(null))
        assertEquals("Chân đang đọc: phải (rõ hơn: trái 0,45 · phải 0,97)",
            sideText(SideChoice(ObservedSide.RIGHT, SideReason.CLEARER_SIDE, .45, .97, 6)))
        assertEquals("Chân đang đọc: trái (hai bên rõ gần như nhau: trái 0,91 · phải 0,95)",
            sideText(SideChoice(ObservedSide.LEFT, SideReason.SMALL_DIFFERENCE_DEFAULT_LEFT, .91, .95, 6)))
        assertEquals("Chân đang đọc: trái (cố định)", sideText(SideChoice(ObservedSide.LEFT, SideReason.FIXED, null, null, 0)))
    }

    @Test fun historySaysWhenASessionsTemplateWasFromTheOtherLeg() {
        val record = SessionRecord("s", "B0:demo", "NOT_LOCKED", 0, 1000, 1, 0, emptyList(), emptyList(),
            template = template(ObservedSide.LEFT), side = SideChoice(ObservedSide.RIGHT, SideReason.CLEARER_SIDE, .45, .97, 6))
        assertTrue(HistoryText.assessedWith(record).contains("không chấm C1/C2"))
        assertEquals("Chân đã đọc: phải (rõ hơn: trái 0,45 · phải 0,97)", HistoryText.side(record))
        assertEquals("Chân đã đọc: trái (cố định, trước khi tự chọn bên)", HistoryText.side(record.copy(side = null)))
    }
}
