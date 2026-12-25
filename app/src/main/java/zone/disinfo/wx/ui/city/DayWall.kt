package zone.disinfo.wx.ui.city

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath

/**
 * Behind the last hour comes a wall of paper, and on it one framed print for every day. The frames are windows in the paper: what is seen in them is the living picture itself, so it is
 * always of that very day, and rain falls in it. It lies over the picture and under the words. [under]: the lower edge of what stands over a print, in dp.
 */
@Composable
internal fun DayWall(lie: PageLie, turn: PageTurn, days: Int, under: Float) {
    val fibres = rememberFibres()
    Canvas(Modifier.fillMaxSize()) {
        val broad = lie.width - lie.panel
        val gone = turn.wall(broad)
        if (gone <= 0) return@Canvas
        val dp = density
        val left = lie.panel * dp
        val edge = maxOf(left, size.width - gone * dp)
        // The strip of an upright page melts into the dark floor; so the paper ends behind it.
        val foot = if (lie.beside) size.height else (lie.foot + if (lie.rows == FootRows.Fold) 0f else 28f) * dp
        val top = (under + GAP) * dp
        val high = (if (lie.beside) lie.height else lie.foot) * dp - GAP * dp - top
        val prints = if (high < 60 * dp) emptyList() else (0 until days).map { i -> Offset(size.width - gone * dp + (PageLie.SIDE + i * (broad - PageTurn.DAY_LESS)) * dp, top) }
            .filter { it.x < size.width && it.x + (broad - 2 * PageLie.SIDE) * dp > left }.map { Rect(it, Size((broad - 2 * PageLie.SIDE) * dp, high)) }
        val inset = (if (high < 130 * dp) 6 else 10) * dp
        val windows = Path().apply { for (p in prints) addRect(p.deflate(inset)) }
        clipPath(Path().apply { addRect(Rect(left, 0f, size.width, foot)) }) {
            if (edge > left) shade(edge, -7 * dp, foot)
            clipPath(windows, ClipOp.Difference) {
                paper(WALL, fibres, Offset(edge, 0f), Size(size.width - edge, foot))
                if (edge > left) drawRect(EDGE, Offset(edge, 0f), Size(dp, foot))
                for (p in prints) print(p)
            }
        }
    }
}

/** The margin of a print and the little shade under it. */
private fun DrawScope.print(p: Rect) {
    // Many thin ones over each other are soft.
    for (i in 1..7) drawRect(Color(40, 34, 20, 9), Offset(p.left + (i * .5f - 1) * density, p.top + 2 * density), Size(p.width + (2 - i) * density, p.height + (6 - i * .8f) * density))
    drawRect(MARGIN, p.topLeft, p.size)
    drawRect(EDGE, p.topLeft, p.size, style = Stroke(.75f * density))
}

/** The soft shade that an edge of paper throws, [way] pixels to its side. */
internal fun DrawScope.shade(edge: Float, way: Float, high: Float) =
    drawRect(Brush.horizontalGradient(listOf(Color(0, 0, 0, 64), Color.Transparent), edge, edge + way), Offset(minOf(edge, edge + way), 0f), Size(kotlin.math.abs(way), high))

/** Dp over and under a print. */
private const val GAP = 18f
