package zone.disinfo.wx.map.paint

/**
 * The paint as a table. Colours of coats say how much of red, green and blue one coat takes away, so that coats lie over
 * each other as on paper. The steps are dBZ where the levels 0 (nothing) to 5 (more than very heavy) begin.
 */
class PaintPalette(
    val paper: FloatArray = floatArrayOf(244 / 255f, 237 / 255f, 220 / 255f),
    val rain: FloatArray = floatArrayOf(1.62f, .80f, 1.16f),
    val snow: FloatArray = floatArrayOf(1.52f, .92f, .30f),
    val ice: FloatArray = floatArrayOf(.88f, 1.38f, .70f),
    /** The thin ochre that leads from heavy to very heavy rain. */
    val warm: FloatArray = floatArrayOf(.16f, .56f, 1.55f),
    val worst: FloatArray = floatArrayOf(.276f, 1.1776f, .9384f),
    val noRadar: FloatArray = floatArrayOf(.8f, .9f, 1.1f),
    /** Light, moderate, heavy: each lies over the one before. */
    val coats: FloatArray = floatArrayOf(.075f, .09f, .15f),
    /** The same close by, where the washes are flat and the step from one to the next must be seen at once. */
    val calmCoats: FloatArray = floatArrayOf(.115f, .125f, .17f),
    /** Levels between which the ochre comes, and between which the red comes. */
    val warmLevels: FloatArray = floatArrayOf(2.90f, 3.36f, 3.76f, 4.26f),
    /** How thick: ochre, red, the last step of snow and ice, clouds of pigment. */
    val thick: FloatArray = floatArrayOf(.36f, 1.06f, .30f, .6f),
    val pen: FloatArray = floatArrayOf(.06f, .20f, .17f),
    val penWorst: FloatArray = floatArrayOf(.50f, .05f, .06f),
    val penIce: FloatArray = floatArrayOf(.30f, .12f, .36f),
    /** What the rim of a fleck of snow leaves of the paper. */
    val rim: FloatArray = floatArrayOf(.52f, .68f, .90f),
    /** The ink of the hatching. It is no coat but covers. */
    val hatch: FloatArray = floatArrayOf(172 / 255f, 28 / 255f, 40 / 255f),
    /** It is printed on the paper of the night: the brush lays the same paint, and `printnight.frag` makes body colour of it. */
    val night: Boolean = false,
) {
    companion object {
        val Approved = PaintPalette()
        val Night = PaintPalette(hatch = floatArrayOf(.86f, .25f, .19f), night = true)

        fun of(night: Boolean) = if (night) Night else Approved
    }
}

/** From the radar's dBZ to the levels of the paint. One step of rain is not one step of snow, so each kind has its own steps. */
internal object PaintLevels {
    /** .01, .1, .3 and 1 inch an hour (Z = 200 R^1.6). */
    val rain = floatArrayOf(1.5f, 13.5f, 29.5f, 37f, 45.5f, 56f)
    /** About .01, .02, .05 and .1 inch of water an hour (Z = 75 S^2). */
    val snow = floatArrayOf(-1f, 8f, 14f, 21f, 27f, 38f)
    /** .01, .05, .1 and .25 inch an hour. */
    val ice = floatArrayOf(1.5f, 13.5f, 24.7f, 29.5f, 35.9f, 46f)

    fun level(dbz: Float, steps: FloatArray = rain): Float {
        var l = 0f
        for (i in 0 until 5) l += ((dbz - steps[i]) / (steps[i + 1] - steps[i])).coerceIn(0f, 1f)
        return l
    }

    /** Back from a level to the radar's dBZ. */
    fun dbz(level: Float, steps: FloatArray = rain): Float {
        val i = level.toInt().coerceIn(0, steps.size - 2)
        return steps[i] + (level - i) * (steps[i + 1] - steps[i])
    }

    /** Where the steps of another kind lie on the scale of rain, which is the one that scans are kept in. */
    fun onRain(steps: FloatArray) = FloatArray(steps.size) { level(steps[it]) }

    val snowAt = onRain(snow)
    val iceAt = onRain(ice)

    /** A level on the scale of rain read as the level of another kind. */
    fun own(level: Float, at: FloatArray): Float {
        var l = 0f
        for (i in 0 until 5) l += ((level - at[i]) / (at[i + 1] - at[i])).coerceIn(0f, 1f)
        return l
    }
}
