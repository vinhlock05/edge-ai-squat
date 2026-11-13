package vn.edu.se405.edgeaisquat.domain.baseline

import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** All angles, thresholds and timelines here are synthetic unit-test fixtures only. */
class BaselineEngineTest {
    private val token = SessionToken("session", "segment", 1)
    private val config = BaselineConfig("test-only", 1.0, 160.0, 150.0, 5.0, 8.0, 200)
    private fun frame(
        angle: Double, ms: Long, height: Double = 1.0, token: SessionToken = this.token,
        base: String = "camera", frameId: Long = ms, side: ObservedSide = ObservedSide.LEFT,
        width: Int = 200, quality: ObservationQuality = ObservationQuality.VALID,
        reason: FeatureReason = FeatureReason.NONE,
    ): ExtractedFeatures {
        val metadata = FrameMetadata(token, frameId, ms, base, ms, ms, width, 100, 0)
        return ExtractedFeatures(metadata, side, angle, height, 80.0, quality, reason)
    }
    private fun opened(engine: BaselineEngine) {
        engine.observe(frame(170.0, 0))
        assertTrue(engine.observe(frame(145.0, 100)).events.any { it is BaselineEvent.RepetitionStarted })
    }
    private fun complete(engine: BaselineEngine): BaselineEvent.RepetitionCompleted {
        engine.observe(frame(130.0, 200, .7))
        engine.observe(frame(136.0, 300, .8))
        engine.observe(frame(139.0, 400, .9))
        return engine.observe(frame(165.0, 500)).events.filterIsInstance<BaselineEvent.RepetitionCompleted>().single()
    }

    @Test fun fullRepHasCandidateBeforeConfirmationAndUnknownAssessments() {
        val engine = BaselineEngine(config)
        opened(engine)
        val result = complete(engine)
        assertEquals(100L, result.startSourceMs)
        assertEquals(200L, result.bottomCandidateSourceMs)
        assertEquals(300L, result.bottomConfirmedSourceMs)
        assertEquals(500L, result.endSourceMs)
        assertEquals(130.0, result.minFilteredKneeAngleDeg, 0.0001)
        assertEquals(.7, result.minRelativeHipHeight, 0.0001)
        assertEquals(AssessmentResult.UNKNOWN, result.c1)
        assertEquals(AssessmentResult.UNKNOWN, result.c2)
        assertEquals("target_not_configured", result.c1Reason)
        assertEquals("target_not_configured", result.c2Reason)
        assertEquals(token, result.token)
        assertEquals("camera", result.sourceTimebaseId)
    }

    @Test fun shallowRepIsCountedByReversalNotDepthTarget() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.observe(frame(151.0, 200))
        engine.observe(frame(154.0, 300))
        val result = engine.observe(frame(165.0, 400)).events.filterIsInstance<BaselineEvent.RepetitionCompleted>().single()
        assertEquals(145.0, result.minFilteredKneeAngleDeg, .001)
        assertEquals(AssessmentResult.UNKNOWN, result.c1)
    }

    @Test fun bothReversalThresholdsCrossedInOneFrameEmitOrderedPhases() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.observe(frame(130.0, 200))
        val phases = engine.observe(frame(150.0, 300)).events.filterIsInstance<BaselineEvent.PhaseChanged>()
        assertEquals(listOf(MotionPhase.BOTTOM, MotionPhase.ASCENDING), phases.map { it.phase })
        assertTrue(phases.all { it.candidateSourceMs == 200L && it.confirmedSourceMs == 300L })
        assertTrue(phases.all { it.token == token && it.sourceTimebaseId == "camera" })
        val rep = engine.observe(frame(165.0, 400)).events.filterIsInstance<BaselineEvent.RepetitionCompleted>().single()
        assertEquals(200L, rep.bottomCandidateSourceMs)
        assertEquals(300L, rep.bottomConfirmedSourceMs)
    }

    @Test fun smallJitterDoesNotCauseFalseInterruption() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.observe(frame(130.0, 200))
        assertEquals(MotionPhase.DESCENDING, engine.observe(frame(134.0, 300)).phase)
        assertEquals(MotionPhase.BOTTOM, engine.observe(frame(136.0, 400)).phase)
        assertEquals(MotionPhase.BOTTOM, engine.observe(frame(134.0, 500)).phase)
        assertEquals(MotionPhase.ASCENDING, engine.observe(frame(140.0, 600)).phase)
        assertEquals(200L, engine.observe(frame(165.0, 700)).events.filterIsInstance<BaselineEvent.RepetitionCompleted>().single().bottomCandidateSourceMs)
    }

    @Test fun significantRedescentDuringAscentInterruptsInsteadOfCompleting() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.observe(frame(100.0, 200))
        assertEquals(MotionPhase.ASCENDING, engine.observe(frame(130.0, 300)).phase)
        assertEquals(MotionPhase.ASCENDING, engine.observe(frame(127.0, 400)).phase)
        val reversed = engine.observe(frame(110.0, 500))
        assertFalse(reversed.accepted)
        assertEquals(InterruptionReason.DIRECTION_REVERSED, reversed.reason)
        assertEquals(InterruptionReason.DIRECTION_REVERSED, reversed.events.filterIsInstance<BaselineEvent.RepetitionInterrupted>().single().reason)
        assertEquals(InterruptionReason.TOKEN_CLOSED, engine.observe(frame(165.0, 600)).reason)
    }

    @Test fun emaUsesExplicitFixedAlphaAndResetsOnInterruption() {
        val engine = BaselineEngine(config.copy(emaAlpha = .5))
        assertEquals(170.0, engine.observe(frame(170.0, 0)).filteredKneeAngleDeg!!, .001)
        assertEquals(150.0, engine.observe(frame(130.0, 100)).filteredKneeAngleDeg!!, .001)
        engine.interrupt()
        val next = token.copy(segmentId = "next", engineGeneration = 2)
        assertEquals(170.0, engine.observe(frame(170.0, 200, token = next)).filteredKneeAngleDeg!!, .001)
    }

    @Test fun callerPauseInterruptsOnceAndCannotCompleteOldRep() {
        val engine = BaselineEngine(config)
        opened(engine)
        val interrupted = engine.interrupt()
        assertEquals(InterruptionReason.CALLER, interrupted.filterIsInstance<BaselineEvent.RepetitionInterrupted>().single().reason)
        assertTrue(engine.interrupt().isEmpty())
        assertEquals(InterruptionReason.TOKEN_CLOSED, engine.observe(frame(165.0, 200)).reason)
    }

    @Test fun oldTokenCannotRestartAfterLossButNewGenerationCan() {
        val engine = BaselineEngine(config)
        opened(engine)
        val missing = frame(130.0, 200, quality = ObservationQuality.MISSING_DATA, reason = FeatureReason.NO_POSE)
        assertEquals(1, engine.observe(missing).events.filterIsInstance<BaselineEvent.RepetitionInterrupted>().size)
        listOf(170.0, 145.0, 130.0, 140.0, 165.0).forEachIndexed { i, angle ->
            val stale = engine.observe(frame(angle, 300L + i * 100L))
            assertFalse(stale.accepted)
            assertEquals(InterruptionReason.TOKEN_CLOSED, stale.reason)
            assertTrue(stale.events.isEmpty())
        }
        val next = token.copy(segmentId = "new", engineGeneration = 2)
        assertTrue(engine.observe(frame(170.0, 900, token = next)).accepted)
        assertTrue(engine.observe(frame(145.0, 1000, token = next)).events.any { it is BaselineEvent.RepetitionStarted })
    }

    @Test fun engineCannotChangeSessionOrReopenOlderGeneration() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.interrupt()
        val wrong = token.copy(sessionId = "different", segmentId = "s", engineGeneration = 10)
        assertEquals(InterruptionReason.SESSION_CHANGED, engine.observe(frame(170.0, 200, token = wrong)).reason)
        val sameGeneration = token.copy(segmentId = "other")
        assertEquals(InterruptionReason.TOKEN_CLOSED, engine.observe(frame(170.0, 300, token = sameGeneration)).reason)
        val next = token.copy(segmentId = "new", engineGeneration = 2)
        assertTrue(engine.observe(frame(170.0, 400, token = next)).accepted)
        assertEquals(InterruptionReason.TOKEN_CLOSED, engine.observe(frame(170.0, 500)).reason)
        assertTrue(engine.observe(frame(170.0, 600, token = next)).accepted)
    }

    @Test fun staleOrForeignCallbacksDoNotInterruptCurrentRepEvenWhenQualityMissing() {
        val engine = BaselineEngine(config)
        opened(engine)
        engine.interrupt()
        val next = token.copy(segmentId = "new", engineGeneration = 2)
        engine.observe(frame(170.0, 200, token = next))
        engine.observe(frame(145.0, 300, token = next))
        val otherSession = next.copy(sessionId = "other")
        val otherSegment = next.copy(segmentId = "unknown")
        assertEquals(InterruptionReason.TOKEN_CONFLICT, engine.observe(frame(130.0, 400, token = otherSegment)).reason)
        listOf(
            frame(130.0, 400, token = token),
            frame(130.0, 400, token = token, quality = ObservationQuality.MISSING_DATA, reason = FeatureReason.NO_POSE),
            frame(130.0, 400, token = otherSession, quality = ObservationQuality.MISSING_DATA, reason = FeatureReason.NO_POSE),
            frame(130.0, 400, token = otherSegment),
        ).forEach {
            val stale = engine.observe(it)
            assertFalse(stale.accepted)
            assertEquals(MotionPhase.DESCENDING, stale.phase)
            assertTrue(stale.events.isEmpty())
        }
        engine.observe(frame(130.0, 400, token = next))
        engine.observe(frame(140.0, 500, token = next))
        val end = engine.observe(frame(165.0, 600, token = next))
        assertEquals(1, end.events.filterIsInstance<BaselineEvent.RepetitionCompleted>().size)
    }

    @Test fun tokenTimebaseGapAndInvalidFramesInterruptExactlyOnce() {
        val cases = listOf(
            frame(130.0, 200, token = token.copy(segmentId = "next", engineGeneration = 2)) to InterruptionReason.TOKEN_CHANGED,
            frame(130.0, 200, base = "other") to InterruptionReason.TIMEBASE_CHANGED,
            frame(130.0, 301) to InterruptionReason.GAP,
            frame(130.0, 100, frameId = 101) to InterruptionReason.TIMESTAMP_INVALID,
            frame(130.0, 200, frameId = 100) to InterruptionReason.TIMESTAMP_INVALID,
            frame(130.0, 200, side = ObservedSide.RIGHT) to InterruptionReason.GEOMETRY_CHANGED,
            frame(130.0, 200, width = 201) to InterruptionReason.GEOMETRY_CHANGED,
            frame(130.0, 200, quality = ObservationQuality.MISSING_DATA, reason = FeatureReason.NO_POSE) to InterruptionReason.INVALID_FEATURE,
            frame(Double.NaN, 200) to InterruptionReason.INVALID_FEATURE,
        )
        cases.forEach { (bad, expected) ->
            val engine = BaselineEngine(config)
            opened(engine)
            val result = engine.observe(bad)
            assertFalse(result.accepted)
            assertEquals(expected, result.reason)
            val interruption = result.events.filterIsInstance<BaselineEvent.RepetitionInterrupted>().single()
            assertEquals(expected, interruption.reason)
            assertEquals(token, interruption.token)
            assertEquals(100L, interruption.lastObservedSourceMs)
            assertTrue(engine.interrupt().isEmpty())
            assertFalse(engine.observe(frame(165.0, 400)).events.any { it is BaselineEvent.RepetitionCompleted })
        }
    }

    @Test fun configMustBeExplicitAndValid() {
        val invalid = listOf(
            { config.copy(configId = "") }, { config.copy(emaAlpha = 0.0) },
            { config.copy(emaAlpha = Double.NaN) }, { config.copy(standingEnterDeg = 150.0) },
            { config.copy(reversalEnterDeg = 0.0) }, { config.copy(reversalExitDeg = 4.0) },
            { config.copy(maxGapMs = 0) },
        )
        invalid.forEach { build ->
            try { build(); fail("expected invalid config") } catch (_: IllegalArgumentException) { }
        }
    }
}
