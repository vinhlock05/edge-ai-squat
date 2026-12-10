package vn.edu.se405.edgeaisquat.feedback

import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackCommand
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot

/** Stable message keys; text lives in [FeedbackMessages]. */
object FeedbackKeys {
    const val CALIBRATED = "calibrated_ready"
    const val STARTED = "training_started"
    const val REP_COMPLETED = "rep_completed"
    const val TRACKING_LOST = "tracking_lost_recalibrate"
    const val PAUSED = "paused"
}

/**
 * C03: turns session state changes into neutral feedback commands. Rules:
 * - Status prompts (calibrated, started, lost, paused) and a repetition count only.
 * - An UNKNOWN assessment never produces feedback; MATCH/DEVIATION are only voiced when
 *   the caller states the target template is validated (none is, so none are voiced now).
 * - Short gaps are shown on screen only (no audio) to avoid chatter.
 * - Each key has a cooldown; every command expires and carries the token it belongs to.
 * Pure and single-threaded; the player re-checks token and expiry before playing.
 */
class FeedbackController(
    private val cooldownMs: Long = 1500,
    private val ttlMs: Long = 2500,
    private val templateValidated: Boolean = false,
) {
    private var previous: LiveSnapshot? = null
    private val lastIssued = HashMap<String, Long>()
    private var sequence = 0L

    fun onSnapshot(next: LiveSnapshot, token: SessionToken?, nowMonoMs: Long): List<FeedbackCommand> {
        val prev = previous
        previous = next
        if (token == null || prev == null) return emptyList()
        val keys = mutableListOf<Pair<String, FeedbackPriority>>()
        if (next.message != prev.message) {
            when (next.message) {
                LiveMessage.READY -> keys += FeedbackKeys.CALIBRATED to FeedbackPriority.NORMAL
                LiveMessage.ACTIVE -> if (prev.message != LiveMessage.SHORT_GAP) keys += FeedbackKeys.STARTED to FeedbackPriority.NORMAL
                // Only a loss during training is "tracking lost"; resuming after pause is not.
                LiveMessage.RECOVERING -> if (prev.message == LiveMessage.ACTIVE || prev.message == LiveMessage.SHORT_GAP) {
                    keys += FeedbackKeys.TRACKING_LOST to FeedbackPriority.HIGH
                }
                LiveMessage.PAUSED -> keys += FeedbackKeys.PAUSED to FeedbackPriority.NORMAL
                else -> Unit
            }
        }
        if (next.completedRepetitions > prev.completedRepetitions) {
            keys += "${FeedbackKeys.REP_COMPLETED}:${next.completedRepetitions}" to FeedbackPriority.NORMAL
        }
        return keys.mapNotNull { (key, priority) -> issue(key, priority, token, nowMonoMs) }
    }

    /** Assessment feedback: nothing for UNKNOWN, nothing without a validated template. */
    fun onAssessment(event: AssessmentEvent, nowMonoMs: Long): FeedbackCommand? {
        if (event.result == AssessmentResult.UNKNOWN || !templateValidated) return null
        val key = "${event.criterionId.lowercase()}_${event.result.name.lowercase()}"
        return issue(key, FeedbackPriority.NORMAL, event.token, nowMonoMs)
    }

    private fun issue(key: String, priority: FeedbackPriority, token: SessionToken, now: Long): FeedbackCommand? {
        val family = key.substringBefore(':')
        val last = lastIssued[family]
        // Repetition counts always go out; other prompts respect the cooldown.
        if (family != FeedbackKeys.REP_COMPLETED && last != null && now - last < cooldownMs) return null
        lastIssued[family] = now
        return FeedbackCommand("fb-${++sequence}", token, key, priority, now + ttlMs)
    }
}

/** Vietnamese text for each key. Neutral wording: no claim that a movement was correct. */
object FeedbackMessages {
    fun text(messageKey: String): String? {
        val family = messageKey.substringBefore(':')
        val count = messageKey.substringAfter(':', "").toIntOrNull()
        return when (family) {
            FeedbackKeys.CALIBRATED -> "Đã hiệu chỉnh. Bấm bắt đầu khi sẵn sàng."
            FeedbackKeys.STARTED -> "Bắt đầu."
            FeedbackKeys.REP_COMPLETED -> count?.let { "$it" }
            FeedbackKeys.TRACKING_LOST -> "Mất dấu. Hãy đứng thẳng trong khung."
            FeedbackKeys.PAUSED -> "Tạm dừng."
            else -> null
        }
    }
}
