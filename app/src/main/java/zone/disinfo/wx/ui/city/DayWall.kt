package zone.disinfo.wx.ui.city

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import java.util.WeakHashMap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayAt
import zone.disinfo.wx.city.press.DayPrint
import zone.disinfo.wx.print.fall
import zone.disinfo.wx.print.rememberFall
import zone.disinfo.wx.ui.Wx

/**
 * Where the days hang: one framed print for each, on a wall of paper that follows the last hour. All in dp. A print shows the page of its day in small, as broad as it is and from the
 * strip of hours upwards, so whoever the camera keeps in sight on the page is whole in the frame too. [under]: the lower edge of what stands over a print.
 */
internal class DayFrames(private val lie: PageLie, under: Float) {
    private val broad = lie.width - lie.panel
    /** So much of the picture lies over the strip of hours. */
    private val deep = if (lie.beside) lie.height else lie.foot
    private val top = under + GAP
    private val high = deep - GAP - top
    val inset = if (high < 130) 6f else 10f
    /** Too low a page has none. */
    val isThere = high >= 60

    /** The outer edge of print [i] when the wall has come in by [wall]. */
    fun outside(i: Int, wall: Float): Rect = Rect(Offset(lie.width - wall + PageLie.SIDE + i * (broad - PageTurn.DAY_LESS), top), Size(broad - 2 * PageLie.SIDE, high))

    fun inside(i: Int, wall: Float): Rect = outside(i, wall).deflate(inset)

    /** How much smaller than the page the picture is in its frame, and where the page begins then. */
    val scale = (broad - 2 * PageLie.SIDE - 2 * inset).let { w -> maxOf(w / broad, (high - 2 * inset) / deep) }

    fun corner(i: Int, wall: Float): Offset = inside(i, wall).let { Offset(it.center.x - broad * scale / 2, it.bottom - deep * scale) }

    private companion object {
        /** Over and under a print. */
        const val GAP = 18f
    }
}

/**
 * There is one press and one glass. While the hours turn it fills the page; when a day has come to rest it hangs in the frame of that day, smaller, and prints it living. In
 * between the frames hold prints made before, and those go softly from over the glass once the glass shows the right hour.
 */
@Stable
internal class GlassSeat(private val turn: PageTurn, private val page: CityPage) {
    private var rested by mutableStateOf<Float?>(null)
    /** It has been in a frame, and since then not shown the hours again. */
    private var strayed by mutableStateOf(false)
    private val veil = Animatable(1f)

    /** The hour that the press is to print. Before the first day is wholly there, that is the last hour, which the wall covers. */
    fun hour(): Float = turn.glass { page.scene?.hour(it.day.toEpochDay()) }

    /** At which place of [turn] it hangs in a frame; null where it fills the page. */
    val at: Float? get() = if (turn.onWall) rested else null

    private fun isRight() = page.printed == hour()

    /** How strongly the print of a day still lies over the glass at this place: 1 is all. */
    fun over(): Float = if (at != turn.place || !isRight()) 1f else veil.value

    /** The same for the last hour, when the glass comes back out of a frame. */
    fun overHours(): Float = if (!strayed || turn.onWall || !turn.isEve) 0f else if (isRight()) veil.value else 1f

    suspend fun follow() = coroutineScope {
        launch {
            snapshotFlow { if (turn.onWall) turn.place else null }.collectLatest {
                if (it != null) delay(RESTS)
                rested = it
                if (it != null) strayed = true
            }
        }
        launch {
            snapshotFlow { Triple(isRight(), at, turn.isEve) }.collectLatest { (right, at) ->
                veil.snapTo(1f)
                if (!right || at == null && turn.onWall) return@collectLatest
                // What has been handed over is on the glass two pictures later.
                repeat(3) { withFrameNanos { } }
                veil.animateTo(0f, tween(FADE))
                if (at == null) strayed = false
            }
        }
    }

    private companion object {
        const val RESTS = 90L
        const val FADE = 200
    }
}

/**
 * The wall with its prints, and under it, as long as the glass hangs in a frame, the last hour, whose floor is seen under the strip of hours. It lies over the picture and under the words.
 * [days] are the names of the days in their order.
 */
@Composable
internal fun DayWall(lie: PageLie, turn: PageTurn, days: List<Long>, frames: DayFrames, page: CityPage, seat: GlassSeat, motion: Boolean) {
    val fibres = rememberFibres()
    val dark = Wx.colors.dark
    val wallColor = if (dark) NIGHT_WALL else WALL
    val edgeColor = if (dark) NIGHT_EDGE else EDGE
    val view = page.scene
    val strokes = remember(view) { days.associateWith { d -> view?.hour(d)?.let { view.strokes(it.toFloat()) } } }
    val falls by remember(strokes) { derivedStateOf { turn.nearWall && strokes.values.any { it != null } } }
    val seconds = if (falls && motion) rememberFall() else null
    val windowHole = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val broad = lie.width - lie.panel
        val dp = density
        val left = lie.panel * dp
        page.prints[DayAt.EVE]?.takeIf { it.share == 1f }?.let { eve ->
            val whole = Rect(left, 0f, size.width, size.height)
            val over = seat.overHours()
            if (over > 0) picture(eve, whole, whole.topLeft, broad, lie.height, over)
            else if (seat.at != null) picture(eve, Rect(left, lie.foot * dp, size.width, size.height), whole.topLeft, broad, lie.height)
        }
        val gone = turn.wall(broad)
        if (gone <= 0) return@Canvas
        val edge = maxOf(left, size.width - gone * dp)
        // The strip of an upright page melts into the dark floor; so the paper ends behind it.
        val foot = if (lie.beside) size.height else (lie.foot + if (lie.rows == FootRows.Fold) 0f else 28f) * dp
        val seen = if (!frames.isThere) emptyList() else days.indices.filter { i -> frames.outside(i, gone).let { it.right > lie.panel && it.left < lie.width } }
        val open = seen.firstOrNull { it == turn.day && seat.at == turn.place }
        clipRect(left, 0f, size.width, foot) {
            if (edge > left) shade(edge, -7 * dp, foot)
            // The frame in which the glass hangs is a window in the paper.
            windowHole.rewind()
            open?.let { windowHole.addRect(frames.inside(it, gone).times(dp)) }
            clipPath(windowHole, ClipOp.Difference) {
                paper(wallColor, fibres, Offset(edge, 0f), Size(size.width - edge, foot))
                if (edge > left) drawRect(edgeColor, Offset(edge, 0f), Size(dp, foot))
                for (i in seen) print(frames.outside(i, gone).times(dp), dark)
            }
            for (i in seen) {
                val print = page.prints[days[i]] ?: continue
                val over = if (i == open) seat.over() else 1f
                if (over <= 0) continue
                val at = frames.corner(i, gone) * dp
                picture(print, frames.inside(i, gone).times(dp), at, broad * frames.scale, lie.height * frames.scale, over)
                strokes[days[i]]?.let { s -> clipRect(frames.inside(i, gone).times(dp)) { fall(s, seconds?.doubleValue ?: 0.0, at, dp * frames.scale) } }
            }
        }
    }
}

internal fun DrawScope.clipRect(r: Rect, draw: DrawScope.() -> Unit) = clipRect(r.left, r.top, r.right, r.bottom, block = draw)

internal fun Rect.times(by: Float) = Rect(left * by, top * by, right * by, bottom * by)

private val dayImageCache = WeakHashMap<Bitmap, ImageBitmap>()

private fun cachedImage(bitmap: Bitmap): ImageBitmap = synchronized(dayImageCache) {
    dayImageCache.getOrPut(bitmap) { bitmap.asImageBitmap() }
}

/** Lays [print] so that its page of [wide] x [high] dp begins [at] this place, and shows of it what lies in [window]. */
internal fun DrawScope.picture(print: DayPrint, window: Rect, at: Offset, wide: Float, high: Float, alpha: Float = 1f) = clipRect(window) {
    val image = cachedImage(print.picture)
    // Half a dot more at every side, so that no paper shines through where the numbers are rounded.
    drawImage(
        image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset(at.x.roundToInt(), at.y.roundToInt()),
        IntSize((wide * density).roundToInt() + 1, (high * print.share * density).roundToInt() + 1), alpha = alpha, filterQuality = FilterQuality.Medium,
    )
}

/** The margin of a print and two crisp layered drop-shadow passes under it (5x less overdraw). */
internal fun DrawScope.print(p: Rect, dark: Boolean = false) {
    val outer = p.inflate(1.2f * density).translate(0f, 4.5f * density)
    if (outer.width > 0 && outer.height > 0) drawRoundRect(if (dark) SHADE_NIGHT_OUTER else SHADE_OUTER, outer.topLeft, outer.size, CornerRadius(4.5f * density))
    val close = p.deflate(0.8f * density).translate(0f, 2f * density)
    if (close.width > 0 && close.height > 0) drawRoundRect(if (dark) SHADE_NIGHT_CLOSE else SHADE_CLOSE, close.topLeft, close.size, CornerRadius(2f * density))
    drawRect(if (dark) NIGHT_MARGIN else MARGIN, p.topLeft, p.size)
    drawRect(if (dark) NIGHT_EDGE else EDGE, p.topLeft, p.size, style = Stroke(.75f * density))
}

private val SHADE_OUTER = Color(40, 34, 20, 26)
private val SHADE_CLOSE = Color(40, 34, 20, 44)
private val SHADE_NIGHT_OUTER = Color(6, 12, 20, 72)
private val SHADE_NIGHT_CLOSE = Color(6, 12, 20, 110)

/** The soft shade that an edge of paper throws, [way] pixels to its side. */
internal fun DrawScope.shade(edge: Float, way: Float, high: Float) =
    drawRect(Brush.horizontalGradient(listOf(Color(0, 0, 0, 64), Color.Transparent), edge, edge + way), Offset(minOf(edge, edge + way), 0f), Size(kotlin.math.abs(way), high))
