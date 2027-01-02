package zone.disinfo.wx.ui.city

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.Lightning
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.Units

/** The words of the page, held against the weather that is printed under them. */
class PageWordsTest {
    private val composed = WordDays.all
    private val thrown = List(600) { WordDays.chance(it) }

    /** Width in thousandths of the size of type, letter by letter from the space on, as Texturina has them: the headline, and the small line. */
    private class Type(numbers: String, private val degree: Int, private val inches: Int) {
        private val wide = numbers.split(' ').map(String::toInt)

        fun width(text: String) = text.sumOf { if (it == '°') degree else if (it == '″') inches else wide[it - ' '] } / 1000.0
    }

    private val lead = Type("194 224 337 626 546 970 758 171 300 300 509 493 214 322 218 439 657 429 548 548 606 511 585 500 574 585 218 213 385 493 385 496 948 764 679 657 745 670 618 713 805 385 374 713 595 993 798 737 625 738 697 624 661 758 779 1172 736 662 629 362 439 362 582 601 209 523 558 433 556 451 323 495 583 296 276 562 283 891 590 516 551 538 394 466 326 580 530 836 492 528 461 373 408 373 565", 432, 366)
    private val small = Type("212 236 353 653 562 987 782 188 318 318 529 514 224 340 229 461 678 448 569 569 629 531 607 520 595 607 229 223 404 514 404 517 974 775 691 673 760 679 630 725 816 393 385 715 607 1008 813 754 639 754 706 635 668 775 790 1172 749 677 649 380 461 380 603 622 214 536 573 448 570 467 340 514 603 309 289 580 297 916 609 535 568 550 399 487 340 594 551 864 514 547 478 392 427 392 587", 454, 376)

    /** The narrowest phone, 360 dp with 26 at each side, and the largest headline it can have at the plain size of type: 31. With 8 to spare, for no phone sets type as another does. */
    @Test
    fun everySentenceHasRoom() {
        for (day in composed + thrown) for (stop in day.story.stops) {
            assertTrue(stop.headline.toString(), stop.headline.size <= 2 && stop.headline.none(String::isBlank))
            for (l in stop.headline) assertTrue("$l: ${lead.width(l)}", lead.width(l) * 31 <= 300)
            stop.line?.let { assertTrue("$it: ${small.width(it)}", small.width(it) * 16 <= 308) }
            for (f in stop.facts) assertTrue("${f.name} ${f.says}", (small.width(f.name) + small.width(f.says) * 1.03) * 15.5 <= 296)
        }
    }

    private fun check(of: WordDay, stop: PageStop, ok: Boolean, why: String) {
        if (!ok) fail("${of.name}, ${stop.at}: ${stop.headline} ${stop.line}: $why")
    }

    /** Reads every sentence back and looks for what it says in the hours of the same story. */
    @Test
    fun whatTheySayIsSo() {
        var read = 0
        for (of in composed + thrown) {
            val story = of.story
            val hours = story.hours
            fun sky(i: Int) = story.sky.air(i.toDouble()).weather
            val falls = SkyRule.FALLS
            // The hour that a clock in a sentence means: the first from i on.
            fun find(i: Int, clock: String): Int? {
                val exact = Regex("(\\d+):(\\d\\d)( [AP]M)?").matchEntire(clock)
                fun label(j: Int) = when (clock) {
                    "midnight" -> "12 AM"
                    "noon" -> "12 PM"
                    else -> clock
                }.let { if (exact != null && !clock.endsWith(":00")) exact.groupValues[1] + (exact.groupValues[3].ifEmpty { ":00" }) else it }
                return (i until hours.size).firstOrNull { j -> (j > i || exact != null) && (if (j == 0) null else hours[j].label.replace(Regex("^0"), "")) == label(j).replace(Regex("^0"), "") }
            }
            for ((i, h) in hours.withIndex()) {
                val text = h.headline.joinToString(" ")
                if (h.headline.isEmpty()) continue
                read++
                val here = sky(i)
                val first = h.headline[0].lowercase()
                val dry = here !in falls
                check(of, h, dry == !Regex("rain|shower|snow|drizzle|storm|sleet|ice").containsMatchIn(first.replace("on new snow", "")), "$here is printed")
                if ("sun" in first || first.startsWith("clear")) check(of, h, here in setOf(Weather.Clear, Weather.Snowy), "$here is printed")
                if ("gray" in first) check(of, h, here == Weather.Overcast, "$here is printed")
                if ("fog" in first) check(of, h, here == Weather.Fog, "$here is printed")
                // "until": it holds in every hour before.
                Regex("until (\\d[\\d:]*(?: [AP]M)?|noon|midnight)$").find(text)?.let { m ->
                    val end = find(i, m.groupValues[1])
                    check(of, h, end != null, "no such hour")
                    if (m.groupValues[1].let { it.endsWith("M") && ':' !in it || it.endsWith(":00") || it[0].isLetter() }) for (j in i until end!!)
                        check(of, h, if (dry) sky(j) == here || sky(j) in listOf(Weather.Clear, Weather.Few, Weather.Overcast) && here !in listOf(Weather.Fog, Weather.Wind, Weather.Heat) else sky(j) in falls, "${sky(j)} at $j")
                    if (dry || "on and off" !in text) check(of, h, sky(end!!) != here || !dry || ':' in m.groupValues[1] || here in falls, "it goes on at $end")
                }
                Regex("(rain|snow|drizzle|storms|ice|sleet|fog|sun|clear|gray|cloud|clearer|brighter|wind|very hot|heavy|shower|storm) (?:from|at) (\\d[\\d:]*(?: [AP]M)?|noon|midnight)$").find(text)?.let { m ->
                    val (what, clock) = m.destructured
                    // A short one of this very hour, seen by the radar alone.
                    if (i == 0 && of.nowcast != null && " at " in text && ':' in clock) return@let
                    val sunrise = what == "sun" && ':' in clock && !clock.endsWith(":00") || what == "sun" && h.facts.any { it.name == "Sunrise" && it.says == clock }
                    val j = find(i, clock)
                    check(of, h, j != null, "no such hour")
                    val near = listOf(sky(j!!), if (j + 1 < hours.size) sky(j + 1) else sky(j), if (j + 2 < hours.size) sky(j + 2) else sky(j))
                    val rain = setOf(Weather.Rain, Weather.Thunder, Weather.Drizzle)
                    val ok = when (what) {
                        "rain", "shower" -> near.any { it in rain }
                        "drizzle" -> near.any { it == Weather.Drizzle }
                        "storms", "storm" -> Weather.Thunder in near
                        "snow" -> Weather.Snow in near
                        "ice", "sleet" -> Weather.Ice in near
                        "fog" -> near[0] == Weather.Fog
                        "wind" -> near[0] == Weather.Wind
                        "very hot" -> near[0] == Weather.Heat
                        "gray" -> near[0] == Weather.Overcast
                        "clear" -> near[0] == Weather.Clear || near[0] == Weather.Snowy
                        "sun" -> sunrise || near[0] in setOf(Weather.Clear, Weather.Few, Weather.Snowy)
                        else -> true
                    }
                    check(of, h, ok, "$near at $j")
                    if (dry && !sunrise && ':' !in clock) check(of, h, (i + 1 until j).none { sky(it) in falls }, "it falls before")
                }
                // An hour of another day is found with its day.
                Regex("until (\\d[\\d:]*(?: [AP]M)?|noon) (?![AP]M)(\\p{L}+)$").find(text)?.let { m ->
                    val end = (i + 1 until hours.size).firstOrNull { j -> hours[j].date!!.startsWith(m.groupValues[2]) && hours[j].label == if (m.groupValues[1] == "noon") "12 PM" else m.groupValues[1] }
                    check(of, h, end != null && end > i + 14, "no such hour")
                    for (j in i until end!!) check(of, h, if (dry) sky(j) !in falls else sky(j) in falls, "${sky(j)} at $j")
                }
                // What the small line warns of comes when it says.
                h.line?.let { Regex("^(Ice|Sleet|Storms|Heavy snow|Strong wind) from (.+)\\.$").find(it) }?.let { m ->
                    val j = find(i, m.groupValues[2])
                    val means = mapOf("Ice" to Weather.Ice, "Sleet" to Weather.Ice, "Storms" to Weather.Thunder, "Heavy snow" to Weather.Snow, "Strong wind" to Weather.Wind).getValue(m.groupValues[1])
                    check(of, h, j != null && (sky(j) == means || ':' in m.groupValues[2]), "it does not come at $j")
                }
                if ("but dry" in text) for (j in i until hours.size) if (hours[j].headline.isEmpty() || hours[j].facts.last().name != h.facts.last().name) break else check(of, h, sky(j) !in falls, "it falls at $j")
                // The number of the small line is the number that stands at that hour.
                h.line?.let { line ->
                    Regex("^(Up|Down) to (-?\\d+)° by (.+)\\.$").find(line)?.let { m ->
                        val j = find(i, m.groupValues[3])
                        check(of, h, j != null && hours[j].number == m.groupValues[2].toInt(), "at $j it is ${j?.let { hours[it].number }}")
                        check(of, h, (m.groupValues[2].toInt() > h.number!!) == (m.groupValues[1] == "Up"), "from ${h.number}")
                    }
                    check(of, h, line.removeSuffix(".").split(' ').takeLast(2).joinToString(" ") !in text || line.startsWith("Up") || line.startsWith("Down") || line.startsWith("Gusts") || "more by" in line, "said twice")
                }
            }
        }
        assertTrue("$read", read > 15_000)
    }

    @Test
    fun noSnowWhereNoneIsTold() {
        for (of in composed + thrown) {
            val f = of.forecast
            val told = f.hours.any { it.snowy == true || (it.snowIn ?: 0.0) > 0 || it.snowy == null && (it.tempF ?: 99.0) <= 32 } || f.days.any { (it.snowIn ?: 0.0) >= .1 || it.precipType == "snow" } || of.nowcast?.kinds.orEmpty().any { it?.isSnow == true }
            if (!told) for (s in of.story.stops + of.story.days) assertTrue("${of.name} ${s.spoken}", "snow" !in (s.spoken + s.facts.joinToString { it.name + it.says } + (s as? PageDay)?.says).lowercase())
        }
    }

    @Test
    fun theyAreSpokenInWords() {
        for (of in composed + thrown) for (s in of.story.stops) assertTrue(s.spoken, s.spoken.endsWith(".") && listOf("°", "″", "\"", "mph", "km/h", "null", "  ", "..", " .", ",.", "-").none { it in s.spoken })
        assertEquals("Now, 59 degrees. Some cloud, rain from 8 PM. Down to 45 degrees by 3 AM.", composed[0].story.hours[0].spoken)
        assertEquals("-5°, 1°, 11°, 1 inch, 3 cm", "minus 5 degrees, 1 degree, 11 degrees, 1 inch, 3 centimeters", PageSpoken.words("-5°, 1°, 11°, 1″, 3 cm"))
    }

    @Test
    fun theDaysOfTheWebPageSayWhatItSays() {
        val hours = composed[0].story.hours
        val web = mapOf(
            0 to "Some cloud, rain from 8 PM", 3 to "Sunny, rain from 8 PM", 4 to "Clear, rain from 8 PM", 6 to "Rain until 2 AM", 11 to "Rain until 2 AM", 12 to "Clear, fog from 5 AM",
            15 to "Fog until 10 AM", 20 to "Sunny, cloud from 2 PM", 24 to "Some cloud, clear from 6 PM",
        )
        for ((i, says) in web) assertEquals(says, hours[if (i == 4) 5 else i].headline.joinToString(" "))
        assertEquals("Down to 45° by 3 AM.", hours[6].line)
        assertEquals("Up to 58° by 2 PM.", hours[20].line)
        assertEquals(listOf("Rain from 8 PM", "Rain until 2 AM, fog until 10 AM", "Sun and some cloud", "Sun all day", "Rain, 80%", "Mostly gray"), composed[0].story.days.take(6).map { it.says })
        assertEquals(listOf("Rain", "Sunday"), (composed[0].story.stops[49] as PageDay).headline)
        assertEquals("Low 51°. 80% chance.", composed[0].story.stops[49].line)
        assertEquals("Next Wednesday", composed[0].story.days[7].name)
    }

    /** A line that stands the whole day is not read; no word is said twice beside each other, but for the heavy snow that comes behind another. */
    @Test
    fun theyDoNotRepeatThemselves() {
        for (of in composed + thrown) {
            for ((line, all) in of.story.hours.drop(1).filter { it.line != null }.groupBy { it.line!! }) if (listOf("Ice", "Sleet", "Storms", "Heavy", "Strong").none(line::startsWith)) assertTrue("${of.name}: $line, ${all.size} times", all.size <= 14)
            for (h in of.story.hours) {
                val words = Regex("rain|snow|drizzle|storm|fog|cloud|gray").findAll((h.headline + listOfNotNull(h.line?.takeUnless { it.startsWith("Heavy snow") })).joinToString(" ").lowercase()).map { it.value }.toList()
                assertTrue("${of.name}: ${h.headline} ${h.line}", words.size == words.distinct().size)
            }
        }
    }

    /** What is left of today is not "all day". */
    @Test
    fun aRainOfTheEveningIsNotOneOfTheWholeDay() {
        fun today(hour: Int): String? {
            val now = BostonDays.NOW + (hour - 14) * 3_600_000L
            val rain = BostonDays.FORECAST.hours[0].copy(precipIn = .1, cloud = 100.0, reflectivityDbz = 30.0)
            val forecast = BostonDays.FORECAST.copy(observation = null, hours = List(48) { rain.copy(timeMillis = now + it * 3_600_000L) })
            return pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, now).days[0].says
        }
        assertEquals(listOf("Rain all day", "Rain into the night", "Rain tonight"), listOf(7, 15, 22).map(::today))
    }

    /** "Until Friday" is until its midnight for one reader and until its evening for another. */
    @Test
    fun anHourOfAnotherDayHasItsClock() {
        fun until(hours: Int): String {
            val rain = BostonDays.FORECAST.hours[0].copy(precipIn = .1, cloud = 100.0, reflectivityDbz = 30.0)
            val dry = rain.copy(precipIn = 0.0, reflectivityDbz = 0.0)
            val forecast = BostonDays.FORECAST.copy(observation = null, hours = List(48) { (if (it < hours) rain else dry).copy(timeMillis = BostonDays.NOW + it * 3_600_000L) })
            return pageStory(BostonDays.PLACE, forecast, null, emptyList(), Units.IMPERIAL, BostonDays.NOW).hours[0].headline[1]
        }
        assertEquals(listOf("until midnight", "until early Friday", "until 11 AM Friday", "until 5 PM Thursday", "until 11 AM Thu"), listOf(10, 37, 45, 27, 21).map(::until))
    }

    /** Rain that the radar sees is there at its minute, in the words as in the picture, and lightning beside it makes a storm of it. */
    @Test
    fun theRadarGoesBeforeTheForecast() {
        val dry = composed.first { "the forecast none" in it.name }
        fun story(radar: RainNowcast?) = pageStory(dry.place, dry.forecast, radar, emptyList(), dry.units, dry.now)
        fun PageStory.sky(i: Int) = sky.air(i.toDouble()).weather
        story(null).let { assertEquals(Weather.Few, it.sky(0)); assertTrue(it.hours.take(3).none { h -> "shower" in h.spoken }) }
        story(dry.nowcast).let {
            assertEquals(listOf("Some cloud,", "a shower at 3:20 PM"), it.hours[0].headline)
            assertEquals(listOf(Weather.Few, Weather.Rain), listOf(it.sky(0), it.sky(1)))
        }
        assertEquals("one that goes on is no shower", listOf("Some cloud,", "rain at 2:55 PM"), story(WordDays.radar(dry.now, 10..110)).hours[0].headline)
        val raining = WordDays.radar(dry.now, 0..30)
        story(raining).let { assertEquals(Weather.Rain, it.sky(0)); assertEquals("until 3:15 PM", it.hours[0].headline[1]) }
        fun struck(km: Double) = raining.copy(lightning = Lightning(dry.now - 120_000, km, null, true, false, 0.0, 0.0))
        assertEquals("Thunderstorms", story(struck(6.0)).hours[0].headline[0])
        assertEquals("Rain", story(struck(40.0)).hours[0].headline[0])
        // It is 77 degrees.
        assertEquals(Weather.Rain, story(WordDays.radar(dry.now, 0..30, kind = PrecipKind.SNOW)).sky(0))
        // Radar of an hour ago says nothing of now.
        assertEquals(Weather.Few, story(WordDays.radar(dry.now - 3_600_000, 0..90)).sky(0))
    }

    /** The minutes of the next hour under Details name what falls. Ice is not called rain there, and what the radar cannot tell neither. */
    @Test
    fun theMinutesOfTheNextHourNameWhatFalls() {
        val dry = composed.first { "the forecast none" in it.name }
        fun line(kind: PrecipKind, wet: IntRange? = 10..110) = pageStory(dry.place, dry.forecast, WordDays.radar(dry.now, wet, kind = kind), emptyList(), dry.units, dry.now).hours[0].rainRibbon?.line
        assertEquals(
            listOf("Rain", "Snow", "Wet snow", "Sleet", "Freezing rain", "Precipitation").map { "$it nearby in the next hour" },
            PrecipKind.entries.map { line(it) },
        )
        assertEquals("and without any there is no such line", null, line(PrecipKind.RAIN, null))
        fun story(radar: RainNowcast) = pageStory(dry.place, dry.forecast, radar, emptyList(), dry.units, dry.now).hours[0]
        // Each minute has its bar, from the tenth on, and the harder it falls the higher it is.
        val minutes = story(WordDays.radar(dry.now, 10..110)).rainRibbon!!.minutes
        assertEquals((10 until 60).toList(), minutes.indices.filter { minutes[it] > 0 })
        assertTrue(story(WordDays.radar(dry.now, 10..110, 9.0)).rainRibbon!!.minutes[30] > minutes[30])
        // The model says dry. What the radar sees goes before it, also where nobody can tell what it is.
        assertEquals(listOf("Some cloud,", "rain at 2:55 PM"), story(WordDays.radar(dry.now, 10..110, kind = PrecipKind.UNKNOWN)).headline)
    }

    /** All of them, to be read one after the other: build/page-words.txt. */
    @Test
    fun aTableToRead() {
        val out = StringBuilder()
        for (of in composed) {
            out.append("\n${of.name}\n")
            fun row(name: String, s: PageStop, sky: String) = out.append("  ${name.padEnd(16)}${sky.padEnd(9)}${(s.number?.let { "$it°" } ?: "").padEnd(6)}${s.headline.joinToString(" / ").padEnd(44)}${s.line ?: ""}\n")
            for (h in of.story.hours) row(if (h.at == 0) "Now" else h.date!!.let { it.take(3) + it.substringAfterLast(',') }, h, of.story.sky.air(h.at.toDouble()).weather.name)
            for (d in of.story.stops.filterIsInstance<PageDay>()) row(d.name, d, of.story.sky.air(d.at.toDouble()).weather.name)
            out.append("  Ten days: ${of.story.days.joinToString("; ") { "${it.name} ${it.says}" }}\n")
            for (i in listOf(0, of.story.stops.size / 3, of.story.stops.lastIndex)) of.story.stops[i].let { s -> out.append("  Details, ${s.title}: ${s.facts.joinToString("; ") { "${it.name} ${it.says}" }}\n") }
        }
        File("build").mkdirs()
        File("build/page-words.txt").writeText(out.toString())
        val all = (composed + thrown).flatMap { it.story.stops }.flatMap { s -> s.headline.map { lead.width(it) to it } }.distinct().sortedByDescending { it.first }
        File("build/page-words-long.txt").writeText(all.take(60).joinToString("\n") { "%.2f %s".format(Locale.US, it.first, it.second) })
    }
}
