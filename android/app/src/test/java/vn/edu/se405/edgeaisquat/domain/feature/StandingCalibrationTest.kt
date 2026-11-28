package vn.edu.se405.edgeaisquat.domain.feature

import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.*

class StandingCalibrationTest {
    private val extractor = FeatureExtractor(FeatureQualityConfig(.5f, null, 1.0))
    private fun observation(frame: Long, token: SessionToken = SessionToken("s", "a", 1),
                           status: PoseStatus = PoseStatus.SUCCESS): PoseObservation {
        val meta = FrameMetadata(token, frame, frame * 33, "camera", frame * 33, frame * 33,
            200, 100, 0)
        val points = if (status == PoseStatus.SUCCESS) listOf(
            PoseLandmark(11,.5f,.0f,0f,.9f), PoseLandmark(23,.5f,.1f,0f,.9f),
            PoseLandmark(25,.5f,.5f,0f,.9f), PoseLandmark(27,.5f,.9f,0f,.9f),
        ) else emptyList()
        return PoseObservation(meta, frame * 33, points, status)
    }

    @Test fun createsReferenceAfterStableValidWindowAndBindsToken() {
        val c = StandingCalibration(extractor, ObservedSide.LEFT, 3)
        assertNull(c.observe(observation(0)))
        assertNull(c.observe(observation(1)))
        val ref = c.observe(observation(2))!!
        assertEquals(SessionToken("s", "a", 1), ref.token)
        assertEquals(80.0, ref.referenceLengthPx, .01)
        assertTrue(c.ready)
    }

    @Test fun missingPoseClearsWindowAndNewTokenStartsFresh() {
        val c = StandingCalibration(extractor, ObservedSide.LEFT, 3)
        c.observe(observation(0)); c.observe(observation(1))
        assertNull(c.observe(observation(2, status = PoseStatus.NO_POSE)))
        assertNull(c.observe(observation(3)))
        assertNull(c.observe(observation(4, token = SessionToken("s", "b", 2))))
        assertNull(c.observe(observation(5, token = SessionToken("s", "b", 2))))
        assertNotNull(c.observe(observation(6, token = SessionToken("s", "b", 2))))
    }

    private fun bentObservation(frame: Long): PoseObservation {
        val meta = FrameMetadata(SessionToken("s", "a", 1), frame, frame * 33, "camera", frame * 33, frame * 33,
            200, 100, 0)
        // Hip above knee, ankle displaced sideways: knee angle well below 160 degrees.
        val points = listOf(
            PoseLandmark(11,.5f,.0f,0f,.9f), PoseLandmark(23,.5f,.1f,0f,.9f),
            PoseLandmark(25,.5f,.5f,0f,.9f), PoseLandmark(27,.9f,.6f,0f,.9f),
        )
        return PoseObservation(meta, frame * 33, points, PoseStatus.SUCCESS)
    }

    @Test fun crouchedFramesNeverProduceReference() {
        val c = StandingCalibration(extractor, ObservedSide.LEFT, 3, minStandingKneeDeg = 160.0)
        repeat(6) { assertNull(c.observe(bentObservation(it.toLong()))) }
        assertFalse(c.ready)
        // A crouched frame inside a window clears it; three straight frames are needed again.
        assertNull(c.observe(observation(10)))
        assertNull(c.observe(observation(11)))
        assertNull(c.observe(bentObservation(12)))
        assertNull(c.observe(observation(13)))
        assertNull(c.observe(observation(14)))
        assertNotNull(c.observe(observation(15)))
    }

    @Test fun resetRequiresNewWindow() {
        val c = StandingCalibration(extractor, ObservedSide.LEFT, 3)
        c.observe(observation(0)); c.observe(observation(1)); assertNotNull(c.observe(observation(2)))
        c.reset()
        assertFalse(c.ready)
        assertNull(c.observe(observation(3, token = SessionToken("s", "b", 2))))
    }
}
