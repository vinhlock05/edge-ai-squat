package vn.edu.se405.edgeaisquat.telemetry

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceRecorderTest {
    private fun event(frame: Long, stage: TraceStage = TraceStage.CAMERA_INGRESS) = TraceEvent(
        instanceId = 1, frameId = frame, lifecycleEpoch = 2, stage = stage,
        appElapsedRealtimeNs = 100, sourceTimestampNs = 900, sourceTimebase = SourceTimebase.CAMERAX_IMAGE_INFO_NS,
        widthPx = 640, heightPx = 480, rotationDegrees = 90,
    )

    @Test fun disabledIsDefaultAndDoesNotRecord() {
        assertEquals(TraceOffer.DISABLED, DisabledTraceSink.offer(event(1)))
    }

    @Test fun requiresPairedSourceTimebaseAndAcceptsIndependentClockDomains() {
        val sample = event(1)
        assertEquals(100L, sample.appElapsedRealtimeNs)
        assertEquals(900L, sample.sourceTimestampNs)
        assertThrows(IllegalArgumentException::class.java) { sample.copy(sourceTimebase = null) }
        assertThrows(IllegalArgumentException::class.java) { sample.copy(widthPx = null) }
        assertThrows(IllegalArgumentException::class.java) { sample.copy(rotationDegrees = 45) }
        assertThrows(IllegalArgumentException::class.java) { sample.copy(appElapsedRealtimeNs = -1) }
    }

    @Test fun fullQueueDropsWithoutWaitingAndStopTimeoutDoesNotPretendToCloseWriter() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val writes = mutableListOf<TraceEvent>()
        var finalSnapshot: RecorderSnapshot? = null
        val writer = object : TraceWriter {
            override fun write(event: TraceEvent) {
                entered.countDown()
                check(unblock.await(5, TimeUnit.SECONDS))
                writes.add(event)
            }
            override fun finish(snapshot: RecorderSnapshot) { finalSnapshot = snapshot }
        }
        val recorder = AsyncTraceRecorder(writer, 1)
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(1)))
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(2)))
        assertEquals(TraceOffer.FULL, recorder.offer(event(3)))
        assertFalse(recorder.stop(10).terminated)
        assertEquals(TraceOffer.CLOSED, recorder.offer(event(4)))
        unblock.countDown()
        val final = recorder.stop(5000)
        assertTrue(final.terminated)
        assertEquals(3L, final.offered)
        assertEquals(2L, final.written)
        assertEquals(1L, final.droppedFull)
        assertEquals(0L, final.failedWrites)
        assertEquals(listOf(1L, 2L), writes.map { it.frameId })
        assertEquals(final.copy(terminated = false), finalSnapshot)
    }

    @Test fun writerFailureIsCountedAndQueuedEventsAreNotCalledWritten() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val recorder = AsyncTraceRecorder(object : TraceWriter {
            override fun write(event: TraceEvent) {
                entered.countDown()
                check(unblock.await(5, TimeUnit.SECONDS))
                error("simulated disk failure")
            }
            override fun finish(snapshot: RecorderSnapshot) = Unit
        }, 1)
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(1)))
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(2)))
        unblock.countDown()
        val result = recorder.stop(5000)
        assertTrue(result.terminated)
        assertTrue(result.writerFailed)
        assertEquals(0L, result.written)
        assertEquals(2L, result.failedWrites)
    }

    @Test fun interruptedWorkerClosesAdmissionAndReportsUnwritten() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorder = AsyncTraceRecorder(object : TraceWriter {
            override fun write(event: TraceEvent) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                throw InterruptedException("simulated")
            }
            override fun finish(snapshot: RecorderSnapshot) = Unit
        }, 1)
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(1)))
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(2)))
        release.countDown()
        val result = recorder.stop(5000)
        assertTrue(result.terminated)
        assertTrue(result.writerFailed)
        assertEquals(2L, result.failedWrites)
        assertEquals(TraceOffer.CLOSED, recorder.offer(event(3)))
        assertEquals(2L, recorder.snapshot().offered)
    }

    @Test fun writerThrowableMarksRunFailedInsteadOfSuccessful() {
        val recorder = AsyncTraceRecorder(object : TraceWriter {
            override fun write(event: TraceEvent) { throw AssertionError("simulated") }
            override fun finish(snapshot: RecorderSnapshot) = Unit
        }, 1)
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(1)))
        val result = recorder.stop(5000)
        assertTrue(result.terminated)
        assertTrue(result.writerFailed)
        assertEquals(1L, result.failedWrites)
        assertEquals(0L, result.written)
    }
    @Test fun csvContainsVerifiedModelAndSeparateClocksWithoutPayload() {
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        val verified = VerifiedModel.read(ByteArrayInputStream("abc".toByteArray()), hash.uppercase())
        assertEquals(hash, verified.actualSha256)
        assertEquals(true, verified.matchesExpected)
        val unknown = VerifiedModel.read(ByteArrayInputStream("abc".toByteArray()))
        assertNull(unknown.matchesExpected)
        assertEquals(false, VerifiedModel.read(ByteArrayInputStream("abc".toByteArray()), "0".repeat(64)).matchesExpected)
        assertThrows(IllegalArgumentException::class.java) { VerifiedModel.read(ByteArrayInputStream(byteArrayOf()), "bad") }
        val root = Files.createTempDirectory("trace-test")
        val metadata = TraceRunMetadata("0.1", 36, "Full", "CPU", verified)
        val writer = CsvTraceWriter.open(root, "run_1", metadata)
        val recorder = AsyncTraceRecorder(writer, 4)
        assertEquals(TraceOffer.ACCEPTED, recorder.offer(event(7)))
        assertTrue(recorder.stop(5000).terminated)
        val run = root.resolve("run_1")
        val events = String(Files.readAllBytes(run.resolve("events.csv")), Charsets.UTF_8)
        val config = String(Files.readAllBytes(run.resolve("metadata.csv")), Charsets.UTF_8)
        val summary = String(Files.readAllBytes(run.resolve("summary.csv")), Charsets.UTF_8)
        assertTrue(events.contains("app_elapsed_realtime_ns,source_timestamp_ns,source_timebase"))
        assertTrue(events.contains("\"100\",\"900\",\"CAMERAX_IMAGE_INFO_NS\""))
        assertTrue(config.contains(hash))
        assertTrue(summary.contains("\"1\",\"1\",\"0\",\"0\",\"0\",\"false\""))
        assertFalse(events.contains("landmark"))
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) { CsvTraceWriter.open(root, "run_1", metadata) }
        assertThrows(IllegalArgumentException::class.java) { CsvTraceWriter.open(root, "../unsafe", metadata) }
        assertNotNull(writer.runDirectory)
    }
}