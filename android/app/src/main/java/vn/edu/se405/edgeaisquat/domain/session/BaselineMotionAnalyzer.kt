package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEngine
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference

/** The caller owns calibration and must return a reference valid for this exact token. */
fun interface StandingReferenceProvider {
    fun referenceFor(observation: PoseObservation): StandingReference?
}

/**
 * Sequential B02 → B03 adapter for SessionPipeline. It has no calibration or thresholds
 * of its own and creates no feedback; C1/C2 come only from the optional shared assessor
 * (same rule as P1), emitted right after the completion signal. A missing, changed or mismatched
 * reference closes the segment; it must never be silently rebound after START or recovery.
 * The host must process every pipeline output and revalidate tokens at admission.
 *
 * Unusable observations follow [MissingDataPolicy]: a short run is skipped (no engine
 * update), a long run closes the segment. The default STRICT config closes immediately.
 */
class BaselineMotionAnalyzer(
    private val config: BaselineConfig,
    quality: FeatureQualityConfig,
    private val references: StandingReferenceProvider,
    private val missingData: MissingDataConfig = MissingDataConfig.STRICT,
    /** C1/C2 at the end of each repetition; null = no template, so no assessment. */
    private val assessor: CycleAssessor? = null,
) : LiveMotionAnalyzer {
    init {
        // A tolerated gap must end before B0's own gap check would interrupt.
        require(missingData.maxTolerableGapMs < config.maxGapMs)
    }

    private val extractor = FeatureExtractor(quality)
    private var engine = BaselineEngine(config)
    private var policy = MissingDataPolicy(missingData)
    private var boundReference: StandingReference? = null
    private var closed = false
    private var lastStatus = FrameStatus.VALID
    private var lastCompleted: RepMeasurement? = null

    override val methodId: String get() = "B0:${config.configId}"

    override fun currentPhase(): MotionPhase = engine.currentPhase

    override fun lastFrameStatus(): FrameStatus = lastStatus

    override fun lastCompletedRepetition(): RepMeasurement? = lastCompleted

    override fun reset() {
        engine = BaselineEngine(config)
        policy = MissingDataPolicy(missingData)
        boundReference = null
        closed = false
        lastStatus = FrameStatus.VALID
    }

    override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
        fun lost(reason: AnalyzerLossReason): List<AnalysisSignal> {
            closed = true
            lastStatus = FrameStatus.LOST
            return listOf(AnalysisSignal.TrackingLost(reason))
        }
        fun missing(reason: AnalyzerLossReason): List<AnalysisSignal> =
            when (policy.onMissing(observation.metadata.sourceTimestampMs)) {
                FrameStatus.LOST -> lost(reason)
                else -> { lastStatus = FrameStatus.SHORT_GAP; emptyList() }
            }
        if (closed) return lost(AnalyzerLossReason.OTHER)
        when (observation.status) {
            PoseStatus.NO_POSE -> return missing(AnalyzerLossReason.NO_POSE)
            PoseStatus.ERROR -> return missing(AnalyzerLossReason.POSE_ERROR)
            PoseStatus.SUCCESS -> Unit
        }
        val reference = references.referenceFor(observation) ?: return lost(AnalyzerLossReason.INVALID_FEATURE)
        // The leg comes from calibration (DV14) and is fixed for the bound reference.
        val side = reference.side
        if (!reference.matches(observation.metadata, side) ||
            (boundReference != null && boundReference != reference)) {
            return lost(AnalyzerLossReason.INVALID_FEATURE)
        }
        val features = extractor.extract(observation, side, reference)
        if (!features.isUsable()) return missing(AnalyzerLossReason.INVALID_FEATURE)
        if (policy.onValid(observation.metadata.sourceTimestampMs) == FrameStatus.LOST) {
            return lost(AnalyzerLossReason.TIME_GAP)
        }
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
        lastStatus = FrameStatus.VALID
        // A repetition interruption is terminal. Never send it in the same batch as
        // begin/complete, and let SessionController emit the sole interruption effect.
        if (result.events.any { it is BaselineEvent.RepetitionInterrupted }) return lost(AnalyzerLossReason.OTHER)
        return result.events.flatMap { event ->
            when (event) {
                is BaselineEvent.RepetitionStarted -> listOf(AnalysisSignal.BeginRepetition(event.id))
                is BaselineEvent.RepetitionCompleted -> {
                    val (measurement, signals) = completionSignals(event, observation, side, assessor)
                    lastCompleted = measurement
                    signals
                }
                else -> emptyList()
            }
        }
    }
}
