package vn.edu.se405.edgeaisquat

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import vn.edu.se405.edgeaisquat.camera.CameraAdapter
import vn.edu.se405.edgeaisquat.camera.OrientedFrame
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.session.SessionCommand
import vn.edu.se405.edgeaisquat.domain.session.SessionController
import vn.edu.se405.edgeaisquat.domain.session.SessionState
import vn.edu.se405.edgeaisquat.domain.session.SessionPipeline
import vn.edu.se405.edgeaisquat.domain.session.BaselineMotionAnalyzer
import vn.edu.se405.edgeaisquat.domain.session.StandingReferenceProvider
import vn.edu.se405.edgeaisquat.domain.session.PipelineOutput
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.StandingCalibration
import vn.edu.se405.edgeaisquat.domain.feature.StandingReference
import vn.edu.se405.edgeaisquat.pose.PoseEngine
import vn.edu.se405.edgeaisquat.pose.PoseUiDelivery
import vn.edu.se405.edgeaisquat.pose.UiDiscard
import vn.edu.se405.edgeaisquat.telemetry.AndroidTraceRun
import vn.edu.se405.edgeaisquat.telemetry.DisabledTraceSink
import vn.edu.se405.edgeaisquat.telemetry.TraceReason
import vn.edu.se405.edgeaisquat.telemetry.TraceStage
import vn.edu.se405.edgeaisquat.pose.mapPosePoint
import vn.edu.se405.edgeaisquat.pose.orientedToBufferPoint
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay

private val SquatColors = lightColorScheme(
    primary = Color(0xFF087F70),
    onPrimary = Color.White,
    background = Color(0xFFF5F8F7),
    surface = Color.White,
    onSurface = Color(0xFF172B28),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        setContent {
            MaterialTheme(colorScheme = SquatColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { CameraScreen(this) }
            }
        }
    }
}

@Composable
private fun CameraScreen(activity: ComponentActivity) {
    val context = LocalContext.current
    val traceRun = remember(activity) {
        if (BuildConfig.DEBUG && BuildConfig.COLLECT_POSE_TRACE) AndroidTraceRun(context) else null
    }
    DisposableEffect(traceRun) { onDispose { traceRun?.close() } }
    var traceActive by remember(traceRun) { mutableStateOf(traceRun != null) }
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasPermission()) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var frameSummary by remember { mutableStateOf("Đang chờ frame camera…") }
    var poseSummary by remember { mutableStateOf("Đang chờ kết quả pose Full/CPU…") }
    var poseStatus by remember { mutableStateOf<PoseStatus?>(null) }
    var latestPoseReceivedMonoMs by remember { mutableStateOf<Long?>(null) }
    var poseError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Opt-in diagnostic only. At most one sampled image is displayed, never saved.
    var diagnosticVisible by rememberSaveable { mutableStateOf(false) }
    val diagnosticEnabled = remember { AtomicBoolean(diagnosticVisible) }
    val diagnosticGeneration = remember { AtomicLong(0) }
    var analyzerImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var skeletonVisible by rememberSaveable { mutableStateOf(false) }
    val skeletonEnabled = remember { AtomicBoolean(skeletonVisible) }
    val skeletonGeneration = remember { AtomicLong(0) }
    var skeletonSample by remember { mutableStateOf<SkeletonSample?>(null) }
    var overlayEnabled by rememberSaveable { mutableStateOf(true) }
    var showTools by rememberSaveable { mutableStateOf(false) }
    var liveOverlay by remember { mutableStateOf<LiveOverlay?>(null) }
    var workoutStatus by remember { mutableStateOf("Hiệu chỉnh tư thế đứng") }
    var workoutPhase by remember { mutableStateOf("UNKNOWN") }
    var workoutCount by remember { mutableStateOf(0) }
    var workoutReady by remember { mutableStateOf(false) }
    var workoutActive by remember { mutableStateOf(false) }
    var startWorkout by remember { mutableStateOf<(() -> Unit)?>(null) }
    var stopWorkout by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    // Do not leave old landmarks on a moving preview when pose stops arriving.
    LaunchedEffect(liveOverlay) {
        val sample = liveOverlay ?: return@LaunchedEffect
        val remainingMs = (sample.receivedMonoMs + OVERLAY_MAX_AGE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        delay(remainingMs)
        if (liveOverlay === sample) liveOverlay = null
    }

    // Status has its own expiry: it must not depend on whether the overlay is visible.
    LaunchedEffect(latestPoseReceivedMonoMs) {
        val receivedMs = latestPoseReceivedMonoMs ?: return@LaunchedEffect
        val remainingMs = (receivedMs + OVERLAY_MAX_AGE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        delay(remainingMs)
        if (latestPoseReceivedMonoMs == receivedMs) {
            poseStatus = null
            latestPoseReceivedMonoMs = null
        }
    }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasPermission()
                frameSummary = "Đang chờ frame camera…"
            } else if (event == Lifecycle.Event.ON_STOP) {
                frameSummary = "Camera tạm dừng khi ứng dụng ở nền."
                poseSummary = "Pose tạm dừng khi ứng dụng ở nền."
                poseStatus = null
                latestPoseReceivedMonoMs = null
                analyzerImage = null
                skeletonSample = null
                liveOverlay = null
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(previewView, granted) {
        val view = previewView
        if (view == null || !granted) {
            onDispose { }
        } else {
            val lastUpdate = AtomicLong(0)
            val updatePending = AtomicBoolean(false)
            val active = AtomicBoolean(true)
            val lastSkeletonUpdate = AtomicLong(0)
            val session = SessionController(UUID.randomUUID().toString())
            val quality = FeatureQualityConfig(minVisibility = .5f, minPresence = null, minVectorLengthPx = 1.0)
            val side = ObservedSide.LEFT
            val b0Config = BaselineConfig("demo-b0-v1", .35, 160.0, 145.0, 12.0, 20.0, 700)
            // Calibrate only on frames that already look like standing for B0.
            val calibration = StandingCalibration(FeatureExtractor(quality), side, minStandingKneeDeg = b0Config.standingEnterDeg)
            val reference = java.util.concurrent.atomic.AtomicReference<StandingReference?>(null)
            val analyzer = BaselineMotionAnalyzer(
                b0Config, quality, side,
                StandingReferenceProvider { reference.get() },
            )
            // At most one queued analysis task; newer poses are dropped while the worker is busy.
            val workerBusy = AtomicBoolean(false)
            val pipeline = SessionPipeline(session, analyzer, orderedCapacity = 64)
            stopWorkout = {
                pipeline.dispatch(SessionCommand.PAUSE)
                workoutActive = false
                workoutStatus = "Đã dừng phiên · chu kỳ chưa hoàn tất bị gián đoạn"
            }
            val workoutWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
            startWorkout = {
                if (session.snapshot().state == SessionState.READY) {
                    val result = pipeline.dispatch(SessionCommand.START).result
                    if (result is vn.edu.se405.edgeaisquat.domain.session.SessionResult.Accepted) {
                        session.currentToken()?.let { token ->
                            val old = reference.get()
                            if (old != null) reference.set(old.copy(token = token))
                            workoutActive = true
                            workoutStatus = "Đang tập · C1/C2 UNKNOWN"
                        }
                    }
                }
            }
            val sessionObserver = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) pipeline.dispatch(SessionCommand.PAUSE)
                if (event == Lifecycle.Event.ON_START && session.snapshot().state == SessionState.PAUSED) {
                    pipeline.dispatch(SessionCommand.RESUME)
                    workoutActive = false
                    workoutReady = false
                    calibration.reset()
                    workoutStatus = "Tạm dừng · hiệu chỉnh lại trước khi tiếp tục"
                }
            }
            activity.lifecycle.addObserver(sessionObserver)
            var receivedCount = 0L // Written only by CameraX's single analyzer executor.
            lateinit var adapter: CameraAdapter
            val validPoseUpdate: (vn.edu.se405.edgeaisquat.domain.contract.SessionToken, Long) -> Boolean = { token, epoch ->
                active.get() && adapter.isCurrent(epoch) && session.accepts(token)
            }
            val poseDelivery = PoseUiDelivery({ activity.runOnUiThread(it) }, validPoseUpdate)
            val poseErrorDelivery = PoseUiDelivery({ activity.runOnUiThread(it) }, validPoseUpdate)
            val poseEngine = PoseEngine(context.applicationContext, session, onResult = { observation, frame ->
                poseDelivery.submit(observation.metadata.token, frame.lifecycleEpoch, onDiscard = { why ->
                    val reason = when (why) {
                        UiDiscard.CLOSED -> TraceReason.CLOSED
                        UiDiscard.PENDING -> TraceReason.PENDING
                        UiDiscard.STALE -> TraceReason.STALE
                        UiDiscard.ERROR -> TraceReason.ERROR
                    }
                    frame.trace?.record(TraceStage.UI_DROPPED, reason)
                }) {
                    frame.trace?.record(TraceStage.UI_QUEUED)
                    val generation = skeletonGeneration.get()
                    val now = SystemClock.elapsedRealtime()
                    val sample = if (skeletonEnabled.get() && now - lastSkeletonUpdate.get() >= 1000) {
                        lastSkeletonUpdate.set(now)
                        SkeletonSample(
                            Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888).asImageBitmap(),
                            frame.width, frame.height, observation.landmarks, observation.metadata.frameId,
                        )
                    } else null
                    val update: () -> Unit = {
                        if (!workoutReady && session.snapshot().state in setOf(SessionState.PREPARING, SessionState.RECOVERING)) {
                            val recovering = session.snapshot().state == SessionState.RECOVERING
                            val calibrated = calibration.observe(observation)
                            if (calibrated != null) {
                                reference.set(calibrated)
                                if (recovering) pipeline.dispatch(SessionCommand.RECOVERY_READY, observation.metadata.token)
                                else pipeline.dispatch(SessionCommand.MARK_READY, observation.metadata.token)
                                workoutReady = true
                                workoutStatus = "Đứng yên đã hiệu chỉnh · sẵn sàng bắt đầu"
                            } else {
                                workoutStatus = if (observation.status == PoseStatus.SUCCESS) "Đang hiệu chỉnh tư thế đứng…" else "UNKNOWN · chưa thấy pose"
                            }
                        }
                        if (workoutActive && workerBusy.compareAndSet(false, true)) {
                            val admitted = observation
                            workoutWorker.execute { try {
                                pipeline.observe(admitted)
                                val phaseSnapshot = analyzer.currentPhase().name
                                var batch = pipeline.peekOrderedBatch()
                                while (batch != null) {
                                    val currentBatch = batch
                                    val outputs = currentBatch.outputs
                                    val handled = java.util.concurrent.CountDownLatch(1)
                                    activity.runOnUiThread {
                                        outputs.forEach { output -> when (output) {
                                            is PipelineOutput.Effect -> when (output.effect) {
                                                is vn.edu.se405.edgeaisquat.domain.session.SessionEffect.RepetitionCompleted -> workoutCount = session.snapshot().completedRepetitions
                                                is vn.edu.se405.edgeaisquat.domain.session.SessionEffect.RepetitionInterrupted -> {
                                                    workoutStatus = "UNKNOWN · squat bị gián đoạn · hiệu chỉnh lại"
                                                    workoutActive = false
                                                    workoutReady = false
                                                    calibration.reset()
                                                    pipeline.dispatch(SessionCommand.BEGIN_RECOVERY)
                                                }
                                                is vn.edu.se405.edgeaisquat.domain.session.SessionEffect.SegmentClosed -> Unit
                                            }
                                            is PipelineOutput.Assessment -> Unit
                                        } }
                                        pipeline.ackOrdered(currentBatch.sequence)
                                        handled.countDown()
                                    }
                                    handled.await()
                                    batch = pipeline.peekOrderedBatch()
                                }
                                activity.runOnUiThread {
                                    workoutPhase = phaseSnapshot
                                    if (observation.status == PoseStatus.NO_POSE) {
                                        workoutStatus = "UNKNOWN · chưa thấy pose · hiệu chỉnh lại"
                                        workoutActive = false
                                        workoutReady = false
                                        calibration.reset()
                                        if (session.snapshot().state == SessionState.LOST) pipeline.dispatch(SessionCommand.BEGIN_RECOVERY)
                                    }
                                    else if (pipeline.orderedFault() != null) { workoutStatus = "UNKNOWN · thiếu event"; workoutActive = false }
                                }
                            } finally { workerBusy.set(false) } }
                        }
                        val knee = observation.landmarks.getOrNull(25)
                        val isFresh = SystemClock.elapsedRealtime() - frame.receivedMonoMs < OVERLAY_MAX_AGE_MS
                        poseError = null
                        poseStatus = observation.status.takeIf { isFresh }
                        latestPoseReceivedMonoMs = frame.receivedMonoMs.takeIf { isFresh }
                        poseSummary = if (observation.status == PoseStatus.NO_POSE) {
                            "Pose Full/CPU: chưa thấy người trong ảnh."
                        } else {
                            "Pose Full/CPU: ${observation.landmarks.size} khớp; frame ${observation.metadata.frameId}; " +
                                "gối trái x=${knee?.x}, y=${knee?.y}"
                        }
                        liveOverlay = if (overlayEnabled && observation.status == PoseStatus.SUCCESS && isFresh) {
                            mapToPreview(observation, frame, view)
                        } else null
                        if (sample != null && skeletonEnabled.get() && skeletonGeneration.get() == generation) {
                            skeletonSample = sample
                        }
                        frame.trace?.record(TraceStage.UI_APPLIED)
                    }
                    update
                }
            }, onError = { message, token, epoch ->
                poseErrorDelivery.submit(token, epoch) {
                    val update: () -> Unit = {
                            poseSummary = message
                            poseStatus = null
                            latestPoseReceivedMonoMs = null
                            poseError = if (message.startsWith("Không khởi tạo")) {
                                "Không thể khởi động nhận diện. Hãy đóng ứng dụng và thử lại."
                            } else {
                                "Không thể nhận diện lúc này. Hãy thử lại."
                            }
                            skeletonSample = null
                            liveOverlay = null
                    }
                    update
                }
            })
            adapter = CameraAdapter(context, activity, view, captureToken = { session.currentToken() }, onFrame = { frame ->
                receivedCount++
                poseEngine.submit(frame)
                val now = SystemClock.elapsedRealtime()
                val previous = lastUpdate.get()
                if (now - previous >= 1000 && updatePending.compareAndSet(false, true)) {
                    lastUpdate.set(now)
                    val summary = "Frame #$receivedCount: ${frame.width} × ${frame.height}; đã xoay ${frame.rotationDegrees}°"
                    val epoch = frame.lifecycleEpoch
                    val generation = diagnosticGeneration.get()
                    try {
                        // Bitmap receives the already oriented, app-owned ARGB pixels.
                        // Never hold ImageProxy or queue samples for asynchronous work.
                        val sample = if (diagnosticEnabled.get()) {
                            Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                        } else null
                        activity.runOnUiThread {
                            try {
                                if (active.get() && adapter.isCurrent(epoch)) {
                                    frameSummary = summary
                                    if (sample != null && diagnosticEnabled.get() && diagnosticGeneration.get() == generation) {
                                        analyzerImage = sample
                                    }
                                }
                            } finally {
                                updatePending.set(false)
                            }
                        }
                    } catch (error: Exception) {
                        updatePending.set(false)
                        throw error
                    }
                }
            }, onError = { error = it }, traceSink = { traceRun?.currentSink() ?: DisabledTraceSink })
            error = null
            adapter.start()
            onDispose {
                active.set(false)
                poseDelivery.close()
                poseErrorDelivery.close()
                analyzerImage = null
                skeletonSample = null
                liveOverlay = null
                activity.lifecycle.removeObserver(sessionObserver)
                session.dispatch(SessionCommand.FINISH)
                adapter.close()
                poseEngine.close()
                workoutWorker.shutdown()
                startWorkout = null
                stopWorkout = null
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        val previewHeight = (maxHeight * .55f).coerceIn(240.dp, 520.dp)
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edge AI Squat", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("Đặt điện thoại nhìn nghiêng, thấy rõ toàn thân.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!granted) {
                Text("Cho phép camera để bắt đầu xem tư thế của bạn.")
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.fillMaxWidth()) { Text("Cho phép camera") }
                TextButton(onClick = {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
                }) { Text("Mở cài đặt ứng dụng") }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (diagnosticVisible) Text("Preview")
                        Box(modifier = Modifier.fillMaxWidth().height(if (diagnosticVisible) 200.dp else previewHeight).clip(RoundedCornerShape(20.dp)).background(Color.Black).clipToBounds()) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = {
                                    PreviewView(it).apply {
                                        // TextureView participates in Compose clipping and z-order.
                                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                        scaleType = PreviewView.ScaleType.FIT_CENTER
                                    }.also { view -> previewView = view }
                                },
                            )
                            val currentOverlay = liveOverlay
                            if (overlayEnabled && currentOverlay != null) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    if (size.width.toInt() == currentOverlay.viewWidth && size.height.toInt() == currentOverlay.viewHeight) {
                                        drawPose(currentOverlay.points)
                                    }
                                }
                            }
                        }
                    }
                    if (diagnosticVisible) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Analyzer đã xoay")
                            val sample = analyzerImage
                            if (sample != null) {
                                Image(
                                    bitmap = sample,
                                    contentDescription = "Ảnh analyzer đã xoay",
                                    modifier = Modifier.fillMaxWidth().height(200.dp).clipToBounds(),
                                    contentScale = ContentScale.Fit,
                                )
                            } else Text("Đang chờ ảnh analyzer…")
                        }
                    }
                }
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            when (poseStatus) {
                                PoseStatus.SUCCESS -> "Đã nhận diện người"
                                PoseStatus.NO_POSE -> "Chưa thấy người trong khung"
                                else -> "Đang chờ nhận diện"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("Khung xương chỉ để quan sát, có thể trễ khi di chuyển.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                poseError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = {
                    overlayEnabled = !overlayEnabled
                    if (!overlayEnabled) liveOverlay = null
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (overlayEnabled) "Ẩn khung xương" else "Hiện khung xương")
                }
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(workoutStatus, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Pha: $workoutPhase · Số lần hoàn tất: $workoutCount", style = MaterialTheme.typography.bodyMedium)
                        Text("B0 thử nghiệm · C1/C2 UNKNOWN (chưa có mục tiêu đã xác nhận)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (workoutReady && !workoutActive) Button(onClick = { startWorkout?.invoke() }, modifier = Modifier.fillMaxWidth()) { Text("Bắt đầu tập") }
                if (workoutActive) OutlinedButton(onClick = { stopWorkout?.invoke() }, modifier = Modifier.fillMaxWidth()) { Text("Dừng phiên") }
                if (BuildConfig.DEBUG && BuildConfig.COLLECT_POSE_TRACE && traceActive) {
                    TextButton(onClick = { traceRun?.close(); traceActive = false }) {
                        Text("Dừng ghi kiểm thử")
                    }
                }
                if (BuildConfig.DEBUG && BuildConfig.SHOW_POSE_DIAGNOSTICS) {
                    TextButton(onClick = {
                        showTools = !showTools
                        if (!showTools) {
                            skeletonGeneration.incrementAndGet()
                            skeletonVisible = false
                            skeletonEnabled.set(false)
                            skeletonSample = null
                            diagnosticGeneration.incrementAndGet()
                            diagnosticVisible = false
                            diagnosticEnabled.set(false)
                            analyzerImage = null
                        }
                    }) { Text(if (showTools) "Ẩn thông tin kiểm thử" else "Thông tin kiểm thử") }
                }
                if (BuildConfig.DEBUG && BuildConfig.SHOW_POSE_DIAGNOSTICS && showTools) {
                    Text(frameSummary, style = MaterialTheme.typography.bodySmall)
                    Text(poseSummary, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        skeletonGeneration.incrementAndGet()
                        skeletonVisible = !skeletonVisible
                        skeletonEnabled.set(skeletonVisible)
                        if (!skeletonVisible) skeletonSample = null
                    }) { Text(if (skeletonVisible) "Ẩn ảnh khớp" else "Xem ảnh khớp theo frame") }
                    TextButton(onClick = {
                        diagnosticGeneration.incrementAndGet()
                        diagnosticVisible = !diagnosticVisible
                        diagnosticEnabled.set(diagnosticVisible)
                        if (!diagnosticVisible) analyzerImage = null
                    }) { Text(if (diagnosticVisible) "Ẩn ảnh analyzer" else "So sánh ảnh analyzer") }
                    if (diagnosticVisible) Text("Ảnh analyzer cập nhật khoảng mỗi giây, chỉ xem trong bộ nhớ; không lưu ảnh.", style = MaterialTheme.typography.bodySmall)
                    if (skeletonVisible) {
                        Text("Ảnh và khung xương từ cùng frame, cập nhật khoảng mỗi giây; không lưu ảnh.")
                        val sample = skeletonSample
                        if (sample == null) Text("Đang chờ kết quả pose…")
                        else {
                            Text("Khung xương ước lượng · frame ${sample.frameId}")
                            SkeletonPreview(sample)
                        }
                    }
                }
            }
        }
    }
}

private data class SkeletonSample(
    val image: ImageBitmap,
    val width: Int,
    val height: Int,
    val landmarks: List<PoseLandmark>,
    val frameId: Long,
)

private const val OVERLAY_MAX_AGE_MS = 500L

private data class LiveOverlay(
    val points: Map<Int, Offset>,
    val viewWidth: Int,
    val viewHeight: Int,
    val receivedMonoMs: Long,
)

private val POSE_CONNECTIONS = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
    11 to 23, 12 to 24, 23 to 24, 23 to 25, 25 to 27,
    27 to 29, 29 to 31, 27 to 31, 24 to 26, 26 to 28,
    28 to 30, 30 to 32, 28 to 32,
)

/** CameraX sensor transforms map the raw analysis buffer to the current PreviewView. */
private fun mapToPreview(observation: PoseObservation, frame: OrientedFrame, view: PreviewView): LiveOverlay? {
    val sensorToView = view.sensorToViewTransform ?: return null
    if (view.width <= 0 || view.height <= 0) return null
    val bufferToView = Matrix()
    if (!frame.sensorToBuffer.invert(bufferToView)) return null
    bufferToView.postConcat(sensorToView)
    val points = observation.landmarks.mapNotNull { landmark ->
        val bufferPoint = orientedToBufferPoint(
            landmark.x, landmark.y, frame.width, frame.height, frame.rotationDegrees,
        ) ?: return@mapNotNull null
        val point = floatArrayOf(bufferPoint.first, bufferPoint.second)
        bufferToView.mapPoints(point)
        if (!point[0].isFinite() || !point[1].isFinite() ||
            point[0] !in 0f..view.width.toFloat() || point[1] !in 0f..view.height.toFloat()) {
            null
        } else landmark.index to Offset(point[0], point[1])
    }.toMap()
    return LiveOverlay(points, view.width, view.height, frame.receivedMonoMs)
}

private fun DrawScope.drawPose(points: Map<Int, Offset>) {
    for ((start, end) in POSE_CONNECTIONS) {
        val a = points[start]
        val b = points[end]
        if (a != null && b != null) drawLine(Color.Green, a, b, strokeWidth = 4.dp.toPx())
    }
    points.values.forEach { drawCircle(Color.Yellow, radius = 4.dp.toPx(), center = it) }
}

@Composable
private fun SkeletonPreview(sample: SkeletonSample) {
    Box(modifier = Modifier.fillMaxWidth().height(420.dp).clipToBounds()) {
        Image(sample.image, contentDescription = "Ảnh pose từ camera", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val points = sample.landmarks.mapNotNull { landmark ->
                val point = mapPosePoint(landmark.x, landmark.y, sample.width, sample.height, size.width, size.height)
                point?.let { landmark.index to Offset(it.first, it.second) }
            }.toMap()
            drawPose(points)
        }
    }
}
