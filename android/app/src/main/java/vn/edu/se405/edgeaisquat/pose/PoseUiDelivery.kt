package vn.edu.se405.edgeaisquat.pose

import java.util.concurrent.atomic.AtomicBoolean
import vn.edu.se405.edgeaisquat.domain.contract.SessionToken

internal enum class UiDiscard { CLOSED, PENDING, STALE, ERROR }

/** One queued update at a time; validity is checked again on the consumer thread. */
internal class PoseUiDelivery(
    private val post: (Runnable) -> Unit,
    private val isCurrent: (SessionToken, Long) -> Boolean,
) : AutoCloseable {
    private val active = AtomicBoolean(true)
    private val pending = AtomicBoolean(false)

    fun submit(token: SessionToken, epoch: Long, onDiscard: (UiDiscard) -> Unit = {}, prepare: () -> (() -> Unit)): Boolean {
        if (!active.get()) { onDiscard(UiDiscard.CLOSED); return false }
        if (!pending.compareAndSet(false, true)) { onDiscard(UiDiscard.PENDING); return false }
        try {
            val apply = prepare()
            post(Runnable {
                try {
                    if (active.get() && isCurrent(token, epoch)) apply()
                    else onDiscard(if (active.get()) UiDiscard.STALE else UiDiscard.CLOSED)
                } finally {
                    pending.set(false)
                }
            })
            return true
        } catch (error: Throwable) {
            try { onDiscard(UiDiscard.ERROR) } finally { pending.set(false) }
            throw error
        }
    }

    override fun close() {
        active.set(false)
    }
}
