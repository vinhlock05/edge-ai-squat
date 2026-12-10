package vn.edu.se405.edgeaisquat.domain.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** DV14: the observed leg is chosen once per session from standing-calibration visibility. */
class SideSelectionTest {
    private val extractor = FeatureExtractor(FeatureQualityConfig(.5f, null, 1.0))

    /** Straight standing legs on both sides; only the hip/knee/ankle visibility differs. */
    private fun observation(frame: Long, left: Float, right: Float, token: SessionToken = SessionToken("s", "a", 1)): PoseObservation {
        val meta = FrameMetadata(token, frame, frame * 33, "camera", frame * 33, frame * 33, 200, 100, 0)
        fun leg(side: ObservedSide, x: Float, v: Float) = listOf(
            PoseLandmark(side.shoulder, x, .0f, 0f, v), PoseLandmark(side.hip, x, .1f, 0f, v),
            PoseLandmark(side.knee, x, .5f, 0f, v), PoseLandmark(side.ankle, x, .9f, 0f, v),
        )
        return PoseObservation(meta, frame * 33, leg(ObservedSide.LEFT, .50f, left) + leg(ObservedSide.RIGHT, .52f, right), PoseStatus.SUCCESS)
    }

    private fun auto(samples: Int = 3) = StandingCalibration.autoSide(extractor, samples, minSideDifference = .10)

    private fun calibrate(c: StandingCalibration, left: Float, right: Float, from: Long = 0,
                          token: SessionToken = SessionToken("s", "a", 1)): StandingReference? {
        var ref: StandingReference? = null
        for (f in from until from + 10) {
            ref = c.observe(observation(f, left, right, token))
            if (ref != null) break
        }
        return ref
    }

    @Test fun picksTheRightLegWhenItIsClearlyMoreVisible() {
        val c = auto()
        val ref = requireNotNull(calibrate(c, left = .45f, right = .97f))
        assertEquals(ObservedSide.RIGHT, ref.side)
        val choice = requireNotNull(c.sideChoice)
        assertEquals(ObservedSide.RIGHT, choice.side)
        assertEquals(SideReason.CLEARER_SIDE, choice.reason)
        assertEquals(.45, requireNotNull(choice.leftMeanVisibility), 1e-3)
        assertEquals(.97, requireNotNull(choice.rightMeanVisibility), 1e-3)
        assertEquals(3, choice.frames)
    }

    @Test fun picksTheLeftLegWhenItIsClearlyMoreVisible() {
        val c = auto()
        assertEquals(ObservedSide.LEFT, requireNotNull(calibrate(c, left = .95f, right = .70f)).side)
        assertEquals(SideReason.CLEARER_SIDE, c.sideChoice?.reason)
    }

    @Test fun smallDifferenceFallsBackToLeftAndSaysWhy() {
        val c = auto()
        val ref = requireNotNull(calibrate(c, left = .90f, right = .95f))
        assertEquals(ObservedSide.LEFT, ref.side)
        assertEquals(SideReason.SMALL_DIFFERENCE_DEFAULT_LEFT, c.sideChoice?.reason)
    }

    @Test fun noSideIsChosenBeforeTheWindowIsFull() {
        val c = auto(samples = 4)
        repeat(3) { assertNull(c.observe(observation(it.toLong(), .45f, .97f))) }
        assertNull(c.sideChoice)
    }

    @Test fun sideStaysForTheWholeSessionAcrossRecalibration() {
        val c = auto()
        assertEquals(ObservedSide.RIGHT, requireNotNull(calibrate(c, left = .60f, right = .97f)).side)
        // Stop or recovery resets the standing window, not the session's side, even if the
        // left leg now looks clearer.
        c.reset()
        val again = requireNotNull(calibrate(c, left = .97f, right = .60f, from = 20, token = SessionToken("s", "b", 2)))
        assertEquals(ObservedSide.RIGHT, again.side)
        assertEquals(ObservedSide.RIGHT, c.sideChoice?.side)
    }

    @Test fun aNewSessionChoosesAgain() {
        val c = auto()
        assertEquals(ObservedSide.RIGHT, requireNotNull(calibrate(c, left = .45f, right = .97f)).side)
        c.reset()
        val next = requireNotNull(calibrate(c, left = .97f, right = .45f, from = 20, token = SessionToken("s2", "a", 1)))
        assertEquals(ObservedSide.LEFT, next.side)
    }

    @Test fun choosingTheSideAddsNoCalibrationDelay() {
        // Both legs are measured while the side is being chosen, so calibration is ready on
        // the same frame as the old fixed-left one (T1: no lost first repetition).
        val readyOnThird = listOf(false, false, true)
        val fixed = StandingCalibration(extractor, ObservedSide.LEFT, 3)
        assertEquals(readyOnThird, (0L until 3L).map { fixed.observe(observation(it, .95f, .70f)) != null })
        val left = auto()
        assertEquals(readyOnThird, (0L until 3L).map { left.observe(observation(it, .95f, .70f)) != null })
        val right = auto()
        assertEquals(readyOnThird, (0L until 3L).map { right.observe(observation(it, .45f, .97f)) != null })
        assertEquals(ObservedSide.RIGHT, right.sideChoice?.side)
    }

    @Test fun fixedSideCalibrationReportsFixed() {
        val c = StandingCalibration(extractor, ObservedSide.LEFT, 3)
        assertNotNull(calibrate(c, left = .9f, right = .9f))
        assertEquals(SideChoice(ObservedSide.LEFT, SideReason.FIXED, null, null, 0), c.sideChoice)
    }
}
