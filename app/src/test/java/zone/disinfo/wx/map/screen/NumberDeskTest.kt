package zone.disinfo.wx.map.screen

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.map.words.Box

class NumberDeskTest {
    private lateinit var hand: Thread
    private val pool = Executors.newSingleThreadExecutor { Thread(it).also { t -> hand = t } }
    private val main = pool.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob())
    private val desk = NumberDesk(scope, main, Dispatchers.IO)
    private val box = Box(0f, 0f, 1f, 1f)

    @After
    fun over() {
        scope.cancel()
        pool.shutdownNow()
    }

    private fun <T> onMain(what: () -> T): T = pool.submit(what).get(10, TimeUnit.SECONDS)

    /** The land takes its time with every answer, and yet a finger never waits for more than one of them. */
    @Test
    fun aFingerComesInBetweenTheQuestionsAndEndsThem() {
        val asked = AtomicInteger()
        val begun = CountDownLatch(3)
        var done = false
        val land = { _: Box -> Thread.sleep(20); asked.incrementAndGet(); begun.countDown(); 0 }
        onMain { desk.start(land, { ask -> repeat(100) { ask(box) } }) { done = true } }
        assertTrue(begun.await(10, TimeUnit.SECONDS))
        val had = onMain { assertTrue(desk.stop()); asked.get() }
        assertTrue("$had questions before the finger had its turn", had < 50)
        Thread.sleep(100)
        onMain { }
        assertTrue("asked on: ${asked.get()} after $had", asked.get() <= had + 1)
        assertFalse(done)
        assertFalse("nothing is left to be begun again", onMain { desk.stop() })
    }

    @Test
    fun onlyTheLandIsAskedOnTheMainThreadAndOnlyTheLastWorkCounts() {
        val found = ArrayList<Int>()
        val ended = CountDownLatch(1)
        val gate = CountDownLatch(1)
        var aside: Thread? = null
        var asking: Thread? = null
        var telling: Thread? = null
        onMain {
            desk.start({ 1 }, { ask -> gate.await(); ask(box) }) { found += it }
            desk.start({ asking = Thread.currentThread(); 7 }, { ask -> aside = Thread.currentThread(); ask(box) + ask(box) }) {
                telling = Thread.currentThread()
                found += it
                ended.countDown()
            }
        }
        assertTrue(ended.await(10, TimeUnit.SECONDS))
        gate.countDown()
        Thread.sleep(50)
        onMain { }
        assertEquals(listOf(14), found)
        assertEquals(hand, asking)
        assertEquals(hand, telling)
        assertTrue(aside !== hand)
    }
}
