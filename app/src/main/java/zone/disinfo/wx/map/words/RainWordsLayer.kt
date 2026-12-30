package zone.disinfo.wx.map.words

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.content.res.ResourcesCompat
import zone.disinfo.wx.R

/** Old Standard as the canvas needs it, and its widths for the planner. */
class SurveyType(context: Context) : Measure {
    private val roman = face(context, R.font.old_standard, Typeface.SERIF)
    private val italic =
        face(context, R.font.old_standard_italic, Typeface.create(Typeface.SERIF, Typeface.ITALIC))
    private val ruler = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG)

    fun of(face: Face): Typeface = if (face == Face.SURVEY) roman else italic

    /** Measured large and taken down, so that no pixel rounding enters the plan. */
    @Synchronized
    override fun width(text: String, face: Face, size: Float, tracking: Float): Float {
        ruler.typeface = of(face)
        ruler.textSize = 200f
        return ruler.measureText(text) * size / 200f + tracking * (text.length - 1)
    }

    private fun face(context: Context, id: Int, instead: Typeface): Typeface =
        runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: instead
}

/** Lines, times and numbers, cut into the map. Drawn from the display list alone: [frame] is read only there. */
@Composable
fun RainWordsLayer(frame: () -> WordsFrame, type: SurveyType, night: Boolean, modifier: Modifier = Modifier) {
    val pen = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    }
    val path = remember { Path() }
    // TalkBack hears the same from the sentence of the screen.
    Canvas(modifier.clearAndSetSemantics {}) {
        val f = frame()
        val d = density
        for (c in f.cuts) {
            path.rewind()
            for (i in 0 until c.count) {
                val o = i * Cuts.CORNERS * 2
                path.moveTo(c.outline[o] * d, c.outline[o + 1] * d)
                for (k in 1 until Cuts.CORNERS)
                    path.lineTo(c.outline[o + 2 * k] * d, c.outline[o + 2 * k + 1] * d)
                path.close()
            }
            drawPath(path, Color(c.color), alpha = c.alpha)
        }
        drawIntoCanvas { canvas ->
            // A dot and each word first cut their own rim of paper out of the map.
            f.dot?.let {
                for ((color, r) in listOf((if (night) Halo.DYE else Halo.PAPER) to 5.2f, it.color to 2.8f)) {
                    pen.style = Paint.Style.FILL
                    pen.color = color
                    pen.alpha = (it.alpha * 255).toInt()
                    canvas.nativeCanvas.drawCircle(it.x * d, it.y * d, r * d, pen)
                }
            }
            fun draw(l: Letter) {
                val sheet = canvas.nativeCanvas
                if (l.turn == 0f) return sheet.drawText(l.text, l.x * d, l.y * d, pen)
                val was = sheet.save()
                sheet.rotate(l.turn, l.x * d + pen.measureText(l.text) / 2, (l.y - l.size * MIDDLE) * d)
                sheet.drawText(l.text, l.x * d, l.y * d, pen)
                sheet.restoreToCount(was)
            }
            fun set(l: Letter) {
                pen.typeface = type.of(l.face)
                pen.textSize = l.size * d
                pen.letterSpacing = l.tracking / l.size
            }
            // All paper before all ink: no word may lose its foot to the rim of the next.
            if (night) for (l in f.letters) {
                set(l)
                pen.style = Paint.Style.FILL
                pen.color = l.color
                pen.alpha = (l.alpha * 255).toInt()
                pen.setShadowLayer(Halo.DEEP * d, 0f, 0f, Color(Halo.DYE).let { it.copy(alpha = it.alpha * l.alpha) }.toArgb())
                repeat(2) { draw(l) }
                pen.clearShadowLayer()
            } else for (l in f.letters) {
                set(l)
                pen.style = Paint.Style.STROKE
                pen.strokeJoin = Paint.Join.ROUND
                for ((wide, thick) in Halo.rims) {
                    pen.color = l.ground
                    pen.alpha = (l.alpha * thick * 255).toInt()
                    pen.strokeWidth = wide * d
                    draw(l)
                }
            }
            for (l in f.letters) {
                set(l)
                pen.color = l.color
                pen.alpha = (l.alpha * 255).toInt()
                // A breath of weight, as printing gives it.
                pen.style = Paint.Style.FILL_AND_STROKE
                pen.strokeWidth = .28f * d
                draw(l)
            }
        }
    }
}

/** The middle of a figure above its line, in parts of its size. */
internal const val MIDDLE = .34f
