package zone.disinfo.wx.map.screen

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainOverTime
import zone.disinfo.wx.map.words.SpotWords
import zone.disinfo.wx.map.words.World

class MapSayingsTest {
    private val zone = ZoneId.of("America/New_York")
    private val at = PlaceClock(zone)
    private val now = ZonedDateTime.of(2024, 1, 9, 8, 31, 0, 0, zone).toEpochSecond().toDouble()

    private fun span(age: Double, moves: Boolean = true) = MapSpan(now, now - age * 60, moves = moves)

    @Test
    fun `the time over the knob is the minute shown, and an old scan says how old it is`() {
        assertEquals("8:31 AM", MapSayings.time(now, span(3.0), at))
        assertEquals("8:55 AM", MapSayings.time(now + 24 * 60, span(3.0), at))
        assertEquals("7:10 AM", MapSayings.time(now - 81 * 60, span(3.0), at))
        assertEquals("08:31", MapSayings.time(now, span(3.0), PlaceClock(zone, ClockFormat.H24)))
        // Nine minutes are not yet worth a word, ten are.
        assertEquals("8:22 AM", MapSayings.time(span(9.0, false).live, span(9.0, false), at))
        val old = span(10.0)
        assertEquals(old.scan!!, old.live, 0.0)
        assertEquals("8:21 AM, 10 min old", MapSayings.time(old.live, old, at))
        assertEquals("6:31 AM, 2 h old", MapSayings.time(span(120.0).live, span(120.0), at))
        // Another minute of old scans is only that minute; a line above the scale tells the age then.
        assertEquals("7:31 AM", MapSayings.time(now - 3600, span(17.0), at))
    }

    @Test
    fun `the ear hears what is seen, what is told and what is old`() {
        val minute = now.toLong()
        assertEquals("Now, 8:31 AM", MapSayings.spoken(true, minute, span(3.0), at))
        assertEquals("8:55 AM, forecast", MapSayings.spoken(false, minute + 24 * 60, span(3.0), at))
        assertEquals("8:01 AM, radar", MapSayings.spoken(false, minute - 1800, span(3.0), at))
        assertEquals("Radar at 8:14 AM, 17 minutes old", MapSayings.spoken(true, minute, span(17.0), at))
        assertEquals("Now, no radar", MapSayings.spoken(true, minute, MapSpan(now, null), at))
        assertEquals(listOf("89 min", "2 h", "47 h", "2 days"), listOf(89, 90, 2840, 2900).map { MapSayings.age(it * 60.0) })
    }

    @Test
    fun `nothing is said while all is well, and one short line when something is not`() {
        fun say(change: MapSayings.Trouble.() -> MapSayings.Trouble) = MapSayings.notice(MapSayings.Trouble(span = span(3.0)).change())?.text
        assertNull(say { this })
        // An old scan says so over the knob, and then there is no word of a forecast that nobody awaits.
        assertNull(say { copy(span = span(20.0, moves = false)) })
        val lines = listOf(
            say { copy(offline = true, saved = "Tue 8:20 AM", bare = true) } to "Offline, saved Tue 8:20 AM",
            // A list without a picture on the glass is no saved radar.
            say { copy(offline = true, saved = "Tue 8:20 AM", empty = true) } to "Offline, no radar saved here",
            say { copy(offline = true, empty = true) } to "Offline, no radar saved here",
            say { copy(offline = true, empty = true, waiting = true) } to "Offline",
            // The connection goes while the map is open: its pictures are there and stay.
            say { copy(offline = true) } to "Offline",
            say { copy(offline = true, span = span(23.0)) } to "Offline",
            say { copy(offline = true, span = span(23.0), aside = true, newest = "8:08 AM") } to "Offline, newest radar 8:08 AM",
            say { copy(missed = true) } to "The radar cannot be reached",
            say { copy(missed = true, span = span(23.0)) } to "The radar cannot be reached",
            say { copy(server = MapRain.Trouble.OUT_OF_REACH, empty = true) } to "The radar cannot be reached",
            say { copy(server = MapRain.Trouble.OTHER_SOURCE) } to "Only the plain radar can be had, under \u00a9",
            say { copy(empty = true, waiting = true) } to "The radar is on its way",
            say { copy(empty = true) } to "No radar picture",
            say { copy(bare = true) } to "The land could not be loaded",
            say { copy(sight = MapSayings.Sight.BLIND) } to "No radar here",
            say { copy(sight = MapSayings.Sight.COMING) } to "The radar is on its way",
            say { copy(span = span(3.0, moves = false), frost = true) } to "No movement known yet, so no forecast",
            say { copy(warnings = "8:05 AM") } to "Warnings as of 8:05 AM",
            say { copy(warnings = "") } to "Warnings cannot be had now",
            say { copy(frost = true) } to "Some of this may be sleet or freezing rain",
        )
        for ((said, meant) in lines) assertEquals(meant, said)
        assertTrue(lines.all { it.second.length <= 44 })
    }

    @Test
    fun `wherever the knob is, an old radar says so`() {
        val span = span(40.0)
        fun said(shown: Double): String {
            val aside = kotlin.math.abs(shown - span.scan!!) >= 60
            return MapSayings.time(shown, span, at) + "; " + MapSayings.notice(MapSayings.Trouble(span = span, aside = aside, newest = "7:51 AM"))?.text
        }
        assertEquals("7:51 AM, 40 min old; null", said(span.scan!!))
        assertEquals("7:49 AM; Newest radar 7:51 AM, 40 min old", said(span.scan - 120))
        assertEquals("7:21 AM; Newest radar 7:51 AM, 40 min old", said(span.scan - 1800))
        // The ear is not told its age again with every minute.
        fun heard(age: Double) = MapSayings.notice(MapSayings.Trouble(span = span(age), aside = true, newest = "7:51 AM"))!!.spoken
        assertEquals("The newest radar is of 7:51 AM", heard(40.0))
        assertEquals(heard(40.0), heard(41.0))
        // A fresh one has nothing to say of itself.
        assertNull(MapSayings.notice(MapSayings.Trouble(span = span(3.0), aside = true, newest = "8:28 AM")))
    }

    @Test
    fun `a touched spot names its warning and until when it holds`() {
        val today = (now * 1000).toLong()
        val until = now.toLong() + 44 * 60
        assertEquals("Flash Flood Warning until 9:15 AM", MapSayings.warning("Flash Flood Warning", until, today, at))
        assertEquals("Flood Watch until Wed 9:15 AM", MapSayings.warning("Flood Watch", until + 86_400, today, at))
        assertEquals("Flood Watch", MapSayings.warning("Flood Watch", 0, today, at))
        assertEquals("Flood Watch until 09:15", MapSayings.warning("Flood Watch", until, today, PlaceClock(zone, ClockFormat.H24)))
        val says = SpotWords("Rain", "Flash Flood Warning until 9:15 AM", 2, PrecipKind.RAIN)
        assertEquals("At this spot: Rain. Flash Flood Warning until 9:15 AM.", MapSayings.reading(says))
    }

    @Test
    fun `ground without radar and ground still to come are not dry`() {
        val camera = Camera(World.x(-84.4), World.y(33.8), 9.0, 412f, 725f)
        fun rain(seen: (Double) -> Boolean, asked: (Double) -> Boolean) = object : RainOverTime {
            override val from = 0L
            override val lastScan = 0L
            override val until = 0L
            override val revision = 0L
            override fun strength(x: Double, y: Double, at: Long) = if (seen(x)) 0f else Float.NaN
            override fun asked(x: Double, y: Double, at: Long) = asked(x)
        }
        val mid = camera.x
        assertEquals(MapSayings.Sight.WHOLE, MapSayings.sight(rain({ true }, { true }), camera, 0))
        assertEquals(MapSayings.Sight.BLIND, MapSayings.sight(rain({ false }, { true }), camera, 0))
        assertEquals(MapSayings.Sight.COMING, MapSayings.sight(rain({ false }, { false }), camera, 0))
        // A corner without radar is told by the ruling of the paint alone.
        assertEquals(MapSayings.Sight.WHOLE, MapSayings.sight(rain({ it > mid - .0002 }, { true }), camera, 0))
        assertEquals(MapSayings.Sight.BLIND, MapSayings.sight(rain({ it > mid + .0002 }, { true }), camera, 0))
    }
}
