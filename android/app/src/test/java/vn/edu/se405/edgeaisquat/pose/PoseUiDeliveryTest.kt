package vn.edu.se405.edgeaisquat.pose

import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.edu.se405.edgeaisquat.domain.session.SessionCommand
import vn.edu.se405.edgeaisquat.domain.session.SessionController

class PoseUiDeliveryTest {
    @Test fun queuedOldResultIsDroppedAfterPauseAndResume() {
        val session = SessionController("session")
        val old = requireNotNull(session.currentToken())
        val queue = ArrayDeque<Runnable>()
        var epoch = 0L
        val applied = mutableListOf<String>()
        val delivery = PoseUiDelivery({ queue.add(it) }) { token, frameEpoch ->
            frameEpoch == epoch && session.accepts(token)
        }
        assertTrue(delivery.submit(old, 0) { { applied.add("old") } })
        session.dispatch(SessionCommand.PAUSE)
        session.dispatch(SessionCommand.RESUME)
        queue.remove().run()
        assertTrue(applied.isEmpty())
        val current = requireNotNull(session.currentToken())
        assertTrue(delivery.submit(current, epoch) { { applied.add("old orientation") } })
        epoch++
        queue.remove().run()
        assertTrue(applied.isEmpty())
        assertTrue(delivery.submit(current, epoch) { { applied.add("current") } })
        queue.remove().run()
        assertEquals(listOf("current"), applied)
    }

    @Test fun dropsNewWorkWhenBusyAndQueuedWorkAfterClose() {
        val session = SessionController("session")
        val token = requireNotNull(session.currentToken())
        val queue = ArrayDeque<Runnable>()
        var applied = 0
        val delivery = PoseUiDelivery({ queue.add(it) }) { candidate, _ -> session.accepts(candidate) }
        assertTrue(delivery.submit(token, 0) { { applied++ } })
        assertFalse(delivery.submit(token, 0) { { applied++ } })
        delivery.close()
        queue.remove().run()
        assertEquals(0, applied)
        assertFalse(delivery.submit(token, 0) { { applied++ } })
    }

    @Test fun reportsPendingStaleAndClosedDiscards() {
        val session = SessionController("session")
        val token = requireNotNull(session.currentToken())
        val queue = ArrayDeque<Runnable>()
        val discarded = mutableListOf<UiDiscard>()
        val delivery = PoseUiDelivery({ queue.add(it) }) { candidate, _ -> session.accepts(candidate) }
        assertTrue(delivery.submit(token, 0, onDiscard = { discarded.add(it) }) { {} })
        assertFalse(delivery.submit(token, 0, onDiscard = { discarded.add(it) }) { {} })
        session.dispatch(SessionCommand.PAUSE)
        queue.remove().run()
        delivery.close()
        assertFalse(delivery.submit(token, 0, onDiscard = { discarded.add(it) }) { {} })
        assertEquals(listOf(UiDiscard.PENDING, UiDiscard.STALE, UiDiscard.CLOSED), discarded)
    }
    @Test fun releasesSlotWhenPostingFails() {
        val session = SessionController("session")
        val token = requireNotNull(session.currentToken())
        var shouldFail = true
        val queue = ArrayDeque<Runnable>()
        val delivery = PoseUiDelivery({
            if (shouldFail) throw IllegalStateException("post failed")
            queue.add(it)
        }) { candidate, _ -> session.accepts(candidate) }
        val discarded = mutableListOf<UiDiscard>()
        try {
            delivery.submit(token, 0, onDiscard = { discarded.add(it) }) { {} }
        } catch (_: IllegalStateException) {
            shouldFail = false
        }
        assertTrue(delivery.submit(token, 0) { {} })
        assertEquals(1, queue.size)
        assertEquals(listOf(UiDiscard.ERROR), discarded)
    }
}
