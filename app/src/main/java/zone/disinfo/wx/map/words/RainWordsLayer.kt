package zone.disinfo.wx.map.words

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import zone.disinfo.wx.R
import zone.disinfo.wx.ui.webFont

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

/** Lines and times, cut into the map. Drawn from the display list alone. */
@Composable
fun RainWordsLayer(state: RainWordsState, type: SurveyType, modifier: Modifier = Modifier) {
    val pen = remember {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    }
    val path = remember { Path() }
    // TalkBack hears the same from the headline.
    Canvas(modifier.clearAndSetSemantics {}) {
        val f = state.frame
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
            for (l in f.letters) {
                pen.typeface = type.of(l.face)
                pen.textSize = l.size * d
                pen.letterSpacing = l.tracking / l.size
                pen.color = l.color
                pen.alpha = (l.alpha * 255).toInt()
                // A breath of weight, as printing gives it.
                pen.style = Paint.Style.FILL_AND_STROKE
                pen.strokeWidth = .28f * d
                canvas.nativeCanvas.drawText(l.text, l.x * d, l.y * d, pen)
            }
        }
    }
}

private val DateItalic =
    FontFamily(Font(R.font.texturina_italic, FontWeight.Normal, FontStyle.Italic))

/**
 * The sentence at the head of the map, lettered on paper that the paint leaves bare. Must be a
 * direct child of the box that also holds the map, for [RainWordsState.headlineBox] to be right.
 */
@Composable
fun RainHeadline(
    state: RainWordsState,
    modifier: Modifier = Modifier,
    /** The map follows the clock. While it plays or is dragged TalkBack is not talked over. */
    live: Boolean = true,
    maxWidth: Dp = 340.dp,
    ink: Color = Color(0xff1b1a18),
    dateInk: Color = Color(0xff2b251d),
    /** Quiet lines under the sentence, on the same bare paper. */
    below: @Composable () -> Unit = {},
) {
    val h = state.headline ?: return
    val density = LocalDensity.current
    // The words are large to begin with; they grow with the person's type, but only to half more.
    val size =
        with(density) { minOf(26f * fontScale, 39f).dp.toSp() }
    val small =
        with(density) { minOf(16f * fontScale, 28f).dp.toSp() }
    Column(
        modifier
            .widthIn(max = maxWidth)
            .onGloballyPositioned {
                val b = it.boundsInParent()
                val d = density.density
                val box = Box(b.left / d, b.top / d, b.right / d, b.bottom / d)
                if (state.headlineBox != box) state.headlineBox = box
            }
    ) {
        Text(
            h.dateline,
            style =
                TextStyle(
                    color = dateInk,
                    fontFamily = DateItalic,
                    fontStyle = FontStyle.Italic,
                    fontSize = small,
                    lineHeight = small * 1.2f,
                ),
        )
        Text(
            if (h.second == null) h.first else "${h.first},\n${h.second}",
            Modifier.clearAndSetSemantics {
                heading()
                contentDescription = h.spoken
                if (live) liveRegion = LiveRegionMode.Polite
            },
            style =
                TextStyle(
                    color = ink,
                    fontFamily = webFont(26f, 600),
                    fontWeight = FontWeight(600),
                    fontSize = size,
                    lineHeight = size * 1.18f,
                ),
        )
        below()
    }
}
