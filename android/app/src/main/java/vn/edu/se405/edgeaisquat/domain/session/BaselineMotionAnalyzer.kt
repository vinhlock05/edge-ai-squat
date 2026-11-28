package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEngine
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference

/** The caller owns calibration and must return a reference valid for this exact token. */
fun interface StandingReferenceProvider {
    fun referenceFor(observation: PoseObservation): StandingReference?
}

/**
 * Sequential B02 → B03 adapter for SessionPipeline. It has no calibration or thresholds
 * of its own and creates no assessment/feedback. A missing, changed or mismatched
 * reference closes the segment; it must never be silently rebound after START or recovery.
 * The host must process every pipeline output and revalidate tokens at admission.
 */
class BaselineMotionAnalyzer(
    private val config: BaselineConfig,
    quality: FeatureQualityConfig,
    private val side: ObservedSide,
    private val references: StandingReferenceProvider,
) : MotionAnalyzer {
    private val extractor = FeatureExtractor(quality)
    private var engine = BaselineEngine(config)
    private var boundReference: StandingReference? = null
    private var closed = false

    fun currentPhase(): vn.edu.se405.edgeaisquat.domain.contract.MotionPhase = engine.currentPhase

    override fun reset() {
        engine = BaselineEngine(config)
        boundReference = null
        closed = false
    }

    override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
        fun lost(reason: AnalyzerLossReason): List<AnalysisSignal> {
            closed = true
            return listOf(AnalysisSignal.TrackingLost(reason))
        }
        if (closed) return lost(AnalyzerLossReason.OTHER)
        when (observation.status) {
            PoseStatus.NO_POSE -> return lost(AnalyzerLossReason.NO_POSE)
            PoseStatus.ERROR -> return lost(AnalyzerLossReason.POSE_ERROR)
            PoseStatus.SUCCESS -> Unit
        }
        val reference = references.referenceFor(observation) ?: return lost(AnalyzerLossReason.INVALID_FEATURE)
        if (!reference.matches(observation.metadata, side) ||
            (boundReference != null && boundReference != reference)) {
            return lost(AnalyzerLossReason.INVALID_FEATURE)
        }
        val features = extractor.extract(observation, side, reference)
        val result = engine.observe(features)
        if (!result.accepted) {
            return lost(when (result.reason) {
                InterruptionReason.GAP -> AnalyzerLossReason.TIME_GAP
                InterruptionReason.DIRECTION_REVERSED -> AnalyzerLossReason.DIRECTION_REVERSED
                InterruptionReason.INVALID_FEATURE -> AnalyzerLossReason.INVALID_FEATURE
                InterruptionReason.TIMEBASE_CHANGED -> AnalyzerLossReason.TIMEBASE_CHANGED
                InterruptionReason.TIMESTAMP_INVALID -> AnalyzerLossReason.TIMESTAMP_INVALID
                else -> AnalyzerLossReason.OTHER
            })
        }
        boundReference = reference
        // A repetition interruption is terminal. Never send it in the same batch as
        // begin/complete, and let SessionController emit the sole interruption effect.
        if (result.events.any { it is BaselineEvent.RepetitionInterrupted }) return lost(AnalyzerLossReason.OTHER)
        return result.events.mapNotNull { event ->
            when (event) {
                is BaselineEvent.RepetitionStarted -> AnalysisSignal.BeginRepetition(event.id)
                is BaselineEvent.RepetitionCompleted -> AnalysisSignal.CompleteRepetition(event.id)
                else -> null
            }
        }
    }
}
