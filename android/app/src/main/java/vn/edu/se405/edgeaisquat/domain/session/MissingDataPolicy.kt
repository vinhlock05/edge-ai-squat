package vn.edu.se405.edgeaisquat.domain.session

/**
 * Three-level handling of observations that cannot be analyzed (no pose, pose error,
 * missing/low-confidence joint):
 *  1. A short run of unusable frames is tolerated: those frames are UNKNOWN, no phase
 *     change and no filter update happen, and the open repetition stays open.
 *  2. When unusable data lasts longer than [maxTolerableGapMs] (source clock), the
 *     segment must close; an open repetition is interrupted, never stitched.
 *  3. Recovery is owned by the caller (new segment after stable standing pose).
 *
 * The threshold is configuration chosen on development data, not a validated value.
 * [STRICT] keeps the earlier behaviour: any unusable frame closes the segment.
 */
data class MissingDataConfig(val maxTolerableGapMs: Long) {
    init { require(maxTolerableGapMs >= 0) }

    companion object {
        val STRICT = MissingDataConfig(0)
    }
}

enum class FrameStatus { VALID, SHORT_GAP, LOST }

/** Sequential, source-clock only. One instance per analyzer segment; [reset] on segment change. */
class MissingDataPolicy(private val config: MissingDataConfig) {
    private var lastValidMs: Long? = null
    private var firstMissingMs: Long? = null

    /** Unusable frame at [sourceMs]. Returns SHORT_GAP while tolerated, LOST once exceeded. */
    fun onMissing(sourceMs: Long): FrameStatus {
        if (config.maxTolerableGapMs == 0L) return FrameStatus.LOST
        if (firstMissingMs == null) firstMissingMs = sourceMs
        val anchor = lastValidMs ?: requireNotNull(firstMissingMs)
        return if (sourceMs - anchor > config.maxTolerableGapMs) FrameStatus.LOST else FrameStatus.SHORT_GAP
    }

    /** Usable frame at [sourceMs]. LOST when it ends a missing run that already exceeded the limit. */
    fun onValid(sourceMs: Long): FrameStatus {
        val missingStart = firstMissingMs
        val anchor = lastValidMs ?: missingStart
        firstMissingMs = null
        lastValidMs = sourceMs
        if (missingStart != null && anchor != null && sourceMs - anchor > config.maxTolerableGapMs) {
            return FrameStatus.LOST
        }
        return FrameStatus.VALID
    }

    fun reset() {
        lastValidMs = null
        firstMissingMs = null
    }
}
