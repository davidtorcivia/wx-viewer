package zone.disinfo.wx.map.words

import zone.disinfo.wx.data.PrecipKind

/** The faces of the map's own words: Old Standard on the land, Texturina in the headline. */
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
) {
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
            )
        if (caption != null)
            into +=
                Letter(
                    caption,
                    x - captionWidth / 2,
                    y + timeSize * .4f + captionSize * .871f,
                    captionSize,
                    captionSize * CAPTION_TRACKING,
                    Face.SURVEY_ITALIC,
                    color,
                    alpha,
                )
    }

    companion object {
        const val TIME = 22.5f
        const val CAPTION = 15.5f
        const val TIME_TRACKING = .031f
        const val CAPTION_TRACKING = .016f

        /** [large]: 1, or more where the person reads large type. */
        fun of(time: String, caption: String?, large: Float, measure: Measure): Figure {
            val f = TIME * large
            val c = CAPTION * large
            val tw = measure.width(time, Face.SURVEY, f, f * TIME_TRACKING)
            val cw =
                if (caption == null) 0f
                else measure.width(caption, Face.SURVEY_ITALIC, c, c * CAPTION_TRACKING)
            val deep = time.any { it == 'g' || it == 'p' || it == 'y' }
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
                else f * .4f + c * 1.16f + 1.5f,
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
) {
    fun of(step: Int, kind: PrecipKind): Int =
        when {
            kind.isSnow -> snow
            kind == PrecipKind.SLEET || kind == PrecipKind.FREEZING_RAIN -> ice
            step >= RainSteps.VERY_HEAVY -> veryHeavy
            else -> rain
        }
}
