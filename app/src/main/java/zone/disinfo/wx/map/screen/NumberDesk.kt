package zone.disinfo.wx.map.screen

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import zone.disinfo.wx.map.words.Box

/**
 * Finds the places of the numbers beside the main thread. Only that one may ask the land what lies under a number, and each time it has to wait for the
 * map's own thread, up to a hundred times for one glass. All at once that held up the finger. So every question is a message of its own, between which
 * the main thread sees to everything else, and when a finger comes the rest is not asked any more.
 */
internal class NumberDesk(private val scope: CoroutineScope, private val main: CoroutineContext = Dispatchers.Main, private val aside: CoroutineContext = Dispatchers.IO) {
    private var job: Job? = null

    /** [work] runs aside and asks [land] on the main thread; there [done] takes what it found. What was on the way before is given up. */
    fun <T> start(land: (Box) -> Int, work: ((Box) -> Int) -> T, done: (T) -> Unit) {
        job?.cancel()
        job = scope.launch(main) {
            val found = withContext(aside) {
                val mine = coroutineContext.job
                work { b -> runBlocking(mine + main) { land(b) } }
            }
            job = null
            done(found)
        }
    }

    /** True where something was still on the way: it has to be begun again. */
    fun stop(): Boolean {
        val busy = job?.isActive == true
        job?.cancel()
        job = null
        return busy
    }
}
