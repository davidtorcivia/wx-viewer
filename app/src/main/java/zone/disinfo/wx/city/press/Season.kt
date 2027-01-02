package zone.disinfo.wx.city.press

/** The leaves of one moment: how far they have [turned], how far the trees are [bare], and how many of the fallen ones lie and fly about, all from 0 to 1. */
internal class Season private constructor(val turned: Double, val bare: Double, val fallen: Double) {
    companion object {
        /** Green, as it is where nobody has told the day or the leaves never fall. */
        private val GREEN = Season(0.0, 0.0, 0.0)

        /** [leaves]: the days of the year on which they are out, turn, and have fallen. */
        fun of(leaves: DoubleArray?, hours: Hours, hour: Double): Season {
            if (leaves == null || hours.day == null) return GREEN
            val d = (hours.day + (hours.start + hour) / 24 - 1).mod(365.25) + 1
            return Season(
                soft(leaves[1] - 14, leaves[1] + 10, d) + 1 - soft(leaves[0] - 9, leaves[0] - 8, d),
                soft(leaves[2] - 9, leaves[2] + 7, d) + 1 - soft(leaves[0] - 8, leaves[0] + 8, d),
                soft(leaves[1] - 6, leaves[1] + 10, d) * (1 - soft(leaves[2] + 8, leaves[2] + 26, d)),
            )
        }

        fun isYear(leaves: DoubleArray): Boolean = leaves[0] >= 1 && leaves[0] < leaves[1] && leaves[1] < leaves[2] && leaves[2] <= 366
    }
}

/**
 * Colours by season, for a city that names them (`turns` in its pack, `year` on an ink). They are of the day of the page, which is one for all its hours, so nothing turns under the
 * finger. An ink is another colour before any light falls on it, and what a light says to it by name goes along with it ([Light.on]); snow, ice and frost lie over it as over every other.
 * Not [Season], which lets leaves turn and fall: that is asked for by `leaves`, and by Boston alone.
 */
internal object SeasonColours {
    private const val SUMMER = 45
    private const val HALF = 10

    /** How far spring, summer, autumn and winter have come on this [day] of the year, each over the one before. [turns]: when the leaves are out, turn, and have fallen. */
    fun shares(turns: DoubleArray, day: Int): DoubleArray =
        doubleArrayOf(turns[0], turns[0] + SUMMER, turns[1], turns[2]).let { at -> DoubleArray(4) { soft(at[it] - HALF, at[it] + HALF, day.toDouble()) } }

    /** [year]: spring, summer, autumn, winter; where one is left out it is as it was [drawn]. */
    fun of(year: List<DoubleArray?>, drawn: DoubleArray, turns: DoubleArray, day: Int): DoubleArray {
        val shares = shares(turns, day)
        var colour = year[3] ?: drawn
        for (i in 0..3) colour = Colour.mix(colour, year[i] ?: drawn, shares[i])
        return colour
    }

    /** The going over must not lie across the new year, and spring is over before the leaves turn. */
    fun isYear(turns: DoubleArray): Boolean = turns[0] >= 1 + HALF && turns[0] + SUMMER + HALF < turns[1] && turns[1] < turns[2] && turns[2] <= 365 - HALF
}
