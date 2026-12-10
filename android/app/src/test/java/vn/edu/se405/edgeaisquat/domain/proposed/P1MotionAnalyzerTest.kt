package vn.edu.se405.edgeaisquat.domain.proposed

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference
import vn.edu.se405.edgeaisquat.domain.session.AnalysisSignal
import vn.edu.se405.edgeaisquat.domain.session.AnalyzerLossReason
import vn.edu.se405.edgeaisquat.domain.session.BaselineMotionAnalyzer
import vn.edu.se405.edgeaisquat.domain.session.FrameStatus
import vn.edu.se405.edgeaisquat.domain.session.MissingDataConfig
import vn.edu.se405.edgeaisquat.domain.session.StandingReferenceProvider

/** Synthetic poses; unit-test thresholds only. */
class P1MotionAnalyzerTest {
    private val token = SessionToken("s", "seg", 1)
    private val quality = FeatureQualityConfig(.5f, null, 1.0)
    private val config = P1Config("unit", null, 1.0, 160.0, 150.0, 5.0, 8.0,
        phaseDwellMs = 0, qualityWindowMs = 0, requiredValidTimeRatio = 0.0,
        maxObservationContributionMs = 100, maxAngleVelocityDegPerSecond = 900.0, maxGapMs = 600)

    private fun analyzer(missing: MissingDataConfig = MissingDataConfig(300)) = P1MotionAnalyzer(
        config, quality, ObservedSide.LEFT,
        StandingReferenceProvider { StandingReference(it.metadata.token, ObservedSide.LEFT, 1000, 1000, 0, 400.0) },
        missing,
    )

    private fun pose(angle: Double?, ms: Long): PoseObservation {
        val metadata = FrameMetadata(token, ms, ms, "cam", ms, ms, 1000, 1000, 0)
        if (angle == null) return PoseObservation(metadata, ms + 1, emptyList(), PoseStatus.NO_POSE)
        val r = Math.toRadians(angle)
        fun p(i: Int, x: Double, y: Double) = PoseLandmark(i, x.toFloat(), y.toFloat(), 0f, 1f, null)
        return PoseObservation(metadata, ms + 1, listOf(p(11, .5, .2), p(23, .5, .4), p(25, .5, .6),
            p(27, .5 + .2 * sin(r), .6 - .2 * cos(r))), PoseStatus.SUCCESS)
    }

    @Test fun methodIdNamesP1AndConfig() {
        assertEquals("P1:unit", analyzer().methodId)
    }

    @Test fun velocityOutlierIsSkippedLikeAShortGapAndRepetitionCompletes() {
        val a = analyzer()
        val signals = mutableListOf<AnalysisSignal>()
        listOf(170.0, 160.0, 148.0).forEachIndexed { i, angle -> signals += a.analyze(pose(angle, i * 100L)) }
        // 148 -> 40 in 100 ms is 1080 deg/s, above the 900 deg/s gate.
        signals += a.analyze(pose(40.0, 300))
        assertEquals(FrameStatus.SHORT_GAP, a.lastFrameStatus())
        listOf(135.0, 125.0, 131.0, 140.0, 165.0).forEachIndexed { i, angle -> signals += a.analyze(pose(angle, 400L + i * 100)) }
        assertTrue(signals.none { it is AnalysisSignal.TrackingLost })
        assertEquals(1, signals.count { it is AnalysisSignal.CompleteRepetition })
    }

    @Test fun b0AndP1AreJudgedByTheSameAssessorRule() {
        val template = SquatTemplate("unit-tpl", TemplateStatus.PERSONAL, ObservedSide.LEFT, 128.0,
            1L..5000L, 1L..5000L, 3, "unit")
        val refs = StandingReferenceProvider { StandingReference(it.metadata.token, ObservedSide.LEFT, 1000, 1000, 0, 400.0) }
        val p1 = P1MotionAnalyzer(config, quality, ObservedSide.LEFT, refs, MissingDataConfig(300), CycleAssessor(template))
        val b0 = BaselineMotionAnalyzer(BaselineConfig("unit", 1.0, 160.0, 150.0, 5.0, 8.0, 600),
            quality, ObservedSide.LEFT, refs, MissingDataConfig(300), CycleAssessor(template))
        val angles = listOf(170.0, 155.0, 140.0, 125.0, 132.0, 145.0, 165.0, 170.0)
        fun outcomes(a: vn.edu.se405.edgeaisquat.domain.session.LiveMotionAnalyzer) =
            angles.flatMapIndexed { i, angle -> a.analyze(pose(angle, i * 100L)) }
                .filterIsInstance<AnalysisSignal.Assessment>().map { Triple(it.event.criterionId, it.event.result, it.event.reason) }
        val fromP1 = outcomes(p1)
        assertEquals(2, fromP1.size)
        assertEquals(outcomes(b0), fromP1)
        assertEquals(b0.lastCompletedRepetition()?.minKneeDeg, p1.lastCompletedRepetition()?.minKneeDeg)
    }

    @Test fun longMissingRunClosesWithSamePolicyAsB0() {
        val a = analyzer()
        a.analyze(pose(170.0, 0))
        assertEquals(emptyList<AnalysisSignal>(), a.analyze(pose(null, 200)))
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.NO_POSE)), a.analyze(pose(null, 301)))
    }

    @Test fun strictPolicyClosesImmediately() {
        val a = analyzer(MissingDataConfig.STRICT)
        a.analyze(pose(170.0, 0))
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.NO_POSE)), a.analyze(pose(null, 100)))
    }
}
