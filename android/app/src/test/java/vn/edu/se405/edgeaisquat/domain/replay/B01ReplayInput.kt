package vn.edu.se405.edgeaisquat.domain.replay

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus

/** Pilot diagnostics only; strict validation before passing a single frame to B02/B03. */
internal object B01ReplayInput {
    data class Frame(val id: Long, val pts: Long, val numerator: Long, val denominator: Long,
        val sourceMs: Long, val taskMs: Long, val width: Int, val height: Int,
        val status: PoseStatus, val landmarks: List<PoseLandmark>)
    data class Input(val frames: List<Frame>, val rotation: Int, val clipId: String,
        val videoHash: String, val modelHash: String, val framesHash: String, val manifestHash: String)

    fun read(directory: Path, allowedClipHashes: Map<String, String>, split: String = "pilot"): Input {
        val manifestPath = directory.resolve("manifest.json")
        val manifestBefore = sha256(manifestPath)
        val manifest = parseObject(Files.newBufferedReader(manifestPath).use { it.readText() })
        require(manifest.text("schema") == "b01-pilot-pose-v1" && manifest.text("status") == "COMPLETE")
        require(manifest.text("split") == split) { "Input is not from the $split split" }
        require(manifest.bool("decoded_to_eof_without_reported_error"))
        val expectedCount = manifest.integer("frames_written")
        require(expectedCount in 1..10000) { "Unexpected frame count" }
        val video = manifest.hash("video_sha256_expected")
        require(manifest.hash("video_sha256_before") == video && manifest.hash("video_sha256_after") == video)
        require(allowedClipHashes[manifest.text("clip_id")] == video) { "Clip/hash not in the $split selection" }
        val model = manifest.hash("model_sha256")
        val rotationLong = manifest.integer("rotation_degrees_clockwise")
        require(rotationLong in setOf(0L, 90L, 180L, 270L))
        val rotation = rotationLong.toInt()
        val path = directory.resolve("frames.jsonl")
        val before = sha256(path)
        var firstPts: Long? = null
        var lastPts: Long? = null
        var lastMs: Long? = null
        var timebase: Pair<Long, Long>? = null
        var geometry: Pair<Int, Int>? = null
        val frames = mutableListOf<Frame>()
        Files.newBufferedReader(path).useLines { lines -> lines.forEach { line ->
            require(frames.size < expectedCount && line.length <= 100_000)
            val obj = parseObject(line)
            val id = obj.integer("frame_id")
            require(id == frames.size.toLong()) { "Missing, duplicate or reordered frame" }
            val pts = obj.integer("source_pts")
            val num = obj.integer("source_time_base_num")
            val den = obj.integer("source_time_base_den")
            require(num > 0 && den > 0)
            val tb = num to den
            require(timebase == null || timebase == tb) { "Timebase changed" }
            timebase = tb
            require(lastPts == null || pts > lastPts!!) { "PTS did not increase" }
            if (firstPts == null) firstPts = pts
            val derivedMs = (BigInteger.valueOf(pts) - BigInteger.valueOf(firstPts!!))
                .multiply(BigInteger.valueOf(num)).multiply(BigInteger.valueOf(1000))
                .divide(BigInteger.valueOf(den)).longValueExact()
            val ms = obj.integer("source_relative_ms")
            val taskMs = obj.integer("task_timestamp_ms")
            require(ms == derivedMs && taskMs == derivedMs && (lastMs == null || ms > lastMs!!))
            val widthLong = obj.integer("width_px")
            val heightLong = obj.integer("height_px")
            require(widthLong in 1..Int.MAX_VALUE.toLong() && heightLong in 1..Int.MAX_VALUE.toLong())
            val width = widthLong.toInt()
            val height = heightLong.toInt()
            val shape = width to height
            require(geometry == null || geometry == shape) { "Image geometry changed" }
            geometry = shape
            val status = PoseStatus.valueOf(obj.text("status"))
            require(status != PoseStatus.ERROR) { "Complete replay contains ERROR" }
            val points = obj.get("landmarks").asJsonArray.map { value ->
                val p = value.asJsonObject
                val index = p.integer("index")
                require(index in 0..32)
                PoseLandmark(index.toInt(), p.real("x").toFloat(), p.real("y").toFloat(),
                    p.real("z").toFloat(), p.optionalReal("visibility")?.toFloat(), p.optionalReal("presence")?.toFloat())
            }
            require(if (status == PoseStatus.SUCCESS) points.size == 33 && points.map { it.index }.toSet() == (0..32).toSet() else points.isEmpty())
            frames += Frame(id, pts, num, den, ms, taskMs, width, height, status, points)
            lastPts = pts
            lastMs = ms
        } }
        require(frames.size.toLong() == expectedCount)
        require(manifest.integer("pose_detected") == frames.count { it.status == PoseStatus.SUCCESS }.toLong())
        require(manifest.integer("no_pose") == frames.count { it.status == PoseStatus.NO_POSE }.toLong())
        require(manifest.integer("errors") == 0L)
        require(sha256(path) == before) { "Replay file changed while reading" }
        require(sha256(manifestPath) == manifestBefore) { "Manifest changed while reading" }
        return Input(frames, rotation, manifest.text("clip_id"), video, model, before, manifestBefore)
    }

    fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { stream ->
            val buffer = ByteArray(8192)
            while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    fun parseObject(value: String): JsonObject = JsonParser.parseString(value).asJsonObject
    fun JsonObject.text(key: String): String {
        val v = get(key) ?: error("Missing $key")
        require(v.isJsonPrimitive && v.asJsonPrimitive.isString)
        return v.asString
    }
    fun JsonObject.integer(key: String): Long {
        val v = get(key) ?: error("Missing $key")
        require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber && v.asString.matches(Regex("-?(0|[1-9][0-9]*)")))
        return v.asString.toLong()
    }
    fun JsonObject.real(key: String): Double {
        val v = get(key) ?: error("Missing $key")
        require(v.isJsonPrimitive && v.asJsonPrimitive.isNumber)
        return v.asDouble.also { require(it.isFinite()) }
    }
    fun JsonObject.optionalReal(key: String): Double? = if (get(key)?.isJsonNull == true) null else real(key)
    fun JsonObject.bool(key: String): Boolean {
        val v = get(key) ?: error("Missing $key")
        require(v.isJsonPrimitive && v.asJsonPrimitive.isBoolean)
        return v.asBoolean
    }
    fun JsonObject.hash(key: String): String = text(key).also { require(it.matches(Regex("[0-9a-f]{64}"))) }
}
