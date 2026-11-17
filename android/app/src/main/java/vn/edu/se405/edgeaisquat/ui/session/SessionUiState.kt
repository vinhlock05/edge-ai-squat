package vn.edu.se405.edgeaisquat.ui.session

import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.SessionCommand
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

/** Presentation actions only. The owner must revalidate state and tokens when dispatching. */
enum class SessionAction {
    REQUEST_CAMERA, OPEN_CAMERA_SETTINGS, MARK_READY, START, REST, PAUSE, RESUME, BEGIN_RECOVERY, RECOVERY_READY, FINISH, TOGGLE_OVERLAY;

    /** Local UI actions do not correspond to a SessionController command. */
    fun sessionCommandOrNull(): SessionCommand? = when (this) {
        MARK_READY -> SessionCommand.MARK_READY
        START -> SessionCommand.START
        REST -> SessionCommand.REST
        PAUSE -> SessionCommand.PAUSE
        RESUME -> SessionCommand.RESUME
        BEGIN_RECOVERY -> SessionCommand.BEGIN_RECOVERY
        RECOVERY_READY -> SessionCommand.RECOVERY_READY
        FINISH -> SessionCommand.FINISH
        REQUEST_CAMERA, OPEN_CAMERA_SETTINGS, TOGGLE_OVERLAY -> null
    }
}

/** Preserve observed token/frame with readiness actions; never substitute newer evidence. */
data class SessionUiAction(
    val action: SessionAction,
    val enabled: Boolean,
    val observationToken: SessionToken? = null,
    val observationFrameId: Long? = null,
)

data class SessionUiState(
    val sessionState: SessionState,
    val cameraPermissionGranted: Boolean,
    val cameraReady: Boolean,
    val poseStatus: PoseStatus?,
    val overlayEnabled: Boolean,
    /** Null means there is no trusted integrated repetition counter. */
    val completedRepetitions: Int?,
    val actions: List<SessionUiAction>,
)

/**
 * Capabilities come from the real owner of camera and SessionPipeline, not this mapper.
 * Defaults fail closed. The owner must clear readiness after camera/geometry/side changes,
 * validate calibration and report a fresh, current-token pose. SUCCESS alone never validates
 * a pose or posture. [trainingAvailable] must come from a real integrated analyzer and
 * verified calibration transfer/reacquisition policy; it is not inferred from pose success.
 * START opens a new token: a readiness reference from READY is not automatically valid in
 * ACTIVE. Count availability must describe a real integrated analyzer.
 */
data class SessionUiCapabilities(
    val commandDispatchAvailable: Boolean = false,
    val trainingAvailable: Boolean = false,
    val analyzerReady: Boolean = false,
    val cameraPermissionGranted: Boolean = false,
    val permissionRequestAvailable: Boolean = false,
    val cameraSettingsAvailable: Boolean = false,
    val cameraReady: Boolean = false,
    val latestPoseStatus: PoseStatus? = null,
    val latestObservationToken: SessionToken? = null,
    val latestObservationFrameId: Long? = null,
    val observationFresh: Boolean = false,
    val validatedPositionToken: SessionToken? = null,
    val validatedPositionFrameId: Long? = null,
    val repetitionCountAvailable: Boolean = false,
    val overlayToggleAvailable: Boolean = false,
    val overlayEnabled: Boolean = false,
)

/** Pure presentation mapping; it does not issue commands or attest sensor/pose validity. */
object SessionUiMapper {
    fun map(snapshot: SessionSnapshot, capabilities: SessionUiCapabilities): SessionUiState {
        val cameraReady = capabilities.cameraPermissionGranted && capabilities.cameraReady
        val token = capabilities.latestObservationToken
        val tokenCurrent = snapshot.canObservePose && snapshot.segmentId != null && token != null &&
            token.sessionId == snapshot.sessionId && token.segmentId == snapshot.segmentId &&
            token.engineGeneration == snapshot.engineGeneration
        val frameId = capabilities.latestObservationFrameId
        val frameAvailable = frameId != null && frameId >= 0
        val visiblePose = capabilities.latestPoseStatus.takeIf {
            cameraReady && capabilities.observationFresh && tokenCurrent && frameAvailable
        }
        val readyForPosition = cameraReady && capabilities.observationFresh && tokenCurrent &&
            frameAvailable && visiblePose == PoseStatus.SUCCESS && capabilities.validatedPositionToken == token &&
            capabilities.validatedPositionFrameId == frameId
        val commandReady = capabilities.commandDispatchAvailable
        val actions = mutableListOf<SessionUiAction>()
        fun add(action: SessionAction, enabled: Boolean, evidence: SessionToken? = null, evidenceFrameId: Long? = null) {
            actions.add(SessionUiAction(action, enabled, evidence.takeIf { enabled }, evidenceFrameId.takeIf { enabled }))
        }

        if (!capabilities.cameraPermissionGranted && snapshot.state != SessionState.FINISHED) {
            add(SessionAction.REQUEST_CAMERA, capabilities.permissionRequestAvailable)
            add(SessionAction.OPEN_CAMERA_SETTINGS, capabilities.cameraSettingsAvailable)
        }
        when (snapshot.state) {
            SessionState.PREPARING -> {
                add(SessionAction.MARK_READY, commandReady && readyForPosition, token, frameId)
                add(SessionAction.PAUSE, commandReady)
            }
            SessionState.READY -> {
                add(SessionAction.START, commandReady && readyForPosition && capabilities.analyzerReady && capabilities.trainingAvailable, token, frameId)
                add(SessionAction.PAUSE, commandReady)
            }
            SessionState.ACTIVE -> {
                add(SessionAction.REST, commandReady)
                add(SessionAction.PAUSE, commandReady)
            }
            SessionState.RESTING, SessionState.PAUSED ->
                add(SessionAction.RESUME, commandReady && capabilities.cameraPermissionGranted)
            SessionState.LOST ->
                add(SessionAction.BEGIN_RECOVERY, commandReady && capabilities.cameraPermissionGranted)
            SessionState.RECOVERING -> {
                add(SessionAction.RECOVERY_READY, commandReady && readyForPosition, token, frameId)
                add(SessionAction.PAUSE, commandReady)
            }
            SessionState.FINISHED -> Unit
        }
        if (snapshot.state != SessionState.FINISHED) add(SessionAction.FINISH, commandReady)
        if (snapshot.canObservePose) add(SessionAction.TOGGLE_OVERLAY, cameraReady && capabilities.overlayToggleAvailable)

        return SessionUiState(
            sessionState = snapshot.state,
            cameraPermissionGranted = capabilities.cameraPermissionGranted,
            cameraReady = cameraReady,
            poseStatus = visiblePose,
            overlayEnabled = capabilities.overlayEnabled,
            completedRepetitions = snapshot.completedRepetitions.takeIf {
                capabilities.repetitionCountAvailable && it >= 0
            },
            actions = actions.toList(),
        )
    }
}
