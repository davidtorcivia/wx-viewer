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
