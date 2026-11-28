package vn.edu.se405.edgeaisquat.domain.session

import org.junit.Assert.assertEquals
import org.junit.Test

/** Synthetic source timestamps only. */
class MissingDataPolicyTest {
    @Test fun strictConfigClosesOnFirstMissingFrame() {
        val policy = MissingDataPolicy(MissingDataConfig.STRICT)
        assertEquals(FrameStatus.VALID, policy.onValid(0))
        assertEquals(FrameStatus.LOST, policy.onMissing(33))
    }

    @Test fun shortRunIsToleratedAndNextValidFrameContinues() {
        val policy = MissingDataPolicy(MissingDataConfig(400))
        assertEquals(FrameStatus.VALID, policy.onValid(0))
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(100))
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(300))
        assertEquals(FrameStatus.VALID, policy.onValid(400))
    }

    @Test fun longRunIsLostWhileStillMissing() {
        val policy = MissingDataPolicy(MissingDataConfig(400))
        policy.onValid(0)
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(200))
        assertEquals(FrameStatus.LOST, policy.onMissing(401))
    }

    @Test fun validFrameEndingAnOverlongRunIsLost() {
        val policy = MissingDataPolicy(MissingDataConfig(400))
        policy.onValid(0)
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(390))
        assertEquals(FrameStatus.LOST, policy.onValid(450))
    }

    @Test fun missingBeforeFirstValidFrameIsMeasuredFromFirstMissingFrame() {
        val policy = MissingDataPolicy(MissingDataConfig(400))
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(1000))
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(1400))
        assertEquals(FrameStatus.LOST, policy.onMissing(1401))
    }

    @Test fun resetForgetsPreviousSegment() {
        val policy = MissingDataPolicy(MissingDataConfig(400))
        policy.onValid(0)
        policy.reset()
        assertEquals(FrameStatus.SHORT_GAP, policy.onMissing(5000))
    }
}
