package vn.edu.se405.edgeaisquat.domain.replay

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.contract.PoseLandmark
import vn.edu.se405.edgeaisquat.domain.contract.PoseStatus
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.feature.SideReason
import vn.edu.se405.edgeaisquat.domain.session.AnalysisMethod
import vn.edu.se405.edgeaisquat.domain.session.DemoConfigs
import vn.edu.se405.edgeaisquat.domain.session.LiveWorkoutCoordinator

/**
 * B05: replay B0 and P1 (plus P1 ablations) through the live path on identical poses and
 * source timestamps. Synthetic tests always run; the pilot runner is opt-in and writes to
 * gitignored data/processed. Neither produces accuracy: there are no reference labels here.
 */
class B05LiveReplayRunnerTest {
    private fun syntheticPoses(angles: List<Double?>, periodMs: Long = 33): List<ReplayPose> =
        angles.mapIndexed { i, angle ->
            val ms = i * periodMs
            if (angle == null) ReplayPose(i.toLong(), ms, 1000, 1000, 0, PoseStatus.NO_POSE, emptyList())
            else {
                val r = Math.toRadians(angle)
                fun p(k: Int, x: Double, y: Double) = PoseLandmark(k, x.toFloat(), y.toFloat(), 0f, 1f, null)
                ReplayPose(i.toLong(), ms, 1000, 1000, 0, PoseStatus.SUCCESS,
                    listOf(p(11, .5, .2), p(23, .5, .4), p(25, .5, .6), p(27, .5 + .2 * sin(r), .6 - .2 * cos(r))))
            }
        }

    private fun replay(method: AnalysisMethod, poses: List<ReplayPose>) =
        LiveReplayRunner.run(poses, "synthetic") { DemoConfigs.coordinator(it, method) }

    private val standing = List(20) { 175.0 }
    private val squat = listOf(175.0, 170.0, 160.0, 150.0, 140.0, 130.0, 120.0, 110.0, 100.0, 95.0, 95.0, 100.0,
        110.0, 120.0, 130.0, 140.0, 150.0, 160.0, 170.0, 175.0, 175.0, 175.0, 175.0, 175.0)

    /** DV14: right leg toward the camera, left leg hidden (visibility below the gate). */
    private fun rightLegPoses(angles: List<Double>): List<ReplayPose> = angles.mapIndexed { i, angle ->
        val r = Math.toRadians(angle)
        fun leg(side: ObservedSide, v: Float) = listOf(
            PoseLandmark(side.shoulder, .5f, .2f, 0f, v, null), PoseLandmark(side.hip, .5f, .4f, 0f, v, null),
            PoseLandmark(side.knee, .5f, .6f, 0f, v, null),
            PoseLandmark(side.ankle, (.5 + .2 * sin(r)).toFloat(), (.6 - .2 * cos(r)).toFloat(), 0f, v, null),
        )
        ReplayPose(i.toLong(), i * 33L, 1000, 1000, 0, PoseStatus.SUCCESS, leg(ObservedSide.LEFT, .4f) + leg(ObservedSide.RIGHT, .97f))
    }

    @Test fun replayChoosesTheLegLikeTheApp() {
        val poses = rightLegPoses(standing + squat + squat + standing)
        for (method in AnalysisMethod.entries) {
            val result = replay(method, poses)
            assertEquals(2, result.completed)
            assertEquals(ObservedSide.RIGHT, result.side?.side)
            assertEquals(SideReason.CLEARER_SIDE, result.side?.reason)
        }
        // Left-only synthetic poses (no right landmarks) keep the left leg.
        assertEquals(ObservedSide.LEFT, replay(AnalysisMethod.B0, syntheticPoses(standing + squat)).side?.side)
    }

    @Test fun bothMethodsCountCleanSyntheticSquatsOnSameInput() {
        val poses = syntheticPoses(standing + squat + squat + standing)
        val b0 = replay(AnalysisMethod.B0, poses)
        val p1 = replay(AnalysisMethod.P1, poses)
        assertEquals(2, b0.completed)
        assertEquals(2, p1.completed)
        assertEquals(b0.frames.map { it.sourceMs }, p1.frames.map { it.sourceMs })
        assertEquals(poses.size, b0.csvRows().size)
    }

    @Test fun eachCompletedRepIsReportedOnceWithMeasurementsButNoC1C2WithoutTemplate() {
        val poses = syntheticPoses(standing + squat + squat + standing)
        val result = replay(AnalysisMethod.P1, poses)
        assertEquals(listOf(1, 2), result.reps.map { it.report.ordinal })
        result.reps.forEach {
            val m = requireNotNull(it.report.measurement)
            assertTrue(m.minKneeDeg < DemoConfigs.b0.standingExitDeg && m.descentMs > 0 && m.ascentMs > 0) // EMA-filtered, so above the raw 95
            assertEquals(null, it.report.depth)
        }
        assertEquals(2, result.repsCsvRows().size)
        assertTrue(result.repsCsvRows().first().endsWith(",,,,"))
    }

    @Test fun briefDipIsCountedByB0ButNotByP1() {
        // ~100 ms dip: B0's fixed EMA crosses its thresholds; P1 (Δt-EMA + dwell) does not.
        val dip = listOf(175.0, 100.0, 100.0, 100.0, 175.0, 175.0, 175.0, 175.0, 175.0, 175.0)
        val poses = syntheticPoses(standing + dip + standing)
        assertEquals(1, replay(AnalysisMethod.B0, poses).completed)
        assertEquals(0, replay(AnalysisMethod.P1, poses).completed)
    }

    @Test fun repetitionOpenAtEndOfInputIsNotCounted() {
        val poses = syntheticPoses(standing + squat.take(10))
        val result = replay(AnalysisMethod.B0, poses)
        assertEquals(0, result.completed)
        assertEquals(1, result.openAtEndOfInput)
    }

    @Test fun everyInputFrameIsFedOnACleanRun() {
        val poses = syntheticPoses(standing + squat + listOf(null, null) + squat + standing)
        val result = replay(AnalysisMethod.P1, poses)
        assertEquals(0, result.framesNotFed)
        assertTrue(result.fedAllInput)
        assertEquals(poses.size, result.frames.size)
    }

    @Test fun framesTheSessionCannotTakeAreCountedNotSilentlyDropped() {
        // A finished session has no token: nothing can be fed, and the result must say so.
        val poses = syntheticPoses(standing + squat)
        val result = LiveReplayRunner.run(poses, "synthetic") {
            DemoConfigs.coordinator(it, AnalysisMethod.B0).also { c -> c.finish() }
        }
        assertEquals(poses.size, result.framesNotFed)
        assertEquals(false, result.fedAllInput)
        assertTrue(result.frames.isEmpty())
        assertEquals(0, result.completed)
    }

    @Test fun runPilotWhenExplicitlyRequested() {
        assumeTrue(System.getenv("B05_REPLAY_RUN_ID") != null)
        val runId = System.getenv("B05_REPLAY_RUN_ID")
        require(runId.matches(Regex("[a-zA-Z0-9_-]{1,80}")))
        val repo = Paths.get(System.getenv("B05_REPLAY_REPO") ?: error("Set B05_REPLAY_REPO")).toRealPath()
        val processed = repo.resolve("data/processed").toRealPath()
        val output = processed.resolve("b05_$runId")
        // Default Full poses; B05_REPLAY_INPUT_PREFIX=b01_pilot_lite_ replays the same clips extracted with Lite.
        val prefix = System.getenv("B05_REPLAY_INPUT_PREFIX") ?: "b01_pilot_full_"
        require(prefix.matches(Regex("b01_[a-z0-9_]{1,40}"))) { "unsafe input prefix" }
        val inputs = Files.list(processed).use { s ->
            s.filter { Files.isDirectory(it) && it.fileName.toString().startsWith(prefix) }.sorted().toList()
        }
        require(inputs.isNotEmpty()) { "No $prefix* inputs" }
        // B05_REPLAY_SPLIT=test replays the held-out test clips; only after parameters were locked (tag).
        // B05_REPLAY_SPLIT=own replays self-recorded clips (research/pose/prepare_own_clip.py).
        val split = System.getenv("B05_REPLAY_SPLIT") ?: "pilot"
        require(split in SELECTION_FILES) { "unknown split" }
        val allow = selectionAllowlist(repo, split)
        Files.createDirectory(output)
        val methods: Map<String, (vn.edu.se405.edgeaisquat.domain.session.SessionController) -> LiveWorkoutCoordinator> =
            linkedMapOf<String, (vn.edu.se405.edgeaisquat.domain.session.SessionController) -> LiveWorkoutCoordinator>(
                "B0" to { s -> DemoConfigs.coordinator(s, AnalysisMethod.B0) },
            ).apply {
                DemoConfigs.p1Ablations.forEach { (key, cfg) ->
                    put(key) { s -> LiveWorkoutCoordinator(s, DemoConfigs.calibration(), DemoConfigs.analyzerFactory(AnalysisMethod.P1, cfg)) }
                }
            }
        val summary = StringBuilder("run_id,clip_id,method_key,method_id,frames,completed,interrupted,open_at_end_of_input,frames_not_fed,frames_sha256,model_sha256\n")
        val clips = mutableListOf<Map<String, Any?>>()
        // DV14: which leg calibration chose per clip and method, and why (same rule as the app).
        val sides = StringBuilder("run_id,clip_id,method_key,side,side_reason,left_mean_visibility,right_mean_visibility,side_frames\n")
        for (dir in inputs) {
            val input = B01ReplayInput.read(dir, allow, split)
            val poses = input.frames.map {
                ReplayPose(it.id, it.sourceMs, it.width, it.height, input.rotation, it.status, it.landmarks)
            }
            clips.add(mapOf("clipId" to input.clipId, "inputDir" to dir.fileName.toString(),
                "framesSha256" to input.framesHash, "modelSha256" to input.modelHash, "frames" to poses.size))
            for ((key, factory) in methods) {
                val result = LiveReplayRunner.run(poses, "b01:${input.framesHash}", factory)
                val methodDir = output.resolve(input.clipId).resolve(key)
                Files.createDirectories(methodDir)
                Files.write(methodDir.resolve("frames.csv"), listOf(LiveReplayResult.CSV_HEADER) + result.csvRows())
                Files.write(methodDir.resolve("reps.csv"), listOf(LiveReplayResult.REPS_CSV_HEADER) + result.repsCsvRows())
                summary.append(listOf(runId, input.clipId, key, result.methodId, poses.size, result.completed,
                    result.interrupted, result.openAtEndOfInput, result.framesNotFed, input.framesHash, input.modelHash)
                    .joinToString(",")).append('\n')
                val side = result.side
                sides.append(listOf(runId, input.clipId, key, side?.side ?: "", side?.reason ?: "",
                    side?.leftMeanVisibility ?: "", side?.rightMeanVisibility ?: "", side?.frames ?: "").joinToString(",")).append('\n')
            }
        }
        Files.write(output.resolve("summary.csv"), summary.toString().toByteArray())
        Files.write(output.resolve("sides.csv"), sides.toString().toByteArray())
        val manifest = linkedMapOf<String, Any?>(
            "schema" to "b05-live-replay-v1", "createdUtc" to Instant.now().toString(), "runId" to runId,
            "split" to split, "inputPrefix" to prefix, "splitStatus" to "PROPOSED_NOT_LOCKED", "configStatus" to DemoConfigs.STATUS,
            "gitCommit" to System.getenv("B05_GIT_COMMIT"), "methods" to methods.keys.toList(),
            "b0Config" to DemoConfigs.b0, "p1Configs" to DemoConfigs.p1Ablations, "missingData" to DemoConfigs.missingData,
            "calibrationSamples" to DemoConfigs.CALIBRATION_SAMPLES, "clips" to clips,
            "sideSelection" to mapOf("rule" to "auto-visibility-hip-knee-ankle", "frames" to DemoConfigs.CALIBRATION_SAMPLES,
                "minDifference" to DemoConfigs.SIDE_MIN_VISIBILITY_DIFFERENCE, "fallback" to "LEFT", "perClip" to "sides.csv"),
            "groundTruthUsed" to false, "c1c2Assessed" to false,
            "note" to "Same poses and source timestamps for every method. Counts are not accuracy: no reference labels. " +
                "reps.csv holds per-rep depth/tempo measurements; C1/C2 are empty (no template in replay).",
        )
        Files.newBufferedWriter(output.resolve("manifest.json")).use {
            GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(manifest, it)
        }
        println("B05 replay output: $output")
        assertTrue(Files.exists(output.resolve("summary.csv")))
    }

    /** Clip → video hash of one split, from its tracked selection file (same rule as B03 runner). */
    private fun selectionAllowlist(repo: Path, split: String): Map<String, String> {
        val rows = Files.readAllLines(repo.resolve("experiments/protocols/${SELECTION_FILES.getValue(split)}"))
        require(rows.first() == "subjectId,exercise,sourceQuality,sourceView,relativePath,bytes,sha256,usage,visualReview,annotationStatus")
        return rows.drop(1).map { it.split(',') }.filter { it.size == 10 && it[7] == split && it[3] == "side" }
            .associate { it[4].substringAfterLast('/').removeSuffix(".mp4") to it[6] }
    }

    private companion object {
        val SELECTION_FILES = mapOf(
            "pilot" to "pilot_multiview_selection.csv",
            "test" to "test_multiview_selection.csv",
            "own" to "own_side_selection.csv",
        )
    }
}
