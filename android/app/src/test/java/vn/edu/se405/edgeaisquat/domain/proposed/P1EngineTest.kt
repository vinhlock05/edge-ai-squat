package vn.edu.se405.edgeaisquat.domain.proposed

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEngine
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** Synthetic knee-angle sequences only; thresholds are unit-test values, not P1 settings. */
class P1EngineTest {
    private val token = SessionToken("s", "seg", 1)
    private val b0 = BaselineConfig("unit-b0", .5, 160.0, 150.0, 5.0, 8.0, 500)
    private val allOff = P1Config("unit-off", null, .5, 160.0, 150.0, 5.0, 8.0,
        phaseDwellMs = 0, qualityWindowMs = 0, requiredValidTimeRatio = 0.0,
        maxObservationContributionMs = 100, maxAngleVelocityDegPerSecond = null, maxGapMs = 500)

    private fun features(angle: Double, ms: Long, frame: Long = ms) = ExtractedFeatures(
        FrameMetadata(token, frame, ms, "cam", ms, ms, 1000, 1000, 0), ObservedSide.LEFT,
        angle, 1.0 - (170.0 - angle) / 200.0, 400.0, ObservationQuality.VALID, FeatureReason.NONE,
    )

    /** Angles at a fixed 33 ms period. */
    private fun run(engine: P1Engine, angles: List<Double>, startMs: Long = 0): List<BaselineEvent> =
        angles.flatMapIndexed { i, a -> engine.observe(features(a, startMs + i * 33L)).events }

    private val squat = listOf(170.0, 168.0, 160.0, 150.0, 140.0, 130.0, 120.0, 115.0, 118.0, 125.0,
        135.0, 145.0, 155.0, 165.0, 170.0, 172.0, 172.0, 172.0)

    private fun completed(events: List<BaselineEvent>) = events.filterIsInstance<BaselineEvent.RepetitionCompleted>()

    @Test fun withEveryComponentOffP1MatchesB0PhaseEvents() {
        val b = BaselineEngine(b0)
        val p = P1Engine(allOff)
        val angles = squat + squat + listOf(170.0, 149.0, 171.0, 172.0)
        angles.forEachIndexed { i, a ->
            val rb = b.observe(features(a, i * 33L))
            val rp = p.observe(features(a, i * 33L))
            assertEquals(rb.phase, rp.phase)
            assertEquals(rb.filteredKneeAngleDeg!!, rp.filteredKneeAngleDeg!!, 1e-9)
            assertEquals(rb.events.map { it::class }, rp.events.map { it::class })
        }
    }

    @Test fun elapsedTimeEmaUsesActualDelta() {
        val p = P1Engine(allOff.copy(emaTauMs = 100.0))
        p.observe(features(170.0, 0))
        val r = p.observe(features(150.0, 50))
        val alpha = 1.0 - exp(-50.0 / 100.0)
        assertEquals(170.0 + alpha * (150.0 - 170.0), r.filteredKneeAngleDeg!!, 1e-9)
        val r2 = p.observe(features(150.0, 250, frame = 251))
        val alpha2 = 1.0 - exp(-200.0 / 100.0)
        assertEquals(r.filteredKneeAngleDeg!! + alpha2 * (150.0 - r.filteredKneeAngleDeg!!), r2.filteredKneeAngleDeg!!, 1e-9)
    }

    @Test fun briefJitterBelowStandingThresholdCountsInB0ButNotWithDwell() {
        // A ~100 ms dip between long standing runs: B0 counts a spurious repetition.
        val jitter = List(8) { 170.0 } + listOf(140.0, 140.0, 140.0) + List(8) { 172.0 }
        val b = BaselineEngine(b0.copy(emaAlpha = 1.0))
        val bEvents = jitter.flatMapIndexed { i, a -> b.observe(features(a, i * 33L)).events }
        assertEquals(1, completed(bEvents).size)
        val p = P1Engine(allOff.copy(fixedEmaAlpha = 1.0, phaseDwellMs = 150))
        assertEquals(0, completed(run(p, jitter)).size)
        assertEquals(MotionPhase.STANDING, p.currentPhase)
    }

    @Test fun dwellKeepsCandidateTimeSeparateFromConfirmation() {
        val p = P1Engine(allOff.copy(fixedEmaAlpha = 1.0, phaseDwellMs = 66))
        val events = run(p, squat)
        val start = events.filterIsInstance<BaselineEvent.RepetitionStarted>().single()
        val descending = events.filterIsInstance<BaselineEvent.PhaseChanged>().first { it.phase == MotionPhase.DESCENDING }
        assertEquals(descending.candidateSourceMs, start.startSourceMs)
        assertEquals(66L, descending.confirmedSourceMs - descending.candidateSourceMs)
        assertEquals(1, completed(events).size)
    }

    @Test fun dwellIsNotSatisfiedByTimeSpentInAGap() {
        val p = P1Engine(allOff.copy(fixedEmaAlpha = 1.0, phaseDwellMs = 100))
        run(p, List(6) { 170.0 })
        p.observe(features(140.0, 200))      // descent candidate at 200
        p.observeMissing(233); p.observeMissing(266); p.observeMissing(299)
        p.observe(features(140.0, 332))      // 132 ms after candidate, but no frames in between
        assertEquals(MotionPhase.STANDING, p.currentPhase)
        // A new candidate starts at 332 and needs 100 ms of observed frames.
        listOf(365L, 398L, 431L).forEach { p.observe(features(140.0, it)) }
        assertEquals(MotionPhase.STANDING, p.currentPhase)
        p.observe(features(140.0, 464))
        assertEquals(MotionPhase.DESCENDING, p.currentPhase)
    }

    @Test fun minimumSeenDuringDwellBelongsToTheRepetition() {
        val p = P1Engine(allOff.copy(fixedEmaAlpha = 1.0, phaseDwellMs = 66))
        run(p, List(6) { 170.0 })
        // 130 is the lowest angle and happens while the descent is still pending.
        listOf(140.0, 130.0, 135.0, 135.0, 135.0, 141.0, 150.0, 165.0, 170.0)
            .forEachIndexed { i, a -> p.observe(features(a, 200L + i * 33)) }
        val events = (0..3).flatMap { p.observe(features(172.0, 500L + it * 33)).events }
        // Bottom candidate time is the minimum's time (233), not the confirm time.
        val bottom = completed(events).singleOrNull()
            ?: error("expected one completed repetition")
        assertEquals(130.0, bottom.minFilteredKneeAngleDeg, 1e-9)
        assertEquals(233L, bottom.bottomCandidateSourceMs)
    }

    @Test fun lowValidTimeRatioHoldsPhaseChangesUntilQualityRecovers() {
        val p = P1Engine(allOff.copy(fixedEmaAlpha = 1.0, qualityWindowMs = 300,
            requiredValidTimeRatio = .8, maxObservationContributionMs = 100))
        run(p, listOf(170.0, 170.0, 170.0, 170.0))
        assertEquals(MotionPhase.STANDING, p.currentPhase)
        // Most of the last 300 ms missing: dropping below the exit threshold is not confirmed.
        p.observeMissing(150); p.observeMissing(183); p.observeMissing(216); p.observeMissing(249)
        p.observe(features(140.0, 282))
        assertTrue(p.validTimeRatio()!! < .8)
        assertEquals(MotionPhase.STANDING, p.currentPhase)
        // Valid frames refill the window and the pending change is confirmed.
        listOf(315L, 348L, 381L, 414L, 447L, 480L, 513L).forEach { p.observe(features(140.0, it)) }
        assertEquals(MotionPhase.DESCENDING, p.currentPhase)
    }

    @Test fun velocityGateFlagsSingleFrameSpike() {
        val p = P1Engine(allOff.copy(maxAngleVelocityDegPerSecond = 600.0))
        p.observe(features(170.0, 0))
        assertTrue(p.isOutlier(features(100.0, 33)))   // 70 deg in 33 ms ≈ 2100 deg/s
        assertFalse(p.isOutlier(features(165.0, 33)))  // 5 deg in 33 ms ≈ 150 deg/s
        assertFalse(P1Engine(allOff).isOutlier(features(100.0, 33)))
    }

    @Test fun qualityWindowOffReportsNoRatio() {
        val p = P1Engine(allOff)
        run(p, listOf(170.0, 170.0))
        assertNull(p.validTimeRatio())
    }
}
