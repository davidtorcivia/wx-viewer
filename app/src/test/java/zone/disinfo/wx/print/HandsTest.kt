package zone.disinfo.wx.print

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsTest {
    @Test
    fun cuttersAreSharedWhileOpenAndAllClosedAtTheEnd() {
        val made = CountedCutters()
        val pool = Executors.newFixedThreadPool(3)
        try {
            Cutters(made).use { cutters ->
                pool.all(List(60) { { cutters.lend { Thread.sleep(1) } } })
                assertTrue("${made.made.get()} for three threads", made.made.get() in 1..3)
                assertEquals("none is closed while the print goes on", 0, made.closed.get())
            }
        } finally {
            pool.shutdown()
        }
        assertEquals(made.made.get(), made.closed.get())
    }

    @Test
    fun aCutterStillOutWhenThePrintIsGivenUpIsClosedWhenItComesBack() {
        val made = CountedCutters()
        val cutters = Cutters(made)
        val out = CountDownLatch(1)
        val back = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val job = pool.submit(Callable { cutters.lend { out.countDown(); back.await(10, TimeUnit.SECONDS) } })
            assertTrue(out.await(10, TimeUnit.SECONDS))
            cutters.close()
            assertEquals("it is still in use", 0, made.closed.get())
            back.countDown()
            assertTrue(job.get(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdown()
        }
        assertEquals(1, made.closed.get())
    }

    @Test
    fun resultsKeepTheirOrderAndAFailureItsType() {
        val pool = Executors.newFixedThreadPool(3)
        try {
            for (p in listOf(null, pool)) {
                assertEquals((0..20).toList(), p.all(List(21) { { it } }))
                assertThrows(ChipRefused::class.java) { p.all(listOf({ 1 }, { throw ChipRefused("no") })) }
            }
        } finally {
            pool.shutdown()
        }
    }
}
