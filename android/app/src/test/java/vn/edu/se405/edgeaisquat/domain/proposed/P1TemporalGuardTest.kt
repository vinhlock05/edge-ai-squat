package vn.edu.se405.edgeaisquat.domain.proposed

import kotlin.math.exp
import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

class P1TemporalGuardTest {
    private val token = SessionToken("test-session", "segment-0", 0)
    private val config = TemporalQualityConfig(
        tauMs = 100.0, maxAngleVelocityDegPerSecond = 300.0,
        maxRelativeLengthRatePerSecond = 2.0, maxGapMs = 250,
    )

    private fun frame(
        id: Long, ms: Long, angle: Double = 170.0, length: Double = 400.0,
        token: SessionToken = this.token, quality: ObservationQuality = ObservationQuality.VALID,
        reason: FeatureReason = FeatureReason.NONE, timebase: String = "source",
        width: Int = 800, side: ObservedSide = ObservedSide.LEFT,
    ) = ExtractedFeatures(
        FrameMetadata(token, id, ms, timebase, ms, ms, width, 1200, 0), side,
        angle, 1.0, length, quality, reason,
    )

    @Test fun normalMotionUsesElapsedTimeEmaAndKeepsMetadata() {
        val guard = P1TemporalGuard(config)
        val start = frame(0, 0)
        val first = guard.observe(start)
        assertTrue(first.noPriorComparison)
        assertEquals(170.0, first.filteredFeatures!!.kneeAngleDeg!!, 1e-9)
        val next = frame(1, 100, 160.0, 396.0)
        val out = guard.observe(next)
        assertTrue(out.accepted)
        assertFalse(out.noPriorComparison)
        assertEquals(TemporalGuardReason.ACCEPTED, out.reason)
        assertEquals(170.0 + (1.0 - exp(-1.0)) * -10.0, out.filteredFeatures!!.kneeAngleDeg!!, 1e-9)
        assertEquals(next.metadata, out.filteredFeatures!!.metadata)
        assertEquals(FeatureReason.NONE, out.filteredFeatures!!.reason)
    }

    @Test fun angleSpikeClosesTokenAndCannotContinueAcrossIt() {
        val guard = P1TemporalGuard(config)
        guard.observe(frame(0, 0, 170.0))
        val spike = guard.observe(frame(1, 50, 30.0))
        assertEquals(TemporalGuardReason.ANGLE_RATE_EXCEEDED, spike.reason)
        assertFalse(spike.accepted)
        assertNull(spike.filteredFeatures)
        assertEquals(token, spike.closedToken)
        assertEquals(TemporalGuardReason.TOKEN_CLOSED, guard.observe(frame(2, 100)).reason)
        val fresh = SessionToken("test-session", "segment-1", 1)
        val restored = guard.observe(frame(3, 150, 150.0, token = fresh))
        assertTrue(restored.accepted)
        assertTrue(restored.noPriorComparison)
        assertEquals(150.0, restored.filteredFeatures!!.kneeAngleDeg!!, 1e-9)
        assertEquals(TemporalGuardReason.TOKEN_CLOSED, guard.observe(frame(4, 200)).reason)
        assertTrue(guard.observe(frame(5, 250, 145.0, token = fresh)).accepted)
    }

    @Test fun lengthCollapseCanBeRejectedIndependentlyOfAngleGate() {
        val guard = P1TemporalGuard(config.copy(maxAngleVelocityDegPerSecond = null))
        guard.observe(frame(0, 0, length = 400.0))
        val collapse = guard.observe(frame(1, 100, angle = 169.0, length = 40.0))
        assertEquals(TemporalGuardReason.LENGTH_RATE_EXCEEDED, collapse.reason)
        assertEquals(token, collapse.closedToken)
        assertNull(collapse.filteredFeatures)
    }

    @Test fun equivalentConstantInputGivesSameEmaAtDifferentCadences() {
        // Both quality gates disabled explicitly for ablation; this is not a project threshold.
        val noGates = config.copy(maxAngleVelocityDegPerSecond = null, maxRelativeLengthRatePerSecond = null)
        val slower = P1TemporalGuard(noGates)
        slower.observe(frame(0, 0))
        val one = slower.observe(frame(1, 120, 140.0)).filteredFeatures!!.kneeAngleDeg!!
        val faster = P1TemporalGuard(noGates)
        faster.observe(frame(0, 0))
        faster.observe(frame(1, 60, 140.0))
        val two = faster.observe(frame(2, 120, 140.0)).filteredFeatures!!.kneeAngleDeg!!
        assertEquals(one, two, 1e-9)
    }

    @Test fun sameLinearMovementPassesVelocityGateAtDifferentCadences() {
        fun follow(stepMs: Long): List<TemporalGuardResult> {
            val guard = P1TemporalGuard(config)
            return (0L..(300L / stepMs)).map { index ->
                val ms = index * stepMs
                guard.observe(frame(index, ms, angle = 170.0 - 100.0 * ms / 1000.0))
            }
        }
        assertTrue(follow(50).all { it.accepted })
        assertTrue(follow(100).all { it.accepted })
    }

    @Test fun emaCanBeDisabledWithoutDisablingRateGate() {
        val guard = P1TemporalGuard(config.copy(tauMs = null, maxRelativeLengthRatePerSecond = null))
        assertEquals(170.0, guard.observe(frame(0, 0)).filteredFeatures!!.kneeAngleDeg!!, 1e-9)
        val good = guard.observe(frame(1, 100, 160.0))
        assertTrue(good.accepted)
        assertEquals(160.0, good.filteredFeatures!!.kneeAngleDeg!!, 1e-9)
        val spike = guard.observe(frame(2, 200, 30.0))
        assertEquals(TemporalGuardReason.ANGLE_RATE_EXCEEDED, spike.reason)
        assertNull(spike.filteredFeatures)
    }

    @Test fun emaOnlyAndAllDisabledAreExplicitAblations() {
        val emaOnly = P1TemporalGuard(config.copy(maxAngleVelocityDegPerSecond = null, maxRelativeLengthRatePerSecond = null))
        emaOnly.observe(frame(0, 0))
        val filtered = emaOnly.observe(frame(1, 100, 30.0))
        assertTrue(filtered.accepted)
        assertEquals(170.0 + (1.0 - exp(-1.0)) * -140.0, filtered.filteredFeatures!!.kneeAngleDeg!!, 1e-9)

        val allDisabled = P1TemporalGuard(config.copy(tauMs = null, maxAngleVelocityDegPerSecond = null,
            maxRelativeLengthRatePerSecond = null, maxGapMs = Long.MAX_VALUE))
        allDisabled.observe(frame(0, 0))
        val extremeGap = allDisabled.observe(frame(1, Long.MAX_VALUE, 30.0))
        assertTrue(extremeGap.accepted)
        assertEquals(30.0, extremeGap.filteredFeatures!!.kneeAngleDeg!!, 1e-9)
    }

    @Test fun disabledEmaIsAllowedButInvalidTauIsRejected() {
        P1TemporalGuard(config.copy(tauMs = null))
        for (invalid in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                config.copy(tauMs = invalid)
                fail("invalid tau accepted: $invalid")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun missingGapAndBadTimestampsCloseRatherThanJoin() {
        fun attempt(next: ExtractedFeatures, expected: TemporalGuardReason) {
            val guard = P1TemporalGuard(config)
            guard.observe(frame(0, 0))
            val result = guard.observe(next)
            assertEquals(expected, result.reason)
            assertEquals(token, result.closedToken)
            assertNull(result.filteredFeatures)
            assertEquals(TemporalGuardReason.TOKEN_CLOSED, guard.observe(frame(2, 300)).reason)
        }
        attempt(frame(1, 50, quality = ObservationQuality.MISSING_DATA, reason = FeatureReason.NO_POSE), TemporalGuardReason.INVALID_FEATURE)
        attempt(frame(1, 251), TemporalGuardReason.GAP)
        attempt(frame(1, 0), TemporalGuardReason.TIMESTAMP_INVALID)
        attempt(frame(0, 50), TemporalGuardReason.TIMESTAMP_INVALID)
        attempt(frame(1, 50, timebase = "other"), TemporalGuardReason.TIMEBASE_CHANGED)
        attempt(frame(1, 50, width = 1000), TemporalGuardReason.GEOMETRY_CHANGED)
        attempt(frame(1, 50, side = ObservedSide.RIGHT), TemporalGuardReason.GEOMETRY_CHANGED)
    }

    @Test fun staleForeignAndConflictingTokensDoNotInterruptCurrentSegment() {
        val guard = P1TemporalGuard(config)
        guard.observe(frame(0, 0))
        assertEquals(token, guard.interrupt())
        assertNull(guard.interrupt())
        val fresh = SessionToken("test-session", "segment-1", 1)
        guard.observe(frame(1, 50, token = fresh))
        val stale = guard.observe(frame(2, 60, token = token, quality = ObservationQuality.MISSING_DATA))
        assertEquals(TemporalGuardReason.TOKEN_CLOSED, stale.reason)
        assertNull(stale.closedToken)
        val conflict = guard.observe(frame(2, 60, token = SessionToken("test-session", "different", 1)))
        assertEquals(TemporalGuardReason.TOKEN_CONFLICT, conflict.reason)
        val foreign = guard.observe(frame(2, 60, token = SessionToken("other-session", "segment-5", 5)))
        assertEquals(TemporalGuardReason.SESSION_CHANGED, foreign.reason)
        assertTrue(guard.observe(frame(3, 100, 165.0, token = fresh)).accepted)
    }

    @Test fun unexpectedNewTokenRequiresClosingOldBeforeRetryingNewFrame() {
        val guard = P1TemporalGuard(config)
        guard.observe(frame(0, 0))
        val fresh = SessionToken("test-session", "segment-1", 1)
        val next = frame(1, 50, 160.0, token = fresh)
        val change = guard.observe(next)
        assertEquals(TemporalGuardReason.TOKEN_CHANGED, change.reason)
        assertEquals(token, change.closedToken)
        assertTrue(guard.observe(next).accepted)
    }

    @Test fun outputsDoNotDependOnFutureSamples() {
        fun prefix(withFuture: Boolean): List<Double?> {
            val guard = P1TemporalGuard(config)
            val inputs = mutableListOf(frame(0, 0), frame(1, 100, 160.0), frame(2, 200, 150.0))
            if (withFuture) inputs += frame(3, 250, 20.0)
            return inputs.map { guard.observe(it).filteredFeatures?.kneeAngleDeg }.take(3)
        }
        assertEquals(prefix(false), prefix(true))
    }
}
