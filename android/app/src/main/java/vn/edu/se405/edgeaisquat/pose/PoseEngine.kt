package vn.edu.se405.edgeaisquat.pose

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import vn.edu.se405.edgeaisquat.camera.OrientedFrame
import vn.edu.se405.edgeaisquat.domain.contract.FrameMetadata
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseObservation
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.domain.session.SessionController
import vn.edu.se405.edgeaisquat.telemetry.TraceReason
import vn.edu.se405.edgeaisquat.telemetry.TraceStage

/**
 * One blocking VIDEO request on a worker; there is no queue of camera frames.
 * A request retains its original session token and lifecycle epoch. Closing or
 * changing segment invalidates delivery, but cannot cancel native inference.
 * Native resources are closed on the worker only after detectForVideo returns.
 */
class PoseEngine(
    private val context: Context,
    private val session: SessionController,
    private val onResult: (PoseObservation, OrientedFrame) -> Unit,
    private val onError: (String, SessionToken, Long) -> Unit,
    /** Which bundle to run; Full and Lite share everything else (VIDEO, 1 pose). */
    private val model: PoseModel = PoseModel.FULL,
    /** Where inference runs; CPU unless the GPU comparison is being measured. */
    private val delegate: PoseDelegate = PoseDelegate.DEFAULT,
) : AutoCloseable {
    companion object {
        // Multiple Activity instances may overlap during rotation; do not allow
        // a newer instance to run while an older native request is still in flight.
        private val globalInFlight = AtomicBoolean(false)
        // An old Activity may still be closing its native task while a new one is
        // starting. Serialize native operations across instances on worker threads.
        private val nativeLock = Any()
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)
    private val frameIds = AtomicLong(0)

    // Fields below are used only on the worker. Keep the direct model buffer
    // alive for the lifetime of the native task.
    private var landmarker: PoseLandmarker? = null
    private var modelBuffer: ByteBuffer? = null
    private var generation: Long? = null
    private var lastTimestampMs = -1L
    private var initializationFailed = false

    fun submit(frame: OrientedFrame) {
        val token = frame.sessionToken ?: run {
            frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.STALE)
            return
        }
        if (!session.accepts(token)) {
            frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.STALE)
            return
        }
        synchronized(lock) {
            if (closed.get()) {
                frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.CLOSED)
                return
            }
            if (!busy.compareAndSet(false, true)) {
                frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.BUSY)
                return
            }
            if (!globalInFlight.compareAndSet(false, true)) {
                busy.set(false)
                frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.GLOBAL_BUSY)
                return
            }
            frame.trace?.record(TraceStage.POSE_ADMITTED)
            worker.execute { synchronized(nativeLock) {
                try {
                    if (closed.get() || !session.accepts(token)) {
                        frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.STALE)
                        return@execute
                    }
                    if (generation != token.engineGeneration) {
                        landmarker?.close()
                        landmarker = null
                        modelBuffer = null
                        generation = token.engineGeneration
                        lastTimestampMs = -1L
                        initializationFailed = false
                    }
                    if (initializationFailed) {
                        frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.ERROR)
                        return@execute
                    }
                    val engine = landmarker ?: try {
                        // Each task gets its own buffer. Reusing setModelAssetPath while
                        // another task is live can truncate the shared MediaPipe cache.
                        val bytes = context.assets.open(model.assetName).use { it.readBytes() }
                        val buffer = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); rewind() }
                        modelBuffer = buffer
                        val base = BaseOptions.builder()
                            .setModelAssetBuffer(buffer)
                            .setDelegate(delegate.mediaPipe)
                            .build()
                        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                            .setBaseOptions(base)
                            .setRunningMode(RunningMode.VIDEO)
                            .setNumPoses(1)
                            .build()
                        PoseLandmarker.createFromOptions(context, options).also { landmarker = it }
                    } catch (error: Exception) {
                        modelBuffer = null
                        initializationFailed = true
                        frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.ERROR)
                        if (!closed.get() && session.accepts(token)) {
                            onError("Không khởi tạo được pose ${model.label}/${delegate.label}: ${error.message ?: error.javaClass.simpleName}", token, frame.lifecycleEpoch)
                        }
                        return@execute
                    }
                    if (closed.get() || !session.accepts(token)) {
                        frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.STALE)
                        return@execute
                    }
                    val sourceMs = frame.sourceTimestampNs / 1_000_000L
                    val timestamp = maxOf(sourceMs, lastTimestampMs + 1)
                    lastTimestampMs = timestamp
                    val metadata = FrameMetadata(
                        token = token,
                        frameId = frameIds.getAndIncrement(),
                        sourceTimestampMs = sourceMs,
                        sourceTimebaseId = "camerax-image-info-ns",
                        taskTimestampMs = timestamp,
                        inputReceivedMonoMs = frame.receivedMonoMs,
                        widthPx = frame.width,
                        heightPx = frame.height,
                        rotationDegrees = frame.rotationDegrees,
                    )
                    val bitmap = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
                    try {
                        val image = BitmapImageBuilder(bitmap).build()
                        try {
                            frame.trace?.record(TraceStage.POSE_START)
                            val result = try {
                                engine.detectForVideo(image, timestamp).also { frame.trace?.record(TraceStage.POSE_END) }
                            } catch (error: Exception) {
                                frame.trace?.record(TraceStage.POSE_END, TraceReason.ERROR)
                                throw error
                            }
                            val landmarks = result.landmarks().firstOrNull().orEmpty().mapIndexed { index, landmark ->
                                PoseLandmark(index, landmark.x(), landmark.y(), landmark.z(), landmark.visibility().orElse(null), landmark.presence().orElse(null))
                            }
                            val observation = PoseObservation(
                                metadata, SystemClock.elapsedRealtime(), landmarks,
                                if (landmarks.isEmpty()) PoseStatus.NO_POSE else PoseStatus.SUCCESS,
                            )
                            if (!closed.get() && session.accepts(token)) {
                                frame.trace?.record(TraceStage.POSE_CALLBACK)
                                onResult(observation, frame)
                            } else frame.trace?.record(TraceStage.POSE_DROPPED, TraceReason.STALE)
                        } finally {
                            image.close()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                } catch (error: Exception) {
                    if (!closed.get() && session.accepts(token)) {
                        onError("Lỗi pose ${model.label}/${delegate.label}: ${error.message ?: error.javaClass.simpleName}", token, frame.lifecycleEpoch)
                    }
                } finally {
                    busy.set(false)
                    globalInFlight.set(false)
                }
            } }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (!closed.compareAndSet(false, true)) return
            // This runs after any outstanding inference; no bitmap/MPImage is freed early.
            worker.execute { synchronized(nativeLock) { landmarker?.close(); landmarker = null; modelBuffer = null } }
            worker.shutdown()
        }
    }
}
