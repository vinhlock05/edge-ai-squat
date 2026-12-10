package vn.edu.se405.edgeaisquat.domain.replay

import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.MotionPhase
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.session.LiveMessage
import vn.edu.se405.edgeaisquat.domain.session.LiveWorkoutCoordinator
import vn.edu.se405.edgeaisquat.domain.session.SessionController
import vn.edu.se405.edgeaisquat.domain.session.SessionState

/** One pose already extracted from a video; no image data. */
data class ReplayPose(
    val frameId: Long,
    val sourceMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
    val status: PoseStatus,
    val landmarks: List<PoseLandmark>,
)

/** Per-frame experiment log row: identifiers, times and decisions only, never pixels. */
data class ReplayFrameLog(
    val frameId: Long,
    val sourceMs: Long,
    val poseStatus: PoseStatus,
    val state: SessionState,
    val phase: MotionPhase,
    val message: LiveMessage,
    val completed: Int,
    val interrupted: Int,
)

data class LiveReplayResult(
    val methodId: String,
    val frames: List<ReplayFrameLog>,
    val completed: Int,
    /** Interrupted while the input was still running (loss, pause). */
    val interrupted: Int,
    /** A repetition still open at end of input; never counted as completed. */
    val openAtEndOfInput: Int,
    /**
     * Input frames that could not be fed because the session had no current token (no open
     * segment). Not in [frames]. A run with any of these did not see the whole clip, so its
     * counts must not be compared with other methods.
     */
    val framesNotFed: Int = 0,
) {
    val fedAllInput: Boolean get() = framesNotFed == 0

    companion object {
        const val CSV_HEADER = "frame_id,source_ms,pose_status,session_state,phase,message,completed,interrupted"
    }

    fun csvRows(): List<String> = frames.map {
        listOf(it.frameId, it.sourceMs, it.poseStatus, it.state, it.phase, it.message, it.completed, it.interrupted)
            .joinToString(",")
    }
}

/**
 * Feeds pre-extracted poses through the exact live path (LiveWorkoutCoordinator: calibration,
 * missing-data policy, B0 or P1, recovery) with the source timestamps from the video, so B0
 * and P1 see identical input and time. START is pressed automatically when READY, like a
 * user who starts as soon as calibration succeeds. Single-threaded and deterministic.
 */
object LiveReplayRunner {
    fun run(
        poses: List<ReplayPose>,
        timebaseId: String,
        coordinatorFactory: (SessionController) -> LiveWorkoutCoordinator,
    ): LiveReplayResult {
        require(timebaseId.isNotBlank())
        val coordinator = coordinatorFactory(SessionController("replay"))
        val logs = ArrayList<ReplayFrameLog>(poses.size)
        var lastMs: Long? = null
        var notFed = 0
        for (pose in poses) {
            require(lastMs == null || pose.sourceMs > requireNotNull(lastMs)) { "source time must increase" }
            lastMs = pose.sourceMs
            // Never drop input silently: count every frame the session could not take.
            val token = coordinator.currentToken()
            if (token == null) {
                notFed++
                continue
            }
            val metadata = FrameMetadata(token, pose.frameId, pose.sourceMs, timebaseId, pose.sourceMs, pose.sourceMs,
                pose.widthPx, pose.heightPx, pose.rotationDegrees)
            var snapshot = coordinator.onPose(PoseObservation(metadata, pose.sourceMs, pose.landmarks, pose.status))
            if (snapshot.canStart) snapshot = coordinator.start()
            logs.add(ReplayFrameLog(pose.frameId, pose.sourceMs, pose.status, snapshot.state, snapshot.phase,
                snapshot.message, snapshot.completedRepetitions, snapshot.interruptedRepetitions))
        }
        val beforeFinish = coordinator.snapshot()
        val after = coordinator.finish()
        return LiveReplayResult(
            methodId = coordinator.methodId,
            frames = logs,
            completed = after.completedRepetitions,
            interrupted = beforeFinish.interruptedRepetitions,
            openAtEndOfInput = after.interruptedRepetitions - beforeFinish.interruptedRepetitions,
            framesNotFed = notFed,
        )
    }
}
