package vn.edu.se405.edgeaisquat.telemetry

import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Values describe recorded app events, not sensor exposure or display presentation. */
enum class TraceStage { CAMERA_INGRESS, CAMERA_DROPPED, POSE_ADMITTED, POSE_DROPPED, POSE_START, POSE_END, POSE_CALLBACK, UI_QUEUED, UI_APPLIED, UI_DROPPED }
enum class TraceReason { NONE, BUSY, GLOBAL_BUSY, STALE, CLOSED, PENDING, ERROR }
enum class SourceTimebase { CAMERAX_IMAGE_INFO_NS }

/** No frame pixels, landmark coordinates, video, or personal identifiers are recorded. */
data class TraceEvent(
    val instanceId: Long,
    val frameId: Long,
    val lifecycleEpoch: Long,
    val stage: TraceStage,
    val appElapsedRealtimeNs: Long,
    val sourceTimestampNs: Long? = null,
    val sourceTimebase: SourceTimebase? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val rotationDegrees: Int? = null,
    val reason: TraceReason = TraceReason.NONE,
) {
    init {
        require(instanceId >= 0 && frameId >= 0 && lifecycleEpoch >= 0 && appElapsedRealtimeNs >= 0)
        require((sourceTimestampNs == null) == (sourceTimebase == null))
        require(sourceTimestampNs == null || sourceTimestampNs >= 0)
        require((widthPx == null) == (heightPx == null))
        require(widthPx == null || (widthPx > 0 && requireNotNull(heightPx) > 0))
        require(rotationDegrees == null || rotationDegrees in setOf(0, 90, 180, 270))
    }
}

enum class TraceOffer { ACCEPTED, FULL, CLOSED, DISABLED }

data class RecorderSnapshot(
    val offered: Long,
    val written: Long,
    val droppedFull: Long,
    val failedWrites: Long,
    val pending: Int,
    val terminated: Boolean,
    val writerFailed: Boolean,
)

interface TraceSink {
    /** Does not perform filesystem I/O or wait for queue capacity. */
    fun offer(event: TraceEvent): TraceOffer
}

/** App code selects this by default; merely building the app never starts recording. */
object DisabledTraceSink : TraceSink {
    override fun offer(event: TraceEvent): TraceOffer = TraceOffer.DISABLED
}

/** Invoked only on the recorder worker; implementations must not persist image data. */
interface TraceWriter {
    fun write(event: TraceEvent)
    fun finish(snapshot: RecorderSnapshot)
}

/**
 * Bounded, single-writer event stream. Call start/open and stop off the UI thread.
 * Clock values are injected by the caller, never synthesized or cross-subtracted here.
 * If the writer blocks forever, stop returns an incomplete snapshot after its timeout;
 * it does not claim the writer terminated or release a resource it may still use.
 */
class AsyncTraceRecorder(private val writer: TraceWriter, capacity: Int) : TraceSink {
    init { require(capacity > 0) }
    private val queue = ArrayBlockingQueue<TraceEvent>(capacity)
    private val admissionLock = Any()
    @Volatile private var accepting = true
    @Volatile private var terminated = false
    @Volatile private var writerFailed = false
    private val offered = AtomicLong()
    private val written = AtomicLong()
    private val droppedFull = AtomicLong()
    private val failedWrites = AtomicLong()
    private val worker = Thread({ drain() }, "squat-trace-writer").apply { isDaemon = true; start() }

    override fun offer(event: TraceEvent): TraceOffer = synchronized(admissionLock) {
        if (!accepting) TraceOffer.CLOSED
        else {
            offered.incrementAndGet()
            if (queue.offer(event)) TraceOffer.ACCEPTED
        else {
            droppedFull.incrementAndGet()
            TraceOffer.FULL
            }
        }
    }

    fun snapshot(): RecorderSnapshot = RecorderSnapshot(
        offered.get(), written.get(), droppedFull.get(), failedWrites.get(),
        queue.size, terminated, writerFailed,
    )

    /** Idempotent; may be called again after a timeout to observe eventual termination. */
    fun stop(timeoutMs: Long): RecorderSnapshot {
        require(timeoutMs >= 0)
        synchronized(admissionLock) { accepting = false }
        // Thread.join(0) means indefinitely, so zero is an immediate snapshot.
        if (timeoutMs > 0 && Thread.currentThread() !== worker) worker.join(timeoutMs)
        return snapshot()
    }

    private fun drain() {
        try {
            while (accepting || queue.isNotEmpty()) {
                val event = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (writerFailed) {
                    failedWrites.incrementAndGet()
                    continue
                }
                try {
                    writer.write(event)
                    written.incrementAndGet()
                } catch (error: InterruptedException) {
                    failedWrites.incrementAndGet()
                    throw error
                } catch (_: Throwable) {
                    writerFailed = true
                    failedWrites.incrementAndGet()
                }
            }
        } catch (_: InterruptedException) {
            writerFailed = true
            Thread.currentThread().interrupt()
        } catch (_: Throwable) {
            writerFailed = true
        } finally {
            synchronized(admissionLock) { accepting = false }
            failedWrites.addAndGet(queue.size.toLong())
            queue.clear()
            try {
                writer.finish(snapshot())
            } catch (_: Throwable) {
                writerFailed = true
            }
            terminated = true
        }
    }
}

/** SHA-256 from bytes actually read, not an unverified user-supplied model name. */
class VerifiedModel private constructor(val actualSha256: String, val expectedSha256: String?, val matchesExpected: Boolean?) {
    companion object {
        /** Owns and closes the supplied stream; run off the UI thread. */
        fun read(stream: InputStream, expectedSha256: String? = null): VerifiedModel {
            require(expectedSha256 == null || expectedSha256.matches(Regex("[a-fA-F0-9]{64}")))
            val digest = MessageDigest.getInstance("SHA-256")
            stream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val expected = expectedSha256?.lowercase()
            return VerifiedModel(actual, expected, expected?.let { it == actual })
        }
    }
}