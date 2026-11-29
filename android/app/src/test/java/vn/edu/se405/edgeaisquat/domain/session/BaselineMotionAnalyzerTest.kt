package vn.edu.se405.edgeaisquat.domain.session

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.Criteria
import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference

/** All poses, reference lengths, thresholds and timestamps below are synthetic. */
class BaselineMotionAnalyzerTest {
    private val token = SessionToken("test-session", "segment-1", 1)
    private val config = BaselineConfig("unit-only", 1.0, 160.0, 150.0, 5.0, 8.0, 200)
    private val quality = FeatureQualityConfig(.5f, null, 1.0)

    private fun reference(observation: PoseObservation, length: Double = 400.0) = StandingReference(
        observation.metadata.token, ObservedSide.LEFT, observation.metadata.widthPx,
        observation.metadata.heightPx, observation.metadata.rotationDegrees, length,
    )

    private fun analyzer(provider: StandingReferenceProvider = StandingReferenceProvider { reference(it) }) =
        BaselineMotionAnalyzer(config, quality, ObservedSide.LEFT, provider)

    private fun pose(
        angle: Double = 170.0,
        ms: Long,
        token: SessionToken = this.token,
        status: PoseStatus = PoseStatus.SUCCESS,
        omitKnee: Boolean = false,
        visibility: Float? = 1f,
    ): PoseObservation {
        val metadata = FrameMetadata(token, ms, ms, "test-camera", ms, ms, 1000, 1000, 0)
        val radians = Math.toRadians(angle)
        fun point(index: Int, x: Double, y: Double) =
            PoseLandmark(index, x.toFloat(), y.toFloat(), 0f, visibility, null)
        val landmarks = if (status != PoseStatus.SUCCESS) emptyList() else listOf(
            point(11, .5, .2), point(23, .5, .4), point(25, .5, .6),
            point(27, .5 + .2 * sin(radians), .6 - .2 * cos(radians)),
        ).filterNot { omitKnee && it.index == 25 }
        return PoseObservation(metadata, ms + 1, landmarks, status,
            if (status == PoseStatus.ERROR) "synthetic_error" else null)
    }

    @Test fun syntheticValidCycleEmitsOneMatchingBeginAndCompleteWithoutAssessment() {
        val analyzer = analyzer()
        val signals = listOf(170.0, 145.0, 130.0, 136.0, 140.0, 165.0)
            .flatMapIndexed { i, angle -> analyzer.analyze(pose(angle, i * 100L)) }
        val begin = signals.filterIsInstance<AnalysisSignal.BeginRepetition>().single()
        val completed = signals.filterIsInstance<AnalysisSignal.CompleteRepetition>().single()
        assertEquals(begin.repetitionId, completed.repetitionId)
        assertTrue(signals.none { it is AnalysisSignal.TrackingLost || it is AnalysisSignal.Assessment })
    }

    @Test fun assessorEmitsDepthAndTempoRightAfterCompletionFromRepetitionMeasurements() {
        // Depth target 135 deg: bottom 130 matches. Ascent 200 -> 500 ms = 300 ms is below 400 -> too fast.
        val template = SquatTemplate("unit-tpl", TemplateStatus.PERSONAL, ObservedSide.LEFT, 135.0,
            1L..5000L, 400L..5000L, 3, "unit")
        val analyzer = BaselineMotionAnalyzer(config, quality, ObservedSide.LEFT, { reference(it) },
            assessor = CycleAssessor(template))
        val signals = listOf(170.0, 145.0, 130.0, 136.0, 140.0, 165.0)
            .flatMapIndexed { i, angle -> analyzer.analyze(pose(angle, i * 100L)) }
        val completeAt = signals.indexOfFirst { it is AnalysisSignal.CompleteRepetition }
        val assessments = signals.drop(completeAt + 1).map { (it as AnalysisSignal.Assessment).event }
        assertEquals(listOf(Criteria.DEPTH, Criteria.TEMPO), assessments.map { it.criterionId })
        assertEquals(AssessmentResult.MATCH, assessments[0].result)
        assertEquals(AssessmentReasons.ASCENT_TOO_FAST, assessments[1].reason)
        assertEquals(500L, assessments[0].evidenceFrameId) // frame (id = ms here) that completed the repetition
        val measured = requireNotNull(analyzer.lastCompletedRepetition())
        assertEquals(130.0, measured.minKneeDeg, 1e-3) // float landmarks
        assertEquals(300L, measured.ascentMs)
    }

    @Test fun tolerantPolicySkipsShortMissingJointRunWithoutSignals() {
        val analyzer = BaselineMotionAnalyzer(config.copy(maxGapMs = 600), quality, ObservedSide.LEFT,
            StandingReferenceProvider { reference(it) }, MissingDataConfig(300))
        analyzer.analyze(pose(170.0, 0))
        analyzer.analyze(pose(145.0, 100))
        assertEquals(emptyList<AnalysisSignal>(), analyzer.analyze(pose(ms = 200, omitKnee = true)))
        assertEquals(FrameStatus.SHORT_GAP, analyzer.lastFrameStatus())
        assertEquals(emptyList<AnalysisSignal>(), analyzer.analyze(pose(ms = 300, status = PoseStatus.NO_POSE)))
        val signals = listOf(130.0, 136.0, 140.0, 165.0)
            .flatMapIndexed { i, angle -> analyzer.analyze(pose(angle, 400L + i * 100)) }
        assertEquals(FrameStatus.VALID, analyzer.lastFrameStatus())
        assertTrue(signals.single() is AnalysisSignal.CompleteRepetition)
    }

    @Test fun tolerantPolicyStillClosesAfterLongMissingRun() {
        val analyzer = BaselineMotionAnalyzer(config.copy(maxGapMs = 600), quality, ObservedSide.LEFT,
            StandingReferenceProvider { reference(it) }, MissingDataConfig(300))
        analyzer.analyze(pose(170.0, 0))
        assertEquals(emptyList<AnalysisSignal>(), analyzer.analyze(pose(ms = 300, status = PoseStatus.NO_POSE)))
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.NO_POSE)),
            analyzer.analyze(pose(ms = 301, status = PoseStatus.NO_POSE)))
        assertEquals(FrameStatus.LOST, analyzer.lastFrameStatus())
    }

    @Test fun missingPoseAndEngineErrorProduceDistinctTerminalLoss() {
        val cases = listOf(PoseStatus.NO_POSE to AnalyzerLossReason.NO_POSE,
            PoseStatus.ERROR to AnalyzerLossReason.POSE_ERROR)
        cases.forEach { (status, reason) ->
            val analyzer = analyzer()
            analyzer.analyze(pose(ms = 0))
            val loss = analyzer.analyze(pose(ms = 100, status = status))
            assertEquals(listOf(AnalysisSignal.TrackingLost(reason)), loss)
            val later = analyzer.analyze(pose(ms = 200))
            assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.OTHER)), later)
            assertTrue(later.none { it is AnalysisSignal.CompleteRepetition || it is AnalysisSignal.Assessment })
        }
    }

    @Test fun missingLandmarkOrLowConfidenceCannotBecomeAValidCycle() {
        listOf(pose(ms = 0, omitKnee = true), pose(ms = 0, visibility = .4f), pose(ms = 0, visibility = null))
            .forEach { bad ->
                val output = analyzer().analyze(bad)
                assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.INVALID_FEATURE)), output)
            }
    }

    @Test fun missingReferenceOrReferenceForWrongTokenAndGeometryFailClosed() {
        val input = pose(ms = 0)
        val providers = listOf<StandingReferenceProvider>(
            StandingReferenceProvider { null },
            StandingReferenceProvider { reference(it).copy(token = token.copy(engineGeneration = 2)) },
            StandingReferenceProvider { reference(it).copy(side = ObservedSide.RIGHT) },
            StandingReferenceProvider { reference(it).copy(widthPx = 999) },
            StandingReferenceProvider { reference(it).copy(rotationDegrees = 90) },
        )
        providers.forEach { provider ->
            assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.INVALID_FEATURE)),
                analyzer(provider).analyze(input))
        }
    }

    @Test fun changingReferenceWithinSegmentInterruptsAndResetCannotCompleteOldRepetition() {
        var length = 400.0
        val analyzer = analyzer(StandingReferenceProvider { reference(it, length) })
        analyzer.analyze(pose(170.0, 0))
        assertEquals(1, analyzer.analyze(pose(145.0, 100)).filterIsInstance<AnalysisSignal.BeginRepetition>().size)
        length = 401.0
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.INVALID_FEATURE)),
            analyzer.analyze(pose(130.0, 200)))
        length = 400.0
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.OTHER)), analyzer.analyze(pose(165.0, 300)))
        analyzer.reset()
        val newToken = token.copy(segmentId = "segment-2", engineGeneration = 2)
        val restart = analyzer.analyze(pose(165.0, 400, token = newToken))
        assertTrue(restart.isEmpty())
        assertTrue(restart.none { it is AnalysisSignal.CompleteRepetition || it is AnalysisSignal.Assessment })
    }

    @Test fun timestampGapAndDirectionReversalProduceLossWithoutCompletion() {
        val gap = analyzer()
        gap.analyze(pose(170.0, 0))
        gap.analyze(pose(145.0, 100))
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.TIME_GAP)),
            gap.analyze(pose(130.0, 301)))

        val reversal = analyzer()
        listOf(170.0, 145.0, 100.0, 130.0).forEachIndexed { i, angle ->
            reversal.analyze(pose(angle, i * 100L))
        }
        assertEquals(listOf(AnalysisSignal.TrackingLost(AnalyzerLossReason.DIRECTION_REVERSED)),
            reversal.analyze(pose(110.0, 400)))
    }

    @Test fun pipelineClosesOpenCycleOnLostPoseAndRecoveryDoesNotConnectIt() {
        var segment = 0
        val pipeline = SessionPipeline(SessionController("test-session") { "segment-${++segment}" }, analyzer())
        assertTrue(pipeline.dispatch(SessionCommand.MARK_READY, pipeline.currentToken()).result is SessionResult.Accepted)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        val old = requireNotNull(pipeline.currentToken())
        assertTrue(pipeline.observe(pose(170.0, 0, token = old)).accepted)
        assertTrue(pipeline.observe(pose(145.0, 100, token = old)).accepted)
        val open = requireNotNull(pipeline.snapshot().openRepetitionId)
        val lost = pipeline.observe(pose(ms = 200, token = old, status = PoseStatus.NO_POSE))
        assertFalse(lost.accepted)
        assertEquals(AnalyzerLossReason.NO_POSE, lost.trackingLossReason)
        assertEquals(listOf(
            SessionEffect.RepetitionInterrupted(open, old.segmentId, SegmentEndReason.LOST),
            SessionEffect.SegmentClosed(old.segmentId, SegmentEndReason.LOST),
        ), lost.effects)
        assertEquals(SessionState.LOST, pipeline.snapshot().state)
        assertEquals(0, pipeline.snapshot().completedRepetitions)
        assertTrue(lost.assessments.isEmpty())
        assertTrue(pipeline.dispatch(SessionCommand.BEGIN_RECOVERY).result is SessionResult.Accepted)
        val recovery = requireNotNull(pipeline.currentToken())
        assertFalse(pipeline.observe(pose(170.0, 300, token = recovery)).accepted)
        assertTrue(pipeline.dispatch(SessionCommand.RECOVERY_READY, recovery).result is SessionResult.Accepted)
        assertTrue(pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted)
        val next = requireNotNull(pipeline.currentToken())
        assertFalse(pipeline.observe(pose(165.0, 400, token = old)).accepted)
        val resumed = pipeline.observe(pose(165.0, 400, token = next))
        assertTrue(resumed.accepted)
        assertTrue(resumed.effects.none { it is SessionEffect.RepetitionCompleted })
        assertEquals(0, pipeline.snapshot().completedRepetitions)
    }
}
