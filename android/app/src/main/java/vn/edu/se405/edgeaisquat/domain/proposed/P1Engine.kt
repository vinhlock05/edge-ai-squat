package vn.edu.se405.edgeaisquat.domain.proposed

import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineResult
import vn.edu.se405.edgeaisquat.domain.baseline.InterruptionReason
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.ObservationQuality
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.ExtractedFeatures
import vn.edu.se405.edgeaisquat.domain.feature.FeatureReason
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/**
 * P1 parameters. Field names follow `configs/p1.template.json`. Each P1 component can be
 * switched off for ablation; with every component off and [fixedEmaAlpha] equal to B0's
 * alpha, P1 follows the same phase rules as B0. No value here is a validated default.
 *
 * - [emaTauMs]: elapsed-time EMA, alpha = 1 - exp(-Δt/τ). Null uses [fixedEmaAlpha].
 * - [qualityWindowMs] / [requiredValidTimeRatio] / [maxObservationContributionMs]: a phase
 *   change is confirmed only when the valid share of recent time is high enough. 0 = off.
 * - [phaseDwellMs]: the condition for a phase change must hold this long. 0 = off.
 * - [maxAngleVelocityDegPerSecond]: a raw knee-angle jump faster than this is an outlier
 *   and is treated like a missing frame (no filter update). Null = off.
 */
data class P1Config(
    val configId: String,
    val emaTauMs: Double?,
    val fixedEmaAlpha: Double,
    val standingEnterDeg: Double,
    val standingExitDeg: Double,
    val reversalEnterDeg: Double,
    val reversalExitDeg: Double,
    val phaseDwellMs: Long,
    val qualityWindowMs: Long,
    val requiredValidTimeRatio: Double,
    val maxObservationContributionMs: Long,
    val maxAngleVelocityDegPerSecond: Double?,
    val maxGapMs: Long,
) {
    init {
        require(configId.isNotBlank())
        require(emaTauMs == null || (emaTauMs.isFinite() && emaTauMs > 0.0))
        require(fixedEmaAlpha.isFinite() && fixedEmaAlpha > 0.0 && fixedEmaAlpha <= 1.0)
        require(standingExitDeg >= 0.0 && standingExitDeg < standingEnterDeg && standingEnterDeg <= 180.0)
        require(reversalEnterDeg > 0.0 && reversalEnterDeg <= reversalExitDeg && reversalExitDeg <= 180.0)
        require(phaseDwellMs >= 0 && qualityWindowMs >= 0 && maxObservationContributionMs > 0)
        require(requiredValidTimeRatio.isFinite() && requiredValidTimeRatio in 0.0..1.0)
        require(maxAngleVelocityDegPerSecond == null ||
            (maxAngleVelocityDegPerSecond.isFinite() && maxAngleVelocityDegPerSecond > 0.0))
        require(maxGapMs > 0)
    }

    val usesTemporalEma: Boolean get() = emaTauMs != null
    val usesQualityWindow: Boolean get() = qualityWindowMs > 0
    val usesDwell: Boolean get() = phaseDwellMs > 0
    val usesVelocityGate: Boolean get() = maxAngleVelocityDegPerSecond != null
}

/**
 * Sequential P1 core. Same event types as B0 so replay, session and metrics treat both
 * methods identically. Phase events carry candidateSourceMs (when the condition first
 * held) separately from confirmedSourceMs (when P1 decided); the difference is the
 * decision delay added by dwell/quality gating. Never uses future frames.
 * Caller owns thread confinement and must call [observeMissing] for unusable frames
 * so the quality window sees them.
 */
class P1Engine(private val config: P1Config) {
    private data class Context(
        val token: SessionToken, val timebase: String, val side: ObservedSide,
        val width: Int, val height: Int, val rotation: Int,
    )

    private data class Rep(
        val id: String, val context: Context, val startMs: Long,
        var minimum: Double, var minimumMs: Long, var minHip: Double,
        var bottomConfirmedMs: Long? = null, var reversalPeak: Double? = null,
    )

    private data class Pending(val target: MotionPhase, val candidateMs: Long)

    /** Running minimum while a descent is pending, so the dwell window is not lost. */
    private data class DescentProbe(val minimum: Double, val minimumMs: Long, val minHip: Double)
    private data class Sample(val ms: Long, val valid: Boolean)

    private var context: Context? = null
    private var lastSourceMs: Long? = null
    private var lastFrameId: Long? = null
    private var lastRawAngle: Double? = null
    private var lastRawMs: Long? = null
    private var filtered: Double? = null
    private var phase = MotionPhase.UNKNOWN
    private var rep: Rep? = null
    private var pending: Pending? = null
    private var descentProbe: DescentProbe? = null
    private val window = ArrayDeque<Sample>()
    private val instanceId = UUID.randomUUID().toString()
    private var nextId = 0L
    private var boundSessionId: String? = null
    private var highestClosedGeneration: Long? = null

    val currentPhase: MotionPhase get() = phase

    /** True when this raw angle jumps faster than the velocity gate since the last kept frame. */
    fun isOutlier(input: ExtractedFeatures): Boolean {
        val max = config.maxAngleVelocityDegPerSecond ?: return false
        val angle = input.kneeAngleDeg ?: return false
        val previous = lastRawAngle ?: return false
        val previousMs = lastRawMs ?: return false
        val dt = input.metadata.sourceTimestampMs - previousMs
        if (dt <= 0) return false
        return abs(angle - previous) * 1000.0 / dt > max
    }

    /** An unusable or gated frame at [sourceMs]: counted as invalid time in the quality window. */
    fun observeMissing(sourceMs: Long) {
        record(sourceMs, valid = false)
        // Dwell must be satisfied by observed frames, not by time during a gap.
        pending = null
        descentProbe = null
    }

    /** Fraction of recent time that was valid, or null when the window is off or empty. */
    fun validTimeRatio(): Double? {
        if (!config.usesQualityWindow || window.size < 2) return null
        var valid = 0L
        var total = 0L
        val samples = window.toList()
        for (i in 1 until samples.size) {
            val span = min(samples[i].ms - samples[i - 1].ms, config.maxObservationContributionMs)
            if (span <= 0) continue
            total += span
            if (samples[i].valid) valid += span
        }
        return if (total == 0L) null else valid.toDouble() / total
    }

    private fun qualityOk(): Boolean {
        if (!config.usesQualityWindow) return true
        val ratio = validTimeRatio() ?: return false
        return ratio >= config.requiredValidTimeRatio
    }

    private fun record(ms: Long, valid: Boolean) {
        if (!config.usesQualityWindow) return
        if (window.peekLast()?.let { ms <= it.ms } == true) return
        window.addLast(Sample(ms, valid))
        while (window.size > 1 && window.peekFirst().ms < ms - config.qualityWindowMs) window.removeFirst()
    }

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
        lastRawAngle = null
        lastRawMs = null
        filtered = null
        phase = MotionPhase.UNKNOWN
        rep = null
        pending = null
        descentProbe = null
        window.clear()
        return events
    }

    fun observe(input: ExtractedFeatures): BaselineResult {
        val m = input.metadata
        val current = Context(m.token, m.sourceTimebaseId, input.side, m.widthPx, m.heightPx, m.rotationDegrees)
        val prior = context
        val stale = when {
            boundSessionId != null && boundSessionId != current.token.sessionId -> InterruptionReason.SESSION_CHANGED
            highestClosedGeneration != null && current.token.engineGeneration <= requireNotNull(highestClosedGeneration) -> InterruptionReason.TOKEN_CLOSED
            prior != null && current.token.engineGeneration < prior.token.engineGeneration -> InterruptionReason.TOKEN_CLOSED
            prior != null && current.token.engineGeneration == prior.token.engineGeneration && current.token != prior.token -> InterruptionReason.TOKEN_CONFLICT
            else -> null
        }
        if (stale != null) return BaselineResult(false, phase, filtered, emptyList(), stale)
        val invalid = when {
            prior != null && prior.token != current.token -> InterruptionReason.TOKEN_CHANGED
            input.quality != ObservationQuality.VALID || input.reason != FeatureReason.NONE ||
                input.kneeAngleDeg == null || !input.kneeAngleDeg.isFinite() || input.kneeAngleDeg !in 0.0..180.0 ||
                input.relativeHipHeight == null || !input.relativeHipHeight.isFinite() -> InterruptionReason.INVALID_FEATURE
            prior != null && prior.timebase != current.timebase -> InterruptionReason.TIMEBASE_CHANGED
            prior != null && (prior.side != current.side || prior.width != current.width ||
                prior.height != current.height || prior.rotation != current.rotation) -> InterruptionReason.GEOMETRY_CHANGED
            lastSourceMs != null && (m.sourceTimestampMs <= requireNotNull(lastSourceMs) || m.frameId <= requireNotNull(lastFrameId)) -> InterruptionReason.TIMESTAMP_INVALID
            lastSourceMs != null && m.sourceTimestampMs - requireNotNull(lastSourceMs) > config.maxGapMs -> InterruptionReason.GAP
            else -> null
        }
        if (invalid != null) return BaselineResult(false, MotionPhase.UNKNOWN, null, interrupt(invalid), invalid)

        val now = m.sourceTimestampMs
        val angle = requireNotNull(input.kneeAngleDeg)
        val hip = requireNotNull(input.relativeHipHeight)
        val previous = filtered
        val previousMs = lastSourceMs
        val smooth = when {
            previous == null || previousMs == null -> angle
            config.emaTauMs != null -> previous + (1.0 - exp(-(now - previousMs).toDouble() / config.emaTauMs)) * (angle - previous)
            else -> config.fixedEmaAlpha * angle + (1.0 - config.fixedEmaAlpha) * previous
        }
        if (boundSessionId == null) boundSessionId = current.token.sessionId
        context = current
        filtered = smooth
        lastSourceMs = now
        lastFrameId = m.frameId
        lastRawAngle = angle
        lastRawMs = now
        record(now, valid = true)
        val quality = qualityOk()
        val events = mutableListOf<BaselineEvent>()

        /** Returns the candidate time once [condition] has held for the dwell and quality allows it. */
        fun confirm(target: MotionPhase, condition: Boolean, candidateIfNew: Long = now): Long? {
            if (!condition) {
                if (pending?.target == target) pending = null
                return null
            }
            val p = pending?.takeIf { it.target == target } ?: Pending(target, candidateIfNew).also { pending = it }
            if (!quality || now - p.candidateMs < config.phaseDwellMs) return null
            pending = null
            return p.candidateMs
        }
        fun change(next: MotionPhase, candidate: Long) {
            phase = next
            events.add(BaselineEvent.PhaseChanged(current.token, current.timebase, next, candidate, now))
        }

        // Sequential checks in B0's order: with dwell/quality off, one frame may cascade
        // through several phases exactly as B0 does.
        if (phase == MotionPhase.UNKNOWN) {
            confirm(MotionPhase.STANDING, smooth >= config.standingEnterDeg)?.let { change(MotionPhase.STANDING, it) }
        }
        if (phase == MotionPhase.STANDING) {
            val below = smooth <= config.standingExitDeg
            descentProbe = if (!below) null else descentProbe?.let { p ->
                if (smooth < p.minimum) DescentProbe(smooth, now, minOf(p.minHip, hip)) else p.copy(minHip = minOf(p.minHip, hip))
            } ?: DescentProbe(smooth, now, hip)
            confirm(MotionPhase.DESCENDING, below)?.let { candidate ->
                check(nextId < Long.MAX_VALUE) { "Repetition ID sequence exhausted" }
                val id = "$instanceId:${nextId++}"
                // Frames seen during the dwell belong to this repetition's minimum.
                val probe = requireNotNull(descentProbe)
                descentProbe = null
                rep = Rep(id, current, candidate, probe.minimum, probe.minimumMs, probe.minHip)
                events.add(BaselineEvent.RepetitionStarted(id, current.token, current.timebase, candidate))
                change(MotionPhase.DESCENDING, candidate)
            }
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
            if (phase == MotionPhase.DESCENDING) {
                confirm(MotionPhase.BOTTOM, smooth >= open.minimum + config.reversalEnterDeg)?.let {
                    open.bottomConfirmedMs = now
                    open.reversalPeak = smooth
                    change(MotionPhase.BOTTOM, open.minimumMs)
                }
            }
            if (phase == MotionPhase.BOTTOM) {
                confirm(MotionPhase.ASCENDING, smooth >= open.minimum + config.reversalExitDeg)?.let {
                    change(MotionPhase.ASCENDING, open.minimumMs)
                }
            }
            if (phase == MotionPhase.ASCENDING) {
                confirm(MotionPhase.STANDING, smooth >= config.standingEnterDeg)?.let { candidate ->
                    events.add(BaselineEvent.RepetitionCompleted(
                        open.id, open.context.token, open.context.timebase, open.startMs,
                        open.minimumMs, requireNotNull(open.bottomConfirmedMs), candidate, open.minimum, open.minHip,
                    ))
                    rep = null
                    change(MotionPhase.STANDING, candidate)
                }
            }
        }
        return BaselineResult(true, phase, smooth, events.toList())
    }
}
