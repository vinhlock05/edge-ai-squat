package vn.edu.se405.edgeaisquat.domain.feature

import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus

/**
 * Collects a bounded set of valid standing measurements. A frame only counts when the
 * raw knee angle is at least [minStandingKneeDeg]; otherwise a crouched pose could set a
 * too-short L_ref. The threshold is configuration, not a validated project value.
 */
class StandingCalibration(
    private val extractor: FeatureExtractor,
    private val side: ObservedSide,
    private val requiredSamples: Int = 12,
    private val minStandingKneeDeg: Double = 0.0,
) {
    init {
        require(requiredSamples >= 3)
        require(minStandingKneeDeg.isFinite() && minStandingKneeDeg in 0.0..180.0)
    }

    private val lengths = ArrayList<Double>(requiredSamples)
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
            lengths.clear()
            lastFrame = maxOf(lastFrame, m.frameId)
            return null
        }
        lastFrame = m.frameId
        val f = extractor.extract(observation, side, null)
        val length = f.projectedLegLengthPx
        val knee = f.kneeAngleDeg
        if (length == null || !length.isFinite() || length < 1.0 ||
            knee == null || !knee.isFinite() || knee < minStandingKneeDeg) {
            lengths.clear()
            return null
        }
        lengths.add(length)
        if (lengths.size < requiredSamples) return null
        val sorted = lengths.sorted()
        val median = sorted[sorted.size / 2]
        val spread = (sorted.last() - sorted.first()) / median
        if (spread > 0.15) {
            lengths.removeAt(0)
            return null
        }
        ready = true
        return StandingReference(m.token, side, m.widthPx, m.heightPx, m.rotationDegrees, median)
    }

    fun reset() {
        lengths.clear(); tokenKey = null; geometry = null; lastFrame = -1L; ready = false
    }
}
