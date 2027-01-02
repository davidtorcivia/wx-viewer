package zone.disinfo.wx.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.keepingNewerFix
import zone.disinfo.wx.unexpired

class CurrentPlaceTest {
    private val hoboken = Place("here", "Hoboken, New Jersey", 40.7440, -74.0324, true, 1_000)

    @Test
    fun aFixInTheSameTownKeepsItsNameAndAFarOneLosesIt() {
        val nearby = currentPlace(40.7501, -74.0260, 2_000, hoboken)
        assertEquals("Hoboken, New Jersey", nearby.name)
        assertEquals(40.7501, nearby.lat, 0.0)
        assertEquals(2_000, nearby.updatedAt)
        assertEquals(UNNAMED_CURRENT_PLACE, currentPlace(45.6770, -111.0429, 2_000, hoboken).name)
        assertEquals(UNNAMED_CURRENT_PLACE, currentPlace(40.7440, -74.0324, 2_000, null).name)
    }

    @Test
    fun anOpeningTakesTheNewestFixAndAsksOnlyIfThatIsTooOld() {
        val now = 1_768_057_200_000L
        fun ago(minutes: Int) = now - minutes * 60_000L
        fun does(saved: Long?, known: Long?) = FixAtOpening.of(saved, known, now)
        assertEquals("the phone was in a car since", FixAtOpening(true, false, false), does(ago(20), ago(1)))
        assertEquals("nothing newer is there", FixAtOpening(false, true, true), does(ago(10), ago(10)))
        assertEquals("newer, and still not new", FixAtOpening(true, true, true), does(ago(10), ago(5)))
        assertEquals("back after seconds", FixAtOpening(false, false, false), does(ago(1), ago(8)))
        assertEquals("hours ago: whoever can tell is asked", FixAtOpening(false, true, false), does(ago(300), null))
        assertEquals(FixAtOpening(false, true, false), does(null, null))
        assertEquals("a clock that was wrong", FixAtOpening(true, false, false), does(now + 3_600_000, ago(1)))
        assertEquals(FixAtOpening(false, false, false), does(ago(1), now + 3_600_000))
    }

    @Test
    fun anOpeningOnTheSameSpotDoesNotAskForItsNameAgain() {
        fun at(lat: Double, name: String = "Hoboken, New Jersey") = Place("here", name, lat, -74.0324, true, 5_000)
        assertTrue("nobody has asked since the start", needsName(at(40.7440), null))
        assertFalse(needsName(at(40.7445), at(40.7440)))
        assertTrue("a kilometre on may be the next town", needsName(at(40.7530), at(40.7440)))
        assertTrue(needsName(at(40.7440, UNNAMED_CURRENT_PLACE), at(40.7440)))
    }

    @Test
    fun distanceHoldsAtHighLatitudeAndAcrossTheAntimeridian() {
        fun at(lat: Double, lon: Double) = Place("p", "p", lat, lon)
        // 0.03 degrees of longitude is 3.3 km at the equator and 1.1 km at 70 north.
        assertFalse(isSamePlace(at(0.0, 10.0), at(0.0, 10.03)))
        assertTrue(isSamePlace(at(70.0, 10.0), at(70.0, 10.03)))
        assertTrue(isSamePlace(at(-17.0, 179.995), at(-17.0, -179.995)))
    }

    @Test
    fun savingASwitchKeepsANewerBackgroundFix() {
        val mine = AppSettings(currentPlace = hoboken, locationEnabled = true)
        val newer = hoboken.copy(lat = 39.0, updatedAt = 5_000)
        assertEquals(newer, mine.keepingNewerFix(newer, now = 6_000).currentPlace)
        assertEquals(hoboken, mine.keepingNewerFix(hoboken.copy(updatedAt = 500), 6_000).currentPlace)
        // Renaming keeps the same measurement time, so the edited copy wins.
        val renamed = hoboken.copy(name = "Home")
        assertEquals(renamed, mine.copy(currentPlace = renamed).keepingNewerFix(hoboken).currentPlace)
        // A clock that once ran fast must not pin a position for good.
        assertEquals(hoboken, mine.keepingNewerFix(newer, now = 4_000).currentPlace)
        // Turning location off removes the position for real.
        val off = mine.copy(locationEnabled = false, currentPlace = null)
        assertEquals(null, off.keepingNewerFix(newer, 6_000).currentPlace)
    }

    @Test
    fun warningsLeaveAtTheirExpiryAndUndatedOnesStay() {
        fun warning(id: String, expires: Long?) = OfficialAlert(id, id, "", "Severe", expires)
        val warnings = listOf(warning("past", 999), warning("now", 1_000), warning("later", 1_001),
            warning("undated", null))
        assertEquals(listOf("later", "undated"), warnings.unexpired(1_000).map { it.id })
    }
}
