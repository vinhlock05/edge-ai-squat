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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.ui.live.Banner
import vn.edu.se405.edgeaisquat.ui.live.Glass
import androidx.compose.foundation.shape.RoundedCornerShape
import vn.edu.se405.edgeaisquat.ui.live.HudButton
import vn.edu.se405.edgeaisquat.ui.live.HudButtonKind
import vn.edu.se405.edgeaisquat.ui.live.HudText
import vn.edu.se405.edgeaisquat.ui.live.InfoPill
import vn.edu.se405.edgeaisquat.ui.live.LastRepCard
import vn.edu.se405.edgeaisquat.ui.live.RepCounter
import vn.edu.se405.edgeaisquat.ui.live.WorkoutLayout
import vn.edu.se405.edgeaisquat.ui.live.Segmented
import vn.edu.se405.edgeaisquat.ui.live.SquatPalette
import vn.edu.se405.edgeaisquat.ui.live.SquatTheme
import vn.edu.se405.edgeaisquat.ui.live.StatusPill
import vn.edu.se405.edgeaisquat.ui.live.Tone
import vn.edu.se405.edgeaisquat.ui.session.legName
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContent {
            SquatTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = SquatPalette.Ink) { CameraScreen(this) }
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

    val live = liveSnapshot
    val sessionHasReps = live != null && live.completedRepetitions + live.interruptedRepetitions > 0
    // Switching method or model starts a new session: only before any repetition (no session lost by a tap).
    val settingsLocked = live?.state == SessionState.ACTIVE || sessionHasReps
    var showSettings by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize().background(SquatPalette.Ink)) {
        if (!granted) {
            PermissionPrompt(
                onRequest = { launcher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = {
                    activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
                },
            )
        } else {
            val currentOverlay = liveOverlay
            val badge = HudText.status(live)
            WorkoutLayout(
                camera = {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = {
                            PreviewView(it).apply {
                                // TextureView participates in Compose clipping and z-order.
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                // Whole body stays visible: never crop the image the user is judged on.
                                scaleType = PreviewView.ScaleType.FIT_CENTER
                            }.also { view -> previewView = view }
                        },
                    )
                    if (overlayEnabled && currentOverlay != null) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (size.width.toInt() == currentOverlay.viewWidth && size.height.toInt() == currentOverlay.viewHeight) {
                                drawSquatChain(currentOverlay.points, live?.side?.side)
                            }
                        }
                    }
                },
                header = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.weight(1f)) { StatusPill(badge) }
                        InfoPill(hudConfig(method, poseModel, live), onClick = { showSettings = true }, accent = SquatPalette.Text)
                    }
                    // Framing check needs the overlay's landmarks; it is hidden when the overlay is off.
                    if (overlayEnabled) StatusPill(HudText.framing(currentOverlay?.visible.orEmpty(), live?.side?.side))
                    val showTraceStop = BuildConfig.DEBUG && BuildConfig.COLLECT_POSE_TRACE && traceActive
                    if (badge.hint != null || showTraceStop) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(badge.hint.orEmpty(), color = SquatPalette.Muted, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2, modifier = Modifier.weight(1f))
                            if (showTraceStop) {
                                InfoPill("■ Dừng ghi kiểm thử", onClick = { traceRun?.close(); traceActive = false }, accent = SquatPalette.Coral)
                            }
                        }
                    }
                },
                footer = {
                    templateSideBlockText(activeTemplate, live?.side?.side)?.let { Banner(it, Tone.WARN) }
                    listOfNotNull(error, poseError).forEach { Banner(it, Tone.ALERT) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RepCounter(live?.completedRepetitions ?: 0, live?.phase, live?.interruptedRepetitions ?: 0)
                        LastRepCard(live?.lastRep, activeTemplate != null, Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            live?.canStart == true -> HudButton("Bắt đầu tập", HudButtonKind.PRIMARY, { startWorkout?.invoke() }, 1.4f)
                            live?.state == SessionState.ACTIVE -> HudButton("Dừng tập", HudButtonKind.DANGER, { stopWorkout?.invoke() }, 1.4f)
                        }
                        if (sessionHasReps) HudButton("Kết thúc & lưu", HudButtonKind.SECONDARY, { finishWorkout?.invoke() })
                        HudButton("Lịch sử", HudButtonKind.SECONDARY, { showHistory = true }, 0.8f)
                    }
                },
            )
        }
    }

    if (showSettings) {
        HudSheet(onDismiss = { showSettings = false }) {
            Text("Cài đặt phiên", style = MaterialTheme.typography.titleLarge)
            Text("Phương pháp phân tích", style = MaterialTheme.typography.labelLarge, color = SquatPalette.Muted)
            Segmented(AnalysisMethod.entries, method, { "$it" }, enabled = !settingsLocked) { method = it }
            if (poseModels.size > 1) {
                Text("Mô hình pose", style = MaterialTheme.typography.labelLarge, color = SquatPalette.Muted)
                Segmented(poseModels, poseModel, { it.label }, enabled = !settingsLocked) { poseModel = it }
            }
            if (settingsLocked) {
                Text("Phiên đang có lượt tập: kết thúc phiên để đổi phương pháp hoặc mô hình.",
                    style = MaterialTheme.typography.bodySmall, color = SquatPalette.Amber)
            }
            Text("Khung xương trên camera", style = MaterialTheme.typography.labelLarge, color = SquatPalette.Muted)
            Segmented(listOf(true, false), overlayEnabled, { if (it) "Hiện" else "Ẩn" }, enabled = true) {
                overlayEnabled = it
                if (!it) liveOverlay = null
            }
            Text("Khung xương chỉ để quan sát, có thể trễ khi di chuyển.", style = MaterialTheme.typography.bodySmall,
                color = SquatPalette.Muted)
            Text(sideText(live?.side), style = MaterialTheme.typography.bodyMedium)
            // A new session chooses the leg again; allowed only before any repetition.
            TextButton(onClick = { sessionNonce++; showSettings = false }, enabled = !settingsLocked) {
                Text("Hiệu chỉnh lại (chọn lại chân)")
            }
            if (BuildConfig.DEBUG && BuildConfig.COLLECT_POSE_TRACE && traceActive) {
                TextButton(onClick = { traceRun?.close(); traceActive = false }) { Text("Dừng ghi kiểm thử") }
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
                }) { Text(if (diagnosticVisible) "Ẩn ảnh analyzer" else "Xem ảnh analyzer đã xoay") }
                if (diagnosticVisible) {
                    Text("Ảnh analyzer cập nhật khoảng mỗi giây, chỉ xem trong bộ nhớ; không lưu ảnh.", style = MaterialTheme.typography.bodySmall)
                    val sample = analyzerImage
                    if (sample != null) {
                        Image(bitmap = sample, contentDescription = "Ảnh analyzer đã xoay",
                            modifier = Modifier.fillMaxWidth().height(220.dp).clipToBounds(), contentScale = ContentScale.Fit)
                    } else Text("Đang chờ ảnh analyzer…")
                }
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

    if (showHistory) {
        HudSheet(onDismiss = { showHistory = false }) {
            historyError?.let { Banner(it, Tone.ALERT) }
            HistorySection(
                records = historyRecords,
                activeTemplate = activeTemplate,
                templateLocked = settingsLocked,
                onUseAsTemplate = { record ->
                    val built = TemplateStore.fromSession(record)
                    if (built == null) historyError = "Phiên cần ít nhất 3 lần hoàn tất có số đo." else changeTemplate(built)
                },
                onClearTemplate = { changeTemplate(null) },
            )
        }
    }
}

/** Method · model · observed leg; tapping it opens the session settings. */
private fun hudConfig(method: AnalysisMethod, model: PoseModel, live: LiveSnapshot?): String {
    val leg = live?.side?.side?.let { " · chân ${legName(it)}" } ?: ""
    return "$method · ${model.label}$leg  ⚙"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HudSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SquatPalette.Panel,
        contentColor = SquatPalette.Text,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
private fun PermissionPrompt(onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Edge AI Squat", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(8.dp))
        Text("Đếm lượt và so độ sâu, nhịp squat với mẫu của chính bạn. Mọi xử lý chạy trên điện thoại, không gửi ảnh đi đâu.",
            style = MaterialTheme.typography.bodyLarge, color = SquatPalette.Muted)
        Spacer(Modifier.height(24.dp))
        Row { HudButton("Cho phép camera", HudButtonKind.PRIMARY, onRequest) }
        TextButton(onClick = onOpenSettings) { Text("Mở cài đặt ứng dụng") }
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
    /** Indices inside the preview and above the analysis visibility gate (framing check). */
    val visible: Set<Int>,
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
    val gate = DemoConfigs.quality.minVisibility ?: 0f
    val visible = observation.landmarks
        .filter { it.index in points && (it.visibility ?: 1f) >= gate }
        .map { it.index }.toSet()
    return LiveOverlay(points, visible, view.width, view.height, frame.receivedMonoMs)
}

private fun DrawScope.drawPose(points: Map<Int, Offset>) {
    for ((start, end) in POSE_CONNECTIONS) {
        val a = points[start]
        val b = points[end]
        if (a != null && b != null) drawLine(SquatPalette.Mint.copy(alpha = 0.9f), a, b, strokeWidth = 4.dp.toPx())
    }
    points.values.forEach {
        drawCircle(SquatPalette.Ink, radius = 6.dp.toPx(), center = it)
        drawCircle(Color.White, radius = 4.dp.toPx(), center = it)
    }
}

/**
 * Live overlay: the whole MediaPipe skeleton, thin and white, so the user sees both sides
 * are tracked. Once calibration has chosen the leg, that side's shoulder-hip-knee-ankle
 * chain (the joints the analysis reads) is drawn on top in mint and the knee is ringed.
 */
private fun DrawScope.drawSquatChain(points: Map<Int, Offset>, side: ObservedSide?) {
    for ((start, end) in POSE_CONNECTIONS) {
        val a = points[start]
        val b = points[end]
        if (a != null && b != null) drawLine(Color.White.copy(alpha = 0.6f), a, b, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
    }
    points.values.forEach {
        drawCircle(SquatPalette.Ink, radius = 5.dp.toPx(), center = it)
        drawCircle(Color.White, radius = 3.dp.toPx(), center = it)
    }
    val s = side ?: return
    val chain = listOf(s.shoulder, s.hip, s.knee, s.ankle).map { points[it] }
    chain.zipWithNext().forEach { (a, b) ->
        if (a != null && b != null) drawLine(SquatPalette.Mint, a, b, strokeWidth = 7.dp.toPx(), cap = StrokeCap.Round)
    }
    chain.filterNotNull().forEach {
        drawCircle(SquatPalette.Ink, radius = 9.dp.toPx(), center = it)
        drawCircle(Color.White, radius = 6.dp.toPx(), center = it)
    }
    points[s.knee]?.let { drawCircle(SquatPalette.Mint, radius = 16.dp.toPx(), center = it, style = Stroke(width = 3.dp.toPx())) }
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
