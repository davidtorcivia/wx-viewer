package zone.disinfo.wx.map.words

import zone.disinfo.wx.data.PrecipKind

/**
 * A spot that a finger touched, web mercator 0..1, and what the server knows of it: [temperature] as it is lettered,
 * [warning] the name of the gravest one that lies there. What falls is read from the paint itself.
 */
data class Touched(
    val x: Double,
    val y: Double,
    val temperature: String? = null,
    val warning: String? = null,
)

/** The words of a reading: [first] in the size of the arrival times, [second] small beneath it. */
data class SpotWords(val first: String, val second: String?, val step: Int, val kind: PrecipKind) {
    val spoken get() = listOfNotNull(first, second).joinToString(". ")

    /** Lettered like an arrival time, a little smaller, never wider than the glass and never more than [SHARE] of it. */
    fun figure(large: Float, width: Float, height: Float, measure: Measure): Figure {
        var size = large * SIZE
        while (true) {
            val f = Figure.of(first, second, size, measure)
            if (2 * f.halfWidth <= width - 32 && f.box(0f, 0f).area <= SHARE * width * height || size < .4f) return f
            size *= .97f
        }
    }

    companion object {
        const val SIZE = .9f
        /** The largest part of the glass that it covers. */
        const val SHARE = .045f
        private const val TRACE = .6f

        /** [rain] null: there is no radar picture at all. */
        fun of(rain: RainOverTime?, spot: Touched, at: Long): SpotWords {
            val strength = rain?.strength(spot.x, spot.y, at) ?: Float.NaN
            val kind = if (strength.isNaN()) PrecipKind.RAIN else rain!!.kind(spot.x, spot.y, at)
            val step = if (strength.isNaN()) RainStory.UNKNOWN else strength.toInt().coerceIn(0, RainSteps.VERY_HEAVY)
            val falls = when {
                // The palest wash of the paint begins below the step from which the alerts call it rain.
                step == 0 && strength >= TRACE -> "Almost dry"
                step >= 0 -> HeadlineTeller.name(step, kind)
                // Ground nobody asked for yet is not ground without radar.
                rain != null && !rain.asked(spot.x, spot.y, at) -> "Radar on its way"
                else -> "No radar"
            }
            return SpotWords(listOfNotNull(falls, spot.temperature).joinToString(", "), spot.warning, maxOf(step, 0), kind)
        }
    }
}
