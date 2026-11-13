package vn.edu.se405.edgeaisquat.domain.replay

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

class ReplayBridgeTest {
    private fun bridge(reference: Double? = 400.0) = ReplayBridge(
        BaselineConfig("diagnostic-only", 1.0, 160.0, 150.0, 5.0, 8.0, 200),
        FeatureQualityConfig(0.5f, null, 1.0), ObservedSide.LEFT, "test-source", reference,
    )

    private fun frame(index: Long, angle: Double? = 170.0): ReplayFrame {
        val rad = Math.toRadians(angle ?: 170.0)
        fun point(id: Int, x: Double, y: Double) = PoseLandmark(id, x.toFloat(), y.toFloat(), 0f, 1f)
        val landmarks = if (angle == null) emptyList() else listOf(
            point(11, .5, .2), point(23, .5, .4), point(25, .5, .6),
            point(27, .5 + .2 * sin(rad), .6 - .2 * cos(rad)),
        )
        return ReplayFrame(index, 9000 + index * 1024, 1, 15360, index * 1000 / 15,
            index * 1000 / 15, 1000, 1000, 0,
            if (angle == null) PoseStatus.NO_POSE else PoseStatus.SUCCESS, landmarks, null,
            1000 + index * 10, 1000 + index * 10)
    }

    @Test fun noPoseInterruptsAndNewGenerationCannotCompleteOldRep() {
        val bridge = bridge()
        assertEquals(MotionPhase.STANDING, bridge.observe(frame(0)).baseline.phase)
        assertTrue(bridge.observe(frame(1, 130.0)).baseline.events.any { it is BaselineEvent.RepetitionStarted })
        val missing = bridge.observe(frame(2, null))
        assertEquals(FeatureReason.NO_POSE, missing.features.reason)
        assertEquals(InterruptionReason.INVALID_FEATURE, missing.baseline.reason)
        assertEquals(1, missing.baseline.events.filterIsInstance<BaselineEvent.RepetitionInterrupted>().size)
        val resumed = bridge.observe(frame(3, 130.0))
        assertEquals(1L, resumed.features.metadata.token.engineGeneration)
        assertEquals(MotionPhase.UNKNOWN, resumed.baseline.phase)
        assertTrue(resumed.baseline.events.none { it is BaselineEvent.RepetitionCompleted })
        assertEquals(MotionPhase.STANDING, bridge.observe(frame(4)).baseline.phase)
    }

    @Test fun missingLandmarkAndMissingReferenceAreNotValidFeatures() {
        val bridge = bridge()
        val partial = frame(0).copy(landmarks = frame(0).landmarks.filterNot { it.index == 25 })
        assertEquals(FeatureReason.MISSING_LANDMARK, bridge.observe(partial).features.reason)
        val noReference = bridge(null).observe(frame(0))
        assertEquals(FeatureReason.MISSING_REFERENCE, noReference.features.reason)
        assertNotNull(noReference.features.kneeAngleDeg)
        assertFalse(noReference.baseline.accepted)
    }

    @Test fun elapsedGapInterruptsAndDoesNotReuseOldGeneration() {
        val bridge = bridge()
        bridge.observe(frame(0))
        bridge.observe(frame(1, 130.0))
        val afterGap = frame(2, 130.0).copy(sourcePts = 9000 + 6 * 1024, sourceTimestampMs = 400, taskTimestampMs = 400)
        val result = bridge.observe(afterGap)
        assertEquals(InterruptionReason.GAP, result.baseline.reason)
        assertEquals(1, result.baseline.events.filterIsInstance<BaselineEvent.RepetitionInterrupted>().size)
        val next = frame(3, 130.0).copy(sourcePts = 9000 + 7 * 1024, sourceTimestampMs = 466, taskTimestampMs = 466)
        val resumed = bridge.observe(next)
        assertEquals(1L, resumed.features.metadata.token.engineGeneration)
        assertEquals(MotionPhase.UNKNOWN, resumed.baseline.phase)
    }

    @Test fun rejectsMissingFramesClockErrorsAndChangedGeometry() {
        fun rejects(frame: ReplayFrame) {
            val bridge = bridge()
            bridge.observe(this.frame(0))
            try { bridge.observe(frame); fail("invalid replay frame accepted") } catch (_: IllegalArgumentException) { }
            try { bridge.observe(this.frame(1)); fail("corrupt replay resumed") } catch (_: IllegalStateException) { }
        }
        rejects(frame(2))
        rejects(frame(1).copy(sourcePts = 9000))
        rejects(frame(1).copy(sourceTimestampMs = 67))
        rejects(frame(1).copy(timeBaseDenominator = 1000))
        rejects(frame(1).copy(widthPx = 2000))
    }

    @Test fun eofInterruptsOpenRepOnce() {
        val bridge = bridge()
        bridge.observe(frame(0))
        bridge.observe(frame(1, 130.0))
        assertEquals(1, bridge.finish().filterIsInstance<BaselineEvent.RepetitionInterrupted>().size)
        assertTrue(bridge.finish().isEmpty())
        try { bridge.observe(frame(2)); fail("observation after EOF accepted") } catch (_: IllegalStateException) { }
    }
}
