package zone.disinfo.wx.city.press

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.CopyOnWriteArrayList

/** The hours a city is printed for. Whoever has a forecast makes them; an example of a city's own days is one like any other. */
internal class CityForecast(val hours: Hours, val company: Company = Company.Weather)

/**
 * What the page and the city on it tell each other. The page says how it is laid out and which weather somebody has chosen; the city, once
 * it is there, where the number hangs and in which ink the words are to be printed. Both are set from events and effects, never while
 * composing: the thread of the press reads them too.
 */
internal class CityPage {
    /** Measures the window and the words of a city, on any thread. Another size, foot or size of type is another [Measure]. */
    fun interface Measure {
        fun window(city: CityNumbers, forecast: CityForecast): PressWindow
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

    /** The city that is on the page or comes in; null as long as there is none. */
    var view: CityView? by mutableStateOf(null)

    private fun wake() = wakes.forEach { it() }

    fun listen(wake: () -> Unit) = wakes.add(wake)

    fun leave(wake: () -> Unit) = wakes.remove(wake)
}

/** A city as the page sees it. For the main thread. */
internal class CityView(
    val numbers: CityNumbers,
    val forecast: CityForecast,
    val placed: Placed,
    private val mind: CityMind,
    /** The strip of hours of this city, for this forecast. For a worker. */
    val strip: StripPainter,
) {
    fun light(hour: Float, wish: Wish?): Light = mind.light(PressMoment(hour.toDouble(), wish = wish))

    /** Of headline, date and number. */
    fun words(light: Light): WordInk = mind.words(light)

    /** Of the names of places at the top. */
    fun top(light: Light): WordInk = mind.topWords(light)
}
