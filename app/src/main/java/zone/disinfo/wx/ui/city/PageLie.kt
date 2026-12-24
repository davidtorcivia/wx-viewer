package zone.disinfo.wx.ui.city

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.max
import kotlin.math.min
import zone.disinfo.wx.city.press.CityFacts
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.ui.webFont

/**
 * Where everything stands on a page of [width] x [height] dp whose edges [top] and [bottom] belong to the system, with the reader's size of type
 * ([type], 1 as the phone comes). All measures are those of the web page, in dp.
 */
internal data class PageLie(val width: Float, val height: Float, val top: Float, val bottom: Float, val type: Float) {
    /** What is left of the picture and belongs to the words; 0 where they stand over it. */
    val panel = PageLayout.panel(width.toDouble(), height.toDouble()).toFloat()
    val beside = panel > 0
    /** The width that head and foot have. */
    val room = if (beside) panel else width
    val grow = (height / 892).coerceIn(.6f, 1.15f)
    private val large = (min(width, height) / 640).coerceIn(1f, 1.25f)
    /** Letters and lines, against the web page at its plain size. */
    val letters = type * large
    val left = SIDE

    val names = if (beside) max(14f, top) else max(29.8f * grow, top + 10)
    val namesFoot = names + 22 * letters

    /** The first line under the names; a city whose names stand on a beam wants it lower. */
    fun date(city: CityFacts?) = namesFoot + if (beside) 14f else (if (city?.lintel != null) 22f else 13f) * grow

    /** On a low page there is no small line, and the headline is a little smaller. */
    val low = !beside && height < 680
    val leadSize = 31 * (.484f * letters + .516f * min(1f, .4f + .6f * grow)) * if (low) .9f else 1f
    val leadLine = leadSize * 1.129f
    fun lead(city: CityFacts?) = date(city) + 17 * letters + if (beside) 2 else 0
    val lineAir = if (beside) 5f else 6 * grow

    /** The strip of hours: how much of its picture is seen, and with the labels under it. */
    val strip = if (beside) 60f else 44f
    val reel = strip + (if (beside) 38 else 36) * letters
    /** The upper edge of the foot. */
    val foot = height - reel - 20 * letters - if (beside) 13 + 18 * letters + max(9f, bottom) else 9 + max(11f, bottom)

    /** The number beside the picture: between the words, which end at [words], and the foot. Null: too little room, it hangs over the picture. */
    fun numberBeside(words: Float): Float? = (foot - 22 - words).takeIf { beside && it >= 40 }?.coerceAtMost(100f)

    /** Of [size] at the plain size of type; the phone's own way to enlarge letters does not come on top of [letters]. */
    fun style(density: Density, size: Float, weight: Int, line: Float, tracking: Float = 0f): TextStyle = with(density) {
        TextStyle(fontSize = size.dp.toSp(), lineHeight = line.dp.toSp(), fontWeight = FontWeight(weight), fontFamily = webFont(size, weight), letterSpacing = tracking.em)
    }

    fun nameStyle(density: Density, chosen: Boolean) = style(density, 16.5f * letters, if (chosen) 620 else 460, 22 * letters)
    fun dateStyle(density: Density) = style(density, 15 * letters, 600, 17 * letters)
    fun leadStyle(density: Density) = style(density, leadSize, 580, leadLine, -.012f)
    fun lineStyle(density: Density) = style(density, 16 * letters, 460, 20 * letters)
    fun hourStyle(density: Density, now: Boolean) = style(density, (if (now) 14.5f else 13.7f) * letters, if (now) 600 else 460, 18 * letters, if (now) 0f else -.012f)
    fun temperatureStyle(density: Density) = style(density, 17 * letters, 600, 20 * letters)
    fun tabStyle(density: Density, chosen: Boolean) = style(density, (if (room / letters < 410) 14f else 15f) * letters, if (chosen) 620 else 460, 20 * letters)

    companion object {
        const val SIDE = 26f
    }
}
