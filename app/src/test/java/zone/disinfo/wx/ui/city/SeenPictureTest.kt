package zone.disinfo.wx.ui.city

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.NumberSeat
import zone.disinfo.wx.sheet.SceneInks

/** The picture of the last time, with which a page begins. */
class SeenPictureTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val folder get() = File(temporary.root, "seen")
    private var now = 1_800_000_000_000L
    private fun shelf(most: Int = 40) = SeenShelf(folder, most) { now }
    private val key = SeenKey(42.36, -71.06, 1080, 2340, DayPart.Day, Weather.Few)
    private val look = SeenLook(true, NumberSeat(null, 380.0, 210.5, 86.0), SceneInks(-1, -2, -3, -4), true)
    private val picture = ByteArray(5000) { (it * 7).toByte() }

    @Test
    fun aPictureComesBackWithAllThatTheWordsMustKnow() {
        shelf().keep(key, look, picture)
        val (told, bytes) = shelf().take(key)!!
        assertArrayEquals(picture, bytes)
        assertEquals(SceneInks(-1, -2, -3, -4), told.inks(5f, null))
        assertTrue(told.beam && told.isTopPale(0f, null))
        assertEquals(listOf(null, 380.0, 210.5, 86.0), told.seat!!.run { listOf(left, right, top, height) })
    }

    @Test
    fun onlyTheRightPlaceLightWeatherAndGlassCount() {
        shelf().keep(key, look, picture)
        for (other in listOf(key.copy(lat = 40.71), key.copy(width = 1200), key.copy(part = DayPart.Night), key.copy(weather = Weather.Rain))) assertNull("$other", shelf().take(other))
        assertFalse("the name tells where somebody lives", Regex("42|71").containsMatchIn(key.name.substringAfter('_')) || key.name.contains("42.36"))
    }

    @Test
    fun beforeTheForecastIsThereTheNewestOfThatLightDoes() {
        shelf().keep(key, look, picture)
        now += 60_000
        shelf().keep(key.copy(weather = Weather.Rain), look, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), shelf().take(key.copy(weather = null))!!.second)
        assertNull(shelf().take(key.copy(weather = null, part = DayPart.Dusk)))
    }

    @Test
    fun whatIsOldOrBrokenIsThrownAway() {
        shelf().keep(key, look, picture)
        assertTrue(shelf().isFresh(key))
        val file = File(folder, key.name)
        file.writeBytes(file.readBytes().copyOf(900))
        file.setLastModified(now)
        assertNull(shelf().take(key))
        assertFalse(file.exists())
        shelf().keep(key, look, picture)
        now += 13 * 86_400_000L
        assertFalse(shelf().isFresh(key))
        assertNull(shelf().take(key))
        assertFalse(file.exists())
    }

    @Test
    fun theyNeverBecomeMany() {
        for (i in 0 until 9) {
            now += 60_000
            shelf(4).keep(key.copy(lat = 30.0 + i), look, picture)
        }
        assertEquals(4, folder.listFiles()!!.size)
        assertNull(shelf(4).take(key.copy(lat = 34.0)))
        assertNotEquals(null, shelf(4).take(key.copy(lat = 38.0)))
    }

    @Test
    fun theLightOfADay() {
        val hours = Hours.of(0.0, List(24) { HourSky(Weather.Clear) }, listOf(DayLight(7.0, 17.0)))
        assertEquals(
            listOf(DayPart.Night, DayPart.Dawn, DayPart.Dawn, DayPart.Day, DayPart.Dusk, DayPart.Dusk, DayPart.Night),
            listOf(3.0, 6.2, 7.9, 12.0, 16.1, 17.8, 19.0).map { DayPart.of(hours, it) },
        )
    }

    /** In Alaska the dusk of June reaches over midnight; in Anchorage too, where the sun is down before it. */
    @Test
    fun aDuskAfterMidnightIsNoNight() {
        fun parts(light: DayLight, vararg at: Double) = Hours.of(0.0, List(24) { HourSky(Weather.Clear) }, listOf(light)).let { h -> at.map { DayPart.of(h, it) } }
        assertEquals(listOf(DayPart.Dusk, DayPart.Dusk, DayPart.Night, DayPart.Dawn, DayPart.Day, DayPart.Dusk), parts(DayLight(2.95, 24.8), 0.0, .5, 1.9, 2.5, 14.0, 23.9))
        assertEquals(listOf(DayPart.Dusk, DayPart.Night, DayPart.Dusk), parts(DayLight(4.33, 23.72), .2, .8, 23.9))
        assertEquals(List(4) { DayPart.Day }, parts(DayLight.always(14.5), 0.0, 2.6, 12.0, 23.9))
    }
}
