package vn.edu.se405.edgeaisquat.feedback

import vn.edu.se405.edgeaisquat.domain.assessment.AssessmentReasons
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackCommand
import vn.edu.se405.edgeaisquat.domain.contract.FeedbackPriority
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.domain.session.RepReport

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
 * - Status prompts (calibrated, started, lost, paused) and a repetition count.
 * - With [assessmentFeedback] (a template is configured), at most ONE corrective cue per
 *   completed repetition, after its count: depth first (C1), else tempo (C2). A MATCH is
 *   silent (no praise) and an UNKNOWN never produces feedback.
 * - Short gaps are shown on screen only (no audio) to avoid chatter.
 * - Each key has a cooldown; every command expires and carries the token it belongs to.
 * Pure and single-threaded; the player re-checks token and expiry before playing.
 */
class FeedbackController(
    private val cooldownMs: Long = 1500,
    private val ttlMs: Long = 2500,
    private val assessmentFeedback: Boolean = false,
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
        val rep = next.lastRep
        if (assessmentFeedback && rep != null && rep.repetitionId != prev.lastRep?.repetitionId) {
            correctiveCue(rep)?.let { keys += it to FeedbackPriority.NORMAL }
        }
        return keys.mapNotNull { (key, priority) -> issue(key, priority, token, nowMonoMs) }
    }

    private fun correctiveCue(rep: RepReport): String? {
        fun AssessmentEvent?.deviation() = this?.takeIf { it.result == AssessmentResult.DEVIATION }?.reason
        return (rep.depth.deviation() ?: rep.tempo.deviation())?.takeIf { FeedbackMessages.text(it) != null }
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
            // Corrective cues, relative to the user's own template (not a medical judgement).
            AssessmentReasons.TOO_SHALLOW -> "Xuống sâu hơn."
            AssessmentReasons.DESCENT_TOO_FAST -> "Xuống chậm lại."
            AssessmentReasons.DESCENT_TOO_SLOW -> "Xuống nhanh hơn một chút."
            AssessmentReasons.ASCENT_TOO_FAST -> "Đứng lên chậm lại."
            AssessmentReasons.ASCENT_TOO_SLOW -> "Đứng lên nhanh hơn một chút."
            else -> null
        }
    }
}
