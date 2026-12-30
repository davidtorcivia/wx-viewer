package zone.disinfo.wx.map.words

import zone.disinfo.wx.data.PrecipKind

/** The faces of what is lettered on the land: Old Standard, regular and italic. */
enum class Face {
    SURVEY,
    SURVEY_ITALIC,
}

/** Width of a word in dp, by the font's own advances and kerning. */
fun interface Measure {
    fun width(text: String, face: Face, size: Float, tracking: Float): Float
}

/** One word on the glass: [x] its left end, [y] its baseline, dp. */
data class Letter(
    val text: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val tracking: Float,
    val face: Face,
    val color: Int,
    val alpha: Float,
    /** Degrees clockwise by which it stands aslant, about its own middle. */
    val turn: Float = 0f,
    /** The ground on which it stands: its rim has the colour of that, so that it is no patch of paper on a wash. */
    val ground: Int = Halo.PAPER,
)

/**
 * A time, level, letters set by the font, with the small italic word under it close in. Its middle
 * is the spot at which it stands in its line; [halfWidth], [up] and [down] reach to the rim of the
 * ink and a hair of air.
 */
data class Figure(
    val time: String,
    val caption: String?,
    val timeSize: Float,
    val captionSize: Float,
    val timeWidth: Float,
    val captionWidth: Float,
    val halfWidth: Float,
    val up: Float,
    val down: Float,
    val ground: Int = Halo.PAPER,
) {
    /** Under a g, p or y the small word stands a little lower. */
    private val drop get() = if (caption != null && deep(time)) timeSize * .14f else 0f

    fun box(x: Float, y: Float) = Box.around(x, y, halfWidth, up, down)

    fun letters(x: Float, y: Float, color: Int, alpha: Float, into: MutableList<Letter>) {
        into +=
            Letter(
                time,
                x - timeWidth / 2,
                y + timeSize * .338f,
                timeSize,
                timeSize * TIME_TRACKING,
                Face.SURVEY,
                color,
                alpha,
                ground = ground,
            )
        if (caption != null)
            into +=
                Letter(
                    caption,
                    x - captionWidth / 2,
                    y + timeSize * .4f + drop + captionSize * .871f,
                    captionSize,
                    captionSize * CAPTION_TRACKING,
                    Face.SURVEY_ITALIC,
                    color,
                    alpha,
                    ground = ground,
                )
    }

    companion object {
        const val TIME = 22.5f
        const val CAPTION = 15.5f
        const val TIME_TRACKING = .031f
        const val CAPTION_TRACKING = .016f

        private fun deep(word: String) = word.any { it in "gpqy," }

        /** [large]: 1, or more where the person reads large type. */
        fun of(time: String, caption: String?, large: Float, measure: Measure): Figure {
            val f = TIME * large
            val c = CAPTION * large
            val tw = measure.width(time, Face.SURVEY, f, f * TIME_TRACKING)
            val cw =
                if (caption == null) 0f
                else measure.width(caption, Face.SURVEY_ITALIC, c, c * CAPTION_TRACKING)
            val deep = deep(time)
            return Figure(
                time,
                caption,
                f,
                c,
                tw,
                cw,
                maxOf(tw, cw) / 2 + 2,
                f * (if (time.any { it.isLetter() }) .46f else .444f) + 1.5f,
                if (caption == null) f * (if (deep) .58f else .4f) + 1.5f
                else f * (if (deep) .54f else .4f) + c * 1.16f + 1.5f,
            )
        }
    }
}

/** The inks of lines and times. One table, so that a new palette is a new table. */
data class RainInks(
    val veryHeavy: Int = 0xff8f1a15.toInt(),
    val rain: Int = 0xff15483a.toInt(),
    val snow: Int = 0xff143f6e.toInt(),
    val ice: Int = 0xff5a2a6b.toInt(),
    /** Where nothing falls. */
    val plain: Int = 0xff1b1a18.toInt(),
    val night: Boolean = false,
) {
    fun of(step: Int, kind: PrecipKind): Int =
        when {
            kind.isSnow -> snow
            kind == PrecipKind.SLEET || kind == PrecipKind.FREEZING_RAIN -> ice
            step >= RainSteps.VERY_HEAVY -> veryHeavy
            else -> rain
        }

    companion object {
        /** On the paper of the night: pale, each with a breath of what falls. */
        val Night = RainInks(0xfff4b9a4.toInt(), 0xffeef0d2.toInt(), 0xffe9eef0.toInt(), 0xffe9dcef.toInt(), 0xfff6edd6.toInt(), true)

        fun of(night: Boolean) = if (night) Night else RainInks()
    }
}

/**
 * The thin rim of paper round every word and sign that lies on the map, so that they can be read over the darkest rain, a
 * railway or the red: strokes under the letters, dp wide in all and how thick the paper is, the widest first.
 */
object Halo {
    const val PAPER = 0xfff4eddc.toInt()
    /** By night nothing has a rim: the dye of the paper is only a little deeper about a word, without an end that is seen. So wide, dp, and of this colour. */
    const val DEEP = 6f
    const val DYE = 0xcc14283e.toInt()
    val rims = listOf(7f to .34f, 5.2f to .62f, 3.4f to 1f)
    /** How far it reaches beyond the ink, dp. */
    val reach = rims.first().first / 2
}
