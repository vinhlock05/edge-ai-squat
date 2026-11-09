package vn.edu.se405.edgeaisquat.telemetry

import java.io.BufferedWriter
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** These are run configuration fields, never image pixels or landmarks. */
data class TraceRunMetadata(
    val appVersion: String,
    val androidApi: Int,
    val modelVariant: String,
    val delegate: String,
    val model: VerifiedModel,
    /** A checkout value supplied by the build; it does not verify the installed APK. */
    val buildRevisionUnverified: String? = null,
) {
    init {
        require(appVersion.isNotBlank() && androidApi > 0 && modelVariant.isNotBlank() && delegate.isNotBlank())
    }
}

/**
 * A new run always gets an exclusive directory. Open off the UI/camera thread.
 * Events have numeric IDs, enum values and timestamps only; no image payload.
 * Missing summary.csv means the run did not finish successfully, e.g. process death.
 */
class CsvTraceWriter private constructor(
    val runDirectory: Path,
    private val events: BufferedWriter,
) : TraceWriter {
    companion object {
        fun open(parent: Path, runId: String, metadata: TraceRunMetadata): CsvTraceWriter {
            require(runId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            Files.createDirectories(parent)
            val run = Files.createDirectory(parent.resolve(runId)) // Never overwrite a previous run.
            fun create(path: Path) = Files.newBufferedWriter(path, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)
            create(run.resolve("metadata.csv")).use { out ->
                out.appendLine("schema,app_version,android_api,model_variant_requested,delegate_requested,asset_sha256_actual,asset_sha256_expected,asset_matches_expected,build_revision_unverified")
                out.appendLine(listOf("trace-v1", metadata.appVersion, metadata.androidApi, metadata.modelVariant,
                    metadata.delegate, metadata.model.actualSha256, metadata.model.expectedSha256,
                    metadata.model.matchesExpected, metadata.buildRevisionUnverified).joinToString(",") { csv(it) })
            }
            val eventWriter = create(run.resolve("events.csv"))
            try {
                eventWriter.appendLine("instance_id,frame_id,lifecycle_epoch,stage,app_elapsed_realtime_ns,source_timestamp_ns,source_timebase,width_px,height_px,rotation_degrees,reason")
            } catch (error: Exception) {
                eventWriter.close()
                throw error
            }
            return CsvTraceWriter(run, eventWriter)
        }

        private fun csv(value: Any?): String {
            if (value == null) return ""
            return "\"" + value.toString().replace("\"", "\"\"") + "\""
        }
    }

    override fun write(event: TraceEvent) {
        events.appendLine(listOf(event.instanceId, event.frameId, event.lifecycleEpoch, event.stage,
            event.appElapsedRealtimeNs, event.sourceTimestampNs, event.sourceTimebase, event.widthPx,
            event.heightPx, event.rotationDegrees, event.reason).joinToString(",") { csv(it) })
    }

    override fun finish(snapshot: RecorderSnapshot) {
        // Do not write a completed marker if flushing the actual events failed.
        events.flush()
        events.close()
        val partial = runDirectory.resolve("summary.tmp")
        Files.newBufferedWriter(partial, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW).use { out ->
            out.appendLine("offered,written,dropped_full,failed_writes,pending,writer_failed")
            out.appendLine(listOf(snapshot.offered, snapshot.written, snapshot.droppedFull,
                snapshot.failedWrites, snapshot.pending, snapshot.writerFailed).joinToString(",") { csv(it) })
        }
        try {
            Files.move(partial, runDirectory.resolve("summary.csv"), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(partial, runDirectory.resolve("summary.csv"))
        }
    }
}