package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** Adapter to be implemented by the actual motion analyzer, not a model or a heuristic. */
interface MotionAnalyzer {
    fun analyze(observation: PoseObservation): List<AnalysisSignal>

    /** Discard every incomplete phase and repetition when a segment ends or changes. */
    fun reset()
}

sealed interface AnalysisSignal {
    data class BeginRepetition(val repetitionId: String) : AnalysisSignal
    data class CompleteRepetition(val repetitionId: String) : AnalysisSignal
    data class Assessment(val event: AssessmentEvent) : AnalysisSignal
}

/** The order is the analyzer's signal order, including effects produced by signals. */
sealed interface PipelineOutput {
    data class Effect(val effect: SessionEffect) : PipelineOutput
    data class Assessment(val event: AssessmentEvent) : PipelineOutput
}

data class AnalysisDelivery(
    val accepted: Boolean,
    val reason: String? = null,
    val outputs: List<PipelineOutput> = emptyList(),
    val rejectedSignals: List<String> = emptyList(),
    val analyzerReady: Boolean,
) {
    /** Filtered views are for inspection; use outputs when consuming in order. */
    val effects: List<SessionEffect> get() = outputs.filterIsInstance<PipelineOutput.Effect>().map { it.effect }
    val assessments: List<AssessmentEvent> get() = outputs.filterIsInstance<PipelineOutput.Assessment>().map { it.event }
}

data class PipelineCommandDelivery(val result: SessionResult, val analyzerReady: Boolean)

/**
 * Serial integration boundary; no B0/P1, feedback, persistence or lifecycle wiring is
 * supplied here. Route ALL commands and observations through this object on a single
 * worker; do not mutate [session] directly or conflate the returned effects/events.
 * Calls are synchronized for safety, but the analyzer must be lightweight:
 * it runs inside the lock and must not block the UI or do disk/network I/O.
 *
 * Source timestamps are compared only within their source timebase and active segment.
 * The task timestamp and the app monotonic clock are not used as movement timestamps.
 */
class SessionPipeline(
    private val session: SessionController,
    private val analyzer: MotionAnalyzer,
) {
    private var timebase: String? = null
    private var lastSourceMs: Long? = null
    private var lastFrameId: Long? = null
    // Bounded provenance for frames accepted within the current segment.
    private data class EvidenceTime(val ingressMs: Long, val callbackMs: Long)
    private val evidenceTimes = LinkedHashMap<Long, EvidenceTime>()
    private var analyzerUnavailable = false

    private fun resetAnalyzer() {
        timebase = null
        lastSourceMs = null
        lastFrameId = null
        evidenceTimes.clear()
        analyzerUnavailable = try {
            analyzer.reset()
            false
        } catch (_: Exception) {
            true
        }
    }

    @Synchronized
    fun snapshot(): SessionSnapshot = session.snapshot()

    @Synchronized
    fun currentToken(): SessionToken? = session.currentToken()

    /** Return every SessionEffect to the caller, including interrupted repetitions. */
    @Synchronized
    fun dispatch(command: SessionCommand, token: SessionToken? = null): PipelineCommandDelivery {
        val before = session.currentToken()
        val result = session.dispatch(command, token)
        if (result is SessionResult.Accepted && before != session.currentToken()) {
            resetAnalyzer()
        }
        return PipelineCommandDelivery(result, !analyzerUnavailable)
    }

    /** Does not synthesize an assessment or a repetition when no analyzer is available. */
    @Synchronized
    fun observe(observation: PoseObservation): AnalysisDelivery {
        val metadata = observation.metadata
        if (!session.snapshot().canAssess || !session.accepts(metadata.token)) {
            return AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = !analyzerUnavailable)
        }
        if (analyzerUnavailable) return AnalysisDelivery(false, "analyzer_unavailable", analyzerReady = false)
        if (timebase != null && timebase != metadata.sourceTimebaseId) {
            return AnalysisDelivery(false, "source_timebase_changed", analyzerReady = true)
        }
        if (lastSourceMs != null && metadata.sourceTimestampMs <= requireNotNull(lastSourceMs)) {
            return AnalysisDelivery(false, "source_timestamp_not_increasing", analyzerReady = true)
        }
        if (lastFrameId != null && metadata.frameId <= requireNotNull(lastFrameId)) {
            return AnalysisDelivery(false, "frame_id_not_increasing", analyzerReady = true)
        }
        timebase = metadata.sourceTimebaseId
        lastSourceMs = metadata.sourceTimestampMs
        lastFrameId = metadata.frameId
        evidenceTimes[metadata.frameId] = EvidenceTime(metadata.inputReceivedMonoMs, observation.callbackMonoMs)
        if (evidenceTimes.size > MAX_EVIDENCE_FRAMES) {
            evidenceTimes.remove(evidenceTimes.keys.first())
        }

        val outputs = mutableListOf<PipelineOutput>()
        val rejected = mutableListOf<String>()
        val signals = try {
            analyzer.analyze(observation)
        } catch (_: Exception) {
            // Partial analyzer state is untrustworthy; interrupt the open repetition.
            val lost = session.dispatch(SessionCommand.TRACKING_LOST, metadata.token)
            resetAnalyzer()
            return AnalysisDelivery(false, "analyzer_failed", outputs =
                (lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) },
                analyzerReady = !analyzerUnavailable)
        }
        for (signal in signals) {
            when (signal) {
                is AnalysisSignal.BeginRepetition -> {
                    val result = session.beginRepetition(metadata.token, signal.repetitionId)
                    if (result is SessionResult.Accepted) outputs.addAll(result.effects.map { PipelineOutput.Effect(it) })
                    else rejected.add("begin_rejected")
                }
                is AnalysisSignal.CompleteRepetition -> {
                    val result = session.completeRepetition(metadata.token, signal.repetitionId)
                    if (result is SessionResult.Accepted) outputs.addAll(result.effects.map { PipelineOutput.Effect(it) })
                    else rejected.add("complete_rejected")
                }
                is AnalysisSignal.Assessment -> {
                    val event = signal.event
                    val evidence = evidenceTimes[event.evidenceFrameId]
                    if (event.token == metadata.token &&
                        evidence != null && evidence.ingressMs == event.evidenceIngressMonoMs &&
                        event.decisionMonoMs >= evidence.callbackMs &&
                        session.snapshot().canAssess && session.accepts(event.token)) {
                        outputs.add(PipelineOutput.Assessment(event))
                    } else rejected.add("assessment_rejected")
                }
            }
            if (rejected.lastOrNull() in setOf("begin_rejected", "complete_rejected")) {
                // Do not process later signals when analyzer and session state disagree.
                val lost = session.dispatch(SessionCommand.TRACKING_LOST, metadata.token)
                outputs.addAll((lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) })
                resetAnalyzer()
                return AnalysisDelivery(false, "invalid_analyzer_signal", outputs.toList(), rejected.toList(), !analyzerUnavailable)
            }
        }
        return AnalysisDelivery(true, outputs = outputs.toList(), rejectedSignals = rejected.toList(), analyzerReady = !analyzerUnavailable)
    }

    companion object {
        const val MAX_EVIDENCE_FRAMES = 256
    }
}
