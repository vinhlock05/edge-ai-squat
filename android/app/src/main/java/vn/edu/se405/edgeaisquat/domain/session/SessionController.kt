package vn.edu.se405.edgeaisquat.domain.session

import java.util.UUID
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

enum class SessionState {
    PREPARING, READY, ACTIVE, RESTING, PAUSED, LOST, RECOVERING, FINISHED,
}

enum class SessionCommand {
    MARK_READY, START, PAUSE, REST, RESUME, TRACKING_LOST, BEGIN_RECOVERY, RECOVERY_READY, FINISH,
}

enum class SegmentEndReason { STARTED_ACTIVE, PAUSED, RESTING, LOST, FINISHED }

data class SessionSnapshot(
    val sessionId: String,
    val state: SessionState,
    val segmentId: String?,
    val engineGeneration: Long,
    val completedRepetitions: Int,
    val openRepetitionId: String?,
) {
    /** Pose can be observed for positioning/recovery; scoring is allowed only in ACTIVE. */
    val canObservePose: Boolean
        get() = state in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING)
    val canAssess: Boolean get() = state == SessionState.ACTIVE
}

sealed interface SessionEffect {
    data class RepetitionCompleted(val repetitionId: String, val segmentId: String) : SessionEffect
    data class RepetitionInterrupted(val repetitionId: String, val segmentId: String, val reason: SegmentEndReason) : SessionEffect
    data class SegmentClosed(val segmentId: String, val reason: SegmentEndReason) : SessionEffect
}

sealed interface SessionResult {
    val snapshot: SessionSnapshot

    data class Accepted(override val snapshot: SessionSnapshot, val effects: List<SessionEffect> = emptyList()) : SessionResult
    data class Rejected(override val snapshot: SessionSnapshot, val reason: String) : SessionResult
}

/**
 * Synchronous, thread-safe session state machine. Callers must deliver each returned
 * effect to persistence without conflating it with the latest UI snapshot. The caller
 * determines when pose is stable; this class does not infer pose or own camera buffers.
 */
class SessionController(
    sessionId: String,
    private val newSegmentId: () -> String = { UUID.randomUUID().toString() },
) {
    private val usedRepetitionIds = mutableSetOf<String>()
    private var current = SessionSnapshot(
        sessionId = sessionId.also { require(it.isNotBlank()) },
        state = SessionState.PREPARING,
        segmentId = newSegmentId().also { require(it.isNotBlank()) },
        engineGeneration = 0,
        completedRepetitions = 0,
        openRepetitionId = null,
    )

    @Synchronized
    fun snapshot(): SessionSnapshot = current

    @Synchronized
    fun currentToken(): SessionToken? = current.segmentId?.let {
        SessionToken(current.sessionId, it, current.engineGeneration)
    }

    /** A point-in-time check. Downstream callback handling must also be serialized or revalidated. */
    @Synchronized
    fun accepts(token: SessionToken): Boolean = current.canObservePose && token == currentToken()

    @Synchronized
    fun dispatch(command: SessionCommand, observationToken: SessionToken? = null): SessionResult = when (command) {
        SessionCommand.MARK_READY -> {
            if (observationToken == null || !accepts(observationToken)) reject("MARK_READY requires a current observation")
            else transition(SessionState.PREPARING, SessionState.READY)
        }
        SessionCommand.START -> {
            if (current.state != SessionState.READY) reject("START requires READY")
            else openSegment(SessionState.ACTIVE, SegmentEndReason.STARTED_ACTIVE)
        }
        SessionCommand.PAUSE -> {
            if (current.state !in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING)) {
                reject("PAUSE requires PREPARING, READY, ACTIVE or RECOVERING")
            } else closeSegment(SessionState.PAUSED, SegmentEndReason.PAUSED)
        }
        SessionCommand.REST -> closeActive(SessionState.RESTING, SegmentEndReason.RESTING)
        SessionCommand.RESUME -> {
            if (current.state !in setOf(SessionState.PAUSED, SessionState.RESTING)) reject("RESUME requires PAUSED or RESTING")
            else openSegment(SessionState.RECOVERING)
        }
        SessionCommand.TRACKING_LOST -> {
            if (observationToken == null || !accepts(observationToken)) {
                reject("TRACKING_LOST requires a current observation")
            } else if (current.state !in setOf(SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING)) {
                reject("TRACKING_LOST requires READY, ACTIVE or RECOVERING")
            } else closeSegment(SessionState.LOST, SegmentEndReason.LOST)
        }
        SessionCommand.BEGIN_RECOVERY -> {
            if (current.state != SessionState.LOST) reject("BEGIN_RECOVERY requires LOST")
            else openSegment(SessionState.RECOVERING)
        }
        SessionCommand.RECOVERY_READY -> {
            if (observationToken == null || !accepts(observationToken)) reject("RECOVERY_READY requires a current observation")
            else transition(SessionState.RECOVERING, SessionState.READY)
        }
        SessionCommand.FINISH -> {
            if (current.state == SessionState.FINISHED) reject("Session is already FINISHED")
            else closeSegment(SessionState.FINISHED, SegmentEndReason.FINISHED)
        }
    }

    @Synchronized
    fun beginRepetition(token: SessionToken, repetitionId: String): SessionResult {
        if (current.state != SessionState.ACTIVE || !accepts(token)) return reject("No active segment for token")
        if (repetitionId.isBlank()) return reject("Repetition ID must not be blank")
        if (current.openRepetitionId != null) return reject("A repetition is already open")
        if (repetitionId in usedRepetitionIds) return reject("Repetition ID has already been used")
        usedRepetitionIds.add(repetitionId)
        current = current.copy(openRepetitionId = repetitionId)
        return SessionResult.Accepted(current)
    }

    @Synchronized
    fun completeRepetition(token: SessionToken, repetitionId: String): SessionResult {
        if (current.state != SessionState.ACTIVE || !accepts(token)) return reject("No active segment for token")
        if (current.openRepetitionId != repetitionId) return reject("Repetition is not open")
        val effect = SessionEffect.RepetitionCompleted(repetitionId, requireNotNull(current.segmentId))
        current = current.copy(openRepetitionId = null, completedRepetitions = current.completedRepetitions + 1)
        return SessionResult.Accepted(current, listOf(effect))
    }

    private fun transition(expected: SessionState, next: SessionState): SessionResult {
        if (current.state != expected) return reject("Transition requires $expected")
        current = current.copy(state = next)
        return SessionResult.Accepted(current)
    }

    private fun openSegment(next: SessionState, previousEndReason: SegmentEndReason? = null): SessionResult {
        val segment = newSegmentId()
        require(segment.isNotBlank()) { "Segment ID must not be blank" }
        val effects = previousEndReason?.let {
            listOf(SessionEffect.SegmentClosed(requireNotNull(current.segmentId), it))
        }.orEmpty()
        current = current.copy(state = next, segmentId = segment, engineGeneration = current.engineGeneration + 1)
        return SessionResult.Accepted(current, effects)
    }

    private fun closeActive(next: SessionState, reason: SegmentEndReason): SessionResult {
        if (current.state != SessionState.ACTIVE) return reject("$reason requires ACTIVE")
        return closeSegment(next, reason)
    }

    private fun closeSegment(next: SessionState, reason: SegmentEndReason): SessionResult {
        val effects = mutableListOf<SessionEffect>()
        val segment = current.segmentId
        if (segment != null) {
            current.openRepetitionId?.let { effects.add(SessionEffect.RepetitionInterrupted(it, segment, reason)) }
            effects.add(SessionEffect.SegmentClosed(segment, reason))
        }
        current = current.copy(
            state = next,
            segmentId = null,
            engineGeneration = current.engineGeneration + 1,
            openRepetitionId = null,
        )
        return SessionResult.Accepted(current, effects)
    }

    private fun reject(reason: String): SessionResult = SessionResult.Rejected(current, reason)
}
