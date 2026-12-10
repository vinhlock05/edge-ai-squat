package vn.edu.se405.edgeaisquat.domain.feature

import kotlin.math.abs
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus

enum class SideReason {
    /** The caller fixed the side; nothing was compared. */
    FIXED,
    /** One leg's hip/knee/ankle were clearly more visible during calibration. */
    CLEARER_SIDE,
    /** Both legs were about equally visible; LEFT is kept as the default. */
    SMALL_DIFFERENCE_DEFAULT_LEFT,
}

/**
 * The leg a session reads, chosen once (DV14). Visibilities are the mean MediaPipe
 * visibility of hip, knee and ankle over [frames] calibration frames; null when [FIXED].
 */
data class SideChoice(
    val side: ObservedSide,
    val reason: SideReason,
    val leftMeanVisibility: Double?,
    val rightMeanVisibility: Double?,
    val frames: Int,
) {
    companion object {
        fun fixed(side: ObservedSide) = SideChoice(side, SideReason.FIXED, null, null, 0)
    }
}

/**
 * Compares the two legs over the first [requiredFrames] SUCCESS frames and picks the more
 * visible one. A landmark that is absent or has no visibility counts as 0 (not seen). If
 * the means differ by less than [minDifference], LEFT is kept (the pre-DV14 behaviour).
 * Only hip, knee and ankle count: they are the joints the knee angle and hip height use.
 */
class SideSelector(private val requiredFrames: Int, private val minDifference: Double) {
    init {
        require(requiredFrames >= 1)
        require(minDifference.isFinite() && minDifference in 0.0..1.0)
    }

    private var leftSum = 0.0
    private var rightSum = 0.0
    private var frames = 0

    fun observe(observation: PoseObservation): SideChoice? {
        if (observation.status != PoseStatus.SUCCESS) return null
        val byIndex = observation.landmarks.associateBy(PoseLandmark::index)
        leftSum += meanVisibility(byIndex, ObservedSide.LEFT)
        rightSum += meanVisibility(byIndex, ObservedSide.RIGHT)
        frames++
        if (frames < requiredFrames) return null
        val left = leftSum / frames
        val right = rightSum / frames
        return when {
            abs(right - left) < minDifference -> SideChoice(ObservedSide.LEFT, SideReason.SMALL_DIFFERENCE_DEFAULT_LEFT, left, right, frames)
            right > left -> SideChoice(ObservedSide.RIGHT, SideReason.CLEARER_SIDE, left, right, frames)
            else -> SideChoice(ObservedSide.LEFT, SideReason.CLEARER_SIDE, left, right, frames)
        }
    }

    fun reset() {
        leftSum = 0.0; rightSum = 0.0; frames = 0
    }

    private fun meanVisibility(byIndex: Map<Int, PoseLandmark>, side: ObservedSide): Double =
        listOf(side.hip, side.knee, side.ankle)
            .map { i -> byIndex[i]?.visibility?.takeIf { it.isFinite() }?.toDouble()?.coerceIn(0.0, 1.0) ?: 0.0 }
            .average()
}
