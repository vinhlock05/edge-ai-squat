package vn.edu.se405.edgeaisquat.domain.replay

import com.google.gson.GsonBuilder
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineEvent
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide
import vn.edu.se405.edgeaisquat.domain.proposed.TemporalQualityConfig

private val requiredReplayConfigKeys = setOf(
    "emaAlpha", "standingEnterDeg", "standingExitDeg", "reversalEnterDeg", "reversalExitDeg",
    "maxGapMs", "minVisibility", "minPresence", "minVectorLengthPx", "side", "referenceLengthPx",
)
private val temporalConfigKeys = setOf("tauMs", "maxAngleVelocityDegPerSecond", "maxRelativeLengthRatePerSecond", "maxGapMs")

/** Reject misspelled/forgotten fields rather than silently executing a different mode. */
internal fun validateReplayConfigSchema(config: JsonObject) {
    val keys = config.keySet()
    require(keys.containsAll(requiredReplayConfigKeys)) { "Missing replay configuration fields: ${requiredReplayConfigKeys - keys}" }
    require((keys - requiredReplayConfigKeys - "temporalGuard").isEmpty()) { "Unknown replay configuration fields: ${keys - requiredReplayConfigKeys - "temporalGuard"}" }
    val temporal = config.get("temporalGuard") ?: return
    if (temporal.isJsonNull) return
    require(temporal.isJsonObject) { "temporalGuard must be an object or null" }
    val temporalKeys = temporal.asJsonObject.keySet()
    require(temporalKeys == temporalConfigKeys) {
        "temporalGuard fields must match $temporalConfigKeys; received $temporalKeys"
    }
}

internal fun parseReplayTemporalConfig(config: JsonObject): TemporalQualityConfig? {
    validateReplayConfigSchema(config)
    val value = config.get("temporalGuard")?.takeUnless { it.isJsonNull } ?: return null
    val temporal = value.asJsonObject
    return B01ReplayInput.run {
        TemporalQualityConfig(temporal.optionalReal("tauMs"), temporal.optionalReal("maxAngleVelocityDegPerSecond"),
            temporal.optionalReal("maxRelativeLengthRatePerSecond"), temporal.integer("maxGapMs"))
    }
}

/** Explicit opt-in diagnostic runner. Not an evaluation or an Android benchmark. */
class B03PilotRunnerTest {
    private fun exampleConfig(): JsonObject = B01ReplayInput.parseObject(
        """{"emaAlpha":1.0,"standingEnterDeg":160.0,"standingExitDeg":150.0,
            "reversalEnterDeg":5.0,"reversalExitDeg":8.0,"maxGapMs":200,
            "minVisibility":0.5,"minPresence":null,"minVectorLengthPx":1.0,
            "side":"LEFT","referenceLengthPx":300.0}""",
    )

    @Test fun replayConfigExplicitlyAcceptsDisabledTemporalEma() {
        val config = exampleConfig()
        assertNull(parseReplayTemporalConfig(config))
        config.add("temporalGuard", JsonNull.INSTANCE)
        assertNull(parseReplayTemporalConfig(config))
        config.add("temporalGuard", B01ReplayInput.parseObject(
            """{"tauMs":null,"maxAngleVelocityDegPerSecond":1000.0,"maxRelativeLengthRatePerSecond":null,"maxGapMs":200}""",
        ))
        val temporal = requireNotNull(parseReplayTemporalConfig(config))
        assertNull(temporal.tauMs)
        assertEquals(1000.0, requireNotNull(temporal.maxAngleVelocityDegPerSecond), 0.0)
    }

    @Test fun replayConfigRejectsMisspellingsAndMissingTemporalFields() {
        val config = exampleConfig()
        config.addProperty("temporalGaurd", "typo")
        assertThrows(IllegalArgumentException::class.java) { parseReplayTemporalConfig(config) }
        config.remove("temporalGaurd")
        val temporal = B01ReplayInput.parseObject(
            """{"tauMs":20.0,"maxAngleVelocityDegPerSecond":null,"maxRelativeLengthRatePerSecond":null,"maxGapMs":200}""",
        )
        config.add("temporalGuard", temporal)
        temporal.addProperty("maxAngleVelocittyDegPerSecond", 1.0)
        assertThrows(IllegalArgumentException::class.java) { parseReplayTemporalConfig(config) }
        temporal.remove("maxAngleVelocittyDegPerSecond")
        temporal.remove("tauMs")
        assertThrows(IllegalArgumentException::class.java) { parseReplayTemporalConfig(config) }
        temporal.addProperty("tauMs", true)
        assertThrows(IllegalArgumentException::class.java) { parseReplayTemporalConfig(config) }
    }

    @Test fun runPilotWhenExplicitlyRequested() {
        assumeTrue(System.getenv("B03_REPLAY_INPUT") != null)
        val repo = Paths.get(requiredEnv("B03_REPLAY_REPO")).toRealPath()
        val processed = repo.resolve("data/processed").toRealPath()
        val inputPath = Paths.get(requiredEnv("B03_REPLAY_INPUT")).toRealPath()
        require(inputPath.parent == processed) { "Input must be a direct child of data/processed" }
        val runId = requiredEnv("B03_REPLAY_RUN_ID")
        require(runId.matches(Regex("[a-zA-Z0-9_-]{1,80}")))
        val output = processed.resolve("b03_$runId")
        val config = B01ReplayInput.parseObject(requiredEnv("B03_REPLAY_CONFIG"))
        val temporalConfig = parseReplayTemporalConfig(config)
        val input = B01ReplayInput.read(inputPath, pilotAllowlist(repo))
        val baseline = BaselineConfig(
            configId = "DIAGNOSTIC_UNVALIDATED", emaAlpha = config.number("emaAlpha"),
            standingEnterDeg = config.number("standingEnterDeg"), standingExitDeg = config.number("standingExitDeg"),
            reversalEnterDeg = config.number("reversalEnterDeg"), reversalExitDeg = config.number("reversalExitDeg"),
            maxGapMs = config.long("maxGapMs"),
        )
        val quality = FeatureQualityConfig(config.nullableNumber("minVisibility")?.toFloat(),
            config.nullableNumber("minPresence")?.toFloat(), config.number("minVectorLengthPx"))
        val side = ObservedSide.valueOf(B01ReplayInput.run { config.text("side") })
        val ref = config.nullableNumber("referenceLengthPx")
        // Missing/null temporalGuard preserves B0. The object explicitly sets all gates.
        val bridge = ReplayBridge(baseline, quality, side, "b01:${input.framesHash}", ref, temporalConfig)
        val sourceSnapshot = sourceHashes(repo)
        // No overwrite; input is fully validated before any output is created.
        Files.createDirectory(output)
        val tracePath = output.resolve("trace.csv")
        val eventsPath = output.resolve("events.csv")
        val counts = sortedMapOf<String, Int>()
        var finishedEvents = emptyList<String>()
        val startedNs = System.nanoTime()
        fun hostMs(): Long = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0)
        Files.newBufferedWriter(tracePath).use { trace -> Files.newBufferedWriter(eventsPath).use { eventsFile ->
            trace.write("frame_id,source_pts,source_ms,pose_status,feature_quality,feature_reason,generation,baseline_accepted,phase,baseline_reason,events,temporal_accepted,temporal_reason,temporal_no_prior_comparison\n")
            eventsFile.write("frame_id,source_pts,event_type,session_id,segment_id,generation,repetition_id,phase,candidate_source_ms,confirmed_source_ms,start_source_ms,bottom_candidate_source_ms,bottom_confirmed_source_ms,end_source_ms,last_observed_source_ms,reason\n")
            fun emit(frameId: Long?, pts: Long?, event: BaselineEvent) {
                val type = event.javaClass.simpleName
                val fields: List<Any?> = when (event) {
                    is BaselineEvent.PhaseChanged -> listOf(event.token.sessionId, event.token.segmentId,
                        event.token.engineGeneration, null, event.phase, event.candidateSourceMs,
                        event.confirmedSourceMs, null, null, null, null, null, null)
                    is BaselineEvent.RepetitionStarted -> listOf(event.token.sessionId, event.token.segmentId,
                        event.token.engineGeneration, event.id, null, null, null, event.startSourceMs,
                        null, null, null, null, null)
                    is BaselineEvent.RepetitionInterrupted -> listOf(event.token.sessionId, event.token.segmentId,
                        event.token.engineGeneration, event.id, null, null, null, null, null, null, null,
                        event.lastObservedSourceMs, event.reason)
                    is BaselineEvent.RepetitionCompleted -> listOf(event.token.sessionId, event.token.segmentId,
                        event.token.engineGeneration, event.id, null, null, null, event.startSourceMs,
                        event.bottomCandidateSourceMs, event.bottomConfirmedSourceMs, event.endSourceMs, null, null)
                }
                eventsFile.write((listOf(frameId, pts, type) + fields).joinToString(",") { it?.toString() ?: "" } + "\n")
            }
            input.frames.forEach { f ->
                // These are two host runner observation instants, not the original inference callback.
                val received = hostMs()
                val callback = hostMs().coerceAtLeast(received)
                val result = bridge.observe(ReplayFrame(f.id, f.pts, f.numerator, f.denominator,
                    f.sourceMs, f.taskMs, f.width, f.height, input.rotation, f.status, f.landmarks,
                    null, received, callback))
                val feature = result.features
                val b = result.baseline
                counts["pose_${f.status}"] = (counts["pose_${f.status}"] ?: 0) + 1
                counts["feature_${feature.reason}"] = (counts["feature_${feature.reason}"] ?: 0) + 1
                result.temporal?.let { counts["temporal_${it.reason}"] = (counts["temporal_${it.reason}"] ?: 0) + 1 }
                if (result.temporal?.noPriorComparison == true) {
                    counts["temporal_no_prior_comparison"] = (counts["temporal_no_prior_comparison"] ?: 0) + 1
                }
                counts["phase_${b.phase}"] = (counts["phase_${b.phase}"] ?: 0) + 1
                val events = b.events.joinToString("|") { it.javaClass.simpleName }
                b.events.forEach { counts["event_${it.javaClass.simpleName}"] = (counts["event_${it.javaClass.simpleName}"] ?: 0) + 1 }
                b.events.forEach { emit(f.id, f.pts, it) }
                trace.write(listOf(f.id, f.pts, f.sourceMs, f.status, feature.quality, feature.reason,
                    feature.metadata.token.engineGeneration, b.accepted, b.phase, b.reason ?: "", events,
                    result.temporal?.accepted ?: "", result.temporal?.reason ?: "",
                    result.temporal?.noPriorComparison ?: "").joinToString(",") + "\n")
            }
            val eofEvents = bridge.finish()
            eofEvents.forEach { emit(null, null, it) }
            finishedEvents = eofEvents.map { it.javaClass.simpleName }
            finishedEvents.forEach { counts["event_$it"] = (counts["event_$it"] ?: 0) + 1 }
        } }
        require(sourceHashes(repo) == sourceSnapshot) { "Implementation sources changed during replay" }
        val summary = linkedMapOf<String, Any?>(
            "schema" to "b03-pilot-replay-diagnostic-v1", "status" to "COMPLETE", "createdUtc" to Instant.now().toString(),
            "clipId" to input.clipId, "split" to "pilot", "frames" to input.frames.size,
            "sourceTimeBaseNumerator" to input.frames.first().numerator,
            "sourceTimeBaseDenominator" to input.frames.first().denominator,
            "sourceFirstPts" to input.frames.first().pts,
            "inputFramesSha256CalculatedBeforeAndAfterRead" to input.framesHash,
            "videoSha256ReportedByB01ManifestNotReverified" to input.videoHash,
            "modelSha256ReportedByB01ManifestNotReverified" to input.modelHash,
            "inputManifestSha256CalculatedBeforeAndAfterRead" to input.manifestHash,
            "traceSha256" to B01ReplayInput.sha256(tracePath), "eventsSha256" to B01ReplayInput.sha256(eventsPath), "configDiagnosticOnly" to config,
            "temporalGuardEnabled" to (temporalConfig != null),
            "temporalImplementationStatus" to if (temporalConfig != null) "B04 primitive only; not a complete P1 or validated assessment" else "disabled; unchanged B0 path",
            "filterOrder" to when {
                temporalConfig == null -> "B03 fixed-alpha EMA only (temporal guard disabled)"
                temporalConfig.tauMs == null -> "Temporal guard without EMA followed by B03 fixed-alpha EMA"
                else -> "P1 elapsed-time EMA followed by B03 fixed-alpha EMA"
            },
            "referenceIsNotVerifiedStandingCalibration" to true,
            "hostClock" to "System.nanoTime elapsed during replay; not original inference callback or Android latency",
            "groundTruthUsed" to false, "c1c2Assessed" to false,
            "eventFrameAtEof" to "null frame_id and source_pts indicate finish() at EOF; last_observed_source_ms belongs to prior accepted frame",
            "jvm" to mapOf("version" to System.getProperty("java.version"), "vendor" to System.getProperty("java.vendor"),
                "runtime" to System.getProperty("java.runtime.version"), "os" to System.getProperty("os.name")),
            "implementationSourceSha256BeforeAndAfterReplay" to sourceSnapshot,
            "implementationHashNote" to "Sources matched before/after replay; hashes do not independently certify the compiled JVM bytecode",
            "counts" to counts, "eventsAtEndOfInput" to finishedEvents,
        )
        // Manifest is only written after validation, processing, and trace close succeed.
        Files.newBufferedWriter(output.resolve("manifest.json")).use {
            GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(summary, it)
        }
        println("B03 diagnostic output: $output")
        println("Counts: $counts")
    }

    private fun requiredEnv(name: String): String = System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: error("Set $name to run the pilot diagnostic")

    private fun sourceHashes(repo: Path): Map<String, String> {
        val main = "android/app/src/main/java/vn/edu/se405/edgeaisquat/domain/"
        val test = "android/app/src/test/java/vn/edu/se405/edgeaisquat/domain/replay/"
        return listOf(main + "contract/Contracts.kt", main + "feature/FeatureExtractor.kt",
            main + "baseline/BaselineEngine.kt", main + "replay/ReplayBridge.kt", main + "proposed/P1TemporalGuard.kt",
            test + "B01ReplayInput.kt", test + "B03PilotRunnerTest.kt")
            .associateWith { B01ReplayInput.sha256(repo.resolve(it)) }
    }

    private fun pilotAllowlist(repo: Path): Map<String, String> {
        val split = B01ReplayInput.parseObject(Files.newBufferedReader(repo.resolve("experiments/protocols/multiview_split_proposed.json")).use { it.readText() })
        require(split.get("status").asString == "PROPOSED_NOT_LOCKED")
        fun subjects(name: String) = split.getAsJsonArray(name).map { it.asString }.toSet()
        val pilot = subjects("pilot")
        require(pilot.size == 3 && pilot.intersect(subjects("development")).isEmpty() && pilot.intersect(subjects("test")).isEmpty())
        val rows = Files.newBufferedReader(repo.resolve("experiments/protocols/pilot_multiview_selection.csv")).use { it.readLines() }
        require(rows.first() == "subjectId,exercise,sourceQuality,sourceView,relativePath,bytes,sha256,usage,visualReview,annotationStatus")
        val allowed = mutableMapOf<String, String>()
        rows.drop(1).forEach { line ->
            val c = line.split(',')
            require(c.size == 10 && c[0] in pilot && c[1] == "squat" && c[3] == "side" && c[7] == "pilot")
            val name = c[4].substringAfterLast('/').removeSuffix(".mp4")
            require(name.isNotEmpty() && c[6].matches(Regex("[0-9a-f]{64}")))
            require(allowed.put(name, c[6]) == null)
        }
        require(allowed.size == 6)
        return allowed
    }

    private fun JsonObject.number(key: String): Double = B01ReplayInput.run { real(key) }
    private fun JsonObject.long(key: String): Long = B01ReplayInput.run { integer(key) }
    private fun JsonObject.nullableNumber(key: String): Double? = B01ReplayInput.run { optionalReal(key) }
}
