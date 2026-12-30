package zone.disinfo.wx.map.screen

import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.hypot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WeatherHttpException
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.paint.CloudSheet
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.JvmMeasure
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta
import zone.disinfo.wx.ui.RadarImageHttpException
import zone.disinfo.wx.ui.RadarPixels
import zone.disinfo.wx.ui.radarGridPart

/** Cloud, snow on the ground, smoke and lightning: when they are offered, what is fetched for them, and what they say. */
class MapLayersTest {
    private val now = 1_800_000_000L
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val inches = UnitPreferences()
    private val metric = UnitPreferences(precipitationUnit = PrecipitationUnit.MM)
    private val meta = RadarGridMeta(-90.0, 40.0, .1, 101, 101, 2.0, "in", false, false)
    private val all = RadarGrid(meta, ByteArray(101 * 101) { 10 })

    private fun frame(minutes: Int, field: String) = RadarFrame(now + minutes * 60, "rrfs", field = "$field/$minutes", fieldName = field, grid = meta)
    private fun sky(minutes: Int) = RadarFrame(now + minutes * 60, RadarFrame.SKY, field = "sky/$minutes")
    private fun clouds(at: RadarBounds, high: (Int, Int) -> Int = { _, _ -> 50 }): CloudSheet {
        val bytes = ByteArray(40 * 40 * 3)
        for (j in 0 until 40) for (i in 0 until 40) high(i, j).let { h ->
            bytes[(j * 40 + i) * 3] = h.toByte()
            bytes[(j * 40 + i) * 3 + 1] = if (h in 1..254) -1 else 0
            bytes[(j * 40 + i) * 3 + 2] = if (h == 255) -1 else 80
        }
        return CloudSheet(now, RadarPixels(40, 40, 3, bytes, at), null)
    }

    // --- What is offered ---

    @Test
    fun anOldServerIsAskedOnceAnHourAndOffersNothingNew() {
        var asked = 0
        var time = now
        val offer = MapOffer(scope, { asked++; throw if (asked % 2 == 0) WeatherHttpException(404, "") else RadarImageHttpException(400) }, { time }, {})
        offer.look(RadarBounds(-90.0, 30.0, -80.0, 40.0))
        assertEquals(listOf(MapLayer.RAIN, MapLayer.WIND, MapLayer.TEMPERATURE), offer.offered(MapLayer.RAIN))
        offer.refresh()
        assertEquals(4, asked)
        time += 3000
        offer.refresh()
        assertEquals(4, asked)
        assertEquals(listOf(MapLayer.RAIN, MapLayer.WIND, MapLayer.TEMPERATURE), offer.offered(MapLayer.RAIN))
        assertEquals(false, offer.has(MapLayer.CLOUD))
        time += 700
        // The one of last time is asked for by itself, so that nobody waits for the others.
        offer.refresh(MapLayer.SMOKE, alone = true)
        assertEquals(5, asked)
        offer.refresh()
        assertEquals(8, asked)
    }

    @Test
    fun aLayerIsOfferedOnlyWhereThereIsSomethingOfIt() {
        val asked = ArrayList<MapLayer>()
        var away = false
        var time = now
        val offer = MapOffer(scope, { l ->
            asked += l
            if (away) throw IOException("away")
            when (l) {
                MapLayer.CLOUD -> MapOffer.NOTHING
                MapLayer.SMOKE -> Something { it.west < -100 }
                else -> Something { true }
            }
        }, { time }, {})
        offer.look(RadarBounds(-90.0, 30.0, -80.0, 40.0))
        assertNull(offer.has(MapLayer.SMOKE))
        // What is on the glass is asked for first.
        offer.refresh(MapLayer.SMOKE)
        assertEquals(MapLayer.SMOKE, asked.first())
        val here = MapLayer.entries - MapLayer.CLOUD - MapLayer.SMOKE
        assertEquals(here, offer.offered(MapLayer.RAIN))
        // The one that is being looked at does not vanish.
        assertEquals(MapLayer.entries - MapLayer.CLOUD, offer.offered(MapLayer.SMOKE))
        // Elsewhere there is smoke, and nobody was asked again.
        offer.look(RadarBounds(-120.0, 30.0, -80.0, 40.0))
        assertEquals(true, offer.has(MapLayer.SMOKE))
        assertEquals(4, asked.size)
        // An empty answer is soon asked for again, the others are not yet.
        time += 130
        offer.refresh()
        assertEquals(MapLayer.CLOUD, asked.last())
        assertEquals(5, asked.size)
        // A server out of reach takes nothing away and gives nothing.
        away = true
        time += 700
        offer.refresh()
        assertEquals(9, asked.size)
        assertEquals(true, offer.has(MapLayer.SNOW))
        assertEquals(false, offer.has(MapLayer.CLOUD))
        val never = MapOffer(scope, { throw WeatherHttpException(503, "") }, { time }, {})
        never.look(RadarBounds(-90.0, 30.0, -80.0, 40.0))
        never.refresh()
        assertNull(never.has(MapLayer.SNOW))
    }

    @Test
    fun someSnowMeansSnowInSight() {
        val bytes = ByteArray(101 * 101)
        bytes[50 * 101 + 50] = 2
        bytes[0] = -128
        val snow = MapOffer.of(RadarGrid(meta, bytes), .5)
        assertTrue(snow.over(RadarBounds(-86.0, 34.0, -84.0, 36.0)))
        assertFalse(snow.over(RadarBounds(-90.0, 38.0, -88.0, 40.0)))
        assertFalse("beyond the sheet", snow.over(RadarBounds(-70.0, 34.0, -68.0, 36.0)))
        assertFalse(MapOffer.of(RadarGrid(meta, bytes), 2.0).over(RadarBounds(-90.0, 30.0, -80.0, 40.0)))
    }

    // --- Finer numbers ---

    @Test
    fun aPartOfASheetIsKnownByWhatTheServerSaysOfIt() {
        val part = radarGridPart(meta, "-86,37,0.05,41,61")!!
        assertEquals(RadarGridMeta(-86.0, 37.0, .05, 41, 61, 2.0, "in", false, false), part)
        for (none in listOf(null, "", "-86,37,0.05,41", "a,b,c,d,e", "-86,37,0,41,61", "-86,37,0.05,-1,61")) assertNull("$none", radarGridPart(meta, none))
    }

    private fun air(layer: MapLayer, cut: (suspend (RadarFrame, AirArea) -> AirPiece?)?, asked: MutableList<String> = ArrayList(), time: () -> Long = { now }): MapAir {
        val air = MapAir(
            scope,
            { field, part, _ -> asked += "$field $part"; RadarFrames(if (field == "sky") listOf(-30, -20, -10).map(::sky) else listOf(0, 60, 120).map { frame(it, field) }) },
            { all }, time, {},
        )
        air.cut = cut
        air.show(layer)
        return air
    }

    @Test
    fun withFinerNumbersThoseAreReadAndWithoutThemTheWholeSheetDoes() {
        val view = RadarBounds(-86.0, 34.0, -84.0, 36.0)
        val asked = ArrayList<AirArea>()
        val lists = ArrayList<String>()
        val fine = air(MapLayer.SNOW, { _, a ->
            asked += a
            AirPiece(near = RadarGrid(meta.copy(west = a.bounds.west, north = a.bounds.north, step = a.step, nx = 81, ny = 81), ByteArray(81 * 81) { 30 }), area = a)
        }, lists)
        // Of the model there is no list of what was measured.
        assertEquals(listOf("snowdep hourly"), lists)
        fine.closer(now.toDouble())
        assertTrue("nobody knows yet where the map is", asked.isEmpty())
        fine.look(view, 6.0)
        fine.closer(now.toDouble())
        assertEquals(listOf(AirArea(RadarBounds(-87.0, 33.0, -83.0, 37.0), .05)), asked)
        assertEquals(15.0, fine.much(-85.0, 35.0, now.toDouble())!!, 1e-6)
        assertEquals("beyond the finer one", 5.0, fine.much(-81.0, 35.0, now.toDouble())!!, 1e-6)
        fine.closer(now.toDouble())
        assertEquals("it is here", 1, asked.size)
        fine.look(view, 7.0)
        fine.closer(now.toDouble())
        assertEquals(.025, asked.last().step, 0.0)
        // From afar the whole sheet is as fine as the glass.
        fine.look(RadarBounds(-95.0, 25.0, -75.0, 45.0), 4.5)
        fine.closer(now.toDouble())
        assertEquals(2, asked.size)

        // A server that cannot cut is asked once and never again.
        var tries = 0
        val old = air(MapLayer.SMOKE, { _, _ -> tries++; null })
        old.look(view, 6.0)
        repeat(3) { old.closer(now.toDouble()) }
        old.look(view, 7.0)
        old.closer(now.toDouble())
        assertEquals(1, tries)
        assertEquals(5.0, old.much(-85.0, 35.0, now.toDouble())!!, 1e-6)

        // One that fails for a piece is not asked for that piece without end.
        tries = 0
        val bad = air(MapLayer.SMOKE, { _, _ -> tries++; throw IOException("busy") })
        bad.look(view, 6.0)
        repeat(3) { bad.closer(now.toDouble()) }
        assertEquals(1, tries)
        assertNotNull(bad.much(-85.0, 35.0, now.toDouble()))

        // The wind is told by the whole sheet, as it was approved.
        val wind = air(MapLayer.WIND, { _, _ -> tries++; null })
        wind.look(view, 6.0)
        wind.closer(now.toDouble())
        assertEquals(1, tries)
    }

    @Test
    fun cloudsAreCutForTheGroundAndTheMinuteOnTheGlassIsFiner() {
        val cuts = ArrayList<Pair<String, AirArea>>()
        val air = air(MapLayer.CLOUD, { f, a -> cuts += f.key to a; AirPiece(clouds = clouds(a.bounds), area = a) })
        // Before the map has a size nothing is fetched, and nothing is said.
        assertTrue(cuts.isEmpty())
        assertNull(air.cloud(-85.0, 35.0, now - 600.0))
        val view = RadarBounds(-94.0, 26.0, -76.0, 44.0)
        air.look(view, 4.5)
        assertEquals(listOf("sky/-10", "sky/-20", "sky/-30"), cuts.map { it.first })
        assertEquals(1, cuts.map { it.second }.distinct().size)
        assertEquals(100.0, air.cloud(-85.0, 35.0, now - 600.0)!!, 1e-6)
        assertEquals("Overcast" to null, air.words(-85.0, 35.0, now - 600.0, inches))
        air.closer(now - 600.0)
        assertEquals("sky/-10", cuts.last().first)
        assertTrue(cuts.last().second.step < cuts.first().second.step)
        air.closer(now - 600.0)
        assertEquals(4, cuts.size)
        // A small move finds the same pictures; a long one others, and for all three.
        air.look(RadarBounds(-93.8, 26.1, -75.8, 44.1), 4.5)
        assertEquals(4, cuts.size)
        air.look(RadarBounds(-114.0, 26.0, -96.0, 44.0), 4.5)
        assertEquals(7, cuts.size)
        // No hour to come, and a picture of ten minutes ago is news.
        val span = air.span(now.toDouble())
        assertTrue(span.fresh && !span.tells && span.live == now - 600.0)
    }

    @Test
    fun whereNoSatelliteLooksNothingIsAskedAndNothingIsClaimed() {
        var cuts = 0
        val air = air(MapLayer.CLOUD, { _, a -> cuts++; AirPiece(clouds = clouds(a.bounds), area = a) })
        air.look(RadarBounds(0.0, 45.0, 10.0, 55.0), 5.0)
        assertEquals(0, cuts)
        assertTrue(air.whole)
        assertNull(air.words(5.0, 50.0, now - 600.0, inches))
        // Back where they do.
        air.look(RadarBounds(-90.0, 30.0, -80.0, 40.0), 5.0)
        assertEquals(3, cuts)
    }

    @Test
    fun aCutOfTheCloudsStaysWithinWhatThereIsAndWithinItsSize() {
        for ((view, zoom) in listOf(RadarBounds(-140.0, 10.0, -60.0, 60.0) to 3.0, RadarBounds(-94.0, 26.0, -76.0, 44.0) to 4.5, RadarBounds(-78.0, 37.0, -77.0, 38.5) to 9.0)) for (fine in listOf(false, true)) {
            val a = AirPlan.sky(view, zoom, fine)!!
            assertTrue(a.step in 1.0..64.0 && a.step % 1 == 0.0)
            val cells = maxOf(a.bounds.east - a.bounds.west, a.bounds.north - a.bounds.south) / .025 / a.step
            assertTrue("$cells", cells <= if (fine) 1000 else 400)
            assertTrue(a.bounds.west >= -134 && a.bounds.east <= -61 && a.bounds.south >= 21 && a.bounds.north <= 53)
            assertTrue(AirPlan.serves(a, a, view))
        }
        assertNull(AirPlan.sky(RadarBounds(0.0, 45.0, 10.0, 55.0), 5.0, true))
        assertNull("more than the server cuts", AirPlan.near(RadarBounds(-90.0, 30.0, -80.0, 34.0), 6.0))
    }

    // --- What they say ---

    @Test
    fun theSkyIsToldInFiveWords() {
        assertEquals(listOf("Clear", "Mostly clear", "Partly cloudy", "Mostly cloudy", "Overcast"), listOf(7.9, 8.0, 30.0, 60.0, 88.0).map(SkyWords::word))
        // Half of the sky is cloud; and where nothing was seen nothing is told.
        val at = RadarBounds(-90.0, 34.0, -88.0, 36.0)
        val half = clouds(at) { i, _ -> if (i < 20) 50 else 0 }
        assertEquals(100.0, half.share(-89.6, 35.0)!!, 1e-6)
        assertEquals(0.0, half.share(-88.4, 35.0)!!, 1e-6)
        assertEquals(50.0, half.share(-89.0, 35.0)!!, 13.0)
        assertTrue(half.ink(-89.5, 35.0)!! > .33)
        assertEquals(0.0, half.ink(-88.5, 35.0)!!, 0.0)
        val blind = clouds(at) { _, _ -> 255 }
        assertNull(blind.share(-89.0, 35.0))
        assertNull(blind.ink(-89.0, 35.0))
        assertNull(half.share(-70.0, 35.0))
    }

    @Test
    fun wordsOfTheSkyStandWhereItIsTheSameAllRound() {
        val camera = Camera(.27, .39, 6.0, 412f, 892f)
        val words = AirWords(JvmMeasure)
        val name = Box(60f, 180f, 160f, 200f)
        // Cloud above, clear below, and nothing known at the foot.
        fun share(x: Float, y: Float) = if (y > 760) null else if (y < 400) 95.0 else 0.0
        fun set(roads: (Box) -> Int = { 0 }) = SkyWords.place(camera, words, 1f, listOf(Box(0f, 0f, 412f, 80f)), listOf(name), ::share, roads) { _, _ -> 7 }
        val set = set()
        assertTrue("$set", set.map { it.text }.toSet() == setOf("Overcast", "Clear"))
        val spots = set.map { Triple(it.text, camera.screenX(it.x, it.y), camera.screenY(it.x, it.y)) }
        for ((i, a) in spots.withIndex()) {
            assertEquals(a.first, SkyWords.word(share(a.second, a.third)!!))
            assertTrue(kotlin.math.abs(a.third - 400) > 24 && a.third < 720)
            for (b in spots.take(i)) assertTrue(hypot(a.second - b.second, a.third - b.third) >= if (a.first == b.first) 300 else 190)
        }
        assertTrue(set { 2 }.isEmpty())
    }

    @Test
    fun snowIsToldAsPeopleCountIt() {
        assertEquals("7 in" to null, SnowWords.words(7.2, inches))
        assertEquals("18 cm" to null, SnowWords.words(7.2, metric))
        assertEquals("Under 1 in" to null, SnowWords.words(.6, inches))
        assertEquals("2 cm" to null, SnowWords.words(.6, metric))
        assertEquals("No snow" to null, SnowWords.words(.0, inches))
    }

    /** Until the first sheets are here there is nothing to see: the lists and the two sheets around now come at once, and what is only told of a touched spot after them. */
    @Test
    fun theWindIsThereBeforeItsGustsAndStaysWhenItComesBack() {
        val asked = ArrayList<String>()
        val wait = LinkedHashMap<String, CompletableDeferred<Unit>>()
        suspend fun hold(what: String) {
            asked += what
            CompletableDeferred<Unit>().also { wait[what] = it }.await()
        }
        fun open() = wait.values.toList().also { wait.clear() }.forEach { it.complete(Unit) }
        val wind = RadarGridMeta(-90.0, 40.0, .1, 101, 101, 1.0, "mph", false, true)
        val air = MapAir(
            scope,
            { field, part, _ -> hold("$field $part"); RadarFrames(if (part == "now") listOf(frame(-15, field)) else listOf(frame(45, field), frame(105, field))) },
            { f -> hold(f.field!!); RadarGrid(wind, ByteArray(2 * 101 * 101)) },
            { now }, {},
        )
        air.show(MapLayer.WIND)
        assertEquals(listOf("wind now", "wind hourly"), asked)
        open()
        assertEquals(listOf("wind/-15", "wind/45"), asked.drop(2))
        open()
        val m = air.at(now.toDouble())!!
        assertEquals(listOf(-15, 45), listOf(m.a, m.b!!).map { ((it.time - now) / 60).toInt() })
        assertEquals(listOf("gust now", "gust hourly"), asked.drop(4))
        while (wait.isNotEmpty()) open()
        assertTrue(air.whole && "wind/105" in asked)
        // Another layer and back: what was seen is there at once, and nothing of it is asked for again.
        air.show(MapLayer.TEMPERATURE)
        while (wait.isNotEmpty()) open()
        asked.clear()
        air.show(MapLayer.WIND)
        assertNotNull(air.at(now.toDouble())?.b)
        while (wait.isNotEmpty()) open()
        assertTrue("$asked", asked.isEmpty())
        air.close()
    }

    /** How long it has been snowing is not what is told, but what lies there, and when. */
    @Test
    fun snowSaysForWhichHourItLies() {
        val clock = PlaceClock(ZoneId.of("America/New_York"))
        fun ms(text: String) = ZonedDateTime.of(LocalDateTime.parse(text), clock.zone).toInstant().toEpochMilli()
        val now = ms("2026-01-26T14:10")
        assertEquals("on the ground now", SnowWords.lies(now + 5 * 60_000, now, clock))
        assertEquals("on the ground at 5 PM", SnowWords.lies(ms("2026-01-26T16:50"), now, clock))
        assertEquals("on the ground at Tue 6 AM", SnowWords.lies(ms("2026-01-27T06:10"), now, clock))
        assertEquals("on the ground at 17:00", SnowWords.lies(ms("2026-01-26T17:00"), now, clock.copy(format = ClockFormat.H24)))
    }

    /** The one place where the words of the smoke are held to their numbers. */
    @Test
    fun theWordsOfTheSmokeBeginAtTheirNumbers() {
        val table = listOf(
            9.0 to "Good", 9.1 to "Moderate", 35.4 to "Moderate", 35.5 to "Unhealthy for some", 55.4 to "Unhealthy for some", 55.5 to "Unhealthy",
            125.4 to "Unhealthy", 125.5 to "Very unhealthy", 225.4 to "Very unhealthy", 225.5 to "Hazardous",
        )
        for ((much, word) in table) assertEquals("$much", word, SmokeWords.word(much))
        assertEquals("Very unhealthy" to "166 µg/m³", SmokeWords.words(166.0))
        // The last number of the server's sheet is that or more.
        assertEquals("Hazardous" to "250+ µg/m³", SmokeWords.words(254.0))
        assertEquals("Hazardous, more than 250 micrograms per cubic meter", MapSayings.aloud("Hazardous, 250+ µg/m³"))
    }

    @Test
    fun theStrongestSmokeSaysInWhatItIsCounted() {
        val air = air(MapLayer.SMOKE, null)
        val spots = listOf(World.x(-85.0) to World.y(35.0), World.x(-84.0) to World.y(35.0), World.x(-50.0) to World.y(35.0))
        val marks = Soundings.marks(spots, air, now.toDouble(), 6.0, AirInks.Smoke, SmokeWords.INK, SmokeWords.UNIT, null, SmokeWords::number)
        assertEquals(listOf("5", "5"), marks.map { it.text })
        assertEquals(1, marks.count { it.below == SmokeWords.UNIT })
    }

    // --- Lightning ---

    private val strikes = Strikes.parse(JSONObject("""{"span":300,"frames":[
        {"time":${now - 300},"cells":[[35.01,-85.02],[35.5,-85.0]]},{"time":$now,"cells":[]},
        {"time":${now - 1800},"cells":[[35.2,-84.0],[35.21,-84.0],[35.22,-84.01],[35.2,-84.02],"x",[99]]},{"time":0,"cells":[[1,2]]}]}"""))

    @Test
    fun everyStrokeStandsWhereTheServerSaysItWas() {
        assertEquals(listOf(now - 1800, now - 300, now), strikes.slots.map { it.time })
        assertEquals(6, strikes.count)
        val s = strikes.strokes!!
        assertEquals(6, s.count)
        assertEquals(now, s.time)
        val at = (0 until 6).map { listOf(World.lon(s.x + s.data[it * 3]), World.lat(s.y + s.data[it * 3 + 1]), s.data[it * 3 + 2].toDouble()) }
        val same = at.single { it[2] == -5.0 && it[1] < 35.1 }
        assertEquals(-85.02, same[0], 1e-5)
        assertEquals(35.01, same[1], 1e-5)
        assertSame(s, strikes.strokes)
        assertNull(Strikes(emptyList()).strokes)
        assertEquals(0, Strikes.parse(JSONObject("{}")).count)
        assertTrue(strikes.any(RadarBounds(-86.0, 34.0, -84.5, 36.0), now))
        assertFalse(strikes.any(RadarBounds(-80.0, 34.0, -79.0, 36.0), now))
        assertFalse(strikes.any(RadarBounds(-86.0, 34.0, -84.5, 36.0), now + 9000))
    }

    @Test
    fun lightningSaysHowNearAndHowLongAgo() {
        fun says(lon: Double, lat: Double, time: Long = now, units: UnitPreferences = inches) = strikes.near(lon, lat, time.toDouble())?.let { StrikeWords.words(it, units) }
        assertEquals("Strike 3 mi" to "in the last 10 min", says(-85.02, 35.054))
        assertEquals("Strike 5 km" to "in the last 10 min", says(-85.02, 35.054, units = metric))
        assertEquals("Strike under 1 mi" to "in the last 10 min", says(-85.02, 35.012))
        // An old one, when the young ones were not yet.
        assertEquals("Strike under 1 mi" to "20 min ago", says(-84.0, 35.2, now - 600))
        assertEquals("No strike within 50 mi" to "in the last 10 min", says(-100.0, 35.0))
        assertEquals("No strike within 80 km" to "in the last 10 min", says(-100.0, 35.0, units = metric))
        // Where nobody listens, or since nothing was heard, nothing is claimed.
        assertNull(says(10.0, 50.0))
        assertNull(says(-85.0, 35.0, now + 1000))
        assertNull(Strikes(emptyList()).near(-85.0, 35.0, now.toDouble()))
        assertEquals("Strike 3 miles, in the last 10 min", MapSayings.aloud("Strike 3 mi, in the last 10 min"))
        assertEquals("Strike 1 mile", MapSayings.aloud("Strike 1 mi"))
    }

    @Test
    fun anOldTrailSaysItsAgeBesideIt() {
        val camera = Camera(World.x(-84.0), World.y(35.2), 8.0, 412f, 892f)
        fun set(names: List<Box> = emptyList(), time: Long = now) = StrikeWords.place(strikes, time.toDouble(), camera, AirWords(JvmMeasure), 1f, emptyList(), names) { _, _ -> 7 }
        val one = set().single()
        assertEquals("30 min ago", one.text)
        assertTrue(kotlin.math.abs(camera.screenY(one.x, one.y) - 446) in 15f..45f)
        assertTrue(set(listOf(Box(0f, 300f, 412f, 600f))).isEmpty())
        assertTrue(set(time = now - 900).isEmpty())
    }

    @Test
    fun strokesThatCannotBeHadAreMissedOnlyWhenTheOldOnesAreStale() {
        var fails = false
        var time = now
        var asked = 0
        val keep = MapStrikes(scope, { asked++; if (fails) throw IOException("away") else strikes }, { time }, {})
        keep.refresh()
        keep.refresh()
        assertEquals(1, asked)
        fails = true
        time += 200
        keep.refresh()
        assertTrue(asked == 2 && !keep.missed && keep.strikes === strikes)
        time += 1200
        assertTrue(keep.missed)
    }
}
