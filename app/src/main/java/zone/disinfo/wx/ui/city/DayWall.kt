package zone.disinfo.wx.ui.city

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * The place of the day pages: behind the last hour the picture hangs as a framed print on a wall of paper. [PageTurn.wall] says how far the page has come
 * there. It lies over the picture and under the words.
 */
@Composable
internal fun DayWall(lie: PageLie, turn: PageTurn) = Canvas(Modifier.fillMaxSize()) {
    val there = turn.wall
    if (there <= 0 || lie.beside) return@Canvas
    val margin = 18 * there * density
    val print = Rect(margin, margin, size.width - margin, lie.foot * density - margin)
    drawRect(PAPER, size = Size(size.width, print.top))
    drawRect(PAPER, Offset(0f, print.bottom), Size(size.width, lie.foot * density - print.bottom))
    drawRect(PAPER, Offset(0f, print.top), Size(print.left, print.height))
    drawRect(PAPER, Offset(print.right, print.top), Size(size.width - print.right, print.height))
}
