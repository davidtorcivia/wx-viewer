package zone.disinfo.wx.ui.city

import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.press.WordInk

/** Paper of the foot's letters, of a sheet and of the wall. */
internal val PAPER = Color(0xfff0e8d0)
internal val CARD = Color(0xffe9e1ca)
internal val WALL = Color(0xffe0d6ba)
/** The margin of a framed print, and its edge. */
internal val MARGIN = Color(0xfff1ead6)
internal val EDGE = Color(53, 50, 45, 140)
/** Ink on paper, and the blue of the number there. */
internal val SUMI = Color(0xff071426)
internal val NUMBER = Color(0xff1e426c)

internal val WordInk.colour get() = Color(red, green, blue)

/** The fibres of the paper, laid over any of its colours; null for the moment in which they are read. */
@Composable
internal fun rememberFibres(): Brush? {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val fibres by produceState<Brush?>(null, density) {
        value = withContext(Dispatchers.IO) {
            val sheet = context.assets.open("page/paper.webp").use(BitmapFactory::decodeStream) ?: return@withContext null
            val shader = ImageShader(sheet.asImageBitmap(), TileMode.Repeated, TileMode.Repeated)
            shader.setLocalMatrix(Matrix().apply { setScale(SHEET * density / sheet.width, SHEET * density / sheet.height) })
            ShaderBrush(shader)
        }
    }
    return fibres
}

/** Dp of one sheet of fibres. */
private const val SHEET = 240f

internal fun DrawScope.paper(colour: Color, fibres: Brush?, from: Offset = Offset.Zero, size: Size = Size(this.size.width - from.x, this.size.height - from.y)) {
    drawRect(colour, from, size)
    if (fibres != null) drawRect(fibres, from, size)
}

/**
 * Prints whatever letters stand here in one ink, whatever colour they have: [ink] on the picture, [onPaper] where the wall of the days has come in, [edge] pixels from
 * the right end of the page. So letters turn with the sky and are cut by the edge of the paper without being composed again.
 * [left]: where on the page this stands, [page] how wide the page is, in pixels. Its sheet is cut at its edges, so it is [RIM] larger all round than what stands on it: the feet of the
 * last line and round figures reach over their own bounds.
 */
internal fun Modifier.inked(ink: () -> Color, onPaper: Color, left: Float, page: Float, edge: () -> Float): Modifier =
    layout { measurable, constraints ->
        val rim = RIM.roundToPx()
        val sheet = measurable.measure(constraints.offset(2 * rim, 2 * rim))
        layout(sheet.width - 2 * rim, sheet.height - 2 * rim) { sheet.place(-rim, -rim) }
    }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val cut = (page - edge() - left + RIM.toPx()).coerceIn(0f, size.width)
        if (cut > 0) drawRect(ink(), size = Size(cut, size.height), blendMode = BlendMode.SrcIn)
        if (cut < size.width) drawRect(onPaper, Offset(cut, 0f), Size(max(0f, size.width - cut), size.height), blendMode = BlendMode.SrcIn)
    }.padding(RIM)

private val RIM = 6.dp

/** A row that can be pulled goes softly out at the ends that hide more of it. */
internal fun Modifier.fading(before: () -> Boolean, after: () -> Boolean, soft: Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (before()) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, soft), size = Size(soft, size.height), blendMode = BlendMode.DstIn)
        if (after()) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - soft, size.width), Offset(size.width - soft, 0f), Size(soft, size.height), blendMode = BlendMode.DstIn)
    }
