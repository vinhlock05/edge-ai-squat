package vn.edu.se405.edgeaisquat.domain.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ContractsTest {
    private val token = SessionToken("session", "segment", 1)

    private fun metadata() = FrameMetadata(
        token = token,
        frameId = 12,
        sourceTimestampMs = 20_000,
        sourceTimebaseId = "camera-1",
        taskTimestampMs = 20_001,
        inputReceivedMonoMs = 100,
        widthPx = 640,
        heightPx = 480,
        rotationDegrees = 90,
    )

    @Test
    fun poseObservationCopiesLandmarksAndKeepsClockDomainsSeparate() {
        val input = mutableListOf(PoseLandmark(23, 0.2f, 0.3f, 0f))
        val observation = PoseObservation(metadata(), 110, input, PoseStatus.SUCCESS)
        input.clear()
        assertEquals(1, observation.landmarks.size)
        assertThrows(UnsupportedOperationException::class.java) {
            (observation.landmarks as MutableList).clear()
        }
        assertEquals(20_000L, observation.metadata.sourceTimestampMs)
        assertEquals(110L, observation.callbackMonoMs)
    }

    @Test
    fun rejectsMalformedPoseAndBackwardAppTime() {
        val point = PoseLandmark(23, 0.2f, 0.3f, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            PoseObservation(metadata(), 99, listOf(point), PoseStatus.SUCCESS)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PoseObservation(metadata(), 110, listOf(point, point), PoseStatus.SUCCESS)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PoseLandmark(23, Float.NaN, 0f, 0f)
        }
    }

    @Test
    fun phaseConfirmationCannotUseFutureSourceFrame() {
        val valid = MotionObservation(
            metadata = metadata(),
            kneeAngleDeg = 90.0,
            relativeHipHeight = 0.5,
            phase = MotionPhase.ASCENDING,
            quality = ObservationQuality.VALID,
            candidateBoundarySourceMs = 19_900,
            phaseConfirmedSourceMs = 20_000,
        )
        assertEquals(19_900L, valid.candidateBoundarySourceMs)
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(phaseConfirmedSourceMs = 20_001)
        }
    }

    @Test
    fun assessmentDecisionMustNotPrecedeEvidenceOnSameClock() {
        assertThrows(IllegalArgumentException::class.java) {
            AssessmentEvent(
                eventId = "event",
                criterionId = "C1",
                scope = AssessmentScope.CYCLE,
                result = AssessmentResult.UNKNOWN,
                reason = "MISSING_DATA",
                evidenceFrameId = 12,
                evidenceIngressMonoMs = 100,
                decisionMonoMs = 99,
                token = token,
            )
        }
    }
}
