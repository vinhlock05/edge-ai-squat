package vn.edu.se405.edgeaisquat.domain.assessment

import java.util.UUID
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentResult
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentScope
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/** Criterion ids shared by assessment, feedback, history and metrics. */
object Criteria {
    /** C1: squat depth (smallest filtered knee angle of the repetition) against the template. */
    const val DEPTH = "C1"
    /** C2: tempo (descent and ascent durations, source time) against the template. */
    const val TEMPO = "C2"
}

/** Stable reason keys carried by [AssessmentEvent.reason]. */
object AssessmentReasons {
    const val OK = "within_template"
    const val TOO_SHALLOW = "too_shallow"
    const val DESCENT_TOO_FAST = "descent_too_fast"
    const val DESCENT_TOO_SLOW = "descent_too_slow"
    const val ASCENT_TOO_FAST = "ascent_too_fast"
    const val ASCENT_TOO_SLOW = "ascent_too_slow"
}

/**
 * How far a template can be trusted.
 * - PERSONAL: built from the user's own reference repetitions in the same camera setup.
 *   Usable for coaching feedback, but NOT independent evidence that C1/C2 are correct.
 * - VALIDATED: checked against independently labelled repetitions.
 */
enum class TemplateStatus { PERSONAL, VALIDATED }

/**
 * Measured facts of one completed repetition, all in source time and filtered knee angle.
 * descent = start → bottom (time of the smallest angle); ascent = bottom → back to standing.
 */
data class RepMeasurement(
    val repetitionId: String,
    val minKneeDeg: Double,
    val descentMs: Long,
    val ascentMs: Long,
) {
    init {
        require(repetitionId.isNotBlank())
        require(minKneeDeg.isFinite() && minKneeDeg in 0.0..180.0)
        require(descentMs >= 0 && ascentMs >= 0)
    }
}

/**
 * Minimal TemplateVersion for C1/C2 (see docs/02): camera side, depth target and tempo
 * ranges. A repetition MATCHES C1 when its smallest knee angle is at or below
 * [maxBottomKneeDeg]; it MATCHES C2 when both durations are inside their ranges.
 * Angles are 2D projections for this camera setup only; a new setup needs a new template.
 */
data class SquatTemplate(
    val templateId: String,
    val status: TemplateStatus,
    val side: ObservedSide,
    val maxBottomKneeDeg: Double,
    val descentMs: LongRange,
    val ascentMs: LongRange,
    val referenceRepetitions: Int,
    val source: String,
) {
    init {
        require(templateId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(maxBottomKneeDeg.isFinite() && maxBottomKneeDeg in 0.0..180.0)
        require(descentMs.first in 1..descentMs.last && ascentMs.first in 1..ascentMs.last)
        require(referenceRepetitions >= 0)
        require(source.isNotBlank())
    }
}

/**
 * Builds a PERSONAL template from the user's reference repetitions (squats they consider
 * correct, recorded in the same setup). Depth target = deepest-but-shallowest reference
 * bottom plus a margin; tempo ranges = observed min/max widened by [tempoMargin]. The
 * reference reps must not be reused to evaluate the template (docs/02: no self-labelling).
 */
object TemplateBuilder {
    const val MIN_REFERENCE_REPS = 3

    fun fromReference(
        templateId: String,
        side: ObservedSide,
        reps: List<RepMeasurement>,
        source: String,
        depthMarginDeg: Double = 8.0,
        tempoMargin: Double = 0.35,
    ): SquatTemplate {
        require(reps.size >= MIN_REFERENCE_REPS) { "need at least $MIN_REFERENCE_REPS reference repetitions" }
        require(depthMarginDeg >= 0.0 && tempoMargin in 0.0..1.0)
        fun widen(values: List<Long>): LongRange {
            val low = (values.min() * (1.0 - tempoMargin)).toLong().coerceAtLeast(1)
            val high = (values.max() * (1.0 + tempoMargin)).toLong().coerceAtLeast(low)
            return low..high
        }
        return SquatTemplate(
            templateId = templateId,
            status = TemplateStatus.PERSONAL,
            side = side,
            maxBottomKneeDeg = (reps.maxOf { it.minKneeDeg } + depthMarginDeg).coerceAtMost(180.0),
            descentMs = widen(reps.map { it.descentMs }),
            ascentMs = widen(reps.map { it.ascentMs }),
            referenceRepetitions = reps.size,
            source = source,
        )
    }
}

/** C1/C2 outcome of one repetition before it is wrapped as an [AssessmentEvent]. */
data class CriterionOutcome(val criterionId: String, val result: AssessmentResult, val reason: String)

/**
 * Cycle-scope C1/C2 assessor shared by B0 and P1, so both methods are judged by the same
 * rule on the same measurements. Decides only once the repetition is complete (no future
 * frames); a template from another camera side yields no decision.
 */
class CycleAssessor(val template: SquatTemplate) {
    fun outcomes(measurement: RepMeasurement): List<CriterionOutcome> {
        val depth = if (measurement.minKneeDeg <= template.maxBottomKneeDeg) {
            CriterionOutcome(Criteria.DEPTH, AssessmentResult.MATCH, AssessmentReasons.OK)
        } else {
            CriterionOutcome(Criteria.DEPTH, AssessmentResult.DEVIATION, AssessmentReasons.TOO_SHALLOW)
        }
        val tempoReason = when {
            measurement.descentMs < template.descentMs.first -> AssessmentReasons.DESCENT_TOO_FAST
            measurement.descentMs > template.descentMs.last -> AssessmentReasons.DESCENT_TOO_SLOW
            measurement.ascentMs < template.ascentMs.first -> AssessmentReasons.ASCENT_TOO_FAST
            measurement.ascentMs > template.ascentMs.last -> AssessmentReasons.ASCENT_TOO_SLOW
            else -> null
        }
        val tempo = CriterionOutcome(Criteria.TEMPO,
            if (tempoReason == null) AssessmentResult.MATCH else AssessmentResult.DEVIATION,
            tempoReason ?: AssessmentReasons.OK)
        return listOf(depth, tempo)
    }

    /** Wraps outcomes as events whose evidence is the frame that completed the repetition. */
    fun events(measurement: RepMeasurement, evidence: PoseObservation, side: ObservedSide): List<AssessmentEvent> {
        if (side != template.side) return emptyList()
        val m = evidence.metadata
        return outcomes(measurement).map {
            AssessmentEvent(
                eventId = UUID.randomUUID().toString(),
                criterionId = it.criterionId,
                scope = AssessmentScope.CYCLE,
                result = it.result,
                reason = it.reason,
                evidenceFrameId = m.frameId,
                evidenceIngressMonoMs = m.inputReceivedMonoMs,
                decisionMonoMs = maxOf(evidence.callbackMonoMs, m.inputReceivedMonoMs),
                token = m.token,
            )
        }
    }
}
