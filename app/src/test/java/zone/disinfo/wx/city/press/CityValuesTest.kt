package zone.disinfo.wx.city.press

import java.io.File
import java.util.zip.GZIPInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit

/**
 * The cities whose packs ask for more than the first engine, moment by moment: every number of the last pass, the whole palette, who is there and the ink of the words, against the web press.
 * A weather at a clock is held twice: chosen by hand, and as an hour of a forecast, which is what the page shows.
 * `values-<city>.json.gz` is made from the pack in the app by scripts/cities/kit_golden.js, so a new pack needs a new one.
 */
class CityValuesTest {
    private val wrong = ArrayList<String>()

    private fun near(what: String, told: Double, here: Double) {
        if (!(Math.abs(told - here) <= 2e-4 + Math.abs(told) * 2e-4)) wrong += "$what: $told, here $here"
    }

    private fun near(what: String, told: JSONArray, here: FloatArray, from: Int = 0) {
        for (i in 0 until told.length()) near("$what [$i]", told.getDouble(i), here.getOrElse(from + i) { Float.NaN }.toDouble())
    }

    private fun box(o: JSONObject, name: String) = o.optJSONArray(name)?.let(::floats)
    private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }

    @Test
    fun everyNumberOfTheNewCitiesIsThatOfTheWebPress() {
        val asks = PackKit.catalogue.entries.filter { it.engine > 1 }.map { it.city }
        assertTrue("$asks", asks.isNotEmpty())
        val poured = sortedSetOf<String>()
        for (city in asks) {
            val bytes = PackKit.file(city)
            val told = JSONObject(GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/values-$city.json.gz")) { "no values of $city" }).reader().readText())
            assertEquals("$city: values of another pack", CityStore.sha256(bytes), told.getString("sha256"))
            val numbers = CityNumbers.of(CityPack.open(bytes, CityStore.sha256(bytes)))
            assertEquals(numbers.city.seed, told.getInt("seed"))
            val about = told.getJSONObject("page")
            val cam = about.getJSONObject("cam")
            val (width, height) = about.getInt("width") to about.getInt("height")
            val lay = PressLay(width, height, cam.getDouble("x0").toFloat(), cam.getDouble("y0").toFloat(), (width / cam.getDouble("w") * cam.getDouble("s")).toFloat(), cam.getDouble("slide").toFloat())
            val quiet = cam.getJSONArray("quiet")
            val page = PressPage(lay, floats(quiet.getJSONArray(0)), quiet.optJSONArray(1)?.let(::floats), box(cam, "foot"), box(cam, "band"), cam.getDouble("w"))
            val story = CityMind(numbers, numbers.example(), Company.Story)
            val moments = told.getJSONArray("moments").let { l -> List(l.length()) { l.getJSONObject(it) } }
            val kinds = moments.map { it.getString("name") }
            assertTrue("$city: ${moments.size} moments, $kinds", moments.size >= 8)
            // There and back: nothing of a picture may stay for the next one.
            val chosen = (moments + moments.asReversed()).map { Triple(it, story, moment(it.getString("m"))) }
            val live = chosen.mapNotNull { (o, _, m) -> m.wish?.let { Triple(o, forecast(numbers, it.weather), PressMoment(it.clock, m.step, m.moving)) } }
            assertTrue("$city: no weather at a clock", live.isNotEmpty())
            for ((o, mind, moment) in chosen + live) {
                val at = "$city ${o.getString("m")}${if (mind === story) "" else " in a forecast"}"
                val a = mind.light(moment)
                val pen = mind.pen(a)
                o.getJSONObject("pen").let {
                    assertEquals(at, it.getString("ink") to it.getString("num"), pen.ink.name.lowercase() to pen.number.name.lowercase())
                    near("$at sure", it.getDouble("sure"), pen.sure)
                    near("$at sure of the number", it.getDouble("nsure"), pen.numberSure)
                }
                val p = mind.frame(moment, page)
                val here = mapOf(
                    "band" to p.band, "Kband" to p.kBand, "wx1_" to p.wx1, "wx2_" to p.wx2, "wx3_" to p.wx3, "sunp" to p.sunp, "moonp" to p.moonp, "moonk_" to floatArrayOf(p.moonk), "Kmoon" to p.kMoon, "Ksun" to p.kSun,
                    "Kcl_" to p.kCl, "Kcs_" to p.kCs, "Kfog_" to p.kFog, "Kline_" to p.kLine, "Ksnow_" to p.kSnow, "Kflake_" to p.kFlake, "Kwarm" to p.kWarm, "qb1" to p.qb1, "qb2" to p.qb2, "qb3" to p.qb3, "lp" to p.lp, "lq" to p.lq,
                    "lc" to p.lc, "bz" to p.bz, "cw" to p.cw, "ci" to p.ci, "fd" to p.fd, "sky_" to p.sky, "foot" to p.foot, "nk" to floatArrayOf(p.skies.toFloat(), if (p.skiesOverLand) 1f else 0f),
                    "nf" to floatArrayOf(p.fronts.toFloat(), if (p.frontOfWeather) 1f else 0f), "nc" to floatArrayOf(p.nc.toFloat()), "nl" to floatArrayOf(p.nl.toFloat()), "nz" to floatArrayOf(p.nz.toFloat()),
                )
                val frame = o.getJSONObject("frame")
                val same = told.getJSONObject("same")
                var held = 0
                for ((k, mine) in here) {
                    var l = frame.optJSONArray(k) ?: same.optJSONArray(k) ?: continue
                    // Where the web press rains hardest, this app has a downpour besides, unless the city says itself how its rain falls: that much more, and nothing else is another.
                    if (k == "wx1_" && numbers.city.strokes == null && numbers.story.shafts == null) {
                        val pour = CityMind.POUR * soft(.88, .98, l.getDouble(2))
                        if (pour > 0) l = JSONArray(l.toString()).put(2, l.getDouble(2) + pour).also { poured += city }
                    }
                    held++
                    // The web press fills its lists with nothing, or leaves in them what they held before.
                    if (k in LISTS) for (i in 0 until minOf(l.length(), mine.size)) near("$at $k [$i]", l.getDouble(i), mine[i].toDouble()) else near("$at $k", l, mine)
                }
                assertTrue("$at: only $held kinds of numbers", held >= 25)

                val people = o.getJSONArray("people")
                val who = p.figures
                assertEquals("$at people", List(people.length()) { people.getJSONArray(it).run { Triple(getString(0), getInt(3), getInt(5) == 1) } }, who.map { Triple(numbers.figures[it.figure].name, it.pose, it.flip) })
                who.forEachIndexed { k, w -> people.getJSONArray(k).let { t -> for ((j, v) in listOf(1 to w.x, 2 to w.y, 4 to w.size)) near("$at person $k, number $j", t.getDouble(j), v.toDouble()) } }

                val rows = o.getJSONObject("rows")
                fun row(y: Int, from: Int) = near("$at row $y", rows.getJSONArray("$y"), p.palette, (y * PressFrame.PALETTE_WIDTH + from) * 4)
                // Two clocks which the web press always tells and the app only while somebody asks for them: that of what falls, and that of the steam.
                rows.getJSONArray("4").let { l ->
                    val air = o.getJSONArray("W")
                    if (FALLS.all { air.getDouble(it) == 0.0 } && here["nf"]!![1] == 0f) l.put(PaletteDots.FALL_CLOCK * 4, 0)
                    if (l.getDouble(PaletteDots.HAND * 4 + 2) == 0.0) l.put(PaletteDots.HAND * 4 + 3, 0)
                }
                for (y in 0..2) row(y, 1)
                row(4, 0)
                if (rows.has("5")) for (y in 5..6) row(y, 1)
                rows.getJSONArray("3").let { l -> for (i in 0 until l.length()) near("$at sky [$i]", l.getDouble(i), p.palette[(3 * PressFrame.PALETTE_WIDTH + i / 4 * 16) * 4 + i % 4].toDouble()) }
            }
        }
        assertTrue("no downpour was seen, $poured", poured.isNotEmpty())
        assertTrue("${wrong.size} are wrong:\n${wrong.take(60).joinToString("\n")}", wrong.isEmpty())
    }

    /** What a pack says about the words in a weather at a clock holds for a forecast as for a weather chosen by hand, at every hour. */
    @Test
    fun theWordsOfAForecastHaveTheInkOfTheirWeather() {
        for (city in PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }.map { it.city }) {
            val numbers = CityNumbers.of(PackKit.file(city).let { CityPack.open(it, CityStore.sha256(it)) })
            for (weather in Weather.entries) {
                val mind = forecast(numbers, weather)
                fun ink(m: PressMoment) = mind.pen(mind.light(m)).let { it.ink to it.number }
                for (h in 0..47) assertEquals("$city $weather at hour $h", ink(PressMoment(0.0, wish = Wish(weather, h % 24.0, .7))), ink(PressMoment(h.toDouble())))
            }
        }
    }

    /** Two days of one weather, told as the page is told a forecast. */
    private fun forecast(numbers: CityNumbers, weather: Weather) =
        CityMind(numbers, Hours.of(0.0, List(48) { HourSky(weather, .7, null, 60.0) }, listOf(DayLight(numbers.city.sunrise, numbers.city.sunset))), Company.Weather)

    private fun moment(name: String): PressMoment {
        val (what, step) = name.split('+').let { it[0] to it.getOrNull(1)?.toDouble() }
        val wish = if (Regex("h[0-9_]+").matches(what)) null else what.split('-').let { (weather, clock) -> Wish(Weather.entries.first { it.name.lowercase() == weather }, clock.toDouble(), .7) }
        return PressMoment(if (wish == null) what.drop(1).replace('_', '.').toDouble() else 0.0, step ?: 0.0, step != null, wish)
    }

    private companion object {
        /** Rain, drizzle and snow in the weather that kit_golden.js writes down. */
        val FALLS = listOf(3, 4, 6)
        val LISTS = setOf("lp", "lq", "lc", "bz", "cw", "ci", "fd")
    }
}
