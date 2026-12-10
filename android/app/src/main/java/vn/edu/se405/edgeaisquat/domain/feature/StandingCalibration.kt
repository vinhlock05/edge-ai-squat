package vn.edu.se405.edgeaisquat.domain.feature

import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus

/**
 * Collects a bounded set of valid standing measurements. A frame only counts when the
 * raw knee angle is at least [minStandingKneeDeg]; otherwise a crouched pose could set a
 * too-short L_ref. The threshold is configuration, not a validated project value.
 *
 * The leg is either fixed by the caller or, with [autoSide], chosen from the first
 * calibration frames by [SideSelector] (DV14). Once chosen it stays for the whole session:
 * [reset] (stop, pause, recovery) restarts the standing window but keeps [sideChoice];
 * only frames from another session id choose again.
 */
class StandingCalibration private constructor(
    private val extractor: FeatureExtractor,
    private val fixedSide: ObservedSide?,
    private val selector: SideSelector?,
    private val requiredSamples: Int,
    private val minStandingKneeDeg: Double,
) {
    constructor(
        extractor: FeatureExtractor,
        side: ObservedSide,
        requiredSamples: Int = 12,
        minStandingKneeDeg: Double = 0.0,
    ) : this(extractor, side, null, requiredSamples, minStandingKneeDeg)

    companion object {
        /** Chooses the more visible leg over the first [requiredSamples] pose frames. */
        fun autoSide(
            extractor: FeatureExtractor,
            requiredSamples: Int = 12,
            minStandingKneeDeg: Double = 0.0,
            minSideDifference: Double,
        ) = StandingCalibration(extractor, null, SideSelector(requiredSamples, minSideDifference),
            requiredSamples, minStandingKneeDeg)
    }

    init {
        require(requiredSamples >= 3)
        require(minStandingKneeDeg.isFinite() && minStandingKneeDeg in 0.0..180.0)
        require((fixedSide == null) != (selector == null))
    }

    /** The session's leg; null until chosen. Fixed calibrations report it from the start. */
    var sideChoice: SideChoice? = fixedSide?.let(SideChoice::fixed)
        private set
    private var choiceSessionId: String? = null

    /** Standing leg lengths per candidate leg; both are measured until the side is chosen. */
    private val windows = ObservedSide.entries.associateWith { ArrayList<Double>(requiredSamples) }
    private var tokenKey: String? = null
    private var lastFrame = -1L
    private var geometry: List<Int>? = null
    var ready: Boolean = false
        private set

    fun observe(observation: PoseObservation): StandingReference? {
        if (ready) return null
        val m = observation.metadata
        val key = "${m.token.sessionId}:${m.token.segmentId}:${m.token.engineGeneration}"
        val shape = listOf(m.widthPx, m.heightPx, m.rotationDegrees)
        if (tokenKey != null && (tokenKey != key || geometry != shape)) reset()
        tokenKey = key
        geometry = shape
        if (observation.status != PoseStatus.SUCCESS || m.frameId <= lastFrame) {
            windows.values.forEach { it.clear() }
            lastFrame = maxOf(lastFrame, m.frameId)
            return null
        }
        lastFrame = m.frameId
        if (selector != null && choiceSessionId != null && choiceSessionId != m.token.sessionId) {
            sideChoice = null
            choiceSessionId = null
            selector.reset()
        }
        // Measuring both legs while choosing adds no delay over a fixed-side calibration.
        (sideChoice?.let { listOf(it.side) } ?: ObservedSide.entries).forEach { addSample(observation, it) }
        val side = sideChoice?.side ?: run {
            val choice = requireNotNull(selector).observe(observation) ?: return null
            sideChoice = choice
            choiceSessionId = m.token.sessionId
            choice.side
        }
        val median = stableMedian(windows.getValue(side)) ?: return null
        ready = true
        return StandingReference(m.token, side, m.widthPx, m.heightPx, m.rotationDegrees, median)
    }

    private fun addSample(observation: PoseObservation, side: ObservedSide) {
        val window = windows.getValue(side)
        val f = extractor.extract(observation, side, null)
        val length = f.projectedLegLengthPx
        val knee = f.kneeAngleDeg
        if (length == null || !length.isFinite() || length < 1.0 ||
            knee == null || !knee.isFinite() || knee < minStandingKneeDeg) {
            window.clear()
            return
        }
        window.add(length)
    }

    /** Median of a full window whose spread is at most 15 %; otherwise drops the oldest sample. */
    private fun stableMedian(window: ArrayList<Double>): Double? {
        if (window.size < requiredSamples) return null
        val sorted = window.sorted()
        val median = sorted[sorted.size / 2]
        val spread = (sorted.last() - sorted.first()) / median
        if (spread > 0.15) {
            window.removeAt(0)
            return null
        }
        return median
    }

    /** Restarts the standing window. The session's leg ([sideChoice]) is kept. */
    fun reset() {
        windows.values.forEach { it.clear() }; tokenKey = null; geometry = null; lastFrame = -1L; ready = false
    }
}
