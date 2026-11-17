package vn.edu.se405.edgeaisquat.domain.session

import java.util.concurrent.atomic.AtomicBoolean
import java.util.ArrayDeque
import java.util.Collections
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

/** Adapter to be implemented by the actual motion analyzer, not a model or a heuristic. */
interface MotionAnalyzer {
    fun analyze(observation: PoseObservation): List<AnalysisSignal>

    /** Discard every incomplete phase and repetition when a segment ends or changes. */
    fun reset()
}

/** Diagnostic causes only; none proves that the person physically left the frame. */
enum class AnalyzerLossReason {
    NO_POSE, POSE_ERROR, INVALID_FEATURE, TEMPORAL_REJECTED, TIME_GAP, TIMEBASE_CHANGED, TIMESTAMP_INVALID, DIRECTION_REVERSED, OTHER,
}

sealed interface AnalysisSignal {
    data class BeginRepetition(val repetitionId: String) : AnalysisSignal
    data class CompleteRepetition(val repetitionId: String) : AnalysisSignal
    data class Assessment(val event: AssessmentEvent) : AnalysisSignal
    /** Must be the sole signal for this observation. Token comes from the admitted input. */
    data class TrackingLost(val reason: AnalyzerLossReason) : AnalysisSignal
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
    val trackingLossReason: AnalyzerLossReason? = null,
) {
    /** Filtered views are for inspection; use outputs when consuming in order. */
    val effects: List<SessionEffect> get() = outputs.filterIsInstance<PipelineOutput.Effect>().map { it.effect }
    val assessments: List<AssessmentEvent> get() = outputs.filterIsInstance<PipelineOutput.Assessment>().map { it.event }
}

data class PipelineCommandDelivery(val result: SessionResult, val analyzerReady: Boolean)

/** In-memory ordered effects only. Sequence orders batches; it is not a persistence ID. */
data class OrderedEventBatch(val sequence: Long, val outputs: List<PipelineOutput>)

enum class OrderedStreamFaultReason { BUFFER_FULL, SEQUENCE_EXHAUSTED }

/** Sticky failure: history is incomplete and this pipeline cannot be resumed as a valid stream. */
data class OrderedStreamFault(
    val reason: OrderedStreamFaultReason,
    val firstUndeliveredSequence: Long,
    val snapshot: SessionSnapshot,
)

/**
 * A bounded integration boundary. Call [observe] only from a worker: it can execute
 * analyzer code, which may block. An atomic admission gate prevents concurrent analyzer
 * and reset calls and never queues observations. Lifecycle commands use only a short
 * state lock; they invalidate the token immediately without waiting for analyzer code.
 *
 * Pending resets run on the next admitted observation for a current observable token,
 * including in PREPARING/READY/RECOVERING. START fails closed until reset succeeds.
 * Direct mode returns effects to callers and cross-thread returns are unordered. Optional
 * ordered mode holds bounded batches in RAM; its single consumer peeks/acks and must treat
 * a sticky fault as incomplete history. It is not durable storage or a feedback sink.
 * The caller must not mutate the supplied SessionController directly.
 */
class SessionPipeline(
    private val session: SessionController,
    private val analyzer: MotionAnalyzer,
    private val orderedCapacity: Int? = null,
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
    private val orderedQueue = ArrayDeque<OrderedEventBatch>()
    private var nextOrderedSequence = 1L
    private var streamFault: OrderedStreamFault? = null

    init {
        require(orderedCapacity == null || orderedCapacity in 1..MAX_ORDERED_BATCHES)
    }

    private fun analyzerReadyLocked() = !resetPending && !resetFailed && streamFault == null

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

    /** Single consumer only: peek does not remove the head. No consumer code runs under this lock. */
    fun peekOrderedBatch(): OrderedEventBatch? = synchronized(stateLock) {
        check(orderedCapacity != null) { "Ordered delivery is not enabled" }
        orderedQueue.peekFirst()
    }

    /** Ack only the exact current head after handling it. This is not durable or exactly-once. */
    fun ackOrdered(sequence: Long): Boolean = synchronized(stateLock) {
        check(orderedCapacity != null) { "Ordered delivery is not enabled" }
        if (orderedQueue.peekFirst()?.sequence != sequence) return@synchronized false
        orderedQueue.removeFirst()
        true
    }

    fun orderedFault(): OrderedStreamFault? = synchronized(stateLock) { streamFault }

    /** A sticky fault means the stream is incomplete; acking queued entries cannot clear it. */
    private fun failOrderedStreamLocked(reason: OrderedStreamFaultReason) {
        if (orderedCapacity == null || streamFault != null) return
        val before = session.snapshot()
        when (before.state) {
            SessionState.PREPARING -> session.dispatch(SessionCommand.PAUSE)
            SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING ->
                session.currentToken()?.let { session.dispatch(SessionCommand.TRACKING_LOST, it) }
            else -> Unit
        }
        // The queue is full: effects from this safety transition cannot be claimed
        // delivered. Invalidate in-flight observations and mark the history incomplete.
        stateEpoch++
        clearEvidenceLocked()
        requestResetLocked()
        streamFault = OrderedStreamFault(reason, nextOrderedSequence, session.snapshot())
    }

    private fun orderedUnavailableReasonLocked(): OrderedStreamFaultReason? {
        val capacity = orderedCapacity ?: return null
        return when {
            nextOrderedSequence == Long.MAX_VALUE -> OrderedStreamFaultReason.SEQUENCE_EXHAUSTED
            orderedQueue.size >= capacity -> OrderedStreamFaultReason.BUFFER_FULL
            else -> null
        }
    }

    /** Called under stateLock immediately before a potential effect-producing mutation. */
    private fun reserveOrderedBatchLocked(): Boolean {
        if (orderedCapacity == null) return true
        if (streamFault != null) return false
        val unavailable = orderedUnavailableReasonLocked()
        if (unavailable != null) { failOrderedStreamLocked(unavailable); return false }
        return true
    }

    /** Call only after reserving a batch in the same stateLock critical section. */
    private fun enqueueOrderedLocked(outputs: List<PipelineOutput>) {
        if (orderedCapacity == null || outputs.isEmpty()) return
        check(streamFault == null && orderedQueue.size < orderedCapacity && nextOrderedSequence < Long.MAX_VALUE)
        val immutable = Collections.unmodifiableList(ArrayList(outputs))
        orderedQueue.addLast(OrderedEventBatch(nextOrderedSequence++, immutable))
    }

    /** In ORDERED mode direct outputs are intentionally empty: there is only one event source. */
    private fun publishAnalysisLocked(delivery: AnalysisDelivery): AnalysisDelivery {
        if (orderedCapacity == null) return delivery
        enqueueOrderedLocked(delivery.outputs)
        return delivery.copy(outputs = emptyList())
    }

    private fun publishCommandLocked(result: SessionResult): SessionResult {
        if (orderedCapacity == null || result !is SessionResult.Accepted) return result
        enqueueOrderedLocked(result.effects.map { PipelineOutput.Effect(it) })
        return result.copy(effects = emptyList())
    }

    private fun orderedOverflowAnalysis() = AnalysisDelivery(
        false, "ordered_delivery_overflow", analyzerReady = false,
    )

    /** Whether an accepted command can emit a SegmentClosed/Interrupted effect. */
    private fun commandMayEmitLocked(command: SessionCommand, token: SessionToken?): Boolean {
        val state = session.snapshot()
        return when (command) {
            SessionCommand.START -> state.state == SessionState.READY && state.segmentId != null
            SessionCommand.PAUSE -> state.state in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING) && state.segmentId != null
            SessionCommand.REST -> state.state == SessionState.ACTIVE && state.segmentId != null
            SessionCommand.TRACKING_LOST -> state.state in setOf(SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING) &&
                state.segmentId != null && token != null && session.accepts(token)
            SessionCommand.FINISH -> state.state != SessionState.FINISHED && state.segmentId != null
            SessionCommand.MARK_READY, SessionCommand.RESUME, SessionCommand.BEGIN_RECOVERY, SessionCommand.RECOVERY_READY -> false
        }
    }

    /** Called only while holding stateLock for an admitted, current ACTIVE token. */
    private fun closeForLossLocked(
        token: SessionToken,
        reason: String,
        diagnostic: AnalyzerLossReason?,
        rejected: List<String> = emptyList(),
    ): AnalysisDelivery {
        if (!reserveOrderedBatchLocked()) return orderedOverflowAnalysis()
        val lost = session.dispatch(SessionCommand.TRACKING_LOST, token)
        if (lost !is SessionResult.Accepted) {
            return AnalysisDelivery(false, "tracking_loss_rejected", analyzerReady = analyzerReadyLocked())
        }
        stateEpoch++
        clearEvidenceLocked()
        requestResetLocked()
        return publishAnalysisLocked(AnalysisDelivery(false, reason, lost.effects.map { PipelineOutput.Effect(it) },
            rejected, analyzerReady = false, trackingLossReason = diagnostic))
    }

    fun snapshot(): SessionSnapshot = synchronized(stateLock) { session.snapshot() }

    fun currentToken(): SessionToken? = synchronized(stateLock) { session.currentToken() }

    /** In DIRECT mode process returned effects; in ORDERED mode consume only queued batches. */
    fun dispatch(command: SessionCommand, token: SessionToken? = null): PipelineCommandDelivery =
        synchronized(stateLock) {
            val safetyCommand = command == SessionCommand.PAUSE || command == SessionCommand.FINISH
            if (streamFault != null && !safetyCommand) {
                return@synchronized PipelineCommandDelivery(
                    SessionResult.Rejected(session.snapshot(), "Ordered delivery history incomplete"), false,
                )
            }
            if (command == SessionCommand.START && !analyzerReadyLocked()) {
                return@synchronized PipelineCommandDelivery(
                    SessionResult.Rejected(session.snapshot(), "Analyzer reset pending or failed"), false,
                )
            }
            val mayEmit = commandMayEmitLocked(command, token)
            val unavailableForSafety = if (streamFault == null && mayEmit && safetyCommand) orderedUnavailableReasonLocked() else null
            if (streamFault == null && mayEmit && !safetyCommand && !reserveOrderedBatchLocked()) {
                return@synchronized PipelineCommandDelivery(
                    SessionResult.Rejected(session.snapshot(), "Ordered delivery history incomplete"), false,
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
            if (unavailableForSafety != null && result is SessionResult.Accepted && result.effects.isNotEmpty()) {
                // PAUSE/FINISH must invalidate immediately even when no queue slot exists.
                // Their effects are not claimed delivered; the stream is permanently incomplete.
                streamFault = OrderedStreamFault(unavailableForSafety, nextOrderedSequence, session.snapshot())
            }
            val published = if (orderedCapacity != null && streamFault != null && result is SessionResult.Accepted) {
                result.copy(effects = emptyList())
            } else publishCommandLocked(result)
            PipelineCommandDelivery(published, analyzerReadyLocked())
        }

    /**
     * No fake observation or assessment is synthesized. This method blocks its caller
     * during analyzer/reset and must never run on the UI thread. A concurrent call is
     * rejected instead of queued. Direct SessionController writes bypass this safety.
     */
    fun observe(observation: PoseObservation): AnalysisDelivery {
        if (!admission.compareAndSet(false, true)) {
            return synchronized(stateLock) {
                if (streamFault != null) return@synchronized AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
                AnalysisDelivery(false, "analyzer_busy", analyzerReady = analyzerReadyLocked())
            }
        }
        try {
            val token = observation.metadata.token
            val pendingVersion = synchronized(stateLock) {
                if (streamFault != null) return AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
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
                    if (streamFault != null) return AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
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
                if (streamFault != null) return AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
                if (!session.snapshot().canAssess || !session.accepts(token)) {
                    return AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                }
                if (!analyzerReadyLocked()) return AnalysisDelivery(false, "analyzer_unavailable", analyzerReady = false)
                val sameTimebase = timebase == null || timebase == metadata.sourceTimebaseId
                // Known stale frame IDs do not disrupt a newer active segment.
                if (lastFrameId != null && metadata.frameId <= requireNotNull(lastFrameId)) {
                    if (sameTimebase && lastSourceMs != null && metadata.sourceTimestampMs <= requireNotNull(lastSourceMs)) {
                        return AnalysisDelivery(false, "source_timestamp_not_increasing", analyzerReady = true)
                    }
                    return AnalysisDelivery(false, "frame_id_not_increasing", analyzerReady = true)
                }
                // Timestamps from different timebases are not comparable. A new
                // frame with a changed base or non-increasing time is not safe to
                // silently skip across an open repetition.
                if (!sameTimebase) {
                    return closeForLossLocked(token, "source_timebase_changed", AnalyzerLossReason.TIMEBASE_CHANGED)
                }
                if (lastSourceMs != null && metadata.sourceTimestampMs <= requireNotNull(lastSourceMs)) {
                    return closeForLossLocked(token, "source_timestamp_not_increasing", AnalyzerLossReason.TIMESTAMP_INVALID)
                }
                timebase = metadata.sourceTimebaseId
                lastSourceMs = metadata.sourceTimestampMs
                lastFrameId = metadata.frameId
                evidenceTimes[metadata.frameId] = EvidenceTime(metadata.inputReceivedMonoMs, observation.callbackMonoMs)
                if (evidenceTimes.size > MAX_EVIDENCE_FRAMES) evidenceTimes.remove(evidenceTimes.keys.first())
                stateEpoch
            }

            val signals = try {
                // Snapshot once so a mutable analyzer list cannot change between batch
                // validation and applying its events. Stop at MAX + 1 so an oversized
                // analyzer result cannot cause an unbounded defensive copy.
                val copied = ArrayList<AnalysisSignal>(MAX_SIGNALS_PER_OBSERVATION + 1)
                for (signal in analyzer.analyze(observation)) {
                    copied.add(signal)
                    if (copied.size > MAX_SIGNALS_PER_OBSERVATION) break
                }
                copied
            } catch (_: Exception) {
                return synchronized(stateLock) {
                    if (streamFault != null) {
                        AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
                    } else if (stateEpoch != observedEpoch || !session.accepts(token)) {
                        AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                    } else {
                        closeForLossLocked(token, "analyzer_failed", null)
                    }
                }
            }

            return synchronized(stateLock) {
                if (streamFault != null) {
                    return@synchronized AnalysisDelivery(false, "ordered_delivery_fault", analyzerReady = false)
                }
                if (stateEpoch != observedEpoch || !session.accepts(token) || !session.snapshot().canAssess) {
                    return@synchronized AnalysisDelivery(false, "inactive_or_stale_token", analyzerReady = analyzerReadyLocked())
                }
                if (signals.size > MAX_SIGNALS_PER_OBSERVATION) {
                    return@synchronized closeForLossLocked(token, "too_many_analyzer_signals", null)
                }
                val loss = signals.filterIsInstance<AnalysisSignal.TrackingLost>()
                if (loss.isNotEmpty()) {
                    // Reject an internally contradictory batch BEFORE applying any
                    // completion/assessment; never count a rep from a rejected frame.
                    val mixed = signals.size != 1
                    return@synchronized closeForLossLocked(
                        token = token,
                        reason = if (mixed) "invalid_analyzer_signal" else "analyzer_tracking_lost",
                        diagnostic = if (mixed) null else loss.single().reason,
                        rejected = if (mixed) listOf("tracking_loss_mixed_with_other_signals") else emptyList(),
                    )
                }
                // Reserve a whole batch before applying any Begin/Complete/Assessment.
                // Empty analyzer output never consumes queue capacity.
                if (signals.isNotEmpty() && !reserveOrderedBatchLocked()) {
                    return@synchronized orderedOverflowAnalysis()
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
                        // The loss batch was handled atomically before applying signals.
                        is AnalysisSignal.TrackingLost -> error("Tracking loss batch was not handled")
                    }
                    if (rejected.lastOrNull() in setOf("begin_rejected", "complete_rejected")) {
                        val lost = session.dispatch(SessionCommand.TRACKING_LOST, token)
                        outputs.addAll((lost as? SessionResult.Accepted)?.effects.orEmpty().map { PipelineOutput.Effect(it) })
                        stateEpoch++
                        clearEvidenceLocked()
                        requestResetLocked()
                        return@synchronized publishAnalysisLocked(AnalysisDelivery(false, "invalid_analyzer_signal", outputs.toList(), rejected.toList(), false))
                    }
                }
                publishAnalysisLocked(AnalysisDelivery(true, outputs = outputs.toList(), rejectedSignals = rejected.toList(), analyzerReady = analyzerReadyLocked()))
            }
        } finally {
            admission.set(false)
        }
    }

    companion object {
        const val MAX_EVIDENCE_FRAMES = 256
        const val MAX_SIGNALS_PER_OBSERVATION = 64
        const val MAX_ORDERED_BATCHES = 128
    }
}
