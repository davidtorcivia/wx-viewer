package zone.disinfo.wx.sheet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import zone.disinfo.wx.city.press.CityFacts
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.MoonFacts
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.city.press.NumberFacts
import zone.disinfo.wx.city.press.Story
import zone.disinfo.wx.city.press.StripLand
import zone.disinfo.wx.city.press.StripPainter
import zone.disinfo.wx.city.press.SunFacts

/**
 * The land of a setting as it is cut for the strip of hours: a far ridge, the line that the library has drawn for it, and the near ground before it. A sheet has no wood of its own for the strip, only colours, so this is
 * cut here, once for each land. The colours are those of the hour, see [StripPainter].
 */
internal object SheetSkyline {
    private const val DOTS = 3
    /** Dp of one half; the other is its likeness, so the band ends where it begins. */
    private const val HALF = 400
    private const val LONG = 2 * HALF
    private const val HIGH = StripPainter.HIGH
    /** The bare strip begins here, and what the page wipes away. */
    private const val GROUND = 46.5

    /** x and height of the ridge in dp, as `ridge.line` of lands/gallery/sheet/lands/<land>.json has them. */
    private val LINES = mapOf(
        "alaska" to intArrayOf(0, 419, 60, 416, 130, 420, 200, 415, 270, 420, 330, 410, 380, 402, 400, 404),
        "appalachia" to intArrayOf(0, 397, 24, 380, 60, 310, 96, 260, 128, 270, 164, 340, 206, 390, 250, 350, 296, 310, 330, 330, 372, 390, 400, 400),
        "california" to intArrayOf(0, 449, 60, 446, 150, 450, 230, 444, 280, 410, 330, 370, 380, 330, 400, 314),
        "florida" to intArrayOf(0, 419, 40, 416, 96, 422, 150, 416, 196, 420, 250, 415, 306, 420, 352, 414, 400, 418),
        "greatbasin" to intArrayOf(0, 418, 50, 410, 110, 420, 170, 395, 220, 405, 280, 375, 330, 390, 380, 360, 400, 366),
        "hawaii" to intArrayOf(0, 384, 20, 360, 70, 350, 120, 300, 170, 250, 206, 180, 240, 200, 290, 230, 340, 270, 380, 330, 400, 346),
        "hillcountry" to intArrayOf(0, 301, 40, 305, 72, 330, 98, 365, 128, 400, 180, 430, 300, 425, 330, 415, 352, 425, 400, 422),
        "lakes" to intArrayOf(0, 363, 30, 370, 62, 430, 96, 440, 150, 443, 250, 444, 340, 442, 400, 443),
        "maine" to intArrayOf(0, 425, 60, 422, 140, 427, 230, 421, 320, 426, 400, 423),
        "marsh" to intArrayOf(0, 411, 40, 415, 96, 420, 150, 410, 196, 398, 250, 406, 306, 394, 352, 404, 400, 395),
        "midwest" to intArrayOf(0, 429, 60, 426, 120, 430, 150, 424, 152, 360, 162, 360, 163, 424, 230, 430, 290, 425, 330, 414, 380, 404, 400, 401),
        "northwest" to intArrayOf(0, 449, 40, 446, 96, 450, 150, 444, 196, 450, 232, 430, 262, 380, 300, 354, 344, 330, 384, 345, 400, 333),
        "plains" to intArrayOf(0, 426, 40, 415, 96, 430, 150, 405, 196, 425, 250, 400, 306, 420, 352, 395, 400, 410),
        "rockies" to intArrayOf(0, 285, 14, 270, 34, 220, 52, 160, 70, 190, 92, 270, 120, 310, 150, 280, 176, 320, 214, 300, 250, 340, 300, 330, 350, 300, 384, 330, 400, 323),
        "south" to intArrayOf(0, 392, 10, 386, 34, 404, 60, 380, 84, 398, 104, 374, 132, 396, 158, 382, 186, 406, 214, 384, 240, 400, 268, 376, 296, 396, 322, 384, 350, 404, 380, 380, 400, 392),
        "southwest" to intArrayOf(0, 427, 40, 420, 60, 410, 66, 340, 72, 326, 108, 320, 116, 340, 122, 400, 170, 430, 230, 420, 290, 430, 300, 390, 318, 386, 326, 425, 400, 429),
    )

    /** Those that have a line of their own. */
    val lands: Set<String> get() = LINES.keys

    /** A land without a line of its own is as flat as the plains. */
    fun of(land: String): StripLand {
        val line = LINES[land] ?: LINES.getValue("plains")
        val far = layer(1, 5) { x ->
            val at = if (x < HALF) x else LONG - x
            var i = 2
            while (i < line.size - 2 && line[i] < at) i += 2
            val t = ((at - line[i - 2]) / (line[i] - line[i - 2])).coerceIn(0.0, 1.0)
            (line[i - 1] + (line[i + 1] - line[i - 1]) * t) / 10
        }
        val near = layer(2, 9) { x -> GROUND + .8 * sin(2 * PI * x / LONG * 5 + 1) + .5 * sin(2 * PI * x / LONG * 13) }
        fun ink() = StripLand.Ink(DoubleArray(3), null, null, null, dry = false, beam = false, load = 1.0, takes = 0.0)
        return StripLand(DOTS, LONG, null, listOf(ink(), ink()), listOf(StripLand.Layer(.3, false, far), StripLand.Layer(1.0, false, near)), null)
    }

    /** Everything under [line] in one ink, with an edge as a knife leaves it, its drawing line, and a few long cuts in which the paper shows. */
    private fun layer(ink: Int, seed: Int, line: (Double) -> Double): StripLand.Wood {
        val w = LONG * DOTS
        val h = HIGH * DOTS
        val load = ByteArray(w * h)
        val inks = ByteArray(w * h)
        val drawn = ByteArray(w * h)
        for (x in 0 until w) {
            val dp = (x + .5) / DOTS
            val edge = line(dp) + 1.5 * (soft(dp, 5.0, seed) - .5) + .7 * (soft(dp, 1.6, seed + 1) - .5)
            // The line breaks off here and there.
            val strong = if (soft(dp, 8.0, seed + 2) < .28) .25 else .9
            for (y in 0 until h) {
                val deep = (y + .5) / DOTS - edge
                val share = (deep * DOTS + .5).coerceIn(0.0, 1.0)
                if (share <= 0) continue
                val i = y * w + x
                inks[i] = ink.toByte()
                val row = (deep / 1.1).toInt()
                val isCut = deep > 1.6 && deep - row * 1.1 < .4 && soft(dp, 10.0, seed + 3 + row) > .74
                load[i] = (255 * share * if (isCut) .72 else 1.0).roundToInt().toByte()
                drawn[i] = (255 * strong * (1 - abs(deep - .3) / .5).coerceIn(0.0, 1.0)).roundToInt().toByte()
            }
        }
        return StripLand.Wood(w, h, drawn, load, inks, null, null)
    }

    /** Chance from 0 to 1 that goes softly from one place to the next, [step] dp on; after the whole band it begins again. */
    private fun soft(dp: Double, step: Double, seed: Int): Double {
        val all = (LONG / step).roundToInt()
        val i = (dp / step).toInt()
        val f = (dp / step - i).let { it * it * (3 - 2 * it) }
        return chance(i % all, seed) * (1 - f) + chance((i + 1) % all, seed) * f
    }

    private fun chance(x: Int, seed: Int): Double {
        var n = x * 374761393 + seed * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) ushr 8) / 16777216.0
    }

    /** What the painter of the strip must know of a city, of a land that is none: only from where its wind blows. */
    fun numbers(land: String, fromRight: Boolean): CityNumbers = CityNumbers(
        CityFacts(
            land, land, emptyList(), null, null, false, doubleArrayOf(0.0, 0.0, 412.0, 756.0), doubleArrayOf(0.0, 0.0, 412.0, 756.0), 400.0, 6.0, 20.0, 0.0, 1, SunFacts(40.0, 370.0, 120.0, 9.0),
            MoonFacts(MoonNight(.5, 19.0, 30.0), 8.0, listOf(doubleArrayOf(40.0, 300.0), doubleArrayOf(206.0, 80.0))), emptyList(), fromRight, null, NumberFacts(SheetCamera.NUMBER, 386.0, 300.0, null),
            .5, null, null, null, null, emptyList(), null, emptyList(),
        ),
        Story(emptyList(), emptyList(), null), emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
    )
}
