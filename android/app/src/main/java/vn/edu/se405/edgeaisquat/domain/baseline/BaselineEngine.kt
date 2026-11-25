package vn.edu.se405.edgeaisquat.domain.baseline

import java.util.UUID
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** All thresholds are explicitly supplied and are not validated project defaults. */
data class BaselineConfig(
    val configId: String,
    val emaAlpha: Double,
    val standingEnterDeg: Double,
    val standingExitDeg: Double,
    val reversalEnterDeg: Double,
    val reversalExitDeg: Double,
    val maxGapMs: Long,
) {
    init {
        require(configId.isNotBlank())
        require(emaAlpha.isFinite() && emaAlpha > 0.0 && emaAlpha <= 1.0)
        require(standingEnterDeg.isFinite() && standingExitDeg.isFinite())
        require(standingExitDeg >= 0.0 && standingExitDeg < standingEnterDeg && standingEnterDeg <= 180.0)
        require(reversalEnterDeg.isFinite() && reversalExitDeg.isFinite())
        require(reversalEnterDeg > 0.0 && reversalEnterDeg <= reversalExitDeg && reversalExitDeg <= 180.0)
        require(maxGapMs > 0)
    }
}

enum class InterruptionReason {
    CALLER, INVALID_FEATURE, SESSION_CHANGED, TOKEN_CHANGED, TOKEN_CLOSED, TOKEN_CONFLICT,
    TIMEBASE_CHANGED, GEOMETRY_CHANGED, TIMESTAMP_INVALID, GAP, DIRECTION_REVERSED,
}

/** All times in events below belong to the identified camera/source timebase, not the app clock. */
sealed interface BaselineEvent {
    data class PhaseChanged(
        val token: SessionToken,
        val sourceTimebaseId: String,
        val phase: MotionPhase,
        val candidateSourceMs: Long,
        val confirmedSourceMs: Long,
    ) : BaselineEvent

    data class RepetitionStarted(val id: String, val token: SessionToken, val sourceTimebaseId: String, val startSourceMs: Long) : BaselineEvent

    data class RepetitionInterrupted(
        val id: String,
        val token: SessionToken,
        val sourceTimebaseId: String,
        val lastObservedSourceMs: Long,
        val reason: InterruptionReason,
    ) : BaselineEvent

    data class RepetitionCompleted(
        val id: String,
        val token: SessionToken,
        val sourceTimebaseId: String,
        val startSourceMs: Long,
        val bottomCandidateSourceMs: Long,
        val bottomConfirmedSourceMs: Long,
        val endSourceMs: Long,
        val minFilteredKneeAngleDeg: Double,
        val minRelativeHipHeight: Double,
    ) : BaselineEvent {
        val c1: AssessmentResult get() = AssessmentResult.UNKNOWN
        val c2: AssessmentResult get() = AssessmentResult.UNKNOWN
        val c1Reason: String get() = "target_not_configured"
        val c2Reason: String get() = "target_not_configured"
    }
}

data class BaselineResult(
    val accepted: Boolean,
    val phase: MotionPhase,
    val filteredKneeAngleDeg: Double?,
    val events: List<BaselineEvent>,
    val reason: InterruptionReason? = null,
)

/**
 * Sequential, offline-capable B0 core. Caller owns thread confinement and source
 * admission. Never computes C1/C2 without a validated target (none exists here).
 * It is not wired to SessionPipeline, feedback, camera or persistence.
 */
class BaselineEngine(
    private val config: BaselineConfig,
) {
    val currentPhase: MotionPhase get() = phase
    private data class Context(
        val token: SessionToken,
        val timebase: String,
        val side: ObservedSide,
        val width: Int,
        val height: Int,
        val rotation: Int,
    )

    private data class Rep(
        val id: String,
        val context: Context,
        val startMs: Long,
        var minimum: Double,
        var minimumMs: Long,
        var minHip: Double,
        var bottomConfirmedMs: Long? = null,
        var reversalPeak: Double? = null,
    )

    private var context: Context? = null
    private var lastSourceMs: Long? = null
    private var lastFrameId: Long? = null
    private var filtered: Double? = null
    private var phase = MotionPhase.UNKNOWN
    private var rep: Rep? = null
    private val instanceId = UUID.randomUUID().toString()
    private var nextId = 0L
    // A closed generation cannot reopen, even if an old callback arrives later.
    // Use a fresh engine for a different session.
    private var boundSessionId: String? = null
    private var highestClosedGeneration: Long? = null

    /** Idempotent: the first interruption emits at most one open repetition. */
    fun interrupt(reason: InterruptionReason = InterruptionReason.CALLER): List<BaselineEvent> {
        val events = rep?.let {
            listOf(BaselineEvent.RepetitionInterrupted(it.id, it.context.token, it.context.timebase, requireNotNull(lastSourceMs), reason))
        }.orEmpty()
        context?.token?.engineGeneration?.let { closed ->
            highestClosedGeneration = highestClosedGeneration?.let { maxOf(it, closed) } ?: closed
        }
        context = null
        lastSourceMs = null
        lastFrameId = null
        filtered = null
        phase = MotionPhase.UNKNOWN
        rep = null
        return events
    }

    fun observe(input: ExtractedFeatures): BaselineResult {
        val m = input.metadata
        val currentContext = Context(m.token, m.sourceTimebaseId, input.side, m.widthPx, m.heightPx, m.rotationDegrees)
        val prior = context
        // Stale/foreign observations must never interrupt a newer active segment,
        // including when their pose quality is invalid. Caller remains responsible
        // for validating an unexpectedly newer token against SessionController.
        val stale = when {
            boundSessionId != null && boundSessionId != currentContext.token.sessionId -> InterruptionReason.SESSION_CHANGED
            highestClosedGeneration != null && currentContext.token.engineGeneration <= requireNotNull(highestClosedGeneration) -> InterruptionReason.TOKEN_CLOSED
            prior != null && currentContext.token.engineGeneration < prior.token.engineGeneration -> InterruptionReason.TOKEN_CLOSED
            prior != null && currentContext.token.engineGeneration == prior.token.engineGeneration && currentContext.token != prior.token -> InterruptionReason.TOKEN_CONFLICT
            else -> null
        }
        if (stale != null) return BaselineResult(false, phase, filtered, emptyList(), stale)
        val invalid = when {
            prior != null && prior.token != currentContext.token -> InterruptionReason.TOKEN_CHANGED
            input.quality != ObservationQuality.VALID || input.reason != FeatureReason.NONE ||
                input.kneeAngleDeg == null || !input.kneeAngleDeg.isFinite() || input.kneeAngleDeg !in 0.0..180.0 ||
                input.relativeHipHeight == null || !input.relativeHipHeight.isFinite() -> InterruptionReason.INVALID_FEATURE
            prior != null && prior.timebase != currentContext.timebase -> InterruptionReason.TIMEBASE_CHANGED
            prior != null && (prior.side != currentContext.side || prior.width != currentContext.width ||
                prior.height != currentContext.height || prior.rotation != currentContext.rotation) -> InterruptionReason.GEOMETRY_CHANGED
            lastSourceMs != null && (m.sourceTimestampMs <= requireNotNull(lastSourceMs) || m.frameId <= requireNotNull(lastFrameId)) -> InterruptionReason.TIMESTAMP_INVALID
            lastSourceMs != null && m.sourceTimestampMs - requireNotNull(lastSourceMs) > config.maxGapMs -> InterruptionReason.GAP
            else -> null
        }
        if (invalid != null) return BaselineResult(false, MotionPhase.UNKNOWN, null, interrupt(invalid), invalid)

        val angle = requireNotNull(input.kneeAngleDeg)
        val hip = requireNotNull(input.relativeHipHeight)
        val smooth = filtered?.let { config.emaAlpha * angle + (1.0 - config.emaAlpha) * it } ?: angle
        if (boundSessionId == null) boundSessionId = currentContext.token.sessionId
        context = currentContext
        filtered = smooth
        lastSourceMs = m.sourceTimestampMs
        lastFrameId = m.frameId
        val now = m.sourceTimestampMs
        val events = mutableListOf<BaselineEvent>()
        fun change(next: MotionPhase, candidate: Long, confirmed: Long = now) {
            phase = next
            events.add(BaselineEvent.PhaseChanged(currentContext.token, currentContext.timebase, next, candidate, confirmed))
        }

        if (phase == MotionPhase.UNKNOWN && smooth >= config.standingEnterDeg) change(MotionPhase.STANDING, now)
        if (phase == MotionPhase.STANDING && smooth <= config.standingExitDeg) {
            check(nextId < Long.MAX_VALUE) { "Repetition ID sequence exhausted" }
            val id = "$instanceId:${nextId++}"
            rep = Rep(id, currentContext, now, smooth, now, hip)
            events.add(BaselineEvent.RepetitionStarted(id, currentContext.token, currentContext.timebase, now))
            change(MotionPhase.DESCENDING, now)
        }

        val open = rep
        if (open != null) {
            val peak = open.reversalPeak
            if ((phase == MotionPhase.BOTTOM || phase == MotionPhase.ASCENDING) && peak != null &&
                smooth <= peak - config.reversalEnterDeg) {
                return BaselineResult(false, MotionPhase.UNKNOWN, null,
                    interrupt(InterruptionReason.DIRECTION_REVERSED), InterruptionReason.DIRECTION_REVERSED)
            }
            if (peak != null && smooth > peak) open.reversalPeak = smooth
            open.minHip = minOf(open.minHip, hip)
            if (smooth < open.minimum) {
                open.minimum = smooth
                open.minimumMs = now
            }
            if (phase == MotionPhase.DESCENDING && smooth >= open.minimum + config.reversalEnterDeg) {
                open.bottomConfirmedMs = now
                open.reversalPeak = smooth
                change(MotionPhase.BOTTOM, open.minimumMs)
            }
            if (phase == MotionPhase.BOTTOM && smooth >= open.minimum + config.reversalExitDeg) {
                change(MotionPhase.ASCENDING, open.minimumMs)
            }
            if (phase == MotionPhase.ASCENDING && smooth >= config.standingEnterDeg) {
                events.add(BaselineEvent.RepetitionCompleted(
                    open.id, open.context.token, open.context.timebase, open.startMs,
                    open.minimumMs, requireNotNull(open.bottomConfirmedMs), now, open.minimum, open.minHip,
                ))
                rep = null
                change(MotionPhase.STANDING, now)
            }
        }
        return BaselineResult(true, phase, smooth, events.toList())
    }
}
