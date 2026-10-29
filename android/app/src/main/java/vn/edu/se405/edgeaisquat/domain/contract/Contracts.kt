package vn.edu.se405.edgeaisquat.domain.contract

import java.util.Collections

/** Identity captured when work is submitted; callbacks must retain this original token. */
data class SessionToken(
    val sessionId: String,
    val segmentId: String,
    val engineGeneration: Long,
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        require(engineGeneration >= 0) { "engineGeneration must be non-negative" }
    }
}

/**
 * Source timestamps measure movement, and are comparable only within [sourceTimebaseId].
 * [taskTimestampMs] is the strictly increasing timestamp assigned by the pose adapter;
 * it does not replace the source timestamp when an adapter needs a time mapping.
 * [inputReceivedMonoMs] belongs to the app's monotonic clock, shared by callbacks and
 * decisions. Never subtract a source timestamp from an app monotonic timestamp.
 *
 * [widthPx]/[heightPx] describe the oriented analysis image used for landmark coordinates.
 * [rotationDegrees] records the clockwise source-image rotation already applied to it.
 * Source adapters must normalize their source timebase to non-negative milliseconds.
 */
data class FrameMetadata(
    val token: SessionToken,
    val frameId: Long,
    val sourceTimestampMs: Long,
    val sourceTimebaseId: String,
    val taskTimestampMs: Long,
    val inputReceivedMonoMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
) {
    init {
        require(frameId >= 0) { "frameId must be non-negative" }
        require(sourceTimestampMs >= 0) { "sourceTimestampMs must be non-negative" }
        require(sourceTimebaseId.isNotBlank()) { "sourceTimebaseId must not be blank" }
        require(taskTimestampMs >= 0) { "taskTimestampMs must be non-negative" }
        require(inputReceivedMonoMs >= 0) { "inputReceivedMonoMs must be non-negative" }
        require(widthPx > 0 && heightPx > 0) { "Analysis dimensions must be positive" }
        require(rotationDegrees in setOf(0, 90, 180, 270)) {
            "rotationDegrees must be 0, 90, 180 or 270"
        }
    }
}

/**
 * Platform-independent ownership contract for an analysis image's native/copied storage.
 * The producer owns a buffer until a consumer explicitly accepts its FramePacket. The
 * accepting consumer then owns cleanup, including failure, cancellation and stale results.
 * Storage must remain alive until the final asynchronous/native reader has finished.
 * Implementations must release storage exactly once; repeated [close] calls must be safe.
 * A buffer must never be reused while a reader can still access it.
 */
interface FrameBuffer : AutoCloseable {
    override fun close()
}

/**
 * Owns no Android or MediaPipe type. Closing delegates to the buffer's idempotent cleanup.
 * Do not wrap asynchronous submission in `use`: returning from submit does not prove
 * that native readers are finished. The last consumer decides when this packet can close.
 */
data class FramePacket(
    val metadata: FrameMetadata,
    val buffer: FrameBuffer,
) : AutoCloseable {
    override fun close() = buffer.close()
}

enum class PoseStatus { SUCCESS, NO_POSE, ERROR }

/**
 * Image-normalized coordinates in the analysis image's orientation. Coordinates outside
 * [0, 1] are allowed because an estimated landmark can fall outside the image. Convert
 * x/y to pixels using FrameMetadata before 2D angle calculations. z is model-defined;
 * it must not be interpreted as a calibrated distance. Optional confidence scores are
 * unknown when null, not zero, and do not measure coordinate error.
 */
data class PoseLandmark(
    val index: Int,
    val x: Float,
    val y: Float,
    val z: Float,
    val visibility: Float? = null,
    val presence: Float? = null,
) {
    init {
        require(index >= 0) { "Landmark index must be non-negative" }
        require(x.isFinite() && y.isFinite() && z.isFinite()) {
            "Landmark coordinates must be finite"
        }
        require(visibility == null || (visibility.isFinite() && visibility in 0f..1f)) {
            "visibility must be null or a finite score in [0, 1]"
        }
        require(presence == null || (presence.isFinite() && presence in 0f..1f)) {
            "presence must be null or a finite score in [0, 1]"
        }
    }
}

/**
 * Immutable snapshot of one callback. Neither the caller's list nor a cast of [landmarks]
 * can mutate this observation. Landmark count/schema belong to the chosen model profile.
 * [callbackMonoMs] shares the app monotonic clock with metadata.inputReceivedMonoMs.
 */
class PoseObservation(
    val metadata: FrameMetadata,
    val callbackMonoMs: Long,
    landmarks: List<PoseLandmark>,
    val status: PoseStatus,
    val errorMessage: String? = null,
) {
    val landmarks: List<PoseLandmark> = Collections.unmodifiableList(ArrayList(landmarks))

    init {
        require(callbackMonoMs >= metadata.inputReceivedMonoMs) {
            "callbackMonoMs must not precede image ingress on the app clock"
        }
        require(this.landmarks.map { it.index }.toSet().size == this.landmarks.size) {
            "Landmark indices must be unique"
        }
        when (status) {
            PoseStatus.SUCCESS -> {
                require(this.landmarks.isNotEmpty()) { "Successful pose requires landmarks" }
                require(errorMessage == null) { "Successful pose must not contain an error" }
            }
            PoseStatus.NO_POSE -> {
                require(this.landmarks.isEmpty()) { "NO_POSE must not contain landmarks" }
                require(errorMessage == null) { "NO_POSE is not an engine error" }
            }
            PoseStatus.ERROR -> {
                require(this.landmarks.isEmpty()) { "An engine error must not contain a pose" }
                require(!errorMessage.isNullOrBlank()) { "Engine error requires a message" }
            }
        }
    }
}

enum class MotionPhase { STANDING, DESCENDING, BOTTOM, ASCENDING, UNKNOWN }

enum class ObservationQuality { VALID, LOW_CONFIDENCE, MISSING_DATA, INVALID_INPUT }

/**
 * Features may be null when they cannot be calculated; zero is a real measurement.
 * Boundary fields use metadata.sourceTimebaseId, never the app monotonic clock.
 * The candidate marks the estimated physical transition; phaseConfirmedSourceMs marks
 * the observation at which the analyzer confirmed it. Decision latency is recorded
 * separately in AssessmentEvent rather than added to the movement's duration.
 */
data class MotionObservation(
    val metadata: FrameMetadata,
    val kneeAngleDeg: Double? = null,
    val relativeHipHeight: Double? = null,
    val phase: MotionPhase,
    val quality: ObservationQuality,
    val candidateBoundarySourceMs: Long? = null,
    val phaseConfirmedSourceMs: Long? = null,
    val interrupted: Boolean = false,
) {
    init {
        require(kneeAngleDeg == null || (kneeAngleDeg.isFinite() && kneeAngleDeg in 0.0..180.0)) {
            "kneeAngleDeg must be null or a finite angle in [0, 180]"
        }
        require(relativeHipHeight == null || relativeHipHeight.isFinite()) {
            "relativeHipHeight must be null or finite"
        }
        if (quality == ObservationQuality.VALID) {
            require(kneeAngleDeg != null && relativeHipHeight != null) {
                "VALID features require both kneeAngleDeg and relativeHipHeight"
            }
        }
        require(candidateBoundarySourceMs == null ||
            candidateBoundarySourceMs in 0..metadata.sourceTimestampMs) {
            "Candidate boundary must belong to the observed source-time interval"
        }
        if (phaseConfirmedSourceMs != null) {
            require(candidateBoundarySourceMs != null) {
                "A confirmed phase boundary requires a candidate boundary"
            }
            require(phaseConfirmedSourceMs in candidateBoundarySourceMs..metadata.sourceTimestampMs) {
                "Phase confirmation must not precede its candidate or use a future observation"
            }
        }
    }
}

enum class AssessmentScope { PHASE, CYCLE }

enum class AssessmentResult { MATCH, DEVIATION, UNKNOWN }

/**
 * Monotonic evidence/decision timestamps use the same app clock. Source-clock phase
 * boundaries remain on MotionObservation and must not be subtracted from these fields.
 * [reason] is a stable, non-empty reason key, including the reason for UNKNOWN.
 */
data class AssessmentEvent(
    val eventId: String,
    val criterionId: String,
    val scope: AssessmentScope,
    val result: AssessmentResult,
    val reason: String,
    val evidenceFrameId: Long,
    val evidenceIngressMonoMs: Long,
    val decisionMonoMs: Long,
    val token: SessionToken,
) {
    init {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        require(criterionId.isNotBlank()) { "criterionId must not be blank" }
        require(reason.isNotBlank()) { "reason must not be blank" }
        require(evidenceFrameId >= 0) { "evidenceFrameId must be non-negative" }
        require(evidenceIngressMonoMs >= 0) { "evidenceIngressMonoMs must be non-negative" }
        require(decisionMonoMs >= evidenceIngressMonoMs) {
            "decisionMonoMs must not precede its evidence ingress"
        }
    }
}

enum class FeedbackPriority { LOW, NORMAL, HIGH }

enum class PlaybackStatus { PENDING, PLAYING, PLAYED, CANCELLED, EXPIRED, FAILED }

/**
 * [expiresAtMonoMs] uses the app clock. The consumer must check expiry and the token
 * immediately before playback; constructing a command does not mean it was played.
 * [eventId] identifies this command for logging; status prompts need no assessment.
 */
data class FeedbackCommand(
    val eventId: String,
    val token: SessionToken,
    val messageKey: String,
    val priority: FeedbackPriority,
    val expiresAtMonoMs: Long,
    val playbackStatus: PlaybackStatus = PlaybackStatus.PENDING,
) {
    init {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        require(messageKey.isNotBlank()) { "messageKey must not be blank" }
        require(expiresAtMonoMs >= 0) { "expiresAtMonoMs must be non-negative" }
    }
}
