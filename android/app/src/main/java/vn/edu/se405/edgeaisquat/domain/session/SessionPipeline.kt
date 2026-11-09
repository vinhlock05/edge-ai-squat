package vn.edu.se405.edgeaisquat.domain.session

import java.util.concurrent.atomic.AtomicBoolean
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
 * A bounded integration boundary. Call [observe] only from a worker: it can execute
 * analyzer code, which may block. An atomic admission gate prevents concurrent analyzer
 * and reset calls and never queues observations. Lifecycle commands use only a short
 * state lock; they invalidate the token immediately without waiting for analyzer code.
 *
 * Pending resets run on the next admitted observation for a current observable token,
 * including in PREPARING/READY/RECOVERING. START fails closed until reset succeeds.
 * The caller must process ALL effects and outputs. Their return from different threads
 * is not ordered; an ordered bounded event sink is still required before integration.
 */
class SessionPipeline(
    private val session: SessionController,
    private val analyzer: MotionAnalyzer,
) {
    private val stateLock = Any()
    private val admission = AtomicBoolean(false)
    private var timebase: String? = null
    private var lastSourceMs: Long? = null
    private var lastFrameId: Long? = null
    private data class EvidenceTime(val ingressMs: Long, val callbackMs: Long)
    private val evidenceTimes = LinkedHashMap<Long, EvidenceTime>()
    private var stateEpoch = 0L
    private var resetVersion = 0L
    private var resetPending = false
    private var resetFailed = false

    private fun analyzerReadyLocked() = !resetPending && !resetFailed

    private fun clearEvidenceLocked() {
        timebase = null
        lastSourceMs = null
        lastFrameId = null
        evidenceTimes.clear()
    }

    private fun requestResetLocked() {
        resetVersion++
        resetPending = true
        resetFailed = false
    }

    fun snapshot(): SessionSnapshot = synchronized(stateLock) { session.snapshot() }

    fun currentToken(): SessionToken? = synchronized(stateLock) { session.currentToken() }

    /** Every returned SessionEffect must be processed, including interruptions. */
    fun dispatch(command: SessionCommand, token: SessionToken? = null): PipelineCommandDelivery =
        synchronized(stateLock) {
            if (command == SessionCommand.START && !analyzerReadyLocked()) {
                return@synchronized PipelineCommandDelivery(
                    SessionResult.Rejected(session.snapshot(), "Analyzer reset pending or failed"), false,
                )
            }
            val before = session.currentToken()
            val result = session.dispatch(command, token)
            if (result is SessionResult.Accepted && before != session.currentToken()) {
                stateEpoch++
                clearEvidenceLocked()
                // START follows an observable, non-ACTIVE state in which analyzer has
                // not processed poses. A completed reset already leaves it clean.
                if (command != SessionCommand.START) requestResetLocked()
            }
            PipelineCommandDelivery(result, analyzerReadyLocked())
        }

    /**
     * No fake observation or assessment is synthesized. This method blocks its caller
     * during analyzer/reset and must never run on the UI thread. A concurrent call is
     * rejected instead of queued. Direct SessionController writes bypass this safety.
     */
    fun observe(observation: PoseObservation): AnalysisDelivery {
        if (!admission.compareAndSet(false, true)) {
            return synchronized(stateLock) {
                AnalysisDelivery(false, "analyzer_busy", analyzerReady = analyzerReadyLocked())
            }
        }
        try {
            val token = observation.metadata.token
            val pendingVersion = synchronized(stateLock) {
                if (!session.accepts(token)) {
                    return AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                }
                if (resetPending) resetVersion else null
            }
            if (pendingVersion != null) {
                // Reset never runs concurrently with analyze and never holds stateLock.
                val success = try {
                    analyzer.reset()
                    true
                } catch (_: Exception) {
                    false
                }
                synchronized(stateLock) {
                    if (resetVersion != pendingVersion) {
                        return AnalysisDelivery(false, "reset_superseded", analyzerReady = false)
                    }
                    resetPending = false
                    resetFailed = !success
                    if (!session.accepts(token)) {
                        return AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                    }
                    if (!success) return AnalysisDelivery(false, "analyzer_reset_failed", analyzerReady = false)
                }
            }

            val observedEpoch = synchronized(stateLock) {
                val metadata = observation.metadata
                if (!session.snapshot().canAssess || !session.accepts(token)) {
                    return AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                }
                if (!analyzerReadyLocked()) return AnalysisDelivery(false, "analyzer_unavailable", analyzerReady = false)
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
                if (evidenceTimes.size > MAX_EVIDENCE_FRAMES) evidenceTimes.remove(evidenceTimes.keys.first())
                stateEpoch
            }

            val signals = try {
                analyzer.analyze(observation)
            } catch (_: Exception) {
                return synchronized(stateLock) {
                    if (stateEpoch != observedEpoch || !session.accepts(token)) {
                        AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                    } else {
                        val lost = session.dispatch(SessionCommand.TRACKING_LOST, token)
                        stateEpoch++
                        clearEvidenceLocked()
                        requestResetLocked()
                        AnalysisDelivery(false, "analyzer_failed", outputs =
                            (lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) },
                            analyzerReady = false)
                    }
                }
            }

            return synchronized(stateLock) {
                if (stateEpoch != observedEpoch || !session.accepts(token) || !session.snapshot().canAssess) {
                    return@synchronized AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                }
                if (signals.size > MAX_SIGNALS_PER_OBSERVATION) {
                    val lost = session.dispatch(SessionCommand.TRACKING_LOST, token)
                    stateEpoch++
                    clearEvidenceLocked()
                    requestResetLocked()
                    return@synchronized AnalysisDelivery(false, "too_many_analyzer_signals", outputs =
                        (lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) },
                        analyzerReady = false)
                }
                val outputs = mutableListOf<PipelineOutput>()
                val rejected = mutableListOf<String>()
                for (signal in signals) {
                    when (signal) {
                        is AnalysisSignal.BeginRepetition -> {
                            val result = session.beginRepetition(token, signal.repetitionId)
                            if (result is SessionResult.Accepted) outputs.addAll(result.effects.map { PipelineOutput.Effect(it) })
                            else rejected.add("begin_rejected")
                        }
                        is AnalysisSignal.CompleteRepetition -> {
                            val result = session.completeRepetition(token, signal.repetitionId)
                            if (result is SessionResult.Accepted) outputs.addAll(result.effects.map { PipelineOutput.Effect(it) })
                            else rejected.add("complete_rejected")
                        }
                        is AnalysisSignal.Assessment -> {
                            val event = signal.event
                            val evidence = evidenceTimes[event.evidenceFrameId]
                            if (event.token == token && evidence != null &&
                                evidence.ingressMs == event.evidenceIngressMonoMs &&
                                event.decisionMonoMs >= evidence.callbackMs &&
                                session.snapshot().canAssess && session.accepts(event.token)) {
                                outputs.add(PipelineOutput.Assessment(event))
                            } else rejected.add("assessment_rejected")
                        }
                    }
                    if (rejected.lastOrNull() in setOf("begin_rejected", "complete_rejected")) {
                        val lost = session.dispatch(SessionCommand.TRACKING_LOST, token)
                        outputs.addAll((lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) })
                        stateEpoch++
                        clearEvidenceLocked()
                        requestResetLocked()
                        return@synchronized AnalysisDelivery(false, "invalid_analyzer_signal", outputs.toList(), rejected.toList(), false)
                    }
                }
                AnalysisDelivery(true, outputs = outputs.toList(), rejectedSignals = rejected.toList(), analyzerReady = analyzerReadyLocked())
            }
        } finally {
            admission.set(false)
        }
    }

    companion object {
        const val MAX_EVIDENCE_FRAMES = 256
        const val MAX_SIGNALS_PER_OBSERVATION = 64
    }
}
