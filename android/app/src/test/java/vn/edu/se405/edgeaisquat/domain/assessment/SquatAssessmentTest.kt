package vn.edu.se405.edgeaisquat.domain.assessment

import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** All angles and durations below are synthetic. */
class SquatAssessmentTest {
    private val token = SessionToken("test-session", "segment-1", 1)

    private val landmarks = listOf(PoseLandmark(25, .5f, .6f, 0f, 1f, null))

    private fun rep(id: String, knee: Double, descent: Long, ascent: Long) = RepMeasurement(id, knee, descent, ascent)

    private val reference = listOf(rep("r1", 92.0, 1000, 900), rep("r2", 96.0, 1200, 1000), rep("r3", 100.0, 1100, 950))

    private fun template() = TemplateBuilder.fromReference("tpl-1", ObservedSide.LEFT, reference, "unit")

    private fun outcome(m: RepMeasurement, criterion: String) =
        CycleAssessor(template()).outcomes(m).single { it.criterionId == criterion }

    @Test fun builderNeedsAtLeastThreeReferenceRepetitions() {
        assertThrows(IllegalArgumentException::class.java) {
            TemplateBuilder.fromReference("tpl-1", ObservedSide.LEFT, reference.take(2), "unit")
        }
    }

    @Test fun builderWidensObservedRangesByMargins() {
        val t = template()
        assertEquals(TemplateStatus.PERSONAL, t.status)
        assertEquals(3, t.referenceRepetitions)
        assertEquals(108.0, t.maxBottomKneeDeg, 1e-9) // shallowest reference bottom 100 + 8
        assertEquals(650L..1620L, t.descentMs) // 1000 * 0.65 .. 1200 * 1.35
        assertEquals(585L..1350L, t.ascentMs) // 900 * 0.65 .. 1000 * 1.35
    }

    @Test fun builderCapsDepthTargetAtStraightLeg() {
        val shallow = listOf(rep("a", 176.0, 900, 900), rep("b", 177.0, 900, 900), rep("c", 178.0, 900, 900))
        assertEquals(180.0, TemplateBuilder.fromReference("t", ObservedSide.LEFT, shallow, "unit").maxBottomKneeDeg, 1e-9)
    }

    @Test fun referenceLikeRepetitionMatchesBothCriteria() {
        val outcomes = CycleAssessor(template()).outcomes(rep("x", 95.0, 1100, 950))
        assertEquals(listOf(Criteria.DEPTH, Criteria.TEMPO), outcomes.map { it.criterionId })
        assertTrue(outcomes.all { it.result == AssessmentResult.MATCH && it.reason == AssessmentReasons.OK })
    }

    @Test fun depthBoundaryIsInclusiveAndShallowerIsDeviation() {
        assertEquals(AssessmentResult.MATCH, outcome(rep("x", 108.0, 1100, 950), Criteria.DEPTH).result)
        val shallow = outcome(rep("x", 108.5, 1100, 950), Criteria.DEPTH)
        assertEquals(AssessmentResult.DEVIATION, shallow.result)
        assertEquals(AssessmentReasons.TOO_SHALLOW, shallow.reason)
    }

    @Test fun eachTempoDeviationHasItsOwnReason() {
        assertEquals(AssessmentReasons.DESCENT_TOO_FAST, outcome(rep("x", 95.0, 649, 950), Criteria.TEMPO).reason)
        assertEquals(AssessmentReasons.DESCENT_TOO_SLOW, outcome(rep("x", 95.0, 1621, 950), Criteria.TEMPO).reason)
        assertEquals(AssessmentReasons.ASCENT_TOO_FAST, outcome(rep("x", 95.0, 1100, 584), Criteria.TEMPO).reason)
        assertEquals(AssessmentReasons.ASCENT_TOO_SLOW, outcome(rep("x", 95.0, 1100, 1351), Criteria.TEMPO).reason)
        assertEquals(AssessmentResult.MATCH, outcome(rep("x", 95.0, 650, 1350), Criteria.TEMPO).result)
    }

    @Test fun tempoIsIndependentOfDepth() {
        val outcomes = CycleAssessor(template()).outcomes(rep("x", 140.0, 400, 950))
        assertEquals(AssessmentReasons.TOO_SHALLOW, outcomes[0].reason)
        assertEquals(AssessmentReasons.DESCENT_TOO_FAST, outcomes[1].reason)
    }

    @Test fun eventsCarryEvidenceFrameAndCycleScope() {
        val metadata = FrameMetadata(token, 42, 1000, "test-camera", 5000, 5000, 1000, 1000, 0)
        val evidence = PoseObservation(metadata, 5030, landmarks, PoseStatus.SUCCESS)
        val events = CycleAssessor(template()).events(rep("x", 95.0, 1100, 950), evidence, ObservedSide.LEFT)
        assertEquals(2, events.size)
        events.forEach {
            assertEquals(AssessmentScope.CYCLE, it.scope)
            assertEquals(metadata.frameId, it.evidenceFrameId)
            assertEquals(metadata.inputReceivedMonoMs, it.evidenceIngressMonoMs)
            assertEquals(5030L, it.decisionMonoMs)
            assertEquals(token, it.token)
        }
        assertEquals(2, events.map { it.eventId }.toSet().size)
    }

    @Test fun templateFromAnotherSideGivesNoDecision() {
        val metadata = FrameMetadata(token, 1, 0, "test-camera", 0, 0, 1000, 1000, 0)
        val evidence = PoseObservation(metadata, 1, landmarks, PoseStatus.SUCCESS)
        assertTrue(CycleAssessor(template()).events(rep("x", 95.0, 1100, 950), evidence, ObservedSide.RIGHT).isEmpty())
    }

    @Test fun measurementRejectsImpossibleValues() {
        assertThrows(IllegalArgumentException::class.java) { rep("x", 181.0, 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { rep("x", 90.0, -1, 1) }
        assertThrows(IllegalArgumentException::class.java) { rep(" ", 90.0, 1, 1) }
    }
}
