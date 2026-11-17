package vn.edu.se405.edgeaisquat.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.session.SessionState

/**
 * Stateless presentation only. The host owns camera, session and revalidation of each
 * action's observation token; the camera slot remains composed across session states
 * and moves between layouts while the same composition survives a resize.
 * A null repetition count means no trusted counter is available yet.
 */
@Composable
fun SessionScreen(
    state: SessionUiState,
    onAction: (SessionUiAction) -> Unit,
    cameraContent: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentState = rememberUpdatedState(state)
    val currentCamera = rememberUpdatedState(cameraContent)
    // Move the same composition instead of disposing/recreating a host-owned camera
    // view when the available layout changes. Activity recreation remains host-owned.
    val cameraPane = remember {
        movableContentOf<Modifier> { cameraModifier ->
            CameraPane(currentState.value, currentCamera.value, cameraModifier)
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize().safeDrawingPadding()) {
        if (maxWidth > maxHeight) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                cameraPane(Modifier.weight(1.1f).fillMaxHeight())
                Column(
                    modifier = Modifier.weight(0.9f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SessionHeading(state)
                    SessionControls(state, onAction)
                }
            }
        } else {
            val cameraHeight = (maxHeight * 0.52f).coerceIn(180.dp, 430.dp)
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SessionHeading(state)
                cameraPane(Modifier.fillMaxWidth().height(cameraHeight))
                SessionControls(state, onAction)
            }
        }
    }
}

@Composable
private fun CameraPane(state: SessionUiState, cameraContent: @Composable BoxScope.() -> Unit, modifier: Modifier) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF172825)),
        contentAlignment = Alignment.Center,
    ) {
        cameraContent()
        if (!state.cameraPermissionGranted && state.sessionState !in setOf(
                SessionState.PAUSED, SessionState.RESTING, SessionState.FINISHED,
            )) {
            Text("Cấp quyền camera để bắt đầu", color = Color.White,
                modifier = Modifier.padding(20.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun SessionHeading(state: SessionUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Squat", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(sessionTitle(state.sessionState), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun SessionControls(state: SessionUiState, onAction: (SessionUiAction) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(cameraStatus(state), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                guidance(state.sessionState)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.completedRepetitions?.let {
                    Text("Đã hoàn thành: $it lần", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        state.actions.filter { it.action != SessionAction.TOGGLE_OVERLAY && it.action != SessionAction.FINISH }
            .forEach { item ->
                val content: @Composable () -> Unit = { Text(actionLabel(item.action, state.overlayEnabled)) }
                if (item.action in primaryActions) {
                    Button(onClick = { onAction(item) }, enabled = item.enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), content = { content() })
                } else {
                    OutlinedButton(onClick = { onAction(item) }, enabled = item.enabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), content = { content() })
                }
            }
        state.actions.firstOrNull { it.action == SessionAction.TOGGLE_OVERLAY }?.let { item ->
            OutlinedButton(onClick = { onAction(item) }, enabled = item.enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(actionLabel(item.action, state.overlayEnabled))
            }
        }
        state.actions.firstOrNull { it.action == SessionAction.FINISH }?.let { item ->
            TextButton(onClick = { onAction(item) }, enabled = item.enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(actionLabel(item.action, state.overlayEnabled)) }
        }
    }
}

private val primaryActions = setOf(
    SessionAction.REQUEST_CAMERA, SessionAction.MARK_READY, SessionAction.START,
    SessionAction.RESUME, SessionAction.BEGIN_RECOVERY, SessionAction.RECOVERY_READY,
)

private fun sessionTitle(state: SessionState): String = when (state) {
    SessionState.PREPARING -> "Chuẩn bị"
    SessionState.READY -> "Sẵn sàng"
    SessionState.ACTIVE -> "Đang tập"
    SessionState.RESTING -> "Đang nghỉ"
    SessionState.PAUSED -> "Đã tạm dừng"
    SessionState.LOST -> "Cần kiểm tra lại"
    SessionState.RECOVERING -> "Kiểm tra vị trí"
    SessionState.FINISHED -> "Đã kết thúc"
}

private fun cameraStatus(state: SessionUiState): String = when {
    state.sessionState == SessionState.FINISHED -> "Buổi tập đã kết thúc"
    state.sessionState == SessionState.PAUSED -> "Đã tạm dừng nhận diện"
    state.sessionState == SessionState.RESTING -> "Đang nghỉ"
    !state.cameraPermissionGranted -> "Chưa có quyền camera"
    !state.cameraReady -> "Đang chờ camera"
    state.poseStatus == PoseStatus.SUCCESS -> "Đã thấy người trong khung"
    state.poseStatus == PoseStatus.NO_POSE -> "Chưa thấy người trong khung"
    state.poseStatus == PoseStatus.ERROR -> "Chưa thể nhận diện lúc này"
    else -> "Đang chờ nhận diện"
}

private fun guidance(state: SessionState): String? = when (state) {
    SessionState.PREPARING, SessionState.READY, SessionState.RECOVERING ->
        "Đặt máy nhìn nghiêng và đứng để thấy toàn thân trong khung."
    SessionState.LOST -> "Kiểm tra vị trí và đảm bảo cơ thể nằm trong khung hình."
    SessionState.RESTING, SessionState.PAUSED -> "Khi sẵn sàng, bạn có thể tiếp tục."
    SessionState.ACTIVE, SessionState.FINISHED -> null
}

private fun actionLabel(action: SessionAction, overlayEnabled: Boolean): String = when (action) {
    SessionAction.REQUEST_CAMERA -> "Cấp quyền camera"
    SessionAction.OPEN_CAMERA_SETTINGS -> "Mở cài đặt ứng dụng"
    SessionAction.MARK_READY -> "Đã đặt máy xong"
    SessionAction.START -> "Bắt đầu tập"
    SessionAction.REST -> "Nghỉ"
    SessionAction.PAUSE -> "Tạm dừng"
    SessionAction.RESUME -> "Tiếp tục"
    SessionAction.BEGIN_RECOVERY -> "Kiểm tra lại"
    SessionAction.RECOVERY_READY -> "Sẵn sàng tiếp tục"
    SessionAction.FINISH -> "Kết thúc"
    SessionAction.TOGGLE_OVERLAY -> if (overlayEnabled) "Ẩn khung xương" else "Hiện khung xương"
}
