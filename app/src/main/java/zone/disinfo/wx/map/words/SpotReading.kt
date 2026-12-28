package zone.disinfo.wx.map.words

import zone.disinfo.wx.data.PrecipKind

/**
 * A spot that a finger touched, web mercator 0..1, and [warning], the gravest one that lies there, with the time until which
 * it holds. What falls is read from the paint itself.
 */
data class Touched(
    val x: Double,
    val y: Double,
    val warning: String? = null,
)

/** The words of a reading: [first] in the size of the arrival times, [second] small beneath it. [ground]: the colour on which they stand. */
data class SpotWords(val first: String, val second: String?, val step: Int, val kind: PrecipKind, val ground: Int = Halo.PAPER) {
    val spoken get() = listOfNotNull(first, second).joinToString(". ")

    /**
     * Lettered like an arrival time, a little smaller, never wider than the glass. More than [SHARE] of it is covered only
     * where that takes the size the person needs; then the arrival times make room.
     */
    fun figure(large: Float, width: Float, height: Float, measure: Measure): Figure {
        var size = large * SIZE
        val least = minOf(large, LEAST) * SIZE
        while (true) {
            val f = Figure.of(first, second, size, measure)
            val fits = 2 * f.halfWidth <= width - 32
            if (fits && (f.box(0f, 0f).area <= SHARE * width * height || size <= least) || size < .4f) return f.copy(ground = ground)
            size = if (size > least) maxOf(least, size * .97f) else size * .97f
        }
    }

    companion object {
        const val SIZE = .9f
        /** The largest part of the glass that it covers. */
        const val SHARE = .045f
        /** So much larger it is at least, for whoever asks for large type. */
        private const val LEAST = 1.3f

        /** From where on the paint of [kind] can be seen: snow and ice show their colour from the first flakes on. */
        private fun trace(kind: PrecipKind) =
            when (kind) {
                PrecipKind.SNOW, PrecipKind.WET_SNOW -> .45f
                PrecipKind.SLEET, PrecipKind.FREEZING_RAIN -> .15f
                else -> .6f
            }

        /** [rain] null: there is no radar picture at all. */
        fun of(rain: RainOverTime?, spot: Touched, at: Long): SpotWords {
            val strength = rain?.strength(spot.x, spot.y, at) ?: Float.NaN
            val kind = if (strength.isNaN()) PrecipKind.RAIN else rain!!.kind(spot.x, spot.y, at)
            val step = if (strength.isNaN()) RainStory.UNKNOWN else strength.toInt().coerceIn(0, RainSteps.VERY_HEAVY)
            val falls = when {
                // The palest wash of the paint begins below the step from which the alerts call it rain.
                step == 0 && strength >= trace(kind) -> "Almost dry"
                step >= 0 -> HeadlineTeller.name(step, kind)
                // Ground nobody asked for yet is not ground without radar.
                rain != null && !rain.asked(spot.x, spot.y, at) -> "Radar on its way"
                else -> "No radar"
            }
            return SpotWords(falls, spot.warning, maxOf(step, 0), kind)
        }
    }
}
