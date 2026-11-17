package vn.edu.se405.edgeaisquat.ui.session

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import java.util.Locale
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.session.SessionState

private val SessionMockColors = lightColorScheme(
    primary = Color(0xFF087F70),
    onPrimary = Color.White,
    background = Color(0xFFF5F8F7),
    surface = Color.White,
    onSurface = Color(0xFF172B28),
)

/** Debug-only design fixture. It does not own camera, inference, analytics or persistence. */
class SessionMockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        val requested = intent.getStringExtra("scenario")?.uppercase(Locale.ROOT)
        val initial = SessionState.entries.firstOrNull { it.name == requested } ?: SessionState.PREPARING
        setContent { MaterialTheme(colorScheme = SessionMockColors) { MockSession(initial) } }
    }
}

@Composable
private fun MockSession(initial: SessionState) {
    var current by rememberSaveable { mutableStateOf(initial) }
    var overlay by rememberSaveable { mutableStateOf(true) }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Text(
                "MÔ PHỎNG GIAO DIỆN · Không phải dữ liệu thật",
                modifier = Modifier.fillMaxWidth().background(Color(0xFFFFE5A5)).statusBarsPadding().padding(12.dp),
                color = Color(0xFF392B00), style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            SessionScreen(
                state = mockState(current, overlay),
                onAction = { item ->
                    when (item.action) {
                        SessionAction.MARK_READY, SessionAction.RECOVERY_READY -> current = SessionState.READY
                        SessionAction.START -> current = SessionState.ACTIVE
                        SessionAction.REST -> current = SessionState.RESTING
                        SessionAction.PAUSE -> current = SessionState.PAUSED
                        SessionAction.RESUME, SessionAction.BEGIN_RECOVERY -> current = SessionState.RECOVERING
                        SessionAction.FINISH -> current = SessionState.FINISHED
                        SessionAction.TOGGLE_OVERLAY -> overlay = !overlay
                        SessionAction.REQUEST_CAMERA, SessionAction.OPEN_CAMERA_SETTINGS -> Unit
                    }
                },
                modifier = Modifier.weight(1f),
                cameraContent = {
                    Box(Modifier.fillMaxSize().background(Color(0xFF244440)), contentAlignment = Alignment.Center) {
                        Text("Vùng camera mô phỏng", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    }
                },
            )
        }
    }
}

private fun mockState(state: SessionState, overlay: Boolean): SessionUiState {
    val commands = when (state) {
        SessionState.PREPARING -> listOf(SessionAction.MARK_READY, SessionAction.PAUSE)
        SessionState.READY -> listOf(SessionAction.START, SessionAction.PAUSE)
        SessionState.ACTIVE -> listOf(SessionAction.REST, SessionAction.PAUSE)
        SessionState.RESTING, SessionState.PAUSED -> listOf(SessionAction.RESUME)
        SessionState.LOST -> listOf(SessionAction.BEGIN_RECOVERY)
        SessionState.RECOVERING -> listOf(SessionAction.RECOVERY_READY, SessionAction.PAUSE)
        SessionState.FINISHED -> emptyList()
    }
    val actions = commands + (if (state == SessionState.FINISHED) emptyList() else listOf(SessionAction.FINISH)) +
        (if (state in setOf(SessionState.PREPARING, SessionState.READY, SessionState.ACTIVE, SessionState.RECOVERING))
            listOf(SessionAction.TOGGLE_OVERLAY) else emptyList())
    return SessionUiState(
        sessionState = state, cameraPermissionGranted = true, cameraReady = true,
        poseStatus = if (state == SessionState.LOST) PoseStatus.NO_POSE else PoseStatus.SUCCESS,
        overlayEnabled = overlay, completedRepetitions = null,
        actions = actions.map { SessionUiAction(it, enabled = true) },
    )
}

@Preview(showBackground = true, widthDp = 360, heightDp = 740)
@Composable
private fun MockSessionPreview() {
    MaterialTheme(colorScheme = SessionMockColors) { MockSession(SessionState.PREPARING) }
}
