package zone.disinfo.wx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is asked for when somebody opens the app, leaves it, comes back, goes to another place, and when the server fails. */
class OpeningsTest {
    private var now = 1_000_000L
    private val openings = Openings { now }
    private val places = listOf("here", "a", "b", "c").mapIndexed { i, id -> Place(id, id, 40.0 + i, -100.0, isCurrent = i == 0) }
    private val here = places[0]
    private val a = places[1]
    private val b = places[2]
    private val c = places[3]
    private val server = "https://example.org"

    private fun wanted(place: Place) = Wanted(server, place)
    private fun due(shown: Place = here, age: Long? = 60_000) = openings.due(places, shown.id) { age }.map { it.id }

    private fun start() {
        assertNull("the first start asks by itself", openings.comeBack(places))
        openings.owe(places)
        openings.ask(wanted(here))
    }

    private fun answered(shown: Place = here) {
        now += 800
        openings.told(shown.id)
        openings.pace.answer()
    }

    private fun reopen(after: Long, isBuilding: Boolean = false): Long? {
        openings.leave(isBuilding)
        now += after
        return openings.comeBack(places)
    }

    @Test
    fun everyOpeningAsksForThePlaceShownAndForAllOthersHoweverYoungTheyAre() {
        start()
        assertFalse("the page wants the same as the start", openings.needsRequest(wanted(here)))
        answered()
        assertEquals(listOf("a", "b", "c"), due())
        places.forEach { openings.told(it.id) }
        assertEquals(emptyList<String>(), due())
        assertFalse(openings.isOwed(places, here.id))
        assertEquals(20_000L, reopen(after = 20_000))
        assertTrue(openings.needsRequest(wanted(here)))
        assertEquals(listOf("a", "b", "c"), due())
        assertNull("a turn of the phone is no opening", openings.comeBack(places))
    }

    @Test
    fun withoutAnOpeningOnlyWhatIsFiveMinutesOldIsDue() {
        start()
        places.forEach { openings.told(it.id) }
        assertEquals(emptyList<String>(), due(age = 299_000))
        assertEquals(listOf("a", "b", "c"), due(age = 300_000))
        assertEquals("nothing is saved of them", listOf("a", "b", "c"), due(age = null))
    }

    @Test
    fun whoLeavesWhileTheServerIsStillMakingTheForecastGetsTheRestAtTheNextOpening() {
        start()
        assertTrue("somebody looks on", openings.waitsForRest())
        answered()
        assertNotNull(reopen(after = 1_000, isBuilding = true))
        assertTrue("though the last request was a second ago", openings.needsRequest(wanted(here)))
        openings.ask(wanted(here))
        assertFalse(openings.needsRequest(wanted(here)))
    }

    @Test
    fun aBeginningThatComesWhenNobodyLooksIsNotWaitedFor() {
        start()
        openings.leave(isBuilding = false)
        assertFalse(openings.isInFront)
        assertFalse(openings.waitsForRest())
        answered()
        now += 1_000
        openings.comeBack(places)
        assertTrue(openings.isInFront)
        assertTrue(openings.needsRequest(wanted(here)))
    }

    @Test
    fun anotherPlaceIsAskedForAndTheOneLeftStillOwesItsTemperature() {
        start()
        // Before the first answer somebody goes on to the next page.
        assertTrue(openings.needsRequest(wanted(a)))
        openings.ask(wanted(a))
        assertEquals(listOf("here", "b", "c"), due(shown = a))
        answered(a)
        assertEquals("and it is not asked twice", listOf("b", "c"), due(shown = here).filter { it != "here" })
        assertTrue("another server has another weather", openings.needsRequest(Wanted("https://example.com", a)))
    }

    @Test
    fun aFixSomeMetresOnWantsTheSameWeatherAndOneInTheNextTownDoesNot() {
        start()
        assertFalse(openings.needsRequest(wanted(here.copy(lat = here.lat + .002))))
        assertTrue(openings.needsRequest(wanted(here.copy(lat = here.lat + .2))))
    }

    @Test
    fun whoWasAskedInVainIsLeftInPeaceForSomeMinutesAndAskedAtOnceWhenTheServerIsBack() {
        start()
        openings.told(b.id)
        openings.failed(a.id)
        openings.failed(c.id)
        assertFalse(openings.isOwed(places, here.id))
        assertEquals("not with every turn to another place", emptyList<String>(), due(age = 3_600_000).filter { it != "b" })
        now += 150_000
        assertEquals("with the next round", listOf("a", "b", "c"), due(age = 3_600_000))
        openings.failed(a.id)
        openings.forgive()
        assertEquals("the network is there again", listOf("a", "c"), due())
        openings.failed(a.id)
        reopen(after = 1_000)
        assertEquals("and so for each opening", listOf("a", "b", "c"), due())
    }

    @Test
    fun withoutAPlaceTheNextOneIsAskedForAtOnce() {
        start()
        answered()
        openings.ask(null)
        assertTrue(openings.needsRequest(wanted(here)))
        assertTrue(openings.needsRequest(null))
        assertEquals(0L, openings.pace.waitMillis())
    }
}
