package zone.disinfo.wx.print

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService

/** Runs [jobs] on the pool, or here if there is none, and waits for all. A failure is thrown as it was, not wrapped. */
internal fun <T> ExecutorService?.all(jobs: List<() -> T>): List<T> =
    if (this == null) jobs.map { it() }
    else invokeAll(jobs.map { Callable { it() } }).map { done ->
        try {
            done.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

/**
 * The cutters of one print on a pool: as many as cut at the same time, each used again for the next cut. [close] closes
 * them all, so that nothing stays behind on the threads of a pool that outlives the print.
 */
internal class Cutters(private val make: () -> Cutter) : AutoCloseable {
    private val idle = ArrayDeque<Cutter>()
    private var closed = false

    fun <T> lend(work: (Cutter) -> T): T {
        val cutter = synchronized(this) { idle.removeLastOrNull() } ?: make()
        try {
            return work(cutter)
        } finally {
            // Still out when the print was given up: close it now.
            val late = synchronized(this) { closed.also { if (!it) idle += cutter } }
            if (late) cutter.close()
        }
    }

    override fun close() {
        val all = synchronized(this) {
            closed = true
            idle.toList().also { idle.clear() }
        }
        all.forEach { it.close() }
    }
}
