package zone.disinfo.wx.map.paint

import kotlin.math.exp
import kotlin.math.max

/**
 * The pigments of a layer of the air, and how the brush lays them. [at]: [STEPS] numbers of the layer, and [coats] how much of red, green and blue
 * the wash takes away at each; between two they are mixed wet. A new layer is another of these and no other brush.
 */
internal class AirInks(
    val at: FloatArray,
    val coats: FloatArray,
    /** Least steepness, in numbers a dp: on ground more even than that no shore is sure. */
    val least: Float,
    /** Tide marks: the narrow one, the broad one, how much stronger freezing has it (0: it has none of its own), and the number from which on they lie on the higher side. */
    val rim: FloatArray,
    /** How much the grain and the drops of water show. */
    val tex: FloatArray,
    /** Drawn along the air: dp each way, dp by which that moves a shore, how much it thins and thickens. */
    val brush: FloatArray = FloatArray(3),
    /** Of the hairs: how thick their ink is, and between which numbers it goes from [pale] into [deep]. */
    val thread: FloatArray = FloatArray(3),
    val pale: FloatArray = FloatArray(3),
    val deep: FloatArray = FloatArray(3),
    /** So much of it is left over a region and over a city: there the streets come first. */
    val region: Float = 1f,
    val city: Float = 1f,
    /** The rim of a word is the paint beneath it, so much of the way back to paper. */
    val lifted: Float = 1f,
    val ladder: (zoom: Double, celsius: Boolean) -> Ladder,
) {
    init {
        require(at.size == STEPS && coats.size == STEPS * 3 && at.toList().zipWithNext().all { (a, b) -> b > a })
    }

    fun thin(zoom: Double): Float = region.let { r -> 1 + (r - 1) * PaintTimeline.smooth(3.8f, 6f, zoom.toFloat()) }.let { it + (city - it) * PaintTimeline.smooth(6.3f, 8.5f, zoom.toFloat()) }

    /** What the wash takes away at [number]. */
    fun coat(number: Float): FloatArray {
        var i = 0
        while (i < STEPS - 2 && number > at[i + 1]) i++
        val x = PaintTimeline.smooth(at[i], at[i + 1], number)
        return FloatArray(3) { coats[i * 3 + it] + (coats[i * 3 + 3 + it] - coats[i * 3 + it]) * x }
    }

    /** What the eye sees there, [lifted] towards the paper: for the rim of a word upon it. */
    fun ground(number: Float, lifted: Float = this.lifted): FloatArray {
        val paper = PaintPalette.Approved.paper
        return coat(number).let { c -> FloatArray(3) { paper[it] * (lifted + (1 - lifted) * exp(-max(c[it], 0f))) } }
    }

    companion object {
        /** As many as `airlay.frag` takes. */
        const val STEPS = 11

        /** Violet and Prussian blue in the frost, all but clear above freezing, then green gold, ochre, orange and madder: pigments that run into each other. */
        val Warmth = AirInks(
            floatArrayOf(-15f, 5f, 18f, 30f, 38f, 47f, 56f, 65f, 74f, 84f, 98f),
            muted(
                1.25f, 1.20f, .50f, 1.12f, .72f, .26f, .78f, .40f, .14f, .44f, .19f, .09f, .16f, .07f, .12f, .03f, .08f, .34f,
                .03f, .17f, .66f, .05f, .36f, .98f, .10f, .66f, 1.16f, .20f, 1.05f, 1.12f, .42f, 1.45f, 1.02f,
            ),
            least = .02f, rim = floatArrayOf(.42f, .20f, 1.9f, 33f), tex = floatArrayOf(.75f, .8f), lifted = .62f, ladder = Ladder::of,
        )

        /**
         * A thin wash of teal that goes into indigo as it blows harder, laid in five coats, and hairs of the same ink. Its figures stand on
         * bare paper, for hairs would run into them.
         */
        val Wind = run {
            val pale = floatArrayOf(1.30f, .60f, .52f)
            val deep = floatArrayOf(2.05f, 1.22f, .66f)
            val at = floatArrayOf(5.4f, 11.5f, 14.5f, 19.5f, 22.5f, 27.7f, 30.5f, 35.8f, 38.6f, 44f, 58f)
            val much = floatArrayOf(0f, .045f, .046f, .107f, .108f, .169f, .170f, .231f, .232f, .293f, .294f)
            AirInks(
                at, FloatArray(STEPS * 3) { i -> 1.22f * much[i / 3] * PaintTimeline.smooth(14.2f, 44.8f, at[i / 3]).let { pale[i % 3] + (deep[i % 3] - pale[i % 3]) * it } },
                least = .054f, rim = floatArrayOf(.16f, .05f, 0f, -1f), tex = floatArrayOf(.6f, .4f), brush = floatArrayOf(85f, 70f, 3.4f),
                thread = floatArrayOf(.55f, 14.2f, 44.8f), pale = floatArrayOf(1.62f, .88f, .63f), deep = floatArrayOf(2.14f, 1.35f, .77f), city = .74f, ladder = { _, _ -> Ladder(8.1f, .7f, false) },
            )
        }

        /** A little of each colour in the others, as in every box of paints. */
        private fun muted(vararg c: Float) = FloatArray(c.size) { i ->
            val grey = (c[i / 3 * 3] + c[i / 3 * 3 + 1] + c[i / 3 * 3 + 2]) / 3
            (c[i] * .9f + grey * .1f) * .86f
        }
    }
}
