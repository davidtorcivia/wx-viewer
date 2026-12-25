package zone.disinfo.wx.sheet

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.WeatherHour
import zone.disinfo.wx.sheet.SheetPicture.Bare
import zone.disinfo.wx.sheet.SheetPicture.Clear
import zone.disinfo.wx.sheet.SheetPicture.Fog
import zone.disinfo.wx.sheet.SheetPicture.Grey
import zone.disinfo.wx.sheet.SheetPicture.Low
import zone.disinfo.wx.sheet.SheetPicture.Night
import zone.disinfo.wx.sheet.SheetPicture.Snow
import zone.disinfo.wx.sheet.SheetPicture.Storm
import zone.disinfo.wx.ui.city.SkyRule
import zone.disinfo.wx.ui.webSunAltitude

class SheetChoiceTest {
    private val july = LocalDate.of(2026, 7, 10)
    private val january = LocalDate.of(2026, 1, 10)
    private val winter = setOf(11, 12, 1, 2, 3, 4)

    private fun hour(
        weather: Weather?, sun: Double? = 40.0, date: LocalDate? = july, amount: Double = .6, cloud: Double? = null, depth: Double? = null, isDay: Boolean? = null, wind: Double? = null, gust: Double? = null,
        from: Double? = null,
    ) = ToldHour(weather?.let { HourSky(it, amount, wind) }, date, cloud, depth, sun, isDay, gust, from)

    private fun look(hour: ToldHour, there: Set<SheetPicture> = SheetPicture.entries.toSet()) = checkNotNull(SheetChoice.hour(hour, winter, there))

    private fun picture(hour: ToldHour) = look(hour).picture

    private fun pictures(hours: List<ToldHour>) = SheetChoice.hours(hours, winter).map { it.picture }

    @Test
    fun weatherFirstThenTheHourThenTheSeason() {
        for (w in listOf(Weather.Thunder, Weather.Rain, Weather.Drizzle)) for (sun in listOf(50.0, 5.0, -20.0)) for (date in listOf(july, january)) assertEquals("$w", Storm, picture(hour(w, sun, date)))
        for (w in listOf(Weather.Snow, Weather.Ice, Weather.Snowy)) assertEquals("$w", Snow, picture(hour(w)))
        for (w in listOf(Weather.Fog, Weather.Smoke)) assertEquals("$w", Fog, picture(hour(w)))
        for (w in listOf(Weather.Clear, Weather.Few, Weather.Wind, Weather.Heat)) {
            assertEquals("$w", listOf(Clear, Clear, Low, Low, Night), listOf(60.0, 12.1, 12.0, 0.0, -.1).map { picture(hour(w, it)) })
            assertEquals("$w", listOf(Bare, Low, Night), listOf(20.0, 5.0, -20.0).map { picture(hour(w, it, january)) })
        }
        assertEquals(listOf(Grey, Bare), listOf(july, january).map { picture(hour(Weather.Overcast, date = it)) })
        assertEquals("a closed sky hides a low sun", Grey, picture(hour(Weather.Overcast, 5.0)))
        assertEquals("cloud after dark is the day through the night's inks", Grey, picture(hour(Weather.Overcast, -30.0)))
    }

    @Test
    fun whatFallsFallsByItsAmount() {
        fun fall(w: Weather, amount: Double) = look(hour(w, amount = amount)).run { fall to strength }
        assertEquals(SheetFall.Rain to 1f, fall(Weather.Rain, 1.0))
        assertEquals(SheetFall.Snow to 1f, fall(Weather.Snow, 1.0))
        assertTrue("light rain is less", fall(Weather.Drizzle, 1.0).second < fall(Weather.Rain, .2).second)
        assertTrue("and yet it is seen", fall(Weather.Drizzle, 0.0).second > .12f)
        for (w in listOf(Weather.Clear, Weather.Few, Weather.Overcast, Weather.Fog, Weather.Smoke, Weather.Snowy, Weather.Wind, Weather.Heat)) assertEquals("$w", SheetFall.None to 0f, fall(w, .9))
        assertEquals("old snow on a quiet day", SheetLook(Snow, SheetFall.None, 0f, 0f, .2f, null), look(hour(Weather.Clear, date = january, depth = 6.0, wind = 7.0)))
        assertEquals("rain on old snow is rain", Storm, picture(hour(Weather.Rain, date = january, depth = 6.0)))
        assertEquals("fog on old snow is fog", Fog, picture(hour(Weather.Fog, date = january, depth = 6.0)))
    }

    @Test
    fun theDarkComesWithTheSun() {
        val inks = listOf(20.0, 2.0, -3.5, -9.0, -60.0).map { look(hour(Weather.Rain, it)).night }
        assertEquals(listOf(0f, 0f, .5f, 1f, 1f), inks)
        assertEquals("the night has its own dark", 0f, look(hour(Weather.Clear, -40.0)).night)
        assertEquals("low sun its own light", 0f, look(hour(Weather.Clear, .5)).night)
        val white = look(hour(Weather.Clear, -40.0, january, depth = 5.0))
        assertEquals("a white night", listOf<Any>(Snow, SheetFall.None, 1f), white.run { listOf(picture, fall, night) })
    }

    @Test
    fun oddHours() {
        val may = LocalDate.of(2026, 5, 20)
        assertEquals("snow at noon in May", SheetLook(Snow, SheetFall.Snow, .7f, 0f, .4f, WindSide.Left), look(hour(Weather.Snow, 65.0, may, wind = 14.0, from = 290.0)))
        assertEquals("and when it lies there", Snow, picture(hour(Weather.Few, 65.0, may, depth = 3.0)))
        val thunder = look(hour(Weather.Thunder, -35.0, amount = 1.0))
        assertEquals("thunder at night", listOf<Any>(Storm, SheetFall.Rain, 1f, 1f), thunder.run { listOf(picture, fall, strength, night) })
        assertTrue("it brings its wind if nobody tells one", thunder.wind > .5f)
        assertEquals("a clear day in January in Florida", Clear, SheetChoice.hour(hour(Weather.Clear, date = january), emptySet())!!.picture)
    }

    @Test
    fun poles() {
        fun day(sun: (Int) -> Double, date: LocalDate) = pictures(List(24) { hour(Weather.Clear, sun(it), date) })
        assertEquals("the sun does not rise", setOf(Night), day({ -10 + 8 * sin((it - 6) * PI / 12) }, january).toSet())
        assertEquals("nor does it set", setOf(Low, Clear), day({ 20 + 19 * sin((it - 6) * PI / 12) }, july).toSet())
        // At its highest a hair over twelve degrees.
        assertEquals("one hour of high sun is no other picture", setOf(Night, Low), day({ -18 + 30.4 * sin((it - 6) * PI / 12) }, july).toSet())
        assertEquals(Night, picture(hour(Weather.Clear, -90.0)))
        assertEquals(Clear, picture(hour(Weather.Clear, 90.0)))
    }

    @Test
    fun whatNobodyHasToldBreaksNothing() {
        val nothing = ToldHour(null, null)
        assertEquals(Clear, picture(nothing))
        assertEquals("by the clock's word alone", listOf(Night, Clear), listOf(false, true).map { picture(hour(Weather.Clear, null, isDay = it)) })
        assertEquals("no date, no season", Clear, picture(hour(Weather.Clear, date = null)))
        assertEquals("cloud alone", listOf(Grey, Clear), listOf(.9, .2).map { picture(hour(null, cloud = it)) })
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -999.0, 9999.0)) for (w in Weather.entries) {
            val l = look(ToldHour(HourSky(w, bad, bad, bad), july, bad, bad.takeIf { it < 0 || it.isNaN() }, bad, null, bad, bad))
            for (x in listOf(l.strength, l.night, l.wind)) assertTrue("$w with $bad: $l", x in 0f..1f)
        }
        assertEquals("a hole in the forecast leaves the sky closed", listOf(Grey, Grey, Grey), pictures(listOf(hour(Weather.Overcast), hour(null), hour(Weather.Overcast))))
        assertEquals("and the snow lying", listOf(Snow, Snow), pictures(listOf(hour(Weather.Clear, date = january, depth = 4.0), hour(null, date = january))))
        assertEquals(emptyList<SheetPicture>(), pictures(emptyList()))
    }

    @Test
    fun aMissingPictureIsReplacedByTheNearest() {
        val all = SheetPicture.entries.toSet()
        fun instead(hour: ToldHour, vararg gone: SheetPicture) = look(hour, all - gone.toSet()).picture
        assertEquals("rain falls on a grey day", Grey, instead(hour(Weather.Rain), Storm))
        assertEquals("it still rains", SheetFall.Rain, look(hour(Weather.Rain), all - Storm).fall)
        assertEquals("no summer leaves in January", Bare, instead(hour(Weather.Snow, date = january), Snow))
        assertEquals(Bare, instead(hour(Weather.Clear, 5.0, january), Low))
        assertEquals(Low, instead(hour(Weather.Clear), Clear))
        assertEquals(Clear, instead(hour(Weather.Clear, 5.0), Low))
        assertEquals(Clear, instead(hour(Weather.Overcast), Grey))
        assertEquals("a cloudy night is a night", Night, instead(hour(Weather.Overcast, -30.0), Grey))
        assertEquals("no snow in July if there is anything else", Clear, instead(hour(Weather.Rain), Storm, Grey))
        val dark = look(hour(Weather.Clear, -30.0), setOf(Clear))
        assertEquals("a day for a night goes through the night's inks", SheetLook(Clear, SheetFall.None, 0f, 1f, 5 / 35f, null), dark)
        assertEquals(1f, look(hour(Weather.Clear, -30.0), setOf(Low)).night)
        for (only in SheetPicture.entries) for (w in Weather.entries) for (sun in listOf(40.0, 5.0, -30.0)) assertEquals(only, look(hour(w, sun), setOf(only)).picture)
        assertNull("no picture at all", SheetChoice.hour(hour(Weather.Clear), winter, emptySet()))
        assertEquals(SheetPicture.entries, SheetPicture.entries.map { SheetPicture.of(it.word) })
        assertNull(SheetPicture.of("eclipse"))
    }

    @Test
    fun atALimitNothingFlickers() {
        fun cloud(vararg percent: Int) = pictures(percent.map { hour(if (it >= 70) Weather.Overcast else Weather.Few, cloud = it / 100.0) })
        assertEquals(List(6) { Clear }, cloud(66, 71, 69, 72, 68, 74))
        assertEquals(List(6) { Grey }, cloud(80, 69, 71, 66, 72, 68))
        assertEquals("a real change is one", listOf(Clear, Clear, Grey, Grey, Clear), cloud(40, 70, 85, 68, 60))
        assertEquals("one hour a little thinner is no change", List(4) { Grey }, cloud(80, 66, 63, 76))
        assertEquals("one hour of open sky is", listOf(Grey, Clear, Grey), cloud(90, 10, 90))
        assertEquals("the first hour goes by its name", listOf(Grey), cloud(71))
        fun snow(vararg inches: Double) = pictures(inches.map { hour(Weather.Few, date = january, depth = it) })
        assertEquals(listOf(Bare, Bare, Snow, Snow, Snow, Bare), snow(.3, .45, .55, .45, .3, .1))
        fun side(vararg from: Double) = SheetChoice.hours(from.map { hour(Weather.Rain, wind = 10.0, from = it) }, winter).map { it.side }
        assertEquals("round the north", listOf(WindSide.Left, WindSide.Left, WindSide.Left, WindSide.Right), side(300.0, 350.0, 10.0, 60.0))
        assertEquals("round the south, and by more than a circle", listOf(null, WindSide.Right, WindSide.Right, WindSide.Left), side(180.0, 495.0, 185.0, -90.0))
        assertNull("a calm has no side", look(hour(Weather.Clear, wind = 1.0, from = 270.0)).side)
        assertEquals("a gust counts for a part", listOf(10 / 35f, 14 / 35f), listOf(10.0, 20.0).map { look(hour(Weather.Few, wind = 10.0, gust = it)).wind })
    }

    /** Every hour of a year, through the rule that names the weathers in the app. The weather is made up, by an even chance that is the same each time. */
    @Test
    fun aWholeYearInFourPlaces() {
        for ((name, lat, lon) in listOf(Triple("Grand Marais", 46.67, -85.99), Triple("Red Cloud", 40.09, -98.52), Triple("Thibodaux", 29.80, -90.82), Triple("Okeechobee", 27.24, -80.83))) {
            val bare = SettingChoice.leafless(lat, lon)
            val start = LocalDate.of(2028, 1, 1).atStartOfDay(ZoneOffset.UTC).plusHours(6)
            val chance = Random(lat.toInt())
            var low = 0.0
            var damp = 0.0
            val told = List(366 * 24) { i ->
                // Weather comes and goes in days, clouds in hours.
                low = low * .97 + chance.nextDouble(-1.0, 1.0) * .3
                damp = damp * .8 + chance.nextDouble(-1.0, 1.0) * .3
                val warm = 78 - (lat - 25) * 1.6 - (lat - 15) * .9 * cos((i / 24.0 - 15) * 2 * PI / 366) - 8 * cos((i % 24 - 3) * PI / 12)
                val cloud = (50 + 40 * low + 25 * damp).coerceIn(0.0, 100.0)
                val rain = ((low + damp - 1.15) * .15).takeIf { it > .01 && cloud > 70 } ?: 0.0
                val snowy = warm < 34
                WeatherHour(
                    start.plusHours(i.toLong()).toInstant().toEpochMilli(), tempF = warm, dewpointF = warm - (cloud * -.12 + 11 + 3 * damp).coerceAtLeast(0.0), windMph = 7 + 6 * low.coerceIn(-1.0, 3.0), cloud = cloud,
                    precipIn = rain, snowIn = if (snowy) rain * 10 else 0.0, snowy = snowy, thunder = if (warm > 75 && rain > .08) 70.0 else 0.0,
                )
            }
            val suns = told.map { webSunAltitude(it.timeMillis, lat, lon) }
            val skies = SkyRule.hours(told, suns.map { it < 0 })
            val deep = SkyRule.deep(told)
            val hours = told.indices.map { i -> ToldHour(skies[i], start.plusHours(i - 6L).toLocalDate(), told[i].cloud!! / 100, deep[i], suns[i], from = i * 7.0) }
            val looks = SheetChoice.hours(hours, bare)
            assertEquals(told.size, looks.size)
            var islands = 0

            val seen = looks.groupingBy { it.picture }.eachCount()
            val wanted = SheetPicture.entries.filter { it != Snow || lat > 32 }.filter { it != Bare || bare.isNotEmpty() }
            assertEquals("$name: $seen", emptyList<SheetPicture>(), wanted - seen.keys)
            for (i in looks.indices) {
                val at = "$name, ${hours[i].date} hour ${i % 24}: ${skies[i]?.weather}, sun ${suns[i]}, ${looks[i]}"
                val isBare = hours[i].date!!.monthValue in bare
                looks[i].run {
                    for (x in listOf(strength, night, wind)) assertTrue(at, x in 0f..1f)
                    assertEquals(at, skies[i]!!.weather in SkyRule.FALLS, fall != SheetFall.None)
                    if (fall == SheetFall.Rain) assertTrue(at, strength > .12f && picture == Storm)
                    if (picture == Night) assertTrue(at, suns[i] < 0)
                    if (picture == Low) assertTrue(at, suns[i] in 0.0..14.0)
                    if (picture == Clear) assertTrue(at, suns[i] > 12 && !isBare)
                    if (picture == Grey) assertTrue(at, !isBare)
                    if (picture == Bare) assertTrue(at, isBare)
                    if (picture == Snow && fall == SheetFall.None) assertTrue(at, deep[i] >= .25)
                }
                // One hour between two of another picture has a reason: a weather of its own; or it is the low sun, seen as the sky opens, between a closed sky
                // and a high sun, and `bare` stands for both of these.
                if (i in 1 until looks.lastIndex && looks[i - 1].picture == looks[i + 1].picture && looks[i].picture != looks[i - 1].picture) {
                    val (before, here, after) = listOf(i - 1, i, i + 1).map { skies[it]!!.weather }
                    val isBreak = looks[i].picture == Low && looks[i - 1].picture == Bare && (suns[i - 1] > 12) != (suns[i + 1] > 12)
                    assertTrue("$at is an island in ${looks[i - 1].picture}", here != before && here != after || isBreak)
                    islands++
                }
            }
            assertTrue("$name: $islands hours of a picture of their own in a year", islands < 366 / 7)
        }
    }
}
