package zone.disinfo.wx.city.press

import kotlin.math.min
import kotlin.math.sin

/**
 * The windows of a house one by one, `LIGHTS.pane` of the kit. In the city's own story each has its hours. In a forecast the room and the clock say who is
 * up, every window a little earlier or later than the next, and one in five nobody ever lights.
 */
internal class CityWindows(numbers: CityNumbers) {
    /** `early` and `late`, 0 to 1: how this window differs from the next one. */
    private class Window(val facts: WindowFacts, val hours: List<DoubleArray>, val chance: Int, val length: Int) {
        val late = chance % 97 / 97.0
        val early = chance % 89 / 89.0
        val shuts = facts.spans.any { it.how == Lit.Shut }
        val isAtHome = facts.room == "kitchen" || facts.room == "parlor"
    }

    private val windows = numbers.story.windows.mapValues { (id, w) ->
        Window(w, numbers.story.rooms[w.room] ?: ROOMS[w.room].orEmpty(), id.fold(7) { n, c -> (n * 31 + c.code) % 9973 }, id.length)
    }

    /** The window [id] in the light [a]. */
    fun of(id: String, a: Light, step: Double = 0.0): PaneNow? = at(id, a.hour, a.clock, a.story != null, step) { (a.sides.firstOrNull() ?: a).air.lid }

    /** Null for a window of which nobody tells. By [hour] if it is [told], else by [clock] and by how closed the sky is ([lid]). With a [step] a television flickers. */
    fun at(id: String, hour: Double, clock: Double, told: Boolean, step: Double = 0.0, lid: () -> Double): PaneNow? {
        val w = windows[id] ?: return null
        var on = 0.0
        var how = Lit.Plain
        if (told) {
            for (s in w.facts.spans) {
                // A light is switched, never faded: it takes a minute and a half.
                val t = min(clamp((hour - s.from) / SWITCH + if (s.from <= 0) 1 else 0), clamp((s.to - hour) / SWITCH + if (s.to >= 48) 1 else 0))
                if (t > on) {
                    on = t
                    how = s.how
                }
            }
        } else {
            if (w.late < .8) for ((a, b) in w.hours) {
                val from = a + (w.early - .5) * 1.1
                val to = b + (w.late / .8 - .5) * 1.1
                if (clock >= from && clock < to && (w.facts.room != "work" || clock < 9 || clock > 16 || lid() > .5)) {
                    on = 1.0
                    if (w.facts.room == "bed" && to - clock < .6 || w.early > .75 && clock > 20) how = Lit.Blind
                }
            }
            if (on == 0.0 && w.isAtHome && w.late < .55 && clock > 7.5 && clock < 18 && lid() > .6) on = 1.0
            if (on == 0.0 && (clock > 23 || clock < 5) && w.chance % 36 == 5) {
                on = 1.0
                how = Lit.Television
            }
            if (on == 0.0 && w.shuts && (clock > 21.2 || clock < 5)) {
                on = 1.0
                how = Lit.Shut
            }
        }
        if (on <= 0) return DARK
        if (how == Lit.Shut) return PaneNow(on, how, GLASS)
        if (how != Lit.Television) return PaneNow(on, how, OILS.getValue(w.facts.oil)[if (how == Lit.Blind) 1 else 0])
        return PaneNow(on * if (step != 0.0) .9 + .1 * sin(step * 1.7 + w.length) * sin(step * .61 + 2) else 1.0, how, TELEVISION)
    }

    private companion object {
        const val SWITCH = .025
        val DARK = PaneNow(0.0)
        /** Bare, and through a blind. */
        val OILS = mapOf(
            Oil.A to listOf("#ece1ac", "#deaa68"), Oil.B to listOf("#f1cf79", "#dca05c"), Oil.C to listOf("#edb161", "#d48e50"),
            Oil.D to listOf("#e19465", "#cc7e54"), Oil.E to listOf("#cfdfb7", "#c8b078"),
        ).mapValues { (_, c) -> c.map { Colour.lab(it) } }
        /** The dark behind the glass of a shop that is shut. */
        val GLASS = Colour.lab("#151c29")
        val TELEVISION = Colour.lab("#9ebece")

        /** When somebody is up in a room, by the clock. */
        val ROOMS = mapOf(
            "kitchen" to listOf(doubleArrayOf(6.0, 8.0), doubleArrayOf(17.5, 20.0)), "parlor" to listOf(doubleArrayOf(17.5, 23.0)),
            "bed" to listOf(doubleArrayOf(6.4, 7.3), doubleArrayOf(21.5, 23.6)), "hall" to listOf(doubleArrayOf(18.0, 23.5)), "work" to listOf(doubleArrayOf(8.0, 18.0)),
        )
    }
}
