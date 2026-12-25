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

    private fun hour(headline: List<String>, line: String?) = PageHour(0, 0, "Now", null, null, headline, line, 59, "", emptyList(), "")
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
        assertEquals(FootRows.One, fit(412 to 892).rows)
        assertEquals(FootRows.One, fit(360 to 640).rows)
        assertEquals(FootRows.Two, fit(412 to 892, 1.3f).rows)
        assertEquals("very large letters: no hours over the words", FootRows.Fold, fit(412 to 892, 2f).rows)
        assertTrue(fit(892 to 412, 2f).rows != FootRows.Fold)
    }

    @Test
    fun aFingerFindsEveryWordOfTheFootAndNoTwoAtOnce() {
        for (glass in glasses) for (type in types) for (away in listOf(false, true)) {
            val lie = fit(glass, type)
            if (lie.rows == FootRows.Fold) continue
            val spots = linkSpots(lie, away) { text, size, _ -> text.length * size * .5f }
            val name = "$glass $type"
            assertEquals(name, (if (away && lie.rows == FootRows.Two) 1 else 0) + 6, spots.size)
            for (s in spots) {
                assertTrue("$name ${s.link} is ${s.high} high", s.high >= 48)
                assertTrue("$name ${s.link} from ${s.from} to ${s.to}", s.from >= 0 && s.to <= lie.room && s.x >= s.from && s.to - s.from >= 36)
                assertTrue("$name ${s.link} ends at ${s.top + s.high}", lie.foot + s.top + s.high <= lie.height + .1f)
            }
            for ((i, a) in spots.withIndex()) for (b in spots.drop(i + 1)) assertTrue(
                "$name ${a.link} and ${b.link}", a.to <= b.from + .1f || b.to <= a.from + .1f || a.top + a.high <= b.top + .1f || b.top + b.high <= a.top + .1f,
            )
        }
    }

    @Test
    fun theMeasuresOfTheWebPage() {
        val lie = fit(412 to 892)
        assertEquals(29.8f, lie.names, .01f)
        assertEquals(73.8f, lie.date, .01f)
        assertEquals(90.8f, lie.headline, .01f)
        assertEquals("two lines, air, and one small line", 90.8f + 70 + 6 + 20, lie.words, .1f)
        assertEquals(892f - 44 - 36 - 9 - 20 - 11, lie.foot, .01f)
        assertEquals("a beam makes the words begin lower", 9f, lie.date - fit(412 to 892, beam = false).date, .01f)
    }

    @Test
    fun aNumberAndWhatItCountsStayTogether() {
        assertEquals("Rain until 2\u00a0AM", PageLie.glued("Rain until 2 AM"))
        assertEquals("7\u00a0mph, gusts 11", PageLie.glued("7 mph, gusts 11"))
        assertEquals("rain from 20:00", PageLie.glued("rain from 20:00"))
    }
}
