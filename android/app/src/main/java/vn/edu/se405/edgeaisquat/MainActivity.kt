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
import androidx.compose.runtime.rememberCoroutineScope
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
import vn.edu.se405.edgeaisquat.domain.session.SessionController
import vn.edu.se405.edgeaisquat.domain.session.SessionState
import vn.edu.se405.edgeaisquat.domain.session.AnalysisMethod
import vn.edu.se405.edgeaisquat.domain.session.DemoConfigs
import vn.edu.se405.edgeaisquat.domain.session.LiveSnapshot
import vn.edu.se405.edgeaisquat.feedback.FeedbackController
import vn.edu.se405.edgeaisquat.feedback.FeedbackPlayer
import vn.edu.se405.edgeaisquat.history.SessionHistoryRecorder
import vn.edu.se405.edgeaisquat.history.room.HistoryRepository
import vn.edu.se405.edgeaisquat.history.SessionRecord
import vn.edu.se405.edgeaisquat.history.TemplateStore
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.ui.history.HistorySection
import vn.edu.se405.edgeaisquat.ui.session.lastRepText
import vn.edu.se405.edgeaisquat.ui.session.liveStatusText
import vn.edu.se405.edgeaisquat.ui.session.phaseText
import vn.edu.se405.edgeaisquat.ui.session.sideText
import vn.edu.se405.edgeaisquat.ui.session.templateSideBlockText
import vn.edu.se405.edgeaisquat.pose.PoseEngine
import vn.edu.se405.edgeaisquat.pose.PoseModel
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
import kotlinx.coroutines.launch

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
    // Full by default; Lite is offered only when its asset is packaged (A06 Full vs Lite).
    val poseModels = remember { PoseModel.available(context.assets) }
    var poseModel by rememberSaveable { mutableStateOf(PoseModel.FULL) }
    // One trace run per model, so a measurement never mixes Full and Lite frames.
    val traceRun = remember(activity, poseModel) {
        if (BuildConfig.DEBUG && BuildConfig.COLLECT_POSE_TRACE) AndroidTraceRun(context, poseModel) else null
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
    var liveSnapshot by remember { mutableStateOf<LiveSnapshot?>(null) }
    var startWorkout by remember { mutableStateOf<(() -> Unit)?>(null) }
    var stopWorkout by remember { mutableStateOf<(() -> Unit)?>(null) }
    var finishWorkout by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Changing the method or finishing starts a new session (new coordinator and segment).
    var method by rememberSaveable { mutableStateOf(AnalysisMethod.B0) }
    var sessionNonce by remember { mutableStateOf(0) }
    // C04: history and C1/C2 templates live in Room (seven tables, see history.room).
    val repository = remember { HistoryRepository.open(context) }
    var historyRecords by remember { mutableStateOf(emptyList<vn.edu.se405.edgeaisquat.history.SessionRecord>()) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    // C1/C2 personal template (derived numbers only). Changing it starts a new session, so
    // it can only change while no repetition is open (same guard as switching method).
    var activeTemplate by remember { mutableStateOf<SquatTemplate?>(null) }
    val scope = rememberCoroutineScope()
    // Off the main thread: import the old file history once, then read history and template.
    LaunchedEffect(repository) {
        try {
            val (records, template) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                repository.importLegacyOnce(java.io.File(context.filesDir, "history"),
                    java.io.File(context.filesDir, "c1c2/template.tsv"), java.io.File(context.filesDir, "room-import.done"))
                repository.listSessions() to repository.activeTemplate()
            }
            historyRecords = records
            activeTemplate = template
        } catch (e: RuntimeException) {
            historyError = "Không đọc được lịch sử phiên (${e.javaClass.simpleName})."
        } catch (e: java.io.IOException) {
            historyError = "Không đọc được lịch sử phiên (${e.javaClass.simpleName})."
        }
    }
    fun changeTemplate(next: SquatTemplate?) {
        scope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repository.setActiveTemplate(next) }
                activeTemplate = next
                historyError = null
            } catch (e: RuntimeException) {
                historyError = "Không lưu được mẫu (${e.javaClass.simpleName})."
            }
        }
    }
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

    DisposableEffect(previewView, granted, method, sessionNonce, activeTemplate, poseModel) {
        val view = previewView
        if (view == null || !granted) {
            onDispose { }
        } else {
            val lastUpdate = AtomicLong(0)
            val updatePending = AtomicBoolean(false)
            val active = AtomicBoolean(true)
            val lastSkeletonUpdate = AtomicLong(0)
            // A new session never shows the previous session's counts or buttons.
            liveSnapshot = null
            val sessionId = UUID.randomUUID().toString()
            val session = SessionController(sessionId)
            // Demo configuration (NOT_LOCKED) shared with offline replay: DemoConfigs.
            val methodId = when (method) {
                AnalysisMethod.B0 -> "B0:${DemoConfigs.b0.configId}"
                AnalysisMethod.P1 -> "P1:${DemoConfigs.p1.configId}"
            }
            val template = activeTemplate
            val c1c2Status = template?.let { SessionRecord.personalTemplate(it.templateId) } ?: SessionRecord.NO_TEMPLATE
            val recorder = SessionHistoryRecorder(sessionId, methodId, "${DemoConfigs.STATUS} · pose ${poseModel.label}",
                System.currentTimeMillis(), SystemClock.elapsedRealtime(), c1c2Status, template?.templateId) { SystemClock.elapsedRealtime() }
            val coordinator = DemoConfigs.coordinator(session, method, recorder, template)
            // Corrective cues only when there is a template to compare against.
            val feedback = FeedbackController(assessmentFeedback = template != null)
            val player = FeedbackPlayer(context) { session.accepts(it) }
            // All coordinator, feedback and recorder calls run on this single worker. Poses are
            // dropped while it is busy (at most one pending); commands are always queued.
            val workoutWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
            val workerBusy = AtomicBoolean(false)
            fun publish(snapshot: LiveSnapshot) {
                val commands = feedback.onSnapshot(snapshot, coordinator.currentToken(), SystemClock.elapsedRealtime())
                recorder.onFeedbackRequested(commands, snapshot.lastRep)
                activity.runOnUiThread {
                    if (active.get()) {
                        liveSnapshot = snapshot
                        // No audio while the app is in the background.
                        val foreground = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                        val played = commands.map { it.eventId to (foreground && player.play(it)) }
                        // The recorder is worker-only: report playback results back on the worker.
                        if (played.isNotEmpty()) try {
                            workoutWorker.execute { played.forEach { (id, ok) -> recorder.onPlayback(id, ok) } }
                        } catch (_: java.util.concurrent.RejectedExecutionException) { }
                    }
                }
            }
            fun command(block: () -> LiveSnapshot) {
                try {
                    workoutWorker.execute {
                        // An exception here must not kill the worker thread (and the app).
                        try { publish(block()) } catch (e: RuntimeException) {
                            activity.runOnUiThread { error = "Lỗi điều phối phiên: ${e.javaClass.simpleName}" }
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) { }
            }
            /** Worker only. Saves when something happened; saving again replaces the session's rows. */
            fun saveHistory(final: Boolean) {
                val record = if (final) recorder.finish() else recorder.current()
                if (record == null || !recorder.hasActivity) return
                try {
                    repository.saveSession(record)
                    val listed = repository.listSessions()
                    activity.runOnUiThread { historyRecords = listed; historyError = null }
                } catch (e: RuntimeException) {
                    activity.runOnUiThread { historyError = "Không lưu được lịch sử phiên (${e.javaClass.simpleName})." }
                }
            }
            startWorkout = { command { coordinator.start() } }
            stopWorkout = { command { coordinator.stop() } }
            finishWorkout = {
                command { coordinator.finish().also { saveHistory(final = true) } }
                // A fresh session is created by re-running this effect.
                activity.runOnUiThread { sessionNonce++ }
            }
            val sessionObserver = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) command { coordinator.pause().also { saveHistory(final = false) } }
                if (event == Lifecycle.Event.ON_START) command { coordinator.resume() }
            }
            activity.lifecycle.addObserver(sessionObserver)
            var receivedCount = 0L // Written only by CameraX's single analyzer executor.
            lateinit var adapter: CameraAdapter
            val validPoseUpdate: (vn.edu.se405.edgeaisquat.domain.contract.SessionToken, Long) -> Boolean = { token, epoch ->
                active.get() && adapter.isCurrent(epoch) && session.accepts(token)
            }
            val poseDelivery = PoseUiDelivery({ activity.runOnUiThread(it) }, validPoseUpdate)
            val poseErrorDelivery = PoseUiDelivery({ activity.runOnUiThread(it) }, validPoseUpdate)
            val poseEngine = PoseEngine(context.applicationContext, session, model = poseModel, onResult = { observation, frame ->
                // Analysis goes straight to the worker, not through the UI thread.
                if (active.get() && adapter.isCurrent(frame.lifecycleEpoch) && workerBusy.compareAndSet(false, true)) {
                    try {
                        workoutWorker.execute {
                            try { publish(coordinator.onPose(observation)) } finally { workerBusy.set(false) }
                        }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        workerBusy.set(false)
                    }
                }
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
                        val knee = observation.landmarks.getOrNull(25)
                        val isFresh = SystemClock.elapsedRealtime() - frame.receivedMonoMs < OVERLAY_MAX_AGE_MS
                        poseError = null
                        poseStatus = observation.status.takeIf { isFresh }
                        latestPoseReceivedMonoMs = frame.receivedMonoMs.takeIf { isFresh }
                        poseSummary = if (observation.status == PoseStatus.NO_POSE) {
                            "Pose ${poseModel.label}/CPU: chưa thấy người trong ảnh."
                        } else {
                            "Pose ${poseModel.label}/CPU: ${observation.landmarks.size} khớp; frame ${observation.metadata.frameId}; " +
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
                adapter.close()
                poseEngine.close()
                // FINISH runs after any queued work, on the coordinator's own thread.
                try {
                    workoutWorker.execute { coordinator.finish(); saveHistory(final = true) }
                } catch (_: java.util.concurrent.RejectedExecutionException) { }
                workoutWorker.shutdown()
                player.close()
                finishWorkout = null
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
                        val live = liveSnapshot
                        Text(liveStatusText(live), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Số lần hoàn tất: ${live?.completedRepetitions ?: 0}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text("Pha: ${phaseText(live?.phase)} · Lần bị gián đoạn (không tính): ${live?.interruptedRepetitions ?: 0}", style = MaterialTheme.typography.bodyMedium)
                        Text("${live?.methodId ?: "B0"} · ${lastRepText(live?.lastRep, activeTemplate != null)}", style = MaterialTheme.typography.bodyMedium)
                        Text(sideText(live?.side), style = MaterialTheme.typography.bodySmall)
                        templateSideBlockText(activeTemplate, live?.side?.side)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (liveSnapshot?.canStart == true) Button(onClick = { startWorkout?.invoke() }, modifier = Modifier.fillMaxWidth()) { Text("Bắt đầu tập") }
                if (liveSnapshot?.state == SessionState.ACTIVE) OutlinedButton(onClick = { stopWorkout?.invoke() }, modifier = Modifier.fillMaxWidth()) { Text("Dừng tập") }
                val live = liveSnapshot
                val sessionHasReps = live != null && live.completedRepetitions + live.interruptedRepetitions > 0
                if (sessionHasReps) {
                    OutlinedButton(onClick = { finishWorkout?.invoke() }, modifier = Modifier.fillMaxWidth()) { Text("Kết thúc phiên và lưu") }
                }
                // Switching method ends the session, so it is offered only before any repetition;
                // otherwise the user finishes (and saves) explicitly first. No session is lost by a tap.
                if (live?.state != SessionState.ACTIVE && !sessionHasReps) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalysisMethod.entries.forEach { m ->
                            if (m == method) Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Đang dùng $m") }
                            else OutlinedButton(onClick = { method = m }, modifier = Modifier.weight(1f)) { Text("Đổi sang $m") }
                        }
                    }
                } else if (sessionHasReps && live?.state != SessionState.ACTIVE) {
                    Text("Phương pháp ${method}. Kết thúc phiên để đổi sang phương pháp khác.",
                        style = MaterialTheme.typography.bodySmall)
                }
                // Same guard as switching method: a new session, offered only before any repetition.
                if (poseModels.size > 1 && live?.state != SessionState.ACTIVE && !sessionHasReps) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        poseModels.forEach { m ->
                            if (m == poseModel) Button(onClick = {}, enabled = false, modifier = Modifier.weight(1f)) { Text("Pose ${m.label}") }
                            else OutlinedButton(onClick = { poseModel = m }, modifier = Modifier.weight(1f)) { Text("Đổi pose ${m.label}") }
                        }
                    }
                }
                TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Ẩn lịch sử" else "Xem lịch sử phiên") }
                historyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (showHistory) HistorySection(
                    records = historyRecords,
                    activeTemplate = activeTemplate,
                    templateLocked = live?.state == SessionState.ACTIVE || sessionHasReps,
                    onUseAsTemplate = { record ->
                        val built = TemplateStore.fromSession(record)
                        if (built == null) historyError = "Phiên cần ít nhất 3 lần hoàn tất có số đo." else changeTemplate(built)
                    },
                    onClearTemplate = { changeTemplate(null) },
                )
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
