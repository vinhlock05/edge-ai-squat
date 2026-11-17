package vn.edu.se405.edgeaisquat.domain.proposed

import kotlin.math.abs
import kotlin.math.exp
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** Caller-supplied diagnostic parameters, not validated project defaults. Null explicitly disables a gate. */
data class TemporalQualityConfig(
    val tauMs: Double?,
    val maxAngleVelocityDegPerSecond: Double?,
    val maxRelativeLengthRatePerSecond: Double?,
    val maxGapMs: Long,
) {
    init {
        require(tauMs == null || (tauMs.isFinite() && tauMs > 0.0))
        require(maxAngleVelocityDegPerSecond == null ||
            (maxAngleVelocityDegPerSecond.isFinite() && maxAngleVelocityDegPerSecond > 0.0))
        require(maxRelativeLengthRatePerSecond == null ||
            (maxRelativeLengthRatePerSecond.isFinite() && maxRelativeLengthRatePerSecond > 0.0))
        require(maxGapMs > 0)
    }
}

enum class TemporalGuardReason {
    ACCEPTED, INVALID_FEATURE, TIMEBASE_CHANGED, GEOMETRY_CHANGED, TIMESTAMP_INVALID, GAP,
    ANGLE_RATE_EXCEEDED, LENGTH_RATE_EXCEEDED, TOKEN_CHANGED, TOKEN_CLOSED, TOKEN_CONFLICT,
    SESSION_CHANGED,
}

/** A rejection never carries a feature to analyze; caller must close [closedToken] in B03. */
data class TemporalGuardResult(
    val accepted: Boolean,
    val filteredFeatures: ExtractedFeatures?,
    val reason: TemporalGuardReason,
    val closedToken: SessionToken? = null,
    /** True on an accepted first frame: adjacent-frame checks had no preceding sample. */
    val noPriorComparison: Boolean = false,
) {
    val closesSegment: Boolean get() = closedToken != null
}

/**
 * Causal P1 primitive: check adjacent raw features before elapsed-time EMA. It is not a
 * complete P1 state machine or proof of a correct pose. Caller owns thread confinement,
 * admission against SessionController and processing of rejected/closed tokens.
 *
 * A larger generation while active closes the old token, rejects the new frame and
 * returns TOKEN_CHANGED with the OLD closedToken. After handling that interruption,
 * caller may submit the new frame again. A stale/conflicting token is rejected without
 * altering the active segment. A rejected bad feature closes its own token permanently.
 */
class P1TemporalGuard(private val config: TemporalQualityConfig) {
    private data class Context(
        val token: SessionToken,
        val timebase: String,
        val side: ObservedSide,
        val width: Int,
        val height: Int,
        val rotation: Int,
    )

    private var context: Context? = null
    private var boundSessionId: String? = null
    private var highestClosedGeneration: Long? = null
    private var lastFrameId: Long? = null
    private var lastSourceMs: Long? = null
    private var lastRawAngle: Double? = null
    private var lastRawLength: Double? = null
    private var filteredAngle: Double? = null

    /** Closes the active token exactly once; no inferred physical repetition is emitted. */
    fun interrupt(): SessionToken? = context?.token?.also { close(it) }

    private fun close(token: SessionToken) {
        highestClosedGeneration = highestClosedGeneration?.let { maxOf(it, token.engineGeneration) }
            ?: token.engineGeneration
        context = null
        lastFrameId = null
        lastSourceMs = null
        lastRawAngle = null
        lastRawLength = null
        filteredAngle = null
    }

    fun observe(input: ExtractedFeatures): TemporalGuardResult {
        val metadata = input.metadata
        val token = metadata.token
        val prior = context
        fun reject(reason: TemporalGuardReason, closedToken: SessionToken? = null) =
            TemporalGuardResult(false, null, reason, closedToken)
        // Neither a stale callback nor a foreign session may disrupt the active token.
        if (boundSessionId != null && token.sessionId != boundSessionId) {
            return reject(TemporalGuardReason.SESSION_CHANGED)
        }
        if (highestClosedGeneration?.let { token.engineGeneration <= it } == true ||
            (prior != null && token.engineGeneration < prior.token.engineGeneration)) {
            return reject(TemporalGuardReason.TOKEN_CLOSED)
        }
        if (prior != null && token.engineGeneration == prior.token.engineGeneration && token != prior.token) {
            return reject(TemporalGuardReason.TOKEN_CONFLICT)
        }
        if (prior != null && token != prior.token) {
            close(prior.token)
            return reject(TemporalGuardReason.TOKEN_CHANGED, prior.token)
        }

        if (boundSessionId == null) boundSessionId = token.sessionId
        fun fail(reason: TemporalGuardReason): TemporalGuardResult {
            close(token)
            return reject(reason, token)
        }
        val angle = input.kneeAngleDeg
        val hip = input.relativeHipHeight
        val length = input.projectedLegLengthPx
        if (input.quality != ObservationQuality.VALID || input.reason != FeatureReason.NONE ||
            angle == null || !angle.isFinite() || angle !in 0.0..180.0 || hip == null || !hip.isFinite() ||
            length == null || !length.isFinite() || length <= 0.0) {
            return fail(TemporalGuardReason.INVALID_FEATURE)
        }
        if (prior != null && metadata.sourceTimebaseId != prior.timebase) return fail(TemporalGuardReason.TIMEBASE_CHANGED)
        if (prior != null && (prior.side != input.side || prior.width != metadata.widthPx ||
                prior.height != metadata.heightPx || prior.rotation != metadata.rotationDegrees)) {
            return fail(TemporalGuardReason.GEOMETRY_CHANGED)
        }
        val previousMs = lastSourceMs
        if (previousMs != null && (metadata.sourceTimestampMs <= previousMs || metadata.frameId <= requireNotNull(lastFrameId))) {
            return fail(TemporalGuardReason.TIMESTAMP_INVALID)
        }
        val dtMs = previousMs?.let { metadata.sourceTimestampMs - it }
        if (dtMs != null && dtMs > config.maxGapMs) return fail(TemporalGuardReason.GAP)
        if (dtMs != null) {
            val rateFactor = 1000.0 / dtMs.toDouble()
            val angleRate = abs(angle - requireNotNull(lastRawAngle)) * rateFactor
            if (config.maxAngleVelocityDegPerSecond?.let { angleRate > it } == true) {
                return fail(TemporalGuardReason.ANGLE_RATE_EXCEEDED)
            }
            val relativeLengthRate = abs(length / requireNotNull(lastRawLength) - 1.0) * rateFactor
            if (config.maxRelativeLengthRatePerSecond?.let { relativeLengthRate > it } == true) {
                return fail(TemporalGuardReason.LENGTH_RATE_EXCEEDED)
            }
        }
        val tauMs = config.tauMs
        val smooth = if (dtMs == null || tauMs == null) angle else {
            // 1-exp(-dt/tau) is exact for a first-order continuous-time low-pass.
            val alpha = 1.0 - exp(-dtMs.toDouble() / tauMs)
            requireNotNull(filteredAngle) + alpha * (angle - requireNotNull(filteredAngle))
        }
        context = Context(token, metadata.sourceTimebaseId, input.side, metadata.widthPx, metadata.heightPx, metadata.rotationDegrees)
        lastFrameId = metadata.frameId
        lastSourceMs = metadata.sourceTimestampMs
        lastRawAngle = angle
        lastRawLength = length
        filteredAngle = smooth
        return TemporalGuardResult(true, input.copy(kneeAngleDeg = smooth), TemporalGuardReason.ACCEPTED,
            noPriorComparison = dtMs == null)
    }
}
