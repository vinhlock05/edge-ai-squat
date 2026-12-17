package vn.edu.se405.edgeaisquat.telemetry

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.util.UUID
import java.util.concurrent.Executors
import vn.edu.se405.edgeaisquat.BuildConfig
import vn.edu.se405.edgeaisquat.pose.PoseDelegate
import vn.edu.se405.edgeaisquat.pose.PoseModel

/** Enabled only by a deliberate debug build property; normal builds never construct this. */
class AndroidTraceRun(
    context: Context,
    private val model: PoseModel = PoseModel.FULL,
    private val delegate: PoseDelegate = PoseDelegate.DEFAULT,
) : AutoCloseable {
    private val app = context.applicationContext
    private val gate = Any()
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var active: TraceSink = DisabledTraceSink
    private var closed = false

    init {
        executor.execute {
            try {
                // Hashes a separate asset read. This alone does not prove the exact bytes
                // consumed by a concurrently created MediaPipe instance.
                val verified = VerifiedModel.read(app.assets.open(model.assetName), model.sha256)
                val metadata = TraceRunMetadata(BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, model.label, delegate.label, verified)
                val id = UUID.randomUUID().toString()
                val writer = CsvTraceWriter.open(app.filesDir.toPath().resolve("pose-traces"), id, metadata)
                val recorder = AsyncTraceRecorder(writer, 1024)
                val mustStop = synchronized(gate) {
                    if (closed) true else { active = recorder; false }
                }
                if (mustStop) recorder.stop(5000)
            } catch (error: Exception) {
                Log.w("SquatTrace", "Trace unavailable: ${error.javaClass.simpleName}")
            }
        }
    }

    fun currentSink(): TraceSink = active

    override fun close() {
        val previous = synchronized(gate) {
            if (closed) return
            closed = true
            val old = active
            active = DisabledTraceSink
            old
        }
        executor.execute { (previous as? AsyncTraceRecorder)?.stop(5000) }
        executor.shutdown()
    }
}

/** Carries a sink snapshot so a frame never migrates into a later measurement run. */
class FrameTrace(
    private val sink: TraceSink,
    private val instanceId: Long,
    private val frameId: Long,
    private val epoch: Long,
    private val sourceNs: Long,
    private val width: Int,
    private val height: Int,
    private val rotation: Int,
) {
    fun record(stage: TraceStage, reason: TraceReason = TraceReason.NONE, appNs: Long = SystemClock.elapsedRealtimeNanos()) {
        try {
            sink.offer(TraceEvent(instanceId, frameId, epoch, stage, appNs, sourceNs,
                SourceTimebase.CAMERAX_IMAGE_INFO_NS, width, height, rotation, reason))
        } catch (_: RuntimeException) {
            // Diagnostics must not change camera or pose behavior.
        }
    }
}