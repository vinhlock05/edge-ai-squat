package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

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

    /** Measurement of the most recently completed repetition, or null if none yet. */
    fun lastCompletedRepetition(): RepMeasurement? = null
}

/**
 * Shared B0/P1 mapping of a completed repetition: measurements in source time, then the
 * CompleteRepetition signal followed by C1/C2 assessments from the same [assessor] rule.
 */
internal fun completionSignals(
    event: BaselineEvent.RepetitionCompleted,
    observation: PoseObservation,
    side: ObservedSide,
    assessor: CycleAssessor?,
): Pair<RepMeasurement, List<AnalysisSignal>> {
    val measurement = RepMeasurement(
        repetitionId = event.id,
        minKneeDeg = event.minFilteredKneeAngleDeg,
        descentMs = (event.bottomCandidateSourceMs - event.startSourceMs).coerceAtLeast(0),
        ascentMs = (event.endSourceMs - event.bottomCandidateSourceMs).coerceAtLeast(0),
    )
    val assessments = assessor?.events(measurement, observation, side).orEmpty().map { AnalysisSignal.Assessment(it) }
    return measurement to listOf(AnalysisSignal.CompleteRepetition(event.id)) + assessments
}

/** Same minimum usability rule for B0 and P1: required joints present and above quality limits. */
internal fun ExtractedFeatures.isUsable(): Boolean {
    val angle = kneeAngleDeg
    val hip = relativeHipHeight
    return quality == ObservationQuality.VALID && reason == FeatureReason.NONE &&
        angle != null && angle.isFinite() && angle in 0.0..180.0 && hip != null && hip.isFinite()
}
