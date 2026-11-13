package vn.edu.se405.edgeaisquat.domain.replay

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class B01ReplayInputTest {
    @get:Rule val temp = TemporaryFolder()
    private val hash = "a".repeat(64)

    private fun fixture(rows: List<JsonObject>, split: String = "pilot"): java.nio.file.Path {
        val dir = temp.newFolder().toPath()
        val manifest = JsonObject().apply {
            addProperty("schema", "b01-pilot-pose-v1"); addProperty("status", "COMPLETE")
            addProperty("split", split); addProperty("decoded_to_eof_without_reported_error", true)
            addProperty("frames_written", rows.size); addProperty("clip_id", "fixture")
            addProperty("video_sha256_expected", hash); addProperty("video_sha256_before", hash)
            addProperty("video_sha256_after", hash); addProperty("model_sha256", hash)
            addProperty("rotation_degrees_clockwise", 0); addProperty("pose_detected", 0)
            addProperty("no_pose", rows.size); addProperty("errors", 0)
        }
        Files.newBufferedWriter(dir.resolve("manifest.json")).use { it.write(manifest.toString()) }
        Files.newBufferedWriter(dir.resolve("frames.jsonl")).use { it.write(rows.joinToString("\n") { row -> row.toString() } + "\n") }
        return dir
    }

    private fun row(id: Int, pts: Int, millis: Int) = JsonObject().apply {
        addProperty("frame_id", id); addProperty("source_pts", pts)
        addProperty("source_time_base_num", 1); addProperty("source_time_base_den", 1000)
        addProperty("source_relative_ms", millis); addProperty("task_timestamp_ms", millis)
        addProperty("width_px", 10); addProperty("height_px", 20)
        addProperty("status", "NO_POSE"); add("landmarks", JsonArray())
    }

    @Test fun acceptsCompletePilotAndReportsSha() {
        val dir = fixture(listOf(row(0, 10, 0), row(1, 20, 10)))
        val input = B01ReplayInput.read(dir, mapOf("fixture" to hash))
        assertEquals(2, input.frames.size)
        assertEquals(B01ReplayInput.sha256(dir.resolve("frames.jsonl")), input.framesHash)
    }

    @Test fun rejectsTestAndUnknownClip() {
        val dir = fixture(listOf(row(0, 0, 0)), "test")
        assertThrows(Exception::class.java) { B01ReplayInput.read(dir, mapOf("fixture" to hash)) }
        val pilot = fixture(listOf(row(0, 0, 0)))
        assertThrows(Exception::class.java) { B01ReplayInput.read(pilot, emptyMap()) }
    }

    @Test fun rejectsMissingFramesAndInconsistentClocks() {
        val missing = fixture(listOf(row(0, 0, 0), row(2, 10, 10)))
        assertThrows(Exception::class.java) { B01ReplayInput.read(missing, mapOf("fixture" to hash)) }
        val changed = row(1, 10, 10).apply { addProperty("task_timestamp_ms", 9) }
        val clocks = fixture(listOf(row(0, 0, 0), changed))
        assertThrows(Exception::class.java) { B01ReplayInput.read(clocks, mapOf("fixture" to hash)) }
        val pts = fixture(listOf(row(0, 0, 0), row(1, 10, 11)))
        assertThrows(Exception::class.java) { B01ReplayInput.read(pts, mapOf("fixture" to hash)) }
    }

    @Test fun rejectsNoPoseWithLandmarksAndGeometryChange() {
        val bad = row(0, 0, 0).apply { add("landmarks", JsonArray().apply { add(JsonObject()) }) }
        assertThrows(Exception::class.java) { B01ReplayInput.read(fixture(listOf(bad)), mapOf("fixture" to hash)) }
        val change = row(1, 10, 10).apply { addProperty("width_px", 11) }
        assertThrows(Exception::class.java) { B01ReplayInput.read(fixture(listOf(row(0, 0, 0), change)), mapOf("fixture" to hash)) }
    }

    @Test fun rejectsRotationThatWouldWrapToZeroAsInt() {
        val dir = fixture(listOf(row(0, 0, 0)))
        val path = dir.resolve("manifest.json")
        val manifest = B01ReplayInput.parseObject(Files.newBufferedReader(path).use { it.readText() })
        manifest.addProperty("rotation_degrees_clockwise", 4294967296L)
        Files.newBufferedWriter(path).use { it.write(manifest.toString()) }
        assertThrows(Exception::class.java) { B01ReplayInput.read(dir, mapOf("fixture" to hash)) }
    }
}
