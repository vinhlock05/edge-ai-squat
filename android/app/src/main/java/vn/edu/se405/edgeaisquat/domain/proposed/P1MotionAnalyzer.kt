package vn.edu.se405.edgeaisquat.domain.proposed

import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference
import vn.edu.se405.edgeaisquat.domain.session.AnalysisSignal
import vn.edu.se405.edgeaisquat.domain.session.AnalyzerLossReason
import vn.edu.se405.edgeaisquat.domain.session.FrameStatus
import vn.edu.se405.edgeaisquat.domain.session.LiveMotionAnalyzer
import vn.edu.se405.edgeaisquat.domain.session.MissingDataConfig
import vn.edu.se405.edgeaisquat.domain.session.MissingDataPolicy
import vn.edu.se405.edgeaisquat.domain.session.StandingReferenceProvider
import vn.edu.se405.edgeaisquat.domain.session.completionSignals
import vn.edu.se405.edgeaisquat.domain.session.isUsable

/**
 * B02 → P1 adapter for SessionPipeline. Same contract, reference rules, minimum quality
 * and missing-data policy as BaselineMotionAnalyzer, so B0/P1 differ only in the engine.
 * A velocity-gated outlier is handled like a missing frame (not a terminal loss).
 * C1/C2 use the same shared assessor and measurement mapping as B0.
 */
class P1MotionAnalyzer(
    private val config: P1Config,
    quality: FeatureQualityConfig,
    private val references: StandingReferenceProvider,
    private val missingData: MissingDataConfig = MissingDataConfig.STRICT,
    /** C1/C2 at the end of each repetition; null = no template, so no assessment. */
    private val assessor: CycleAssessor? = null,
) : LiveMotionAnalyzer {
    init {
        require(missingData.maxTolerableGapMs < config.maxGapMs)
    }

    private val extractor = FeatureExtractor(quality)
    private var engine = P1Engine(config)
    private var policy = MissingDataPolicy(missingData)
    private var boundReference: StandingReference? = null
    private var closed = false
    private var lastStatus = FrameStatus.VALID
    private var lastCompleted: RepMeasurement? = null

    override val methodId: String get() = "P1:${config.configId}"

    override fun currentPhase(): MotionPhase = engine.currentPhase

    override fun lastFrameStatus(): FrameStatus = lastStatus

    override fun lastCompletedRepetition(): RepMeasurement? = lastCompleted

    override fun reset() {
        engine = P1Engine(config)
        policy = MissingDataPolicy(missingData)
        boundReference = null
        closed = false
        lastStatus = FrameStatus.VALID
    }

    override fun analyze(observation: PoseObservation): List<AnalysisSignal> {
        val ms = observation.metadata.sourceTimestampMs
        fun lost(reason: AnalyzerLossReason): List<AnalysisSignal> {
            closed = true
            lastStatus = FrameStatus.LOST
            return listOf(AnalysisSignal.TrackingLost(reason))
        }
        fun missing(reason: AnalyzerLossReason): List<AnalysisSignal> {
            engine.observeMissing(ms)
            return when (policy.onMissing(ms)) {
                FrameStatus.LOST -> lost(reason)
                else -> { lastStatus = FrameStatus.SHORT_GAP; emptyList() }
            }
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
        if (engine.isOutlier(features)) return missing(AnalyzerLossReason.TEMPORAL_REJECTED)
        if (policy.onValid(ms) == FrameStatus.LOST) return lost(AnalyzerLossReason.TIME_GAP)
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
