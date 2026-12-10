package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.assessment.Criteria
import vn.edu.se405.edgeaisquat.domain.assessment.RepMeasurement
import vn.edu.se405.edgeaisquat.domain.contract.AssessmentEvent
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.feature.SideChoice
import vn.edu.se405.edgeaisquat.domain.feature.StandingCalibration
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference

/** What the screen should tell the user; text lives in the UI layer. */
enum class LiveMessage {
    WAITING_FOR_POSE, CALIBRATING, READY, ACTIVE, SHORT_GAP, RECOVERING, PAUSED, FAULT, FINISHED,
}

data class LiveSnapshot(
    val state: SessionState,
    val phase: MotionPhase,
    val completedRepetitions: Int,
    val interruptedRepetitions: Int,
    val message: LiveMessage,
    val methodId: String,
    /** The most recently completed repetition of this session, with its C1/C2 if assessed. */
    val lastRep: RepReport? = null,
    /** The leg this session reads (DV14); null until calibration has chosen it. */
    val side: SideChoice? = null,
) {
    val canStart: Boolean get() = state == SessionState.READY
    val canStop: Boolean get() = state in setOf(SessionState.ACTIVE, SessionState.RECOVERING, SessionState.READY)
}

/**
 * One completed repetition as seen by the session: [ordinal] counts completed reps (1-based),
 * [measurement] is null only if the analyzer did not expose one; [depth]/[tempo] are null
 * when no template is configured (C1/C2 not assessed, i.e. UNKNOWN).
 */
data class RepReport(
    val repetitionId: String,
    val ordinal: Int,
    val measurement: RepMeasurement?,
    val depth: AssessmentEvent?,
    val tempo: AssessmentEvent?,
)

/** Receives every ordered output (effects, assessments) before it is acknowledged. */
fun interface LiveOutputSink {
    fun deliver(outputs: List<PipelineOutput>, snapshot: SessionSnapshot)

    /** Called for each completed repetition, before [deliver] of the same batch. */
    fun onRepetition(report: RepReport) {}

    /** Called once, when calibration has chosen the session's leg (DV14). */
    fun onSideChosen(choice: SideChoice) {}
}

/**
 * Live session flow on top of SessionPipeline: standing calibration → READY → user START →
 * ACTIVE analysis → (short gap tolerated by the analyzer | long loss → LOST) → automatic
 * recovery: new segment, wait for a stable standing calibration, then START again if the
 * user was training. Completed repetitions are kept; an interrupted one is never stitched.
 *
 * Thread confinement: call every method from one worker thread. The pipeline itself is
 * thread-safe, but calibration and the analyzer accessors are not. Other components
 * (pose engine, UI delivery) may only read [session] through `accepts`/`currentToken`.
 */
class LiveWorkoutCoordinator(
    private val session: SessionController,
    private val calibration: StandingCalibration,
    analyzerFactory: (StandingReferenceProvider) -> LiveMotionAnalyzer,
    private val sink: LiveOutputSink = LiveOutputSink { _, _ -> },
) {
    private var reference: StandingReference? = null
    private val analyzer = analyzerFactory(StandingReferenceProvider { reference })
    private val pipeline = SessionPipeline(session, analyzer, orderedCapacity = ORDERED_CAPACITY)

    /** True while the user intends to train; recovery restarts analysis automatically. */
    private var training = false
    private var resumeTrainingAfterPause = false
    private var interrupted = 0
    private var lastMessage = LiveMessage.WAITING_FOR_POSE
    private var lastRep: RepReport? = null
    private var reportedSide: SideChoice? = null

    val sessionId: String get() = session.snapshot().sessionId
    val methodId: String get() = analyzer.methodId

    /** Token for the camera to stamp new frames with; safe from any thread. */
    fun currentToken(): SessionToken? = pipeline.currentToken()

    fun snapshot(): LiveSnapshot {
        val s = pipeline.snapshot()
        return LiveSnapshot(
            state = s.state,
            phase = if (s.state == SessionState.ACTIVE) analyzer.currentPhase() else MotionPhase.UNKNOWN,
            completedRepetitions = s.completedRepetitions,
            interruptedRepetitions = interrupted,
            message = lastMessage,
            methodId = analyzer.methodId,
            lastRep = lastRep,
            side = calibration.sideChoice,
        )
    }

    fun onPose(observation: PoseObservation): LiveSnapshot {
        // Always admit first: this also runs a pending analyzer reset in non-ACTIVE states,
        // which START requires. Outside ACTIVE the pipeline does not analyze.
        pipeline.observe(observation)
        drain()
        val state = pipeline.snapshot().state
        lastMessage = when (state) {
            SessionState.PREPARING, SessionState.RECOVERING -> calibrate(observation, state)
            SessionState.READY -> LiveMessage.READY
            SessionState.ACTIVE -> if (analyzer.lastFrameStatus() == FrameStatus.SHORT_GAP) LiveMessage.SHORT_GAP else LiveMessage.ACTIVE
            SessionState.LOST -> beginRecovery()
            SessionState.PAUSED, SessionState.RESTING -> LiveMessage.PAUSED
            SessionState.FINISHED -> LiveMessage.FINISHED
        }
        if (pipeline.orderedFault() != null) lastMessage = LiveMessage.FAULT
        return snapshot()
    }

    /** User pressed start; only valid in READY. */
    fun start(): LiveSnapshot {
        if (pipeline.snapshot().state == SessionState.READY && startAnalysis()) training = true
        return snapshot()
    }

    /** User stopped training. The session stays open and asks for calibration again. */
    fun stop(): LiveSnapshot {
        training = false
        val state = pipeline.snapshot().state
        if (state in setOf(SessionState.ACTIVE, SessionState.READY, SessionState.RECOVERING)) {
            pipeline.dispatch(SessionCommand.PAUSE)
            drain()
            pipeline.dispatch(SessionCommand.RESUME)
            drain()
            calibration.reset()
            lastMessage = LiveMessage.CALIBRATING
        }
        return snapshot()
    }

    /** App went to background or the user paused. */
    fun pause(): LiveSnapshot {
        val state = pipeline.snapshot().state
        if (state in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING)) {
            resumeTrainingAfterPause = training
            pipeline.dispatch(SessionCommand.PAUSE)
            drain()
            lastMessage = LiveMessage.PAUSED
        }
        return snapshot()
    }

    /** Resume after pause: a new segment that waits for stable standing pose. */
    fun resume(): LiveSnapshot {
        if (pipeline.snapshot().state == SessionState.PAUSED) {
            pipeline.dispatch(SessionCommand.RESUME)
            drain()
            training = resumeTrainingAfterPause
            calibration.reset()
            lastMessage = LiveMessage.RECOVERING
        }
        return snapshot()
    }

    fun finish(): LiveSnapshot {
        training = false
        if (pipeline.snapshot().state != SessionState.FINISHED) {
            pipeline.dispatch(SessionCommand.FINISH)
            drain()
            lastMessage = LiveMessage.FINISHED
        }
        return snapshot()
    }

    private fun calibrate(observation: PoseObservation, state: SessionState): LiveMessage {
        val token = observation.metadata.token
        if (!session.accepts(token)) return lastMessage
        val calibrated = calibration.observe(observation)
        calibration.sideChoice?.takeIf { it != reportedSide }?.let {
            reportedSide = it
            sink.onSideChosen(it)
        }
        if (calibrated == null) {
            return when {
                observation.status != PoseStatus.SUCCESS -> LiveMessage.WAITING_FOR_POSE
                state == SessionState.RECOVERING -> LiveMessage.RECOVERING
                else -> LiveMessage.CALIBRATING
            }
        }
        reference = calibrated
        val command = if (state == SessionState.RECOVERING) SessionCommand.RECOVERY_READY else SessionCommand.MARK_READY
        val ready = pipeline.dispatch(command, token).result is SessionResult.Accepted
        drain()
        if (!ready) return LiveMessage.CALIBRATING
        if (training && startAnalysis()) return LiveMessage.ACTIVE
        return LiveMessage.READY
    }

    /** START opens a new segment; rebind the calibrated reference to that exact token. */
    private fun startAnalysis(): Boolean {
        val accepted = pipeline.dispatch(SessionCommand.START).result is SessionResult.Accepted
        drain()
        if (!accepted) return false
        val token = pipeline.currentToken() ?: return false
        reference = reference?.copy(token = token)
        return true
    }

    private fun beginRecovery(): LiveMessage {
        pipeline.dispatch(SessionCommand.BEGIN_RECOVERY)
        drain()
        calibration.reset()
        return LiveMessage.RECOVERING
    }

    private fun drain() {
        while (true) {
            val batch = pipeline.peekOrderedBatch() ?: return
            interrupted += batch.outputs.count {
                it is PipelineOutput.Effect && it.effect is SessionEffect.RepetitionInterrupted
            }
            val snapshot = pipeline.snapshot()
            repetitionReports(batch.outputs, snapshot.completedRepetitions).forEach {
                lastRep = it
                sink.onRepetition(it)
            }
            sink.deliver(batch.outputs, snapshot)
            pipeline.ackOrdered(batch.sequence)
        }
    }

    /**
     * The analyzer emits a completion and its C1/C2 in the same batch (one frame), so the
     * batch's assessments belong to its completion; ordinals end at the session count.
     */
    private fun repetitionReports(outputs: List<PipelineOutput>, completedAfter: Int): List<RepReport> {
        val completed = outputs.mapNotNull { (it as? PipelineOutput.Effect)?.effect as? SessionEffect.RepetitionCompleted }
        if (completed.isEmpty()) return emptyList()
        val assessments = outputs.filterIsInstance<PipelineOutput.Assessment>().map { it.event }
        val measured = analyzer.lastCompletedRepetition()
        return completed.mapIndexed { i, effect ->
            val isLast = i == completed.lastIndex
            RepReport(
                repetitionId = effect.repetitionId,
                ordinal = completedAfter - completed.lastIndex + i,
                measurement = measured?.takeIf { it.repetitionId == effect.repetitionId },
                depth = if (isLast) assessments.lastOrNull { it.criterionId == Criteria.DEPTH } else null,
                tempo = if (isLast) assessments.lastOrNull { it.criterionId == Criteria.TEMPO } else null,
            )
        }
    }

    companion object {
        const val ORDERED_CAPACITY = 64
    }
}
