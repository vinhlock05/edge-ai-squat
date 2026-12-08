package vn.edu.se405.edgeaisquat.domain.session

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.StandingCalibration

/** Synthetic side-view poses, 100 ms apart. Thresholds are unit-test values only. */
class LiveWorkoutCoordinatorTest {
    private val quality = FeatureQualityConfig(.5f, null, 1.0)
    private val b0 = BaselineConfig("unit", 1.0, 160.0, 150.0, 5.0, 8.0, 600)
    private val outputs = mutableListOf<PipelineOutput>()
    private val coordinator = LiveWorkoutCoordinator(
        SessionController("s"),
        StandingCalibration(FeatureExtractor(quality), ObservedSide.LEFT, 3, minStandingKneeDeg = 160.0),
        { refs -> BaselineMotionAnalyzer(b0, quality, refs, MissingDataConfig(300)) },
        { batch, _ -> outputs.addAll(batch) },
    )
    private var clock = 0L
    private var frameId = 0L

    private fun frame(angle: Double?): LiveSnapshot {
        clock += 100
        val token = requireNotNull(coordinator.currentToken())
        val metadata = FrameMetadata(token, frameId++, clock, "cam", clock, clock, 1000, 1000, 0)
        if (angle == null) return coordinator.onPose(PoseObservation(metadata, clock + 1, emptyList(), PoseStatus.NO_POSE))
        val r = Math.toRadians(angle)
        fun p(i: Int, x: Double, y: Double) = PoseLandmark(i, x.toFloat(), y.toFloat(), 0f, 1f, null)
        val landmarks = listOf(p(11, .5, .2), p(23, .5, .4), p(25, .5, .6), p(27, .5 + .2 * sin(r), .6 - .2 * cos(r)))
        return coordinator.onPose(PoseObservation(metadata, clock + 1, landmarks, PoseStatus.SUCCESS))
    }

    private fun frames(vararg angles: Double?): LiveSnapshot = angles.map { frame(it) }.last()
    private val squat = arrayOf<Double?>(170.0, 145.0, 130.0, 136.0, 140.0, 165.0)

    private fun calibrateAndStart() {
        assertEquals(LiveMessage.READY, frames(175.0, 175.0, 175.0).message)
        assertEquals(SessionState.ACTIVE, coordinator.start().state)
    }

    @Test fun calibrationThenOneSquatCountsOnce() {
        assertEquals(LiveMessage.WAITING_FOR_POSE, frame(null).message)
        calibrateAndStart()
        val after = frames(*squat)
        assertEquals(1, after.completedRepetitions)
        assertEquals(0, after.interruptedRepetitions)
        assertTrue(outputs.any { it is PipelineOutput.Effect && it.effect is SessionEffect.RepetitionCompleted })
    }

    @Test fun withoutTemplateRepReportHasMeasurementButNoAssessment() {
        calibrateAndStart()
        val rep = requireNotNull(frames(*squat).lastRep)
        assertEquals(1, rep.ordinal)
        assertEquals(130.0, requireNotNull(rep.measurement).minKneeDeg, 1e-3)
        assertNull(rep.depth)
        assertNull(rep.tempo)
    }

    @Test fun templateAssessmentsPassThePipelineAndReachTheSinkBeforeTheBatch() {
        val events = mutableListOf<String>()
        val template = SquatTemplate("unit-tpl", TemplateStatus.PERSONAL, ObservedSide.LEFT, 125.0,
            1L..5000L, 1L..5000L, 3, "unit")
        val sink = object : LiveOutputSink {
            override fun deliver(outputs: List<PipelineOutput>, snapshot: SessionSnapshot) {
                outputs.forEach { o ->
                    when (o) {
                        is PipelineOutput.Assessment -> events += "assessment:${o.event.criterionId}"
                        is PipelineOutput.Effect -> if (o.effect is SessionEffect.RepetitionCompleted) events += "completed"
                        else -> Unit
                    }
                }
            }
            override fun onRepetition(report: RepReport) { events += "report:${report.ordinal}" }
        }
        val local = LiveWorkoutCoordinator(
            SessionController("s2"),
            StandingCalibration(FeatureExtractor(quality), ObservedSide.LEFT, 3, minStandingKneeDeg = 160.0),
            { refs -> BaselineMotionAnalyzer(b0, quality, refs, MissingDataConfig(300), CycleAssessor(template)) },
            sink,
        )
        var t = 0L
        fun send(angle: Double): LiveSnapshot {
            t += 100
            val token = requireNotNull(local.currentToken())
            val r = Math.toRadians(angle)
            fun p(i: Int, x: Double, y: Double) = PoseLandmark(i, x.toFloat(), y.toFloat(), 0f, 1f, null)
            return local.onPose(PoseObservation(FrameMetadata(token, t, t, "cam", t, t, 1000, 1000, 0), t + 1,
                listOf(p(11, .5, .2), p(23, .5, .4), p(25, .5, .6), p(27, .5 + .2 * sin(r), .6 - .2 * cos(r))), PoseStatus.SUCCESS))
        }
        repeat(3) { send(175.0) }
        local.start()
        val rep = requireNotNull(squat.map { send(requireNotNull(it)) }.last().lastRep)
        assertEquals(listOf("report:1", "completed", "assessment:C1", "assessment:C2"), events)
        assertEquals(AssessmentResult.DEVIATION, rep.depth?.result) // bottom 130 > 125
        assertEquals(AssessmentReasons.TOO_SHALLOW, rep.depth?.reason)
        assertEquals(AssessmentResult.MATCH, rep.tempo?.result)
    }

    @Test fun crouchedPoseDoesNotCalibrate() {
        assertEquals(LiveMessage.CALIBRATING, frames(120.0, 120.0, 120.0, 120.0).message)
        assertEquals(SessionState.PREPARING, coordinator.snapshot().state)
    }

    @Test fun shortGapKeepsTheOpenRepetition() {
        calibrateAndStart()
        frames(170.0, 145.0)
        val gap = frames(null, null)
        assertEquals(LiveMessage.SHORT_GAP, gap.message)
        assertEquals(SessionState.ACTIVE, gap.state)
        val after = frames(130.0, 136.0, 140.0, 165.0)
        assertEquals(1, after.completedRepetitions)
        assertEquals(0, after.interruptedRepetitions)
    }

    @Test fun longLossInterruptsAndRecoveryNeverStitchesTheRepetition() {
        calibrateAndStart()
        frames(*squat)
        frames(170.0, 145.0)
        val lost = frames(null, null, null, null)
        assertEquals(SessionState.RECOVERING, lost.state)
        assertEquals(1, lost.interruptedRepetitions)
        // Person reappears at the bottom and rises: not calibrated until standing, not counted.
        val rising = frames(130.0, 136.0, 140.0, 150.0)
        assertEquals(SessionState.RECOVERING, rising.state)
        assertEquals(1, rising.completedRepetitions)
        // Stable standing restarts analysis automatically because the user was training.
        val resumed = frames(175.0, 175.0, 175.0)
        assertEquals(SessionState.ACTIVE, resumed.state)
        assertEquals(1, resumed.completedRepetitions)
        val after = frames(*squat)
        assertEquals(2, after.completedRepetitions)
        assertEquals(1, after.interruptedRepetitions)
    }

    @Test fun pauseInterruptsAndResumeRecalibratesBeforeCounting() {
        calibrateAndStart()
        frames(170.0, 145.0)
        val paused = coordinator.pause()
        assertEquals(SessionState.PAUSED, paused.state)
        assertEquals(1, paused.interruptedRepetitions)
        assertEquals(SessionState.RECOVERING, coordinator.resume().state)
        assertEquals(SessionState.ACTIVE, frames(175.0, 175.0, 175.0).state)
        assertEquals(1, frames(*squat).completedRepetitions)
    }

    @Test fun stopWaitsForUserStartAfterRecalibration() {
        calibrateAndStart()
        coordinator.stop()
        assertEquals(SessionState.READY, frames(175.0, 175.0, 175.0).state)
        assertEquals(0, frames(*squat).completedRepetitions)
    }

    @Test fun finishClosesSession() {
        calibrateAndStart()
        assertEquals(SessionState.FINISHED, coordinator.finish().state)
    }

    /** Both legs drawn; the right leg is clear, the left one below the visibility gate (DV14). */
    private fun rightSideSession(template: SquatTemplate?, chosen: MutableList<SideChoice>): Pair<LiveWorkoutCoordinator, (Double) -> LiveSnapshot> {
        val local = LiveWorkoutCoordinator(
            SessionController("s-right"),
            StandingCalibration.autoSide(FeatureExtractor(quality), 3, minStandingKneeDeg = 160.0, minSideDifference = .10),
            { refs -> BaselineMotionAnalyzer(b0, quality, refs, MissingDataConfig(300), template?.let(::CycleAssessor)) },
            object : LiveOutputSink {
                override fun deliver(outputs: List<PipelineOutput>, snapshot: SessionSnapshot) {}
                override fun onSideChosen(choice: SideChoice) { chosen += choice }
            },
        )
        var t = 0L
        fun send(angle: Double): LiveSnapshot {
            t += 100
            val token = requireNotNull(local.currentToken())
            val r = Math.toRadians(angle)
            fun leg(side: ObservedSide, v: Float) = listOf(
                PoseLandmark(side.shoulder, .5f, .2f, 0f, v, null), PoseLandmark(side.hip, .5f, .4f, 0f, v, null),
                PoseLandmark(side.knee, .5f, .6f, 0f, v, null),
                PoseLandmark(side.ankle, (.5 + .2 * sin(r)).toFloat(), (.6 - .2 * cos(r)).toFloat(), 0f, v, null),
            )
            return local.onPose(PoseObservation(FrameMetadata(token, t, t, "cam", t, t, 1000, 1000, 0), t + 1,
                leg(ObservedSide.LEFT, .4f) + leg(ObservedSide.RIGHT, .98f), PoseStatus.SUCCESS))
        }
        return local to ::send
    }

    @Test fun rightLegSessionCalibratesOnTheRightAndCounts() {
        val chosen = mutableListOf<SideChoice>()
        val (local, send) = rightSideSession(null, chosen)
        repeat(5) { send(175.0) }
        assertEquals(SessionState.READY, local.snapshot().state)
        assertEquals(ObservedSide.RIGHT, local.snapshot().side?.side)
        local.start()
        assertEquals(1, squat.map { send(requireNotNull(it)) }.last().completedRepetitions)
        // Reported once to the sink (stored with the session), not per frame.
        assertEquals(listOf(ObservedSide.RIGHT), chosen.map { it.side })
    }

    @Test fun templateFromTheOtherSideIsNotScored() {
        val left = SquatTemplate("tpl-left", TemplateStatus.PERSONAL, ObservedSide.LEFT, 125.0, 1L..5000L, 1L..5000L, 3, "unit")
        val (local, send) = rightSideSession(left, mutableListOf())
        repeat(5) { send(175.0) }
        local.start()
        val rep = requireNotNull(squat.map { send(requireNotNull(it)) }.last().lastRep)
        assertEquals(1, rep.ordinal)
        assertNull(rep.depth)
        assertNull(rep.tempo)
    }

    @Test fun templateFromTheSameSideIsScored() {
        val right = SquatTemplate("tpl-right", TemplateStatus.PERSONAL, ObservedSide.RIGHT, 125.0, 1L..5000L, 1L..5000L, 3, "unit")
        val (local, send) = rightSideSession(right, mutableListOf())
        repeat(5) { send(175.0) }
        local.start()
        val rep = requireNotNull(squat.map { send(requireNotNull(it)) }.last().lastRep)
        assertEquals(AssessmentResult.DEVIATION, rep.depth?.result)
        assertEquals(AssessmentResult.MATCH, rep.tempo?.result)
    }
}
