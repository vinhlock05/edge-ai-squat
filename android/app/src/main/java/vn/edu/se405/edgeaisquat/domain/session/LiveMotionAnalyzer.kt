package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason

/**
 * A motion analyzer usable by the live coordinator. Read-only accessors are called on
 * the same worker thread as [analyze], right after it returns.
 */
interface LiveMotionAnalyzer : MotionAnalyzer {
    /** Stable identifier of the method and its configuration, stored with session results. */
    val methodId: String

    fun currentPhase(): MotionPhase

    /** Status of the most recent analyzed observation. */
    fun lastFrameStatus(): FrameStatus
}

/** Same minimum usability rule for B0 and P1: required joints present and above quality limits. */
internal fun ExtractedFeatures.isUsable(): Boolean {
    val angle = kneeAngleDeg
    val hip = relativeHipHeight
    return quality == ObservationQuality.VALID && reason == FeatureReason.NONE &&
        angle != null && angle.isFinite() && angle in 0.0..180.0 && hip != null && hip.isFinite()
}
