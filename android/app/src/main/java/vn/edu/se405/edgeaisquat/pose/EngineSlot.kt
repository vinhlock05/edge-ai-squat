package vn.edu.se405.edgeaisquat.pose

/**
 * Holds the one engine of the current segment generation and loads it on first use.
 * Not thread-safe: use only on the pose worker, under the native lock.
 */
internal class EngineSlot<T : Any>(private val close: (T) -> Unit) {
    sealed interface Acquired<out T> {
        data class Ready<T>(val engine: T) : Acquired<T>

        /**
         * The engine was loaded on this call. The frame that triggered the load has waited for
         * it (about 1 s on GPU), so it must be dropped: analysing it would put a gap in front
         * of the next frame, close the new segment and trigger another load, without end.
         */
        data object JustLoaded : Acquired<Nothing>

        /** [error] is set only on the call that failed; later calls do not retry. */
        data class Failed(val error: Exception?) : Acquired<Nothing>
    }

    private var engine: T? = null
    private var generation: Long? = null
    private var failed = false

    fun acquire(requested: Long, create: () -> T): Acquired<T> {
        if (generation != requested) {
            release()
            generation = requested
            failed = false
        }
        if (failed) return Acquired.Failed(null)
        engine?.let { return Acquired.Ready(it) }
        return try {
            engine = create()
            Acquired.JustLoaded
        } catch (error: Exception) {
            failed = true
            Acquired.Failed(error)
        }
    }

    fun release() {
        engine?.let(close)
        engine = null
    }
}
