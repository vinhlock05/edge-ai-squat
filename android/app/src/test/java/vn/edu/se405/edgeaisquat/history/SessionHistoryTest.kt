package vn.edu.se405.edgeaisquat.history

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.session.PipelineOutput
import vn.edu.se405.edgeaisquat.domain.session.SegmentEndReason
import vn.edu.se405.edgeaisquat.domain.session.SessionEffect
import vn.edu.se405.edgeaisquat.domain.session.SessionSnapshot
import vn.edu.se405.edgeaisquat.domain.session.SessionState

class SessionHistoryTest {
    private val snapshot = SessionSnapshot("s1", SessionState.ACTIVE, "seg", 1, 0, null)
    private var now = 1000L

    private fun recorder() = SessionHistoryRecorder("s1", "B0:demo", "NOT_LOCKED", 1_700_000_000_000, 1000) { now }

    private fun effects(vararg e: SessionEffect) = e.map { PipelineOutput.Effect(it) }

    @Test fun recorderKeepsOrderAndCountsOutcomes() {
        val r = recorder()
        now = 3000; r.deliver(effects(SessionEffect.RepetitionCompleted("r1", "seg")), snapshot)
        now = 5000; r.deliver(effects(SessionEffect.RepetitionInterrupted("r2", "seg", SegmentEndReason.LOST),
            SessionEffect.SegmentClosed("seg", SegmentEndReason.LOST)), snapshot)
        now = 9000; r.deliver(effects(SessionEffect.RepetitionCompleted("r3", "seg2")), snapshot)
        val record = r.finish()!!
        assertEquals(2, record.completed)
        assertEquals(1, record.interrupted)
        assertEquals(listOf(1, 2, 3), record.reps.map { it.ordinal })
        assertEquals(listOf(2000L, 4000L, 8000L), record.reps.map { it.offsetMs })
        assertEquals("LOST", record.reps[1].reason)
        assertEquals(1, record.segments.size)
        assertEquals(8000, record.durationMs)
        assertEquals("UNKNOWN_NO_VALIDATED_TEMPLATE", record.c1c2Status)
        assertNull(r.finish())
    }

    @Test fun storeRoundTripsNewestFirstAndReplacesSameSession() {
        val dir = Files.createTempDirectory("history").toFile()
        val store = SessionHistoryStore(dir)
        val a = SessionRecord("a", "B0:x", "NOT_LOCKED", 100, 10, 1, 0,
            listOf(RepRecord(1, RepOutcome.COMPLETED, 5, "")), listOf(SegmentRecord(1, 9, "FINISHED")))
        val b = a.copy(sessionId = "b", startedWallMs = 200, methodId = "P1:y\twith tab")
        store.save(a); store.save(b); store.save(a.copy(completed = 3))
        val listed = store.list()
        assertEquals(listOf("b", "a"), listed.map { it.sessionId })
        assertEquals(3, listed[1].completed)
        assertEquals(a.reps, listed[1].reps)
        assertEquals("P1:y with tab", listed[0].methodId)
        store.delete("a")
        assertEquals(listOf("b"), store.list().map { it.sessionId })
        dir.deleteRecursively()
    }

    @Test fun rejectsUnsafeSessionIdAndSkipsCorruptFiles() {
        val dir = Files.createTempDirectory("history").toFile()
        val store = SessionHistoryStore(dir)
        val bad = SessionRecord("../x", "B0", "NOT_LOCKED", 1, 1, 0, 0, emptyList(), emptyList())
        assertThrows(IllegalArgumentException::class.java) { store.save(bad) }
        java.io.File(dir, "junk.tsv").writeText("not a record")
        assertEquals(emptyList<SessionRecord>(), store.list())
        dir.deleteRecursively()
    }
}
