package zone.disinfo.wx.city.press

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.CopyOnWriteArrayList
import zone.disinfo.wx.print.Strokes
import zone.disinfo.wx.sheet.NumberSeat
import zone.disinfo.wx.sheet.PageScene
import zone.disinfo.wx.sheet.SceneInks

/** The hours a city is printed for. Whoever has a forecast makes them; an example of a city's own days is one like any other. */
internal class CityForecast(val hours: Hours, val company: Company = Company.Weather, /** Those that are to hang as prints. */ val days: List<DayAt> = emptyList())

/**
 * What the page and the city on it tell each other. The page says how it is laid out and which weather somebody has chosen; the city, once
 * it is there, where the number hangs and in which ink the words are to be printed. Both are set from events and effects, never while
 * composing: the thread of the press reads them too.
 */
internal class CityPage {
    /** Measures the window and the words of a city, on any thread. Another size, foot or size of type is another [Measure]. */
    fun interface Measure {
        fun window(city: CityNumbers, forecast: CityForecast): PressWindow

        /** The same for a sheet, whose names never stand on a beam and whose number would like to be [number] dp high on a phone. Null: this page shows only cities. */
        fun window(number: Double): PressWindow? = null
    }

    private val wakes = CopyOnWriteArrayList<() -> Unit>()
    private var measured by mutableStateOf<Measure?>(null)
    private var wished by mutableStateOf<Wish?>(null)

    var measure: Measure?
        get() = measured
        set(value) {
            measured = value
            wake()
        }

    /** A chosen weather; null: that of the hours. */
    var wish: Wish?
        get() = wished
        set(value) {
            wished = value
            wake()
        }

    private var told by mutableStateOf<CityForecast?>(null)

    /** The newest forecast. Another one goes into the city that is there: nothing of it is made anew but the light. Null: the one that the city was opened with. */
    var forecast: CityForecast?
        get() = told
        set(value) {
            told = value
            wake()
        }

    /** The prints of the days, by [CityDay.day]. They stay until there is a better one. */
    val prints = mutableStateMapOf<Long, DayPrint>()

    /** The hour that was handed to the glass last; not a number as long as there is none. It may take a picture or two of the screen until it is seen. */
    var printed by mutableFloatStateOf(Float.NaN)

    /** The city that is on the page or comes in; null as long as there is none. */
    var view: CityView? by mutableStateOf(null)

    /** The same for a sheet of a land. A page has never both for long; then the city counts. */
    var sheet: PageScene? by mutableStateOf(null)

    /** Whatever is printed under the words, city or sheet. */
    val scene: PageScene? get() = view ?: sheet

    private fun wake() = wakes.forEach { it() }

    fun listen(wake: () -> Unit) = wakes.add(wake)

    fun leave(wake: () -> Unit) = wakes.remove(wake)
}

/** A city as the page sees it. For the main thread. The page itself asks only what [PageScene] has. */
internal class CityView(
    val numbers: CityNumbers,
    val forecast: CityForecast,
    val placed: Placed,
    private val mind: CityMind,
    /** The strip of hours of this city, for this forecast. For a worker. */
    override val strip: StripPainter,
    val days: List<CityDay> = emptyList(),
) : PageScene {
    private val byDay = days.associateBy { it.day }

    fun day(day: Long): CityDay? = byDay[day]

    override fun hour(day: Long): Int? = byDay[day]?.hour

    override val beam: Boolean get() = numbers.city.lintel != null

    override val seat: NumberSeat? = placed.run { if (numberTop == null || numberHeight == null) null else NumberSeat(numberLeft, numberRight, numberTop, numberHeight) }

    override fun inks(hour: Float, wish: Wish?): SceneInks = light(hour, wish).let { l ->
        Colour.rgb(l.tone.sky(0)).let { (r, g, b) -> SceneInks(words(l).argb, number(l).argb, top(l).argb, argb(r.toInt(), g.toInt(), b.toInt())) }
    }

    override fun isTopPale(hour: Float, wish: Wish?): Boolean = top(light(hour, wish)) != WordInk.Dark

    private val WordInk.argb get() = argb(red, green, blue)

    private fun argb(red: Int, green: Int, blue: Int) = 255 shl 24 or (red and 255 shl 16) or (green and 255 shl 8) or (blue and 255)

    fun light(hour: Float, wish: Wish?): Light = mind.light(PressMoment(hour.toDouble(), wish = wish))

    /** Of headline, date and number. */
    fun words(light: Light): WordInk = mind.words(light)

    /** Of the large number, where it has another ink than the words. */
    fun number(light: Light): WordInk = mind.number(light)

    /** What falls at this hour, over a picture in which it does not. */
    override fun strokes(hour: Float, wish: Wish?): Strokes? {
        val air = numbers.city.air ?: return null
        val light = light(hour, wish)
        if (!light.air.falls) return null
        val look = placed.look
        val snows = light.air.fall > maxOf(light.air.rain, light.air.drizzle * .55)
        return Strokes(
            if (snows) light.air.fall else minOf(1.0, maxOf(light.air.rain, light.air.drizzle * .55)), minOf(.55, light.air.wind * .013), air, look.x0, look.y0, look.scale,
            if (snows) Strokes.SNOW else if (light.day > .5) Strokes.BY_DAY else Strokes.BY_NIGHT, snows,
        )
    }

    private val cuts = HashMap<List<Any>, Cut>()

    override fun cut(i: Int, day: Long, aspect: Float, width: Float, height: Float): Cut? = byDay[day]?.let { cut(i, it, aspect, width, height) }

    /** The piece of a page of [width] x [height] dp that the print [i] of the wall of ten shows of [day]. It is looked for once, for the thread that draws. */
    fun cut(i: Int, day: CityDay, aspect: Float, width: Float, height: Float): Cut = cuts.getOrPut(listOf(i, day.day, aspect, width, height)) {
        val look = placed.look
        fun x(v: Double) = ((v - look.x0) * look.scale).toFloat()
        fun y(v: Double) = ((v - look.y0) * look.scale).toFloat()
        val hours = forecast.hours
        val cast = CityCast(numbers)
        // A coat on its hook in the house may be cut; whoever is out there may not.
        val people = cast.at(hours, day.hour.toDouble(), forecast.company)
            .filter { !it.plant && !it.soft && !numbers.flats[it.flat - 1].indoor }.map { a -> cast.box(a).let { floatArrayOf(x(it[0]), y(it[1]), x(it[2]), y(it[3])) } }.filter { it[2] > 0 && it[0] < width }
        DayCut.of(i, aspect, width, height, y(numbers.city.horizon), people)
    }

    /** Of the names of places at the top. */
    fun top(light: Light): WordInk = mind.topWords(light)
}
