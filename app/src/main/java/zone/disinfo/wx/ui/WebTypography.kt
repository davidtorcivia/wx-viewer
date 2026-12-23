package zone.disinfo.wx.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import zone.disinfo.wx.R

/** Weights the app sets by name. The typeface itself runs from 400 to 900. */
internal const val BODY_WEIGHT = 460
internal const val STRONG_WEIGHT = 620
internal const val TITLE_WEIGHT = 580
private const val HEAVIEST = 900

/** The typeface is drawn sturdier at 12 and finer at 72. Android does not choose by itself. */
private fun opticalSize(size: Float): Float = size.coerceIn(12f, 72f).roundToInt().toFloat()

private val fontInstances = ConcurrentHashMap<Pair<Int, Float>, FontFamily>()

/**
 * Texturina, cut for text of [size]. It has no width axis: hierarchy comes from size and weight.
 *
 * The phone's bold-text setting asks for a heavier weight than the style names, so the family also
 * holds those. Without them it would have nothing else to give and the setting would do nothing.
 */
@OptIn(ExperimentalTextApi::class)
private fun family(weights: List<Int>, size: Float) =
    FontFamily(
        weights.map { weight ->
            Font(
                R.font.texturina,
                weight = FontWeight(weight),
                variationSettings =
                    FontVariation.Settings(
                        FontVariation.weight(weight),
                        FontVariation.Setting("opsz", size),
                    ),
            )
        }
    )

fun webFont(size: Float = 14f, weight: Int = BODY_WEIGHT): FontFamily =
    fontInstances.getOrPut(weight to opticalSize(size)) {
        family((weight until HEAVIEST step 100) + HEAVIEST, opticalSize(size))
    }

/** For styles that choose their weight later, such as those of Material components. */
val Texturina: FontFamily =
    family(listOf(400, BODY_WEIGHT, 520, TITLE_WEIGHT, STRONG_WEIGHT, 700, 800, HEAVIEST), 14f)

private data class FaceKey(val base: Typeface, val weight: Int, val size: Float)

private val faces = LruCache<FaceKey, Typeface>(48)

/** The setting reaches Compose text by itself, but not words drawn on a canvas. */
private fun boldTextShift(): Int =
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 0
    else
        Resources.getSystem().configuration.fontWeightAdjustment.takeIf {
            it != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED
        } ?: 0

internal fun baseTypeface(context: Context): Typeface =
    ResourcesCompat.getFont(context, R.font.texturina) ?: Typeface.DEFAULT

/** [base] at one weight, cut for text of [size] sp. For canvases; `webFont` is for Compose text. */
internal fun textFace(base: Typeface, weight: Int, size: Float): Typeface {
    val key = FaceKey(base, (weight + boldTextShift()).coerceIn(400, HEAVIEST), opticalSize(size))
    return synchronized(faces) {
        faces.get(key)
            ?: Paint()
                .apply {
                    typeface = base
                    fontVariationSettings = "'wght' ${key.weight}, 'opsz' ${key.size}"
                }
                .typeface
                .also { faces.put(key, it) }
    }
}

/** Figures of one width: for columns, and for readouts that change in place. */
internal const val TABULAR = "tnum"

/** CSS line boxes keep their leading, including a single line shorter than font metrics. */
fun webTextStyle(
    size: Float = 14.5f,
    weight: Int = BODY_WEIGHT,
    lineHeight: Float = size * 1.35f,
    letterSpacing: Float = 0f,
    tabular: Boolean = false,
): TextStyle =
    TextStyle(
        fontFamily = webFont(size, weight),
        fontWeight = FontWeight(weight),
        fontSynthesis = FontSynthesis.None,
        fontFeatureSettings = if (tabular) TABULAR else null,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        lineHeightStyle =
            LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        letterSpacing = letterSpacing.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

@Composable
fun WebText(
    text: String,
    size: Float = 14.5f,
    weight: Int = BODY_WEIGHT,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    lineHeight: Float = size * 1.35f,
    maxLines: Int = Int.MAX_VALUE,
    letterSpacing: Float = 0f,
    overflow: TextOverflow = TextOverflow.Clip,
    tabular: Boolean = false,
) {
    Text(
        text,
        modifier,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        style = webTextStyle(size, weight, lineHeight, letterSpacing, tabular),
    )
}

/** Section title. Set `rule` when it opens a new block of a long page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionHeading(
    title: String,
    source: String = "",
    modifier: Modifier = Modifier,
    rule: Boolean = false,
) {
    Column(modifier.fillMaxWidth()) {
        if (rule) HorizontalDivider(Modifier.padding(bottom = 14.dp), color = Wx.colors.rule)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            WebText(
                title,
                21f,
                STRONG_WEIGHT,
                Modifier.alignByBaseline().semantics { heading() },
                lineHeight = 28f,
            )
            if (source.isNotBlank())
                WebText(source, 13f, BODY_WEIGHT, Modifier.alignByBaseline(), Wx.colors.inkSoft)
        }
    }
}
