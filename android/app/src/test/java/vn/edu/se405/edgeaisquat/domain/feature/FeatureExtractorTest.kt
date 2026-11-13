package vn.edu.se405.edgeaisquat.domain.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

class FeatureExtractorTest {
    // Explicit test-only values, not chosen or validated for the project dataset.
    private val config = FeatureQualityConfig(minVisibility = 0.5f, minPresence = null, minVectorLengthPx = 1.0)
    private val extractor = FeatureExtractor(config)
    private val token = SessionToken("session", "segment", 1)
    private fun meta(
        token: SessionToken = this.token, width: Int = 200, height: Int = 100, rotation: Int = 0,
    ) = FrameMetadata(token, 1, 10, "camera", 10, 20, width, height, rotation)
    private fun point(index: Int, x: Float, y: Float, visibility: Float? = 0.9f, presence: Float? = 0.9f, z: Float = 0f) =
        PoseLandmark(index, x, y, z, visibility, presence)
    private fun left() = listOf(
        point(11, 0.5f, 0.0f), point(23, 0.5f, 0.1f),
        point(25, 0.5f, 0.5f), point(27, 0.5f, 0.9f),
    )
    private fun pose(points: List<PoseLandmark> = left(), metadata: FrameMetadata = meta()) =
        PoseObservation(metadata, 21, points, PoseStatus.SUCCESS)
    private fun reference(
        metadata: FrameMetadata = meta(), side: ObservedSide = ObservedSide.LEFT, length: Double = 80.0,
    ) = StandingReference(metadata.token, side, metadata.widthPx, metadata.heightPx, metadata.rotationDegrees, length)

    @Test
    fun computesStraightLegAndHeightWithFixedReference() {
        val result = extractor.extract(pose(), ObservedSide.LEFT, reference())
        assertEquals(ObservationQuality.VALID, result.quality)
        assertEquals(FeatureReason.NONE, result.reason)
        assertEquals(180.0, result.kneeAngleDeg!!, 0.001)
        assertEquals(1.0, result.relativeHipHeight!!, 0.0001)
        assertEquals(80.0, result.projectedLegLengthPx!!, 0.0001)
        assertEquals(MotionPhase.UNKNOWN, result.toMotionObservation().phase)
    }

    @Test
    fun usesPixelGeometryOnNonsquareFrameRatherThanNormalizedAxes() {
        val points = listOf(point(11, 0.5f, 0f), point(23, 0.3f, 0.1f), point(25, 0.5f, 0.5f), point(27, 0.7f, 0.1f))
        val result = extractor.extract(pose(points), ObservedSide.LEFT, reference(length = 120.0))
        assertEquals(90.0, result.kneeAngleDeg!!, 0.001)
        // A normalized-axis-only implementation would yield about 53.13 degrees.
        assertTrue(kotlin.math.abs(result.kneeAngleDeg - 53.13) > 30.0)
        assertEquals(0.0, result.relativeHipHeight!!, 0.0001)
    }

    @Test
    fun findsAnatomicalRightSideByIndexEvenWhenListIsUnordered() {
        val right = listOf(point(12, .5f, 0f), point(24, .5f, .1f), point(26, .5f, .5f), point(28, .5f, .9f))
        val result = extractor.extract(pose((right + left()).reversed()), ObservedSide.RIGHT, reference(side = ObservedSide.RIGHT))
        assertEquals(ObservationQuality.VALID, result.quality)
        assertEquals(180.0, result.kneeAngleDeg!!, 0.001)
    }

    @Test
    fun geometryIsTranslationAndMirrorInvariantAndDoesNotUseZ() {
        val original = listOf(point(11, .5f, .1f), point(23, .3f, .2f), point(25, .5f, .5f), point(27, .7f, .7f))
        val translated = original.map { it.copy(x = it.x + .1f, y = it.y + .1f, z = 100f) }
        val mirrored = original.map { it.copy(x = 1f - it.x, z = -100f) }
        val a = extractor.extract(pose(original), ObservedSide.LEFT, reference())
        val b = extractor.extract(pose(translated), ObservedSide.LEFT, reference())
        val c = extractor.extract(pose(mirrored), ObservedSide.LEFT, reference())
        assertEquals(a.kneeAngleDeg!!, b.kneeAngleDeg!!, .001)
        assertEquals(a.kneeAngleDeg, c.kneeAngleDeg!!, .001)
        assertEquals(a.relativeHipHeight!!, b.relativeHipHeight!!, .0001)
        assertEquals(a.relativeHipHeight, c.relativeHipHeight!!, .0001)
    }

    @Test
    fun noReferenceReturnsPartialFeaturesWithoutAssumingStanding() {
        val result = extractor.extract(pose(), ObservedSide.LEFT, null)
        assertEquals(FeatureReason.MISSING_REFERENCE, result.reason)
        assertEquals(ObservationQuality.MISSING_DATA, result.quality)
        assertEquals(180.0, result.kneeAngleDeg!!, .001)
        assertEquals(80.0, result.projectedLegLengthPx!!, .001)
        assertNull(result.relativeHipHeight)
        assertEquals(ObservationQuality.MISSING_DATA, result.toMotionObservation().quality)
    }

    @Test
    fun rejectsReferenceForDifferentTokenSideOrImageGeometry() {
        val mismatches = listOf(
            reference().copy(token = token.copy(segmentId = "other")),
            reference().copy(token = token.copy(engineGeneration = 2)),
            reference().copy(side = ObservedSide.RIGHT),
            reference().copy(widthPx = 100),
            reference().copy(heightPx = 200),
            reference().copy(rotationDegrees = 90),
        )
        mismatches.forEach {
            val result = extractor.extract(pose(), ObservedSide.LEFT, it)
            assertEquals(FeatureReason.REFERENCE_MISMATCH, result.reason)
            assertEquals(ObservationQuality.INVALID_INPUT, result.quality)
            assertNull(result.relativeHipHeight)
        }
    }

    @Test
    fun reportsNoPoseAndPoseErrorSeparately() {
        val absent = PoseObservation(meta(), 21, emptyList(), PoseStatus.NO_POSE)
        val failed = PoseObservation(meta(), 21, emptyList(), PoseStatus.ERROR, "failure")
        assertEquals(FeatureReason.NO_POSE, extractor.extract(absent, ObservedSide.LEFT, reference()).reason)
        assertEquals(FeatureReason.POSE_ERROR, extractor.extract(failed, ObservedSide.LEFT, reference()).reason)
    }

    @Test
    fun missingOrOutsideRequiredLandmarkIsNotAValidFeature() {
        val missing = extractor.extract(pose(left().filter { it.index != 11 }), ObservedSide.LEFT, reference())
        val outside = extractor.extract(pose(left().map { if (it.index == 27) it.copy(y = 1.1f) else it }), ObservedSide.LEFT, reference())
        assertEquals(FeatureReason.MISSING_LANDMARK, missing.reason)
        assertEquals(FeatureReason.OUT_OF_FRAME, outside.reason)
        assertNull(missing.kneeAngleDeg)
        assertNull(outside.relativeHipHeight)
    }

    @Test
    fun absentScoresAreNotZeroAndDisabledScoreGateIsExplicit() {
        val missingVisibility = left().map { if (it.index == 25) it.copy(visibility = null) else it }
        assertEquals(FeatureReason.MISSING_VISIBILITY, extractor.extract(pose(missingVisibility), ObservedSide.LEFT, reference()).reason)
        val missingPresence = left().map { it.copy(presence = null) }
        assertEquals(ObservationQuality.VALID, extractor.extract(pose(missingPresence), ObservedSide.LEFT, reference()).quality)
        val both = FeatureExtractor(FeatureQualityConfig(.5f, .5f, 1.0))
        assertEquals(FeatureReason.MISSING_PRESENCE, both.extract(pose(missingPresence), ObservedSide.LEFT, reference()).reason)
    }

    @Test
    fun lowVisibilityAndPresenceAreDistinguished() {
        val weakVisibility = left().map { if (it.index == 25) it.copy(visibility = .4f) else it }
        val weakPresence = left().map { if (it.index == 27) it.copy(presence = .4f) else it }
        assertEquals(FeatureReason.LOW_VISIBILITY, extractor.extract(pose(weakVisibility), ObservedSide.LEFT, reference()).reason)
        val both = FeatureExtractor(FeatureQualityConfig(.5f, .5f, 1.0))
        assertEquals(FeatureReason.LOW_PRESENCE, both.extract(pose(weakPresence), ObservedSide.LEFT, reference()).reason)
        assertEquals(ObservationQuality.LOW_CONFIDENCE, both.extract(pose(weakPresence), ObservedSide.LEFT, reference()).quality)
    }

    @Test
    fun rejectsZeroAndSubthresholdVectorOrReference() {
        val zero = left().map { if (it.index == 23) it.copy(x = .5f, y = .5f) else it }
        val near = left().map { if (it.index == 23) it.copy(x = .5f, y = .499f) else it }
        assertEquals(FeatureReason.DEGENERATE_LEG, extractor.extract(pose(zero), ObservedSide.LEFT, reference()).reason)
        assertEquals(FeatureReason.DEGENERATE_LEG, extractor.extract(pose(near), ObservedSide.LEFT, reference()).reason)
        assertEquals(FeatureReason.DEGENERATE_REFERENCE, extractor.extract(pose(), ObservedSide.LEFT, reference(length = .5)).reason)
    }

    @Test
    fun subnormalReferenceCannotProduceInfiniteValidHipHeight() {
        val tinyMinimum = FeatureExtractor(FeatureQualityConfig(.5f, null, Double.MIN_VALUE))
        val result = tinyMinimum.extract(pose(), ObservedSide.LEFT, reference(length = Double.MIN_VALUE))
        assertEquals(ObservationQuality.INVALID_INPUT, result.quality)
        assertEquals(FeatureReason.NON_FINITE_FEATURE, result.reason)
        assertNull(result.relativeHipHeight)
        assertEquals(ObservationQuality.INVALID_INPUT, result.toMotionObservation().quality)
    }

    @Test
    fun rejectsInvalidConfigurationAndReferenceAtConstruction() {
        for (invalid in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            try { FeatureQualityConfig(.5f, null, invalid); throw AssertionError("expected invalid min vector") }
            catch (_: IllegalArgumentException) { }
            try { reference(length = invalid); throw AssertionError("expected invalid reference") }
            catch (_: IllegalArgumentException) { }
        }
        try { FeatureQualityConfig(null, null, 1.0); throw AssertionError("expected score policy") }
        catch (_: IllegalArgumentException) { }
        try { FeatureQualityConfig(1.1f, null, 1.0); throw AssertionError("expected valid confidence") }
        catch (_: IllegalArgumentException) { }
    }
}
