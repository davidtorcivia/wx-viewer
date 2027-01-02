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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlin.math.max
import kotlin.math.min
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
internal val DAY_RULE = Color(53, 50, 45, 158)

/** Aizome indigo-dyed night paper tokens shared across sheets, walls, and rooms. */
internal val NIGHT_PAPER = Color(0xff202c39)
internal val NIGHT_CARD = Color(0xff2a3745)
internal val NIGHT_WALL = Color(0xff1b2633)
internal val NIGHT_MARGIN = Color(0xff273545)
internal val NIGHT_EDGE = Color(243, 236, 216, 62)
internal val NIGHT_INK = Color(0xfff3ecd8)
internal val NIGHT_NUMBER = Color(0xff9cc0e6)
internal val NIGHT_RULE = Color(243, 236, 216, 96)

internal val WordInk.colour get() = Color(red, green, blue)

/** Process-wide cache of decoded paper fibres and density-scaled shader brushes. */
internal object PaperFibres {
    @Volatile private var sheet: androidx.compose.ui.graphics.ImageBitmap? = null
    private val brushes = java.util.concurrent.ConcurrentHashMap<Int, Brush>()

    fun peek(density: Float): Brush? = brushes[density.toBits()]

    fun load(context: android.content.Context, density: Float): Brush? {
        val key = density.toBits()
        brushes[key]?.let { return it }
        val bitmap = sheet ?: synchronized(this) {
            sheet ?: context.applicationContext.assets.open("page/paper.webp").use(BitmapFactory::decodeStream)?.asImageBitmap()?.also { sheet = it }
        } ?: return null
        return brushes.getOrPut(key) {
            val shader = ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated)
            shader.setLocalMatrix(Matrix().apply { setScale(SHEET * density / bitmap.width, SHEET * density / bitmap.height) })
            ShaderBrush(shader)
        }
    }
}

/** The fibres of the paper, laid over any of its colours; immediate if preloaded, else loaded once off Main. */
@Composable
internal fun rememberFibres(): Brush? {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val initial = PaperFibres.peek(density)
    val fibres by produceState(initial, density) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { PaperFibres.load(context, density) }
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
 * [parted]: a storm's edge goes through these letters, and behind it they have another ink.
 */
internal fun Modifier.inked(ink: () -> Color, onPaper: Color, left: Float, page: Float, parted: () -> Parted? = { null }, edge: () -> Float): Modifier =
    layout { measurable, constraints ->
        val rim = RIM.roundToPx()
        val sheet = measurable.measure(constraints.offset(2 * rim, 2 * rim))
        layout(sheet.width - 2 * rim, sheet.height - 2 * rim) { sheet.place(-rim, -rim) }
    }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val cut = (page - edge() - left + RIM.toPx()).coerceIn(0f, size.width)
        if (cut > 0) drawRect(ink(), size = Size(cut, size.height), blendMode = BlendMode.SrcIn)
        if (cut > 0) parted()?.let { p ->
            val rim = RIM.toPx()
            clipRect(right = cut) { drawPath(p.behind(rim, size), p.ink, blendMode = BlendMode.SrcIn) }
        }
        if (cut < size.width) drawRect(onPaper, Offset(cut, 0f), Size(max(0f, size.width - cut), size.height), blendMode = BlendMode.SrcIn)
    }.padding(RIM)

private val RIM = 6.dp

/** The edge of a storm over letters: behind it, to its left if [isLeft], they stand in this [ink]. [edge] is its x for a y, both in pixels from the upper left corner of what stands there. */
internal class Parted(val ink: Color, private val isLeft: Boolean, private val edge: (Float) -> Float) {
    fun behind(rim: Float, size: Size): Path = Path().apply {
        val side = if (isLeft) -1f else size.width + 1
        moveTo(side, 0f)
        var y = 0f
        // It is torn, so nearly every row has its own.
        while (true) {
            lineTo(edge(y - rim) + rim, y)
            if (y >= size.height) break
            y = min(size.height, y + ROW)
        }
        lineTo(side, size.height)
        close()
    }

    private companion object {
        const val ROW = 3f
    }
}

/** A row that can be pulled goes softly out at the ends that hide more of it. */
internal fun Modifier.fading(before: () -> Boolean, after: () -> Boolean, soft: Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (before()) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, soft), size = Size(soft, size.height), blendMode = BlendMode.DstIn)
        if (after()) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - soft, size.width), Offset(size.width - soft, 0f), Size(soft, size.height), blendMode = BlendMode.DstIn)
    }
