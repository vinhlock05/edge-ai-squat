package vn.edu.se405.edgeaisquat.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.history.CriterionRecord
import vn.edu.se405.edgeaisquat.history.RepOutcome
import vn.edu.se405.edgeaisquat.history.RepRecord

class HistoryTextTest {
    @Test fun completedRepShowsMeasuresAndNeutralCriteria() {
        val rep = RepRecord(2, RepOutcome.COMPLETED, 12_000, "", RepMeasurement("r", 96.4, 1150, 900),
            CriterionRecord(AssessmentResult.MATCH, AssessmentReasons.OK),
            CriterionRecord(AssessmentResult.DEVIATION, AssessmentReasons.DESCENT_TOO_FAST))
        assertEquals("#2 hoàn tất lúc 0:12 · gối 96° · xuống 1.2s · lên 0.9s · C1 trong mẫu · C2 xuống nhanh hơn mẫu",
            HistoryText.repLine(rep))
    }

    @Test fun repWithoutMeasuresAndInterruptedRepKeepOldWording() {
        assertEquals("#1 hoàn tất lúc 0:05", HistoryText.repLine(RepRecord(1, RepOutcome.COMPLETED, 5_000, "")))
        assertEquals("#3 gián đoạn lúc 0:07 (LOST) · không tính", HistoryText.repLine(RepRecord(3, RepOutcome.INTERRUPTED, 7_000, "LOST")))
        assertNull(HistoryText.criterion("C1", null))
    }
}
