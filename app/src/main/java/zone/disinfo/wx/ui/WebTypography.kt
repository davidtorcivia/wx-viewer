package zone.disinfo.wx.ui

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
import java.util.concurrent.ConcurrentHashMap
import zone.disinfo.wx.R

private val fontInstances = ConcurrentHashMap<Pair<Int, Float>, FontFamily>()

/** Exact source variable font; width expresses hierarchy independently of weight. */
@OptIn(ExperimentalTextApi::class)
fun webFont(width: Float = 96f, weight: Int = 400): FontFamily =
    fontInstances.getOrPut(weight to width) {
        FontFamily(
            Font(
                R.font.anybody_variable,
                weight = FontWeight(weight),
                variationSettings =
                    FontVariation.Settings(
                        FontVariation.weight(weight),
                        FontVariation.width(width),
                    ),
            )
        )
    }

private val familyInstances = ConcurrentHashMap<Float, FontFamily>()

@OptIn(ExperimentalTextApi::class)
fun webFontFamily(width: Float = 96f): FontFamily =
    familyInstances.getOrPut(width) {
        FontFamily(
            (100..900 step 100).map { weight ->
                Font(
                    R.font.anybody_variable,
                    weight = FontWeight(weight),
                    variationSettings =
                        FontVariation.Settings(
                            FontVariation.weight(weight),
                            FontVariation.width(width),
                        ),
                )
            }
        )
    }

/** CSS line boxes keep their leading, including a single line shorter than font metrics. */
fun webTextStyle(
    size: Float = 14f,
    width: Float = 96f,
    weight: Int = 400,
    lineHeight: Float = size * 1.35f,
    letterSpacing: Float = 0f,
): TextStyle =
    TextStyle(
        fontFamily = webFont(width, weight),
        fontWeight = FontWeight(weight),
        fontSynthesis = FontSynthesis.None,
        fontFeatureSettings = "tnum",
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
    size: Float = 14f,
    width: Float = 96f,
    weight: Int = 400,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    lineHeight: Float = size * 1.35f,
    maxLines: Int = Int.MAX_VALUE,
    letterSpacing: Float = 0f,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    Text(
        text,
        modifier,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        style = webTextStyle(size, width, weight, lineHeight, letterSpacing),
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
                24f,
                56f,
                760,
                Modifier.alignByBaseline().semantics { heading() },
                lineHeight = 28f,
            )
            if (source.isNotBlank())
                WebText(source, 12f, 100f, 450, Modifier.alignByBaseline(), Wx.colors.inkSoft)
        }
    }
}
