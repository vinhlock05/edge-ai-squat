package vn.edu.se405.edgeaisquat.ui.session

import org.junit.Assert.*
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.SessionCommand
import vn.edu.se405.edgeaisquat.domain.session.SessionController
import vn.edu.se405.edgeaisquat.domain.session.SessionResult
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

class SessionUiStateTest {
    private val token = SessionToken("session", "segment", 3)

    private fun snapshot(state: SessionState) = SessionSnapshot(
        sessionId = token.sessionId,
        state = state,
        segmentId = token.segmentId.takeIf {
            state in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING)
        },
        engineGeneration = token.engineGeneration,
        completedRepetitions = 2,
        openRepetitionId = null,
    )

    private fun capabilities(observationToken: SessionToken = token) = SessionUiCapabilities(
        commandDispatchAvailable = true,
        trainingAvailable = true,
        analyzerReady = true,
        cameraPermissionGranted = true,
        permissionRequestAvailable = true,
        cameraReady = true,
        latestPoseStatus = PoseStatus.SUCCESS,
        latestObservationToken = observationToken,
        latestObservationFrameId = 42,
        observationFresh = true,
        validatedPositionToken = observationToken,
        validatedPositionFrameId = 42,
        repetitionCountAvailable = true,
        overlayToggleAvailable = true,
        overlayEnabled = true,
    )

    private fun SessionUiState.action(action: SessionAction) = actions.single { it.action == action }

    @Test fun allSessionStatesExposeOnlyCompatibleControllerCommands() {
        val expected = mapOf(
            SessionState.PREPARING to setOf(SessionCommand.MARK_READY, SessionCommand.PAUSE, SessionCommand.FINISH),
            SessionState.READY to setOf(SessionCommand.START, SessionCommand.PAUSE, SessionCommand.FINISH),
            SessionState.ACTIVE to setOf(SessionCommand.REST, SessionCommand.PAUSE, SessionCommand.FINISH),
            SessionState.RESTING to setOf(SessionCommand.RESUME, SessionCommand.FINISH),
            SessionState.PAUSED to setOf(SessionCommand.RESUME, SessionCommand.FINISH),
            SessionState.LOST to setOf(SessionCommand.BEGIN_RECOVERY, SessionCommand.FINISH),
            SessionState.RECOVERING to setOf(SessionCommand.RECOVERY_READY, SessionCommand.PAUSE, SessionCommand.FINISH),
            SessionState.FINISHED to emptySet(),
        )
        assertEquals(SessionState.entries.toSet(), expected.keys)
        for (state in SessionState.entries) {
            val view = SessionUiMapper.map(snapshot(state), capabilities())
            assertEquals(state, view.sessionState)
            assertEquals(expected.getValue(state), view.actions.mapNotNull { it.action.sessionCommandOrNull() }.toSet())
            assertEquals(view.actions.size, view.actions.map { it.action }.distinct().size)
        }
    }

    @Test fun readinessFailsClosedForMissingStaleUnvalidatedOrUnavailableEvidence() {
        val base = capabilities()
        val cases = listOf(
            base.copy(commandDispatchAvailable = false),
            base.copy(cameraPermissionGranted = false),
            base.copy(cameraReady = false),
            base.copy(latestPoseStatus = null),
            base.copy(latestPoseStatus = PoseStatus.NO_POSE),
            base.copy(latestPoseStatus = PoseStatus.ERROR),
            base.copy(latestObservationToken = null),
            base.copy(latestObservationFrameId = null),
            base.copy(latestObservationFrameId = -1),
            base.copy(latestObservationFrameId = 43),
            base.copy(observationFresh = false),
            base.copy(validatedPositionToken = null),
            base.copy(validatedPositionFrameId = null),
            base.copy(validatedPositionFrameId = -1),
            base.copy(latestObservationToken = token.copy(sessionId = "other")),
            base.copy(latestObservationToken = token.copy(segmentId = "other")),
            base.copy(latestObservationToken = token.copy(engineGeneration = 2)),
            base.copy(validatedPositionToken = token.copy(engineGeneration = 2)),
        )
        for (state in listOf(SessionState.PREPARING, SessionState.RECOVERING)) {
            val action = if (state == SessionState.PREPARING) SessionAction.MARK_READY else SessionAction.RECOVERY_READY
            for (case in cases) {
                val view = SessionUiMapper.map(snapshot(state), case)
                assertFalse("$state unexpectedly enabled for $case", view.action(action).enabled)
                assertNull(view.action(action).observationToken)
                assertNull(view.action(action).observationFrameId)
            }
            val ready = SessionUiMapper.map(snapshot(state), base).action(action)
            assertTrue(ready.enabled)
            assertEquals(token, ready.observationToken)
            assertEquals(42L, requireNotNull(ready.observationFrameId))
        }
    }

    @Test fun startRequiresRealIntegrationAnalyzerAndCurrentValidatedObservation() {
        val ready = snapshot(SessionState.READY)
        val full = capabilities()
        val action = SessionUiMapper.map(ready, full).action(SessionAction.START)
        assertTrue(action.enabled)
        assertEquals(token, action.observationToken)
        assertEquals(42L, requireNotNull(action.observationFrameId))
        val blocked = listOf(
            full.copy(trainingAvailable = false),
            full.copy(analyzerReady = false),
            full.copy(commandDispatchAvailable = false),
            full.copy(cameraReady = false),
            full.copy(validatedPositionToken = null),
            full.copy(latestObservationFrameId = 43),
            full.copy(observationFresh = false),
        )
        blocked.forEach { assertFalse(SessionUiMapper.map(ready, it).action(SessionAction.START).enabled) }
    }

    @Test fun resumeCanBeginRecoveryBeforeCameraRebindButRequiresPermission() {
        for (state in listOf(SessionState.PAUSED, SessionState.RESTING, SessionState.LOST)) {
            val action = if (state == SessionState.LOST) SessionAction.BEGIN_RECOVERY else SessionAction.RESUME
            val beforeRebind = capabilities().copy(cameraReady = false)
            assertTrue(SessionUiMapper.map(snapshot(state), beforeRebind).action(action).enabled)
            assertFalse(SessionUiMapper.map(snapshot(state), beforeRebind.copy(cameraPermissionGranted = false)).action(action).enabled)
            assertFalse(SessionUiMapper.map(snapshot(state), beforeRebind.copy(commandDispatchAvailable = false)).action(action).enabled)
        }
    }

    @Test fun deniedCameraOffersExplicitlyAvailablePermissionAndSettingsActions() {
        val denied = capabilities().copy(
            cameraPermissionGranted = false,
            permissionRequestAvailable = true,
            cameraSettingsAvailable = false,
        )
        val noSettings = SessionUiMapper.map(snapshot(SessionState.PREPARING), denied)
        assertTrue(noSettings.action(SessionAction.REQUEST_CAMERA).enabled)
        assertFalse(noSettings.action(SessionAction.OPEN_CAMERA_SETTINGS).enabled)
        assertNull(noSettings.action(SessionAction.OPEN_CAMERA_SETTINGS).action.sessionCommandOrNull())
        assertFalse(noSettings.action(SessionAction.MARK_READY).enabled)
        val settings = SessionUiMapper.map(snapshot(SessionState.PREPARING), denied.copy(cameraSettingsAvailable = true))
        assertTrue(settings.action(SessionAction.OPEN_CAMERA_SETTINGS).enabled)
        val granted = SessionUiMapper.map(snapshot(SessionState.PREPARING), capabilities().copy(cameraSettingsAvailable = true))
        assertTrue(granted.actions.none { it.action == SessionAction.REQUEST_CAMERA || it.action == SessionAction.OPEN_CAMERA_SETTINGS })
        val finished = SessionUiMapper.map(snapshot(SessionState.FINISHED), denied.copy(cameraSettingsAvailable = true))
        assertTrue(finished.actions.none { it.action == SessionAction.REQUEST_CAMERA || it.action == SessionAction.OPEN_CAMERA_SETTINGS })
    }

    @Test fun poseAndCountAreNotInventedOrExposedFromStaleInputs() {
        val preparing = snapshot(SessionState.PREPARING)
        val defaults = SessionUiMapper.map(preparing, SessionUiCapabilities())
        assertNull(defaults.poseStatus)
        assertNull(defaults.completedRepetitions)
        assertFalse(defaults.cameraReady)
        assertFalse(defaults.action(SessionAction.MARK_READY).enabled)
        assertFalse(defaults.action(SessionAction.REQUEST_CAMERA).enabled)

        val full = capabilities()
        assertEquals(PoseStatus.SUCCESS, SessionUiMapper.map(preparing, full).poseStatus)
        assertEquals(2L, requireNotNull(SessionUiMapper.map(preparing, full).completedRepetitions).toLong())
        assertNull(SessionUiMapper.map(preparing, full.copy(repetitionCountAvailable = false)).completedRepetitions)
        assertNull(SessionUiMapper.map(preparing, full.copy(observationFresh = false)).poseStatus)
        assertNull(SessionUiMapper.map(preparing, full.copy(latestObservationFrameId = null)).poseStatus)
        assertNull(SessionUiMapper.map(preparing, full.copy(latestObservationFrameId = -1)).poseStatus)
        assertNull(SessionUiMapper.map(preparing, full.copy(latestObservationToken = token.copy(engineGeneration = 4))).poseStatus)
        assertNull(SessionUiMapper.map(preparing, full.copy(cameraPermissionGranted = false)).poseStatus)
        assertNull(SessionUiMapper.map(snapshot(SessionState.PAUSED), full).poseStatus)
    }

    @Test fun startChangesTokenAndOldEvidenceCannotAuthorizeNewSegment() {
        var segment = 0
        val controller = SessionController("real-session") { "segment-${segment++}" }
        val observed = requireNotNull(controller.currentToken())
        val initialCaps = capabilities(observed)
        val mark = SessionUiMapper.map(controller.snapshot(), initialCaps).action(SessionAction.MARK_READY)
        assertTrue(mark.enabled)
        assertTrue(controller.dispatch(requireNotNull(mark.action.sessionCommandOrNull()), mark.observationToken) is SessionResult.Accepted)
        val start = SessionUiMapper.map(controller.snapshot(), initialCaps).action(SessionAction.START)
        assertTrue(start.enabled)
        assertEquals(observed, start.observationToken)
        assertEquals(42L, requireNotNull(start.observationFrameId))
        assertTrue(controller.dispatch(requireNotNull(start.action.sessionCommandOrNull())) is SessionResult.Accepted)
        val newToken = requireNotNull(controller.currentToken())
        assertNotEquals(observed, newToken)
        val active = SessionUiMapper.map(controller.snapshot(), initialCaps)
        assertNull(active.poseStatus)
        assertFalse(controller.accepts(observed))
        // START changing token does not authorize rebinding the prior calibration.
        // The real analyzer owner must validate/reacquire a reference for the new segment.
    }

    @Test fun staleReadinessActionRemainsBoundToOriginalEvidence() {
        val controller = SessionController("real-session") { "segment" }
        val observed = requireNotNull(controller.currentToken())
        val action = SessionUiMapper.map(controller.snapshot(), capabilities(observed)).action(SessionAction.MARK_READY)
        assertTrue(action.enabled)
        assertTrue(controller.dispatch(SessionCommand.PAUSE) is SessionResult.Accepted)
        val result = controller.dispatch(requireNotNull(action.action.sessionCommandOrNull()), action.observationToken)
        assertTrue(result is SessionResult.Rejected)
        assertEquals(SessionState.PAUSED, result.snapshot.state)
    }
}
