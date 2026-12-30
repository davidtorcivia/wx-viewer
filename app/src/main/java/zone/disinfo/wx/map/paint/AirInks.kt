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
    val ladder: (zoom: Double, celsius: Boolean) -> Ladder = { _, _ -> Ladder(1f, 0f, false) },
    /** Its washes have shores and lie on each other, from [pale] into [deep] between the two numbers of [thread]; otherwise they run into each other. */
    val shores: Shores? = null,
    /** So much of the paint gives way to paper under the red lines of a warning. */
    val yields: Float = 0f,
    /** How much the wash thins and thickens, and its shores stray, by the whim of the brush. Where the colour itself is what is read there is little of it. */
    val wander: Float = 1f,
    /** What lies there instead for the print of the night, null: the same. */
    val night: AirInks? = null,
) {
    /**
     * Coats that lie on each other. [steps]: what the server's numbers must reach for one step of the layer's own ladder after the other; its number is the
     * place on that ladder. [coats]: at which number each begins, how thick it is, how wet the paper is at least and at most. [widest]: dp over which
     * the shore of the first, and of the others, runs out on wet paper. [region] and [city]: how much of the brush's strokes is left there.
     */
    class Shores(val steps: FloatArray, val coats: List<FloatArray>, val widest: FloatArray, val region: Float = 1f, val city: Float = 1f) {
        init {
            require(coats.size <= COATS && coats.all { it.size == 4 } && steps.toList().zipWithNext().all { (a, b) -> b > a })
        }

        /** The place on the ladder. */
        fun number(value: Float): Float {
            if (value <= 0) return 0f
            var below = 0f
            for ((i, s) in steps.withIndex()) {
                if (value < s) return i + (value - below) / (s - below)
                below = s
            }
            return steps.size.toFloat()
        }
    }

    init {
        require(at.size == STEPS && coats.size == STEPS * 3 && at.toList().zipWithNext().all { (a, b) -> b > a })
    }

    fun thin(zoom: Double): Float = thin(zoom, region, city)

    /** The same for the strokes of the brush. */
    fun strokes(zoom: Double): Float = shores?.let { thin(zoom, it.region, it.city) } ?: 1f

    private fun thin(zoom: Double, region: Float, city: Float): Float = region.let { r -> 1 + (r - 1) * PaintTimeline.smooth(3.8f, 6f, zoom.toFloat()) }.let { it + (city - it) * PaintTimeline.smooth(6.3f, 8.5f, zoom.toFloat()) }

    /** What the wash takes away at [number]. */
    fun coat(number: Float): FloatArray {
        var i = 0
        while (i < STEPS - 2 && number > at[i + 1]) i++
        val x = PaintTimeline.smooth(at[i], at[i + 1], number)
        return FloatArray(3) { coats[i * 3 + it] + (coats[i * 3 + 3 + it] - coats[i * 3 + it]) * x }
    }

    /** What the eye sees there, [lifted] towards the paper: for the rim of a word upon it. */
    fun ground(number: Float, lifted: Float = this.lifted, zoom: Double? = null): FloatArray {
        val paper = PaintPalette.Approved.paper
        val thin = if (zoom == null || shores == null) 1f else thin(zoom)
        return coat(number).let { c -> FloatArray(3) { paper[it] * (lifted + (1 - lifted) * exp(-max(c[it] * thin, 0f))) } }
    }

    companion object {
        /** As many as `airlay.frag` takes. */
        const val STEPS = 11
        /** As many as `air.frag` takes. */
        const val COATS = 6

        private val degrees = floatArrayOf(-15f, 5f, 18f, 30f, 38f, 47f, 56f, 65f, 74f, 84f, 98f)

        /** Violet and Prussian blue in the frost, all but clear above freezing, then green gold, ochre, orange and madder: pigments that run into each other. */
        val Warmth = AirInks(
            degrees,
            muted(
                1.25f, 1.20f, .50f, 1.12f, .72f, .26f, .78f, .40f, .14f, .44f, .19f, .09f, .16f, .07f, .12f, .03f, .08f, .34f,
                .03f, .17f, .66f, .05f, .36f, .98f, .10f, .66f, 1.16f, .20f, 1.05f, 1.12f, .42f, 1.45f, 1.02f,
            ),
            least = .02f, rim = floatArrayOf(.42f, .20f, 1.9f, 33f), tex = floatArrayOf(.75f, .8f), lifted = .62f, ladder = Ladder::of,
            // A cipher and no colour: green says how much of the wash lies there, and red, of that, how far up the ladder it is. `printnight.frag` reads it.
            night = AirInks(
                degrees, FloatArray(STEPS * 3) { i -> 1.2f * floatArrayOf(i / 3 / (STEPS - 1f), 1f, .5f)[i % 3] },
                least = .02f, rim = floatArrayOf(.42f, .20f, 1.9f, 33f), tex = floatArrayOf(.75f, .6f), ladder = Ladder::of, wander = .7f,
            ),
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

        /**
         * One ink, and one rule: more of it is more cloud. Low and thin cloud is a breath of warm grey, high and deep cloud a full wash. Its number is how much
         * ink lies there, 0 where it is clear.
         */
        val Cloud = run {
            val pale = floatArrayOf(.684f, .608f, .502f)
            val deep = floatArrayOf(.806f, .706f, .547f)
            val at = FloatArray(STEPS) { it / 8f }
            AirInks(
                at, FloatArray(STEPS * 3) { i -> at[i / 3] * PaintTimeline.smooth(.3f, .9f, at[i / 3]).let { pale[i % 3] + (deep[i % 3] - pale[i % 3]) * it } },
                least = .02f, rim = FloatArray(4), tex = floatArrayOf(.6f, 0f), pale = pale, deep = deep, region = .92f, city = .78f, lifted = .62f, shores = Shores(FloatArray(0), emptyList(), FloatArray(2)), yields = .25f,
            )
        }

        /**
         * Six coats that lie on each other as those of the rain do, from [pale] into [deep] between two numbers of the ladder. What the eye sees at each number
         * is reckoned from the coats, for the rims of the words.
         */
        private fun shored(
            shores: Shores, pale: FloatArray, deep: FloatArray, from: Float, to: Float, tex: FloatArray, region: Float, city: Float, yields: Float, lifted: Float = .62f,
            brush: FloatArray = FloatArray(3),
        ): AirInks {
            val at = FloatArray(STEPS) { it * .6f + .2f }
            fun thick(n: Float) = shores.coats.fold(0f) { sum, c -> sum + c[1] * PaintTimeline.smooth(c[0] - .25f, c[0] + .25f, n) }
            return AirInks(
                at, FloatArray(STEPS * 3) { i -> at[i / 3].let { n -> thick(n) * PaintTimeline.smooth(from, to, n).let { pale[i % 3] + (deep[i % 3] - pale[i % 3]) * it } } },
                least = .004f, rim = FloatArray(4), tex = tex, brush = brush, thread = floatArrayOf(0f, from, to), pale = pale, deep = deep,
                region = region, city = city, lifted = lifted, shores = shores, yields = yields,
            )
        }

        /** Snow that lies on the ground, in inches: a cold blue that deepens as the snow does. */
        val Snow = shored(
            Shores(floatArrayOf(1f, 4f, 8f, 14f, 22f, 36f), List(6) { k -> if (k == 0) floatArrayOf(.7f, .13f, 0f, .55f) else floatArrayOf(k + .5f, .12f, 0f, .95f) }, floatArrayOf(12f, 20f)),
            floatArrayOf(1.35f, .78f, .24f), floatArrayOf(1.62f, 1.16f, .42f), 1f, 5f, floatArrayOf(1.7f, 1f), region = .85f, city = .56f, yields = .2f,
        )

        /** Smoke near the ground, in millionths of a gram a cubic metre: sepia, drawn out in bands. Over a city it is a veil, or the streets would go under. */
        val Smoke = shored(
            Shores(
                floatArrayOf(4f, 12f, 35f, 75f, 150f, 300f),
                List(6) { k -> floatArrayOf(if (k == 0) .55f else k + .4f, if (k < 2) .13f else if (k < 4) .17f else .24f, if (k == 0) .35f else .15f, 1f) },
                floatArrayOf(30f, 20f), region = .8f, city = .5f,
            ),
            floatArrayOf(.42f, .86f, 1.32f), floatArrayOf(1.02f, 1.30f, 1.42f), 1.5f, 5.5f, floatArrayOf(1.1f, .8f), region = .74f, city = .34f, yields = .3f,
            brush = floatArrayOf(60f, 1.4f, 1f),
        )

        /** The storm under the lightning, in dBZ: indigo, so that the light stands out from it. */
        val Storm = shored(
            Shores(
                floatArrayOf(12f, 24f, 34f, 42f, 50f, 60f),
                List(5) { k -> floatArrayOf(if (k == 0) .6f else k + .2f, if (k == 0) .13f else if (k < 3) .16f else .21f, .1f, 1f) }, floatArrayOf(18f, 14f),
            ),
            floatArrayOf(1.28f, 1.04f, .62f), floatArrayOf(1.28f, 1.04f, .62f), 0f, 1f, floatArrayOf(1.2f, .7f), region = .86f, city = .66f, yields = .3f,
        )

        /** A little of each colour in the others, as in every box of paints. */
        private fun muted(vararg c: Float) = FloatArray(c.size) { i ->
            val grey = (c[i / 3 * 3] + c[i / 3 * 3 + 1] + c[i / 3 * 3 + 2]) / 3
            (c[i] * .9f + grey * .1f) * .86f
        }
    }
}
