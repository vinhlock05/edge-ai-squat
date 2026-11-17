package vn.edu.se405.edgeaisquat.domain.replay

import java.math.BigInteger
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEngine
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineResult
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference
import vn.edu.se405.edgeaisquat.domain.proposed.P1TemporalGuard
import vn.edu.se405.edgeaisquat.domain.proposed.TemporalGuardReason
import vn.edu.se405.edgeaisquat.domain.proposed.TemporalGuardResult
import vn.edu.se405.edgeaisquat.domain.proposed.TemporalQualityConfig

/** One B01 frame. Host times belong to the replay process, never to Android or the video. */
data class ReplayFrame(
    val frameId: Long,
    val sourcePts: Long,
    val timeBaseNumerator: Long,
    val timeBaseDenominator: Long,
    val sourceTimestampMs: Long,
    val taskTimestampMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
    val status: PoseStatus,
    val landmarks: List<PoseLandmark>,
    val errorMessage: String?,
    val receivedHostMonoMs: Long,
    val callbackHostMonoMs: Long,
)

/** Preserve raw B02 output separately from the optional temporal decision. */
data class ReplayBridgeResult(
    val features: ExtractedFeatures,
    val baseline: BaselineResult,
    val temporal: TemporalGuardResult? = null,
)

/**
 * Sequential B01 -> B02 -> B03 adapter. The caller must verify manifest/hash/split and
 * provide a unique sourceTimebaseId; this class validates the records themselves.
 * Never use this diagnostic adapter as an Android timing or assessment pipeline.
 *
 * When provided, referenceLengthPxUnverified deliberately rebinds the same numeric
 * reference to each fresh generation. That is a *diagnostic-only* caller decision,
 * not a verified standing calibration and not evidence for a valid assessment.
 */
class ReplayBridge(
    config: BaselineConfig,
    quality: FeatureQualityConfig,
    private val side: ObservedSide,
    private val sourceTimebaseId: String,
    private val referenceLengthPxUnverified: Double? = null,
    temporalConfig: TemporalQualityConfig? = null,
) {
    private val extractor = FeatureExtractor(quality)
    private val baseline = BaselineEngine(config)
    private val temporalGuard = temporalConfig?.let(::P1TemporalGuard)
    private val sessionId = "offline-replay"
    private var generation = 0L
    private var firstPts: Long? = null
    private var lastPts: Long? = null
    private var lastFrameId: Long? = null
    private var lastSourceMs: Long? = null
    private var lastTaskMs: Long? = null
    private var timeBase: Pair<Long, Long>? = null
    private var geometry: Triple<Int, Int, Int>? = null
    private var finished = false

    init {
        require(sourceTimebaseId.isNotBlank())
        require(referenceLengthPxUnverified == null ||
            (referenceLengthPxUnverified.isFinite() && referenceLengthPxUnverified > 0.0))
    }

    /** Fail closed on malformed, reordered, missing or clock-inconsistent input. */
    fun observe(frame: ReplayFrame): ReplayBridgeResult {
        check(!finished) { "replay already finished" }
        return try {
            observeValidated(frame)
        } catch (error: IllegalArgumentException) {
            // A caller must not accidentally skip a corrupt record and stitch a rep.
            temporalGuard?.interrupt()
            baseline.interrupt()
            finished = true
            throw error
        }
    }

    private fun observeValidated(frame: ReplayFrame): ReplayBridgeResult {
        require(frame.timeBaseNumerator > 0 && frame.timeBaseDenominator > 0) { "invalid replay timebase" }
        val base = frame.timeBaseNumerator to frame.timeBaseDenominator
        val currentGeometry = Triple(frame.widthPx, frame.heightPx, frame.rotationDegrees)
        require(timeBase == null || timeBase == base) { "replay timebase changed" }
        require(geometry == null || geometry == currentGeometry) { "replay geometry changed" }
        require(frame.frameId >= 0 && (lastFrameId?.let { it < Long.MAX_VALUE && frame.frameId == it + 1 } ?: (frame.frameId == 0L))) {
            "replay frame missing, duplicated or out of order"
        }
        require(lastPts == null || frame.sourcePts > requireNotNull(lastPts)) { "replay PTS not increasing" }
        require(frame.sourceTimestampMs >= 0 && (lastSourceMs == null || frame.sourceTimestampMs > requireNotNull(lastSourceMs))) {
            "replay source milliseconds not increasing"
        }
        require(frame.taskTimestampMs >= 0 && (lastTaskMs == null || frame.taskTimestampMs > requireNotNull(lastTaskMs))) {
            "replay task milliseconds not increasing"
        }
        val delta = BigInteger.valueOf(frame.sourcePts).subtract(BigInteger.valueOf(firstPts ?: frame.sourcePts))
        val expectedMs = delta.multiply(BigInteger.valueOf(frame.timeBaseNumerator))
            .multiply(BigInteger.valueOf(1000L)).divide(BigInteger.valueOf(frame.timeBaseDenominator))
        require(expectedMs == BigInteger.valueOf(frame.sourceTimestampMs)) { "replay PTS to milliseconds mismatch" }
        val token = SessionToken(sessionId, "segment-$generation", generation)
        val metadata = FrameMetadata(token, frame.frameId, frame.sourceTimestampMs, sourceTimebaseId,
            frame.taskTimestampMs, frame.receivedHostMonoMs, frame.widthPx, frame.heightPx, frame.rotationDegrees)
        val observation = PoseObservation(metadata, frame.callbackHostMonoMs, frame.landmarks, frame.status, frame.errorMessage)
        val reference = referenceLengthPxUnverified?.let {
            StandingReference(token, side, frame.widthPx, frame.heightPx, frame.rotationDegrees, it)
        }
        val features = extractor.extract(observation, side, reference)
        val temporal = temporalGuard?.observe(features)
        val result = when {
            temporal == null -> baseline.observe(features)
            temporal.accepted -> baseline.observe(requireNotNull(temporal.filteredFeatures))
            temporal.reason == TemporalGuardReason.INVALID_FEATURE -> baseline.observe(features)
            temporal.closedToken != null -> {
                val interruption = when (temporal.reason) {
                    TemporalGuardReason.GAP -> InterruptionReason.GAP
                    TemporalGuardReason.TIMEBASE_CHANGED -> InterruptionReason.TIMEBASE_CHANGED
                    TemporalGuardReason.GEOMETRY_CHANGED -> InterruptionReason.GEOMETRY_CHANGED
                    TemporalGuardReason.TIMESTAMP_INVALID -> InterruptionReason.TIMESTAMP_INVALID
                    TemporalGuardReason.TOKEN_CHANGED -> InterruptionReason.TOKEN_CHANGED
                    else -> InterruptionReason.CALLER
                }
                BaselineResult(false, MotionPhase.UNKNOWN, null, baseline.interrupt(interruption), interruption)
            }
            else -> throw IllegalArgumentException("Unexpected non-closing temporal rejection: ${temporal.reason}")
        }

        // A failed record interrupts an open repetition and closes its generation.
        // A fresh generation is used from the next frame, never across the break.
        if (!result.accepted) {
            // Baseline can independently reject a gap, direction reversal or context.
            // Never keep temporal history for a generation the baseline has closed.
            temporalGuard?.interrupt()
            check(generation < Long.MAX_VALUE) { "replay generation exhausted" }
            generation += 1
        }
        firstPts = firstPts ?: frame.sourcePts
        lastPts = frame.sourcePts
        lastFrameId = frame.frameId
        lastSourceMs = frame.sourceTimestampMs
        lastTaskMs = frame.taskTimestampMs
        timeBase = base
        geometry = currentGeometry
        return ReplayBridgeResult(features, result, temporal)
    }

    /** End of input is not a completed repetition; close any open one exactly once. */
    fun finish(): List<BaselineEvent> {
        if (finished) return emptyList()
        finished = true
        temporalGuard?.interrupt()
        return baseline.interrupt()
    }
}
