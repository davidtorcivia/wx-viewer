package zone.disinfo.wx.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.NetworkAvailability.OFFLINE
import zone.disinfo.wx.data.NetworkAvailability.ONLINE
import zone.disinfo.wx.data.NetworkAvailability.UNKNOWN

class RefreshPaceTest {
    private var now = 1_000_000L
    private val pace = RefreshPace { now }

    private fun answered() {
        pace.ask()
        now += 800
        pace.answer()
    }

    @Test
    fun everyComingBackIsAnOpeningButNeitherTheFirstStartNorATurnOfThePhone() {
        assertNull("the first start asks by itself", pace.comeBack())
        pace.leave()
        now += 1_000
        assertEquals(1_000L, pace.comeBack())
        assertNull("the glass was only exchanged", pace.comeBack())
        pace.leave()
        now += 9 * 3_600_000
        assertEquals(9 * 3_600_000L, pace.comeBack())
    }

    @Test
    fun anOpeningAsksHoweverYoungTheAnswerIsButNotTwice() {
        assertFalse(pace.isJustAsked())
        pace.ask()
        assertTrue("the page and a tap on the widget want the same as the start", pace.isJustAsked())
        now += 800
        pace.answer()
        assertTrue(pace.isJustAsked())
        now += 10_000
        assertFalse("back after some seconds", pace.isJustAsked())
        assertTrue("though the usual round is not due for long", pace.waitMillis() > 4 * 60_000)
    }

    @Test
    fun aRequestThatFailedOrHangsDoesNotStandForAnOpening() {
        pace.ask()
        pace.fail()
        assertFalse(pace.isJustAsked())
        pace.ask()
        now += 14_000
        assertTrue(pace.isJustAsked())
        now += 3_600_000
        assertFalse("it was on its way when the phone fell asleep", pace.isJustAsked())
    }

    @Test
    fun aFailureIsTriedAgainSoonAndAFewTimesAndThenAtTheUsualPace() {
        assertEquals("nobody has asked yet", 0L, pace.waitMillis())
        val waits = List(6) {
            pace.ask()
            pace.fail()
            pace.waitMillis().also { now += it }
        }
        assertEquals(listOf(5_000L, 15_000L, 45_000L, 300_000L, 300_000L, 300_000L), waits)
        answered()
        assertEquals(300_000L, pace.waitMillis())
        now += 100_000
        assertEquals(200_000L, pace.waitMillis())
        pace.ask()
        pace.fail()
        assertEquals("after a good answer the short pauses are there again", 5_000L, pace.waitMillis())
    }

    @Test
    fun anOpeningBeginsTheShortPausesAnew() {
        repeat(5) { pace.ask(); pace.fail() }
        pace.startAfresh()
        pace.ask()
        pace.fail()
        assertEquals(5_000L, pace.waitMillis())
    }

    @Test
    fun withoutANetworkThePhoneTellsWhenToTryAgain() {
        pace.ask()
        pace.fail(isWorthSoon = false)
        assertEquals(300_000L, pace.waitMillis())
        assertTrue(RefreshPace.isWorthAsking(before = ONLINE, next = ONLINE, failedOn = OFFLINE))
        assertTrue(RefreshPace.isWorthAsking(before = OFFLINE, next = ONLINE, failedOn = null))
        assertTrue("now Android has found the net behind it", RefreshPace.isWorthAsking(UNKNOWN, ONLINE, failedOn = UNKNOWN))
        assertFalse("the server fails, and not the network", RefreshPace.isWorthAsking(UNKNOWN, ONLINE, failedOn = ONLINE))
        assertFalse(RefreshPace.isWorthAsking(UNKNOWN, ONLINE, failedOn = null))
        assertTrue("so that the page says it", RefreshPace.isWorthAsking(ONLINE, OFFLINE, failedOn = null))
        assertFalse(RefreshPace.isWorthAsking(OFFLINE, OFFLINE, failedOn = OFFLINE))
        assertFalse("poor Wi-Fi goes to and fro", RefreshPace.isWorthAsking(ONLINE, UNKNOWN, failedOn = ONLINE))
    }

    @Test
    fun anAnswerThatWasCutShortIsAskedForAgainAtOnce() {
        answered()
        pace.cutShort()
        assertFalse("however soon somebody comes back", pace.isJustAsked())
        assertEquals(0L, pace.waitMillis())
        pace.ask()
        assertEquals("one is on its way", Long.MAX_VALUE, pace.waitMillis())
        pace.cutShort()
        pace.answer()
        assertEquals("what came while nobody waited was only the beginning", 0L, pace.waitMillis())
        answered()
        assertEquals(300_000L, pace.waitMillis())
    }

    @Test
    fun aServerInTroubleIsNotAskedForEachThingByItselfAfterEveryPause() {
        val singly = List(6) {
            pace.ask()
            pace.mayAskSingly(503).also { pace.fail(); now += pace.waitMillis() }
        }
        assertEquals("at first, and then at the usual pace", listOf(true, false, false, false, true, true), singly)
        pace.startAfresh()
        assertTrue("somebody opens the app", pace.mayAskSingly(null))
        assertFalse("too many requests", pace.mayAskSingly(429))
    }

    @Test
    fun whoeverWaitsHearsOfEachRequestThatBeginsOrEnds() = runBlocking {
        answered()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { pace.awaitDue() }
        suspend fun isDue(): Boolean { repeat(5) { yield() }; return waiting.isCompleted }
        assertFalse(isDue())
        now += 300_000
        pace.ask()
        assertFalse("one is on its way", isDue())
        pace.answer()
        assertFalse(isDue())
        pace.hold()
        pace.forget()
        withTimeout(5_000) { waiting.join() }
    }
}
