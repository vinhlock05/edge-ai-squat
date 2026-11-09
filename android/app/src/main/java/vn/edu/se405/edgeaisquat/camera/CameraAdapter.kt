package vn.edu.se405.edgeaisquat.camera

import android.content.Context
import android.graphics.Matrix
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken
import vn.edu.se405.edgeaisquat.telemetry.DisabledTraceSink
import vn.edu.se405.edgeaisquat.telemetry.FrameTrace
import vn.edu.se405.edgeaisquat.telemetry.TraceReason
import vn.edu.se405.edgeaisquat.telemetry.TraceSink
import vn.edu.se405.edgeaisquat.telemetry.TraceStage

/**
 * CameraX callbacks and frame consumer run on one executor. The consumer is synchronous:
 * it receives a copied, app-owned array, never an ImageProxy. It must not enqueue frames.
 * A04 must introduce explicit admission/ownership before using an asynchronous pose engine.
 */
class CameraAdapter(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val view: PreviewView,
    private val captureToken: () -> SessionToken?,
    private val onFrame: (OrientedFrame) -> Unit,
    private val onError: (String) -> Unit,
    private val traceSink: () -> TraceSink = { DisabledTraceSink },
) : AutoCloseable {
    companion object { private val instanceSequence = AtomicLong(0) }
    private val traceInstanceId = instanceSequence.getAndIncrement()
    private val traceFrameSequence = AtomicLong(0)
    private val closed = AtomicBoolean(false)
    private val errorPending = AtomicBoolean(false)
    private val lifecycleEpoch = AtomicLong(0)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var lastDisplayRotation: Int? = null
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) lifecycleEpoch.incrementAndGet()
    }

    fun isCurrent(epoch: Long): Boolean =
        !closed.get() && lifecycleEpoch.get() == epoch &&
            owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (view.display?.displayId == displayId) updateRotation()
        }
    }

    private fun updateRotation() {
        val rotation = view.display?.rotation ?: return
        if (lastDisplayRotation != null && lastDisplayRotation != rotation) {
            // Reject work captured for the previous display orientation.
            lifecycleEpoch.incrementAndGet()
        }
        lastDisplayRotation = rotation
        preview?.targetRotation = rotation
        analysis?.targetRotation = rotation
    }

    fun start() {
        check(Looper.myLooper() == Looper.getMainLooper())
        owner.lifecycle.addObserver(lifecycleObserver)
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        val future = try {
            ProcessCameraProvider.getInstance(context)
        } catch (error: Exception) {
            reportOpenError("Không mở được camera sau: ${error.message ?: error.javaClass.simpleName}")
            return
        }
        future.addListener({
            if (closed.get()) return@addListener
            try {
                val cameraProvider = future.get()
                val rotation = view.display?.rotation ?: Surface.ROTATION_0
                val cameraPreview = Preview.Builder().setTargetRotation(rotation).build()
                val cameraAnalysis = ImageAnalysis.Builder()
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                cameraPreview.setSurfaceProvider(view.surfaceProvider)
                cameraAnalysis.setAnalyzer(executor) { image ->
                    val receivedNs = SystemClock.elapsedRealtimeNanos()
                    val receivedMs = receivedNs / 1_000_000L
                    val epoch = lifecycleEpoch.get()
                    var trace: FrameTrace? = null
                    val frame = try {
                        val sink = traceSink()
                        val rotation = image.imageInfo.rotationDegrees
                        val sourceNs = image.imageInfo.timestamp
                        if (sink !== DisabledTraceSink && sourceNs >= 0 && rotation in setOf(0, 90, 180, 270)) {
                            val width = if (rotation == 90 || rotation == 270) image.height else image.width
                            val height = if (rotation == 90 || rotation == 270) image.width else image.height
                            trace = FrameTrace(sink, traceInstanceId, traceFrameSequence.getAndIncrement(), epoch, sourceNs, width, height, rotation)
                            trace.record(TraceStage.CAMERA_INGRESS, appNs = receivedNs)
                        }
                        // Capture identity before copying or submitting this frame.
                        val token = captureToken()
                        if (isCurrent(epoch)) {
                            val plane = image.planes.single()
                            val rotationDegrees = image.imageInfo.rotationDegrees
                            val (dimensions, pixels) = copyRotatedRgba(
                                plane.buffer, image.width, image.height,
                                plane.rowStride, plane.pixelStride, rotationDegrees,
                            )
                            OrientedFrame(
                                dimensions.first, dimensions.second, rotationDegrees,
                                image.imageInfo.timestamp, receivedMs, epoch, token,
                                Matrix(image.imageInfo.sensorToBufferTransformMatrix), pixels, trace,
                            )
                        } else {
                            trace?.record(TraceStage.CAMERA_DROPPED, TraceReason.STALE)
                            null
                        }
                    } catch (error: Exception) {
                        trace?.record(TraceStage.CAMERA_DROPPED, TraceReason.ERROR)
                        reportError("Không xử lý được frame camera: ${error.message ?: error.javaClass.simpleName}", epoch)
                        null
                    } finally {
                        image.close()
                    }
                    // ImageProxy is closed before delivery. Never retain a native frame.
                    if (frame != null && isCurrent(frame.lifecycleEpoch)) {
                        try { onFrame(frame) } catch (error: Exception) {
                            reportError("Không nhận được frame camera: ${error.message ?: error.javaClass.simpleName}", frame.lifecycleEpoch)
                        }
                    } else if (frame != null) {
                        frame.trace?.record(TraceStage.CAMERA_DROPPED, TraceReason.STALE)
                    }
                }
                provider = cameraProvider
                preview = cameraPreview
                analysis = cameraAnalysis
                cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, cameraAnalysis)
                view.post { if (!closed.get()) updateRotation() }
            } catch (error: Exception) {
                reportOpenError("Không mở được camera sau: ${error.message ?: error.javaClass.simpleName}")
            }
        }, mainExecutor)
    }

    // Opening can fail before ON_START or while stopped. Preserve that failure in the
    // UI state as long as this adapter still owns the view; it will remain visible on
    // resume. Frame errors use reportError and still require a current lifecycle epoch.
    private fun reportOpenError(message: String) {
        mainExecutor.execute {
            if (!closed.get()) onError(message)
        }
    }

    private fun reportError(message: String, epoch: Long) {
        if (!errorPending.compareAndSet(false, true)) return
        mainExecutor.execute {
            try {
                if (isCurrent(epoch)) onError(message)
            } finally {
                errorPending.set(false)
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        owner.lifecycle.removeObserver(lifecycleObserver)
        displayManager.unregisterDisplayListener(displayListener)
        analysis?.clearAnalyzer()
        val useCases = listOfNotNull(preview, analysis)
        if (useCases.isNotEmpty()) provider?.unbind(*useCases.toTypedArray())
        executor.shutdown()
    }
}
