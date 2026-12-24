package vn.edu.se405.edgeaisquat.pose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.session.DemoConfigs

class EngineSlotTest {
    private val closed = mutableListOf<String>()
    private val slot = EngineSlot<String> { closed += it }

    @Test
    fun `slow load does not leave a gap that closes the new segment`() {
        // Arrange: camera at 30 fps; the frame that triggers the load waits 1067 ms (GPU, 24/12).
        val loadMs = 1067L
        val frameStepMs = 33L
        var clockMs = 0L
        val analysedSourceMs = mutableListOf<Long>()

        // Act
        repeat(5) {
            val sourceMs = clockMs
            val acquired = slot.acquire(1) { clockMs += loadMs; "gpu" }
            if (acquired is EngineSlot.Acquired.Ready) analysedSourceMs += sourceMs
            clockMs += frameStepMs
        }

        // Assert
        assertTrue(analysedSourceMs.size >= 2)
        val largestGapMs = analysedSourceMs.zipWithNext { a, b -> b - a }.max()
        assertTrue("gap $largestGapMs ms", largestGapMs <= DemoConfigs.b0.maxGapMs)
    }

    @Test
    fun `engine is loaded once and reused within a generation`() {
        var loads = 0
        val create = { loads++; "e$loads" }

        slot.acquire(1, create)
        val second = slot.acquire(1, create)

        assertEquals(EngineSlot.Acquired.Ready("e1"), second)
        assertEquals(1, loads)
        assertTrue(closed.isEmpty())
    }

    @Test
    fun `new generation closes the old engine and loads again`() {
        slot.acquire(1) { "old" }

        slot.acquire(2) { "new" }

        assertEquals(listOf("old"), closed)
        assertEquals(EngineSlot.Acquired.Ready("new"), slot.acquire(2) { error("must reuse") })
    }

    @Test
    fun `failed load is reported once and retried only in a new generation`() {
        val failure = IllegalStateException("no GPU")

        val first = slot.acquire(1) { throw failure }
        val again = slot.acquire(1) { error("must not retry") }
        slot.acquire(2) { "ok" }

        assertSame(failure, (first as EngineSlot.Acquired.Failed).error)
        assertEquals(EngineSlot.Acquired.Failed(null), again)
        assertEquals(EngineSlot.Acquired.Ready("ok"), slot.acquire(2) { error("must reuse") })
    }

    @Test
    fun `release closes the engine once`() {
        slot.acquire(1) { "e" }

        slot.release()
        slot.release()

        assertEquals(listOf("e"), closed)
    }
}
