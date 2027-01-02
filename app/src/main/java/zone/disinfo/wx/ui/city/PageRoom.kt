package zone.disinfo.wx.ui.city

import kotlin.math.max
import kotlin.math.min
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PressWindow

/** The words of one stop as they stand in the room of a page: on [lie], whose headline may be smaller than that of the page, and with the upper edge of what is said in place of the small line. */
internal class PageSaid(val lie: PageLie, val second: Float)

/**
 * The room that one page has given its words and its number. Number, strip and picture all hang on it, and every few minutes an answer of rain or weather says something else. So it is reckoned once for a
 * glass, from the widest sentences that are usual, and as long as the page has that glass it is never taken back: words that say less leave air, and words that do not fit are printed smaller. Only where
 * they would be too small does it grow, and then the strip under it stays where it is all the same. So does the room for the number, for one that is wider than all before it.
 */
internal class PageRoom(private val ruler: PageLie.Companion.Ruler) {
    /** All that the room hangs on besides the words: another window, edge of the system or size of type is another page. */
    private data class Glass(val width: Float, val height: Float, val top: Float, val bottom: Float, val type: Float, val dots: Float)

    private var held: Pair<Glass, PageMeasure>? = null

    fun measure(width: Float, height: Float, top: Float, bottom: Float, type: Float, dots: Float, stops: List<PageStop>, numeral: Numeral): PageMeasure {
        val glass = Glass(width, height, top, bottom, type, dots)
        val before = held?.takeIf { it.first == glass }?.second
        val said = stops.map { it.headline to it.line }.distinct()
        fun lie(beam: Boolean) = (before?.lie(beam) ?: PageLie.fit(width, height, top, bottom, type, beam, listOf(USUAL_HEADLINE), listOf(USUAL_LINE), ruler)).let { grown(it, said) }
        val plain = lie(false)
        val beam = lie(true)
        // Most pages begin before there is a forecast, so nobody knows yet of its hundred degrees. Their room grows like that of the words, and then the number alone is hung anew.
        val widest = max(before?.widest ?: USUAL_NUMBERS.maxOf(numeral::width), stops.mapNotNull { it.number }.maxOfOrNull(numeral::width) ?: 0f)
        if (before != null && plain == before.lie(false) && beam == before.lie(true) && widest == before.widest) return before
        return PageMeasure(plain, beam, widest, dots).also { held = glass to it }
    }

    private fun grown(lie: PageLie, said: List<Pair<List<String>, String?>>): PageLie {
        val least = smallest(lie)
        val short = said.filter { (headline, line) -> lead(lie, headline, line, false, least) == null }
        if (short.isEmpty()) return lie
        val more = lie.copy(words = short.maxOf { (headline, line) -> under(lie.copy(lead = lie.lead * least), headline, line) })
        // Down to the strip and no further.
        return if (more.isClear) more else lie.copy(words = max(lie.words, lie.words + lie.air))
    }

    /** How [stop] stands on [lie]. [isBoth]: something else is said in place of its small line, which never asks for more room. */
    fun said(lie: PageLie, stop: PageStop, isBoth: Boolean = false): PageSaid {
        fun lead(least: Float) = lead(lie, stop.headline, stop.line, isBoth, least)
        val own = lie.copy(lead = lie.lead * (lead(smallest(lie)) ?: lead(LAST) ?: LAST))
        return PageSaid(own, block(own, stop.headline) + lie.lineAir)
    }

    /** The largest share of the page's headline at which the words have room; null: none has. */
    private fun lead(lie: PageLie, headline: List<String>, line: String?, isBoth: Boolean, least: Float): Float? {
        var share = 1f
        while (share > least - .001f) {
            val own = lie.copy(lead = lie.lead * share)
            val has = if (!isBoth) under(own, headline, line) <= lie.words + .5f
            else if (lie.hasLine) block(own, headline) + lie.lineAir + LINE * lie.letters <= lie.words + .5f
            // A page without a small line has air under its words that the number keeps free, or the strip.
            else block(own, headline) + lie.lineAir + SECOND * lie.letters <= if (lie.beside) lie.foot - 6 else lie.words + 10 * lie.letters + UNDER
            if (has) return share
            share -= .04f
        }
        return null
    }

    private fun smallest(lie: PageLie) = min(1f, SMALLEST / lie.lead)

    /** The lower edge of the headline; it has room for two lines also where one is enough. */
    private fun block(own: PageLie, headline: List<String>) =
        own.headline + max(2, headline.sumOf { PageLie.rowsOf(PageLie.glued(it), own.room - 2 * own.left) { t -> ruler.width(t, own.leadSize, Face.LEAD) } }) * own.leadLine

    private fun under(own: PageLie, headline: List<String>, line: String?) = block(own, headline) +
        if (!own.hasLine || line == null) 0f else own.lineAir + PageLie.rowsOf(PageLie.glued(line), own.lineRoom) { t -> ruler.width(t, Face.LINE.size * own.letters, Face.LINE) } * LINE * own.letters

    companion object {
        /** About the widest that the page ever says: see everySentenceHasRoom. At the plain size of type that is two rows and one on every phone. */
        val USUAL_HEADLINE = listOf("Storms on and off", "storms from midnight")
        const val USUAL_LINE = "Storms Wednesday afternoon."
        /** So many degrees have the same place. */
        private val USUAL_NUMBERS = 10..99

        /** Of the plain headline: smaller ones are only for a page that has no more room at all. */
        private const val SMALLEST = .72f
        private const val LAST = .48f
        /** Dp at the plain size of type that a row of the small line takes, and one of what is said in its place. */
        private const val LINE = 20f
        private const val SECOND = 17f
        /** So far under the words, and half a line more, the camera hangs the number. */
        private const val UNDER = 12f
    }
}

/** What the page tells the press of itself. Two that say the same are one, so the picture is not laid again for nothing. */
internal data class PageMeasure(private val plain: PageLie, private val beam: PageLie, /** Of the numbers, in shares of their height. */ val widest: Float, private val dots: Float) : CityPage.Measure {
    fun lie(isBeam: Boolean) = if (isBeam) beam else plain

    override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = lie(city.city.lintel != null).let { window(it, PageLayout.numberHeight(city.city, it.width.toDouble(), it.height.toDouble())) }

    override fun window(number: Double): PressWindow = window(plain, PageLayout.numberHeight(number, plain.width.toDouble(), plain.height.toDouble()))

    private fun window(lie: PageLie, number: Double): PressWindow {
        val high = number * NUMBER
        // Half a line stays free under the words.
        val words = lie.words + 10.0 * lie.letters
        val printed = min(2f, dots).toDouble()
        val broad = (lie.width - lie.panel).toDouble()
        val tall = lie.height.toDouble()
        return if (lie.beside) PressWindow(broad, tall, printed, 0.0, 0.0, tall, widest.toDouble(), if (lie.numberBeside != null) 0.0 else min(high, tall * .3))
        // On the lowest pages it is as high as there is room: the camera makes it smaller only for what is in the picture.
        else PressWindow(broad, tall, printed, words, lie.namesFoot.toDouble(), lie.foot.toDouble(), widest.toDouble(), min(high, max(LEAST_NUMBER, lie.foot - words - 6)))
    }

    private companion object {
        /** Against the number that the drawing of a city asks for on its own. */
        const val NUMBER = .76
        const val LEAST_NUMBER = 24.0
    }
}
