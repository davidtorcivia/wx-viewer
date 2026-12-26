package zone.disinfo.wx.ui.city

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** That everything has room on every glass, with every size of letters. */
class PageLieTest {
    /** About as broad as Texturina: half an em a letter. */
    private val ruler = PageLie.Companion.Ruler { text, size, _ -> text.length * size * .5f }
    private val glasses = listOf(360 to 640, 412 to 725, 412 to 892, 412 to 915, 600 to 960, 820 to 1180, 640 to 360, 892 to 412, 915 to 412, 1180 to 820, 1280 to 800)
    private val types = listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)

    private fun hour(headline: List<String>, line: String?) = PageHour(0, 0, "Now", 14, null, null, headline, line, 59, "", emptyList(), "")
    private val plain = listOf(hour(listOf("Some cloud,", "rain from 8 PM"), "Down to 45° by 3 AM."))
    private val long = plain + PageDay(70, LocalDate.of(2026, 10, 3), "", "", 61, 50, null, listOf("Thunderstorms and strong wind", "Next Wednesday"), "Low 51°. 80% chance.", "", emptyList(), "")

    private fun fit(size: Pair<Int, Int>, type: Float = 1f, stops: List<PageStop> = plain, beam: Boolean = true) = PageLie.fit(size.first.toFloat(), size.second.toFloat(), 0f, 0f, type, beam, stops, ruler)

    @Test
    fun wordsNeverStandUnderTheFoot() {
        for (glass in glasses) for (type in types) for (stops in listOf(plain, long)) {
            val lie = fit(glass, type, stops)
            assertTrue("$glass $type: words to ${lie.words}, foot at ${lie.foot}", lie.words + 6 <= lie.foot)
            assertTrue("$glass $type: the headline ${lie.lead}", lie.lead > .6f)
            assertTrue("the names are over the date", lie.namesFoot < lie.date && lie.date < lie.headline && lie.headline < lie.words)
        }
    }

    @Test
    fun wordsStandBesideThePictureOnBroadPagesOnly() {
        for (glass in glasses) for (type in types) assertEquals("$glass", glass.first > glass.second, fit(glass, type).beside)
        assertEquals("a low page with large letters has its number over the picture", null, fit(892 to 412, 2f).numberBeside)
        assertTrue(fit(892 to 412).numberBeside!! > 60)
    }

    @Test
    fun theFootHasTheRowsItNeeds() {
        for (glass in listOf(412 to 892, 360 to 640)) for (type in listOf(1f, 1.15f)) assertEquals("$glass $type", FootRows.One, fit(glass, type).rows)
        assertEquals("very large letters: no hours over the words", FootRows.Fold, fit(412 to 892, 2f).rows)
        assertTrue(fit(892 to 412, 2f).rows != FootRows.Fold)
    }

    @Test
    fun aFingerFindsEveryWordOfTheFootAndNoTwoAtOnce() {
        for (glass in glasses) for (type in types) for (away in listOf(false, true)) {
            val lie = fit(glass, type)
            val spots = linkSpots(lie, away) { text, size, _ -> text.length * size * .5f }
            val name = "$glass $type"
            assertEquals(name, listOf(if (away) "Now" else "Weather", "Ten days", "Radar", "Plumes", "Alerts"), spots.map { it.link }.sortedBy { PageLie.links(away).indexOf(it) })
            for (s in spots) {
                assertTrue("$name ${s.link} is ${s.high} high", s.high >= 48)
                assertTrue("$name ${s.link} from ${s.from} to ${s.to}", s.from >= 0 && s.to <= lie.room && s.x >= s.from && s.to - s.from >= 48)
                assertTrue("$name ${s.link} ends at ${s.top + s.high}", lie.foot + s.top + s.high <= lie.height + .1f)
            }
            for ((i, a) in spots.withIndex()) for (b in spots.drop(i + 1)) assertTrue(
                "$name ${a.link} and ${b.link}", a.to <= b.from + .1f || b.to <= a.from + .1f || a.top + a.high <= b.top + .1f || b.top + b.high <= a.top + .1f,
            )
        }
    }

    /** On an upright phone with letters of the usual size there are five signs in columns of one breadth, each with its word in the middle and room for a thumb. */
    @Test
    fun aThumbHasRoomInTheFoot() {
        for (glass in glasses.filter { it.first < it.second }) {
            val lie = fit(glass)
            for (s in linkSpots(lie, false) { text, size, _ -> text.length * size * .5f }) assertTrue("$glass ${s.link}: ${s.to - s.from} x ${s.high}", s.high >= 62 && s.to - s.from >= 60)
            val spots = linkSpots(lie, false) { text, size, _ -> text.length * size * .5f }
            assertEquals(listOf("Weather", "Ten days", "Radar", "Plumes", "Alerts"), spots.map { it.link })
            for (s in spots) assertEquals("$glass ${s.link}", s.x - s.from, s.to - (s.x + s.link.length * s.size * .5f), .1f)
            for ((a, b) in spots.zipWithNext()) assertEquals("$glass ${b.link}", a.to, b.from, .1f)
            // The word stands under its sign: 12 sp is what the words of Android's own bar have.
            assertTrue("$glass: letters of ${lie.linkSize}", lie.linkSize >= 12)
        }
    }

    /** The name of the place and the sign of settings share a row that is higher than a finger; Details begins under it, ends over the headline's second line, and the date never runs into it. */
    @Test
    fun theDoorsOfTheHeadAreLargeAndApart() {
        for (glass in glasses) for (type in types) {
            val lie = fit(glass, type)
            val name = "$glass $type"
            val low = lie.names + 11 * lie.letters + lie.tap / 2
            assertTrue("$name: ${lie.tap}", lie.tap >= 56)
            assertTrue("$name: Details at ${lie.doorTop}, the names to $low", lie.doorTop >= low - .1f)
            assertTrue("$name: Details is ${lie.door} broad", lie.door >= 80)
            assertTrue("$name: ${lie.dateRoom} for the date", lie.dateRoom >= 90)
            val middle = lie.date + 8.5f * lie.letters
            assertTrue("$name: the word stands where a finger finds it", middle > lie.doorTop && middle < lie.doorTop + 48)
        }
    }

    @Test
    fun theMeasuresOfTheWebPage() {
        val lie = fit(412 to 892)
        assertEquals(29.8f, lie.names, .01f)
        assertEquals(73.8f, lie.date, .01f)
        assertEquals(90.8f, lie.headline, .01f)
        assertEquals("two lines, air, and one small line", 90.8f + 70 + 6 + 20, lie.words, .1f)
        assertEquals(892f - 44 - 40 - 62 - 4, lie.foot, .01f)
        assertEquals("a beam makes the words begin lower", 9f, lie.date - fit(412 to 892, beam = false).date, .01f)
    }

    @Test
    fun aNumberAndWhatItCountsStayTogether() {
        assertEquals("Rain until 2\u00a0AM", PageLie.glued("Rain until 2 AM"))
        assertEquals("7\u00a0mph, gusts 11", PageLie.glued("7 mph, gusts 11"))
        assertEquals("rain from 20:00", PageLie.glued("rain from 20:00"))
    }

    /** From the smallest window that Android gives an app beside another one, 220 dp, to a large tablet. */
    private fun windows(least: Int = 220): List<Pair<Int, Int>> = (least..1400 step 18).flatMap { w -> (220..1400 step 18).map { w to it } }

    @Test
    fun noWindowIsSoSmallOrSoLargeThatThePageCannotBeLaid() {
        for (window in windows() + listOf(412 to 250, 412 to 267, 412 to 300, 412 to 320, 360 to 300, 870 to 1280, 900 to 1280)) for (type in listOf(1f, 1.3f, 2f)) {
            val lie = fit(window, type)
            val name = "$window $type"
            assertTrue("$name: ${lie.panel} are for the words", lie.panel <= window.first - 100 && lie.linkSize > 0)
            for (away in listOf(false, true)) for (s in linkSpots(lie, away) { text, size, _ -> text.length * size * .5f }) assertTrue("$name ${s.link}: ${s.x} from ${s.from} to ${s.to}", s.x >= s.from && s.to > s.from)
        }
    }

    /** A phone upright whose lower or upper third the page has: 412 or 360 dp broad and about 270 high. */
    @Test
    fun inASmallShareOfTheGlassEverythingCanStillBeRead() {
        for (width in 360..620 step 4) for (height in 250..420 step 5) for (type in listOf(1f, 1.15f, 1.3f, 2f)) {
            val lie = fit(width to height, type)
            val name = "$width x $height $type, ${lie.rows}, short ${lie.short}"
            assertTrue("$name: words to ${lie.words}, foot at ${lie.foot}", lie.words + (if (lie.beside) 6 else 46) <= lie.foot)
            assertTrue("$name: links of ${lie.linkSize}", lie.linkSize >= 11)
            val spots = linkSpots(lie, false) { text, size, _ -> text.length * size * .5f }
            for (row in spots.groupBy { it.top }.values) for ((a, b) in row.zipWithNext()) assertTrue("$name: ${a.link} runs into ${b.link}", a.x + a.link.length * a.size * .5f + 6.9f <= b.x)
        }
        assertEquals("where there is room nothing is left out", 0, fit(640 to 360).short)
    }
}
