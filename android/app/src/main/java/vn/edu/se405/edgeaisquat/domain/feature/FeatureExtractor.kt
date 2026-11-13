package vn.edu.se405.edgeaisquat.domain.feature

import kotlin.math.acos
import kotlin.math.hypot
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionObservation
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** Anatomical side, not the left/right side of a mirrored preview. */
enum class ObservedSide(val shoulder: Int, val hip: Int, val knee: Int, val ankle: Int) {
    LEFT(11, 23, 25, 27), RIGHT(12, 24, 26, 28),
}

/**
 * Explicit, uncalibrated policy supplied by the caller. A null threshold disables
 * that score's gate; at least one must be enabled. An absent score is unknown and
 * causes MISSING_DATA whenever its gate is enabled. No default threshold is assumed.
 */
data class FeatureQualityConfig(
    val minVisibility: Float?,
    val minPresence: Float?,
    val minVectorLengthPx: Double,
) {
    init {
        require(minVisibility != null || minPresence != null) { "At least one confidence gate must be enabled" }
        require(minVisibility == null || (minVisibility.isFinite() && minVisibility in 0f..1f))
        require(minPresence == null || (minPresence.isFinite() && minPresence in 0f..1f))
        require(minVectorLengthPx.isFinite() && minVectorLengthPx > 0) { "Minimum vector length must be positive and finite" }
    }
}

/**
 * Caller-supplied 2D projected leg length from a verified standing interval.
 * Constructing this object does not certify that the interval was standing or
 * that the calibration is accurate. Binding is exact: no implicit transfer between
 * tokens, sides or rotated image geometry.
 */
data class StandingReference(
    val token: SessionToken,
    val side: ObservedSide,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
    val referenceLengthPx: Double,
) {
    init {
        require(widthPx > 0 && heightPx > 0)
        require(rotationDegrees in setOf(0, 90, 180, 270))
        require(referenceLengthPx.isFinite() && referenceLengthPx > 0)
    }

    fun matches(metadata: FrameMetadata, observedSide: ObservedSide): Boolean =
        token == metadata.token && side == observedSide && widthPx == metadata.widthPx &&
            heightPx == metadata.heightPx && rotationDegrees == metadata.rotationDegrees
}

enum class FeatureReason {
    NONE, NO_POSE, POSE_ERROR, MISSING_LANDMARK, OUT_OF_FRAME,
    MISSING_VISIBILITY, MISSING_PRESENCE, LOW_VISIBILITY, LOW_PRESENCE,
    DEGENERATE_LEG, MISSING_REFERENCE, REFERENCE_MISMATCH, DEGENERATE_REFERENCE, NON_FINITE_FEATURE,
}

/** Partial features remain explicitly missing; they do not constitute an assessment. */
data class ExtractedFeatures(
    val metadata: FrameMetadata,
    val side: ObservedSide,
    val kneeAngleDeg: Double?,
    val relativeHipHeight: Double?,
    /** Current projected hip–knee plus knee–ankle length, not a standing calibration. */
    val projectedLegLengthPx: Double?,
    val quality: ObservationQuality,
    val reason: FeatureReason,
) {
    fun toMotionObservation() = MotionObservation(
        metadata = metadata,
        kneeAngleDeg = kneeAngleDeg,
        relativeHipHeight = relativeHipHeight,
        phase = MotionPhase.UNKNOWN,
        quality = quality,
    )
}

/** Stateless geometry only; caller controls calibration, side and segment lifecycle. */
class FeatureExtractor(private val config: FeatureQualityConfig) {
    fun extract(observation: PoseObservation, side: ObservedSide, reference: StandingReference?): ExtractedFeatures {
        val metadata = observation.metadata
        fun invalid(quality: ObservationQuality, reason: FeatureReason) =
            ExtractedFeatures(metadata, side, null, null, null, quality, reason)
        when (observation.status) {
            PoseStatus.NO_POSE -> return invalid(ObservationQuality.MISSING_DATA, FeatureReason.NO_POSE)
            PoseStatus.ERROR -> return invalid(ObservationQuality.INVALID_INPUT, FeatureReason.POSE_ERROR)
            PoseStatus.SUCCESS -> Unit
        }

        val byIndex = observation.landmarks.associateBy(PoseLandmark::index)
        val points = listOf(side.shoulder, side.hip, side.knee, side.ankle).map {
            byIndex[it] ?: return invalid(ObservationQuality.MISSING_DATA, FeatureReason.MISSING_LANDMARK)
        }
        if (points.any { it.x !in 0f..1f || it.y !in 0f..1f }) {
            return invalid(ObservationQuality.MISSING_DATA, FeatureReason.OUT_OF_FRAME)
        }
        config.minVisibility?.let { minimum ->
            if (points.any { it.visibility == null }) return invalid(ObservationQuality.MISSING_DATA, FeatureReason.MISSING_VISIBILITY)
            if (points.any { requireNotNull(it.visibility) < minimum }) return invalid(ObservationQuality.LOW_CONFIDENCE, FeatureReason.LOW_VISIBILITY)
        }
        config.minPresence?.let { minimum ->
            if (points.any { it.presence == null }) return invalid(ObservationQuality.MISSING_DATA, FeatureReason.MISSING_PRESENCE)
            if (points.any { requireNotNull(it.presence) < minimum }) return invalid(ObservationQuality.LOW_CONFIDENCE, FeatureReason.LOW_PRESENCE)
        }

        val hip = points[1]
        val knee = points[2]
        val ankle = points[3]
        fun x(point: PoseLandmark) = point.x.toDouble() * metadata.widthPx
        fun y(point: PoseLandmark) = point.y.toDouble() * metadata.heightPx
        val upperX = x(hip) - x(knee)
        val upperY = y(hip) - y(knee)
        val lowerX = x(ankle) - x(knee)
        val lowerY = y(ankle) - y(knee)
        val upperLength = hypot(upperX, upperY)
        val lowerLength = hypot(lowerX, lowerY)
        if (upperLength < config.minVectorLengthPx || lowerLength < config.minVectorLengthPx) {
            return invalid(ObservationQuality.INVALID_INPUT, FeatureReason.DEGENERATE_LEG)
        }
        val cosine = ((upperX * lowerX + upperY * lowerY) / (upperLength * lowerLength)).coerceIn(-1.0, 1.0)
        val kneeAngle = Math.toDegrees(acos(cosine))
        val legLength = upperLength + lowerLength

        fun partial(quality: ObservationQuality, reason: FeatureReason) =
            ExtractedFeatures(metadata, side, kneeAngle, null, legLength, quality, reason)
        if (reference == null) return partial(ObservationQuality.MISSING_DATA, FeatureReason.MISSING_REFERENCE)
        if (!reference.matches(metadata, side)) return partial(ObservationQuality.INVALID_INPUT, FeatureReason.REFERENCE_MISMATCH)
        if (reference.referenceLengthPx < config.minVectorLengthPx) {
            return partial(ObservationQuality.INVALID_INPUT, FeatureReason.DEGENERATE_REFERENCE)
        }
        val hipHeight = (y(ankle) - y(hip)) / reference.referenceLengthPx
        if (!hipHeight.isFinite()) return partial(ObservationQuality.INVALID_INPUT, FeatureReason.NON_FINITE_FEATURE)
        return ExtractedFeatures(metadata, side, kneeAngle, hipHeight, legLength, ObservationQuality.VALID, FeatureReason.NONE)
    }
}
