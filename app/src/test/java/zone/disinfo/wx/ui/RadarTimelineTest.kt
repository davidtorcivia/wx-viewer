package zone.disinfo.wx.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.UnitPreferences

class RadarTimelineTest {
    private val h12 = UnitPreferences()
    private val h24 = UnitPreferences(clockFormat = ClockFormat.H24)

    /** 2026-12-22 21:00 UTC, a Tuesday. */
    private val scan = 1_797_973_200L

    private val radar =
        (20 downTo 1).map { RadarFrame(scan - it * 360, "mrms") } +
            RadarFrame(scan, "mrms") +
            (6..60 step 6).map { RadarFrame(scan + it * 60, "mrms", leadMinutes = it) }

    private fun model(time: Long, source: String = "rrfs") =
        RadarFrame(time, source, field = "tmp/$source/$time", fieldName = "tmp", cycle = "12", forecastHour = 9)

    @Test
    fun radarSplitsAtTheLastScanAndPlacesNowBetweenFrames() {
        val line = radarTimeline(radar, scan + 180, "UTC", h12)!!
        assertEquals(20f / 30, line.observedEnd, .0001f)
        assertEquals(20.5f / 30, line.now!!, .0001f)
        assertEquals("7:00 PM", line.start)
        assertEquals("10:00 PM", line.end)
    }

    /** The rail as the server fills it. RadarPlaybackPreviewTest puts its finger on these places. */
    @Test
    fun theForecastHasOnlyTheLastSeventhOfTheLiveRail() {
        val live = (59 downTo 0).map { RadarFrame(scan - it * 120, "mrms") } +
            (6..60 step 6).map { RadarFrame(scan + it * 60, "mrms", leadMinutes = it) }
        fun at(part: Float) = live[(part * live.lastIndex).toInt()]
        val line = radarTimeline(live, scan + 138, "UTC", h12)!!
        assertEquals(59f / 69, line.observedEnd, .0001f)
        // Where the finger came to rest in the run of 2 January 2027: on "Now", between the last scan and the first forecast.
        assertEquals(.860628f, line.now!!, .00001f)
        assertEquals("OBSERVED", radarFrameKind(at(.82f), scan + 138))
        assertEquals("OBSERVED", radarFrameKind(at(.85f), scan + 138))
        assertEquals("FORECAST +34m", radarFrameKind(at(.95f), scan + 138))
    }

    @Test
    fun aDelayedFeedHasNoNowAndNamesItsLatestScan() {
        val line = radarTimeline(radar.filter { it.observed }, scan + 3_600, "UTC", h24)!!
        assertNull(line.now)
        assertEquals(1f, line.observedEnd, 0f)
        assertEquals("19:00", line.start)
        assertEquals("Latest 21:00", line.end)
    }

    @Test
    fun longModelRunsAreAllForecastAndNameTheDay() {
        val frames = (0..36).map { model(scan + it * 3_600L) }
        val line = radarTimeline(frames, scan + 1_800, "UTC", h12)!!
        assertEquals(0f, line.observedEnd, 0f)
        assertEquals(.5f / 36, line.now!!, .0001f)
        assertEquals("Tue 9 PM", line.start)
        assertEquals("Thu 9 AM", line.end)
        assertEquals("Thu 09:00", radarTimeline(frames, scan, "UTC", h24)!!.end)
        assertNull("Nothing to scrub", radarTimeline(frames.take(1), scan, "UTC", h12))
    }

    @Test
    fun nowAtEitherEndStaysOnTheRail() {
        assertEquals(0f, radarTimeline(radar, radar.first().time, "UTC", h12)!!.now!!, 0f)
        assertEquals(1f, radarTimeline(radar, radar.last().time, "UTC", h12)!!.now!!, 0f)
    }

    @Test
    fun everyFrameSaysWhetherItWasObservedOrForecast() {
        assertEquals("OBSERVED", radarFrameKind(RadarFrame(scan, "mrms"), scan + 240))
        assertEquals("OBSERVED", radarFrameKind(RadarFrame(scan, "mrms", satellite = true), scan))
        assertEquals("OBSERVED", radarFrameKind(model(scan, "rtma"), scan + 240))
        val hour = RadarFrame(scan + 3_600, "mrms", leadMinutes = 60)
        assertEquals("The lead counts from the present, not the scan", "FORECAST +56m", radarFrameKind(hour, scan + 240))
        assertEquals("FORECAST", radarFrameKind(hour))
        assertEquals("FORECAST", radarFrameKind(hour, scan + 3_700))
        // The run's own forecast hour (9) is not a lead from now.
        assertEquals("FORECAST +5h", radarFrameKind(model(scan + 5 * 3_600), scan))
        assertEquals("FORECAST", radarFrameKind(model(scan), scan + 600))
        assertEquals("FORECAST", radarFrameKind(model(scan - 3_600), scan))
    }

    @Test
    fun clockFollowsTheChosenFormat() {
        assertEquals("9:00 PM UTC", radarClock(scan, "UTC", h12))
        assertEquals("Tue 9:00 PM UTC", radarClock(scan, "UTC", h12, weekday = true))
        assertEquals("21:00 UTC", radarClock(scan, "UTC", h24))
        assertEquals("Tue 16:00 EST", radarClock(scan, "America/New_York", h24, weekday = true))
    }

    @Test
    fun awayMeansOffTheMiddleOfTheMapAtTheCurrentZoom() {
        val place = Place("nyc", "New York, NY", 40.7128, -74.006)
        assertFalse(radarAwayFrom(place, place.lat, place.lon, 7.6))
        assertFalse(radarAwayFrom(place, place.lat + .05, place.lon, 7.6))
        assertTrue(radarAwayFrom(place, 31.0, -99.0, 7.6))
        assertTrue("The same drift matters once zoomed in", radarAwayFrom(place, place.lat + .05, place.lon, 11.0))
        assertFalse("The antimeridian is not far away", radarAwayFrom(place.copy(lon = 179.99), place.lat, -179.99, 7.6))
    }

    @Test
    fun recenterNamesThePlace() {
        assertEquals("Back to New York", radarRecenterLabel(Place("nyc", "New York, NY", 40.7, -74.0)))
        assertEquals("Back to your location",
            radarRecenterLabel(Place("here", "Current location", 40.7, -74.0, isCurrent = true)))
    }
}
