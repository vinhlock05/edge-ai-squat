package vn.edu.se405.edgeaisquat.domain.session

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingCalibration

/** Synthetic side-view poses, 100 ms apart. Thresholds are unit-test values only. */
class LiveWorkoutCoordinatorTest {
    private val quality = FeatureQualityConfig(.5f, null, 1.0)
    private val b0 = BaselineConfig("unit", 1.0, 160.0, 150.0, 5.0, 8.0, 600)
    private val outputs = mutableListOf<PipelineOutput>()
    private val coordinator = LiveWorkoutCoordinator(
        SessionController("s"),
        StandingCalibration(FeatureExtractor(quality), ObservedSide.LEFT, 3, minStandingKneeDeg = 160.0),
        { refs -> BaselineMotionAnalyzer(b0, quality, ObservedSide.LEFT, refs, MissingDataConfig(300)) },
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
}
