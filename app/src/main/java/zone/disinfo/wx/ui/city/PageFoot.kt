package zone.disinfo.wx.ui.city

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/** What the words of the foot do. */
internal class PageLinks(val onNow: () -> Unit, val onPage: (String) -> Unit, val onDetails: () -> Unit, val onDays: () -> Unit) {
    fun go(link: String) = when (link) {
        PageLie.NOW, PageLie.WEATHER -> onNow()
        PageLie.DETAILS -> onDetails()
        PageLie.TEN_DAYS -> onDays()
        else -> onPage(link)
    }
}

/** Measures letters as they will be printed. */
internal fun ruler(measurer: TextMeasurer, density: Density, lie: PageLie) = PageLie.Companion.Ruler { text, size, face ->
    measurer.measure(text, lie.style(density, face, size * 1.2f, size), softWrap = false, maxLines = 1).size.width / density.density
}

/**
 * The pages of the app, and the two that this page has itself. [away] from the present hour, the first word leads back to it; while Details is [open] its word shuts it.
 * No word moves when another one changes. As long as no forecast is [told] the two that would open it are not there.
 */
@Composable
internal fun PagesRow(lie: PageLie, told: Boolean, away: Boolean, open: Boolean, ink: Color, links: PageLinks) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val spots = remember(lie, away, told, density) {
        linkSpots(lie, away) { text, size, weight -> ruler(measurer, density, lie).width(text, size, Face(size, weight)) }.filter { told || it.link != PageLie.DETAILS && it.link != PageLie.TEN_DAYS }
    }
    for (spot in spots) {
        val finger = Modifier.offset(spot.from.dp, (lie.foot + spot.top).dp).width((spot.to - spot.from).dp).height(spot.high.dp)
        Box(finger) { Link(lie, spot.link, open, ink, links, Modifier.fillMaxSize().padding(start = (spot.x - spot.from).dp).offset(y = (spot.middle - spot.top - spot.high / 2).dp), spot.sign, spot.size) }
    }
}

/**
 * Where a word of the foot stands and where a finger finds it, in dp from the left end and from the upper edge of the foot: its letters, or the little angle before them,
 * begin at [x], [middle] is the middle of its line, and [from], [to], [top] and [high] tell the place that answers.
 */
internal class LinkSpot(val link: String, val x: Float, val middle: Float, val from: Float, val to: Float, val top: Float, val high: Float, val size: Float, val sign: Boolean)

/** One row of six words, each a finger high; or two rows, where the page's own words stand over those of the app; or, in very large letters, two rows of three under one another. */
internal fun linkSpots(lie: PageLie, away: Boolean, broad: (text: String, size: Float, weight: Int) -> Float): List<LinkSpot> {
    fun row(links: List<String>, size: Float, middle: Float, top: Float, high: Float): List<LinkSpot> {
        val broads = links.map { broad(it, size, PageLie.weight(it)) }
        val gap = max(0f, lie.room - 2 * lie.footSide - broads.sum()) / (links.size - 1)
        var x = lie.footSide
        return links.mapIndexed { i, link ->
            // Of the row that never changes Weather keeps the place, whatever word stands there.
            val now = if (away && lie.rows == FootRows.One && link == PageLie.WEATHER) PageLie.NOW else link
            LinkSpot(now, x, middle, max(0f, x - gap / 2), min(lie.room, x + broads[i] + gap / 2), top, high, size, now == PageLie.NOW).also { x += broads[i] + gap }
        }
    }
    if (lie.rows == FootRows.Fold) {
        val rows = listOf(listOf(if (away) PageLie.NOW else PageLie.WEATHER, PageLie.DETAILS, PageLie.TEN_DAYS), PageDoors.PAGES)
        val broads = (0..2).map { i -> max(broad(listOf(PageLie.WEATHER, PageLie.DETAILS, PageLie.TEN_DAYS)[i], lie.linkSize, 620), broad(PageDoors.PAGES[i], lie.linkSize, 620)) }
        val gap = max(0f, lie.room - 2 * lie.footSide - broads.sum()) / 2
        return rows.flatMapIndexed { row, links ->
            val top = lie.reel + lie.links + row * lie.fold
            links.mapIndexed { i, link ->
                val x = lie.footSide + broads.take(i).sum() + i * gap
                LinkSpot(link, x, top + lie.fold / 2, max(0f, x - gap / 2), min(lie.room, x + broads[i] + gap / 2), top, lie.fold, lie.linkSize, false)
            }
        }
    }
    val first = lie.reel + lie.links + lie.linkLine / 2
    if (lie.rows == FootRows.One) return row(PageLie.links(false), lie.linkSize, first, min(first - FINGER / 2, lie.height - lie.foot - FINGER), FINGER)
    // Between two rows the way is shared; the upper one reaches up over the temperatures, the lower one down to the edge.
    val second = lie.reel + lie.pages + 10 * lie.letters
    val between = min((first + lie.linkLine / 2 + second - 10 * lie.letters) / 2, lie.height - lie.foot - FINGER)
    val size = lie.linkSize
    val sign = SIGN * size
    fun own(link: String, right: Float?, sign: Float): LinkSpot {
        val long = sign + broad(link, size, PageLie.weight(link))
        val x = right?.minus(long) ?: lie.footSide
        return LinkSpot(link, x, first, x - 9, x + long + 9, between - FINGER, FINGER, size, sign > 0)
    }
    val days = own(PageLie.TEN_DAYS, lie.room - lie.footSide, 0f)
    return listOfNotNull(if (away) own(PageLie.NOW, null, sign) else null, own(PageLie.DETAILS, days.x - 18, sign), days) +
        row(listOf(PageLie.WEATHER) + PageDoors.PAGES, Face.PLACE.size * lie.letters, second, between, lie.height - lie.foot - between)
}

/** How broad the little angle before a word is with the way behind it, in shares of its letters. */
internal const val SIGN = 1.15f

@Composable
private fun Link(lie: PageLie, link: String, open: Boolean, ink: Color, links: PageLinks, modifier: Modifier, sign: Boolean, size: Float = lie.linkSize) = Row(
    Modifier.clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { links.go(link) }.testTag("tab_${link.lowercase()}").then(modifier),
    Arrangement.Start, Alignment.CenterVertically,
) {
    if (sign && link == PageLie.NOW) Chevron(size, ink, back = true)
    if (sign && link == PageLie.DETAILS) Chevron(size, ink, back = false, down = open)
    Seated(if (open && link == PageLie.DETAILS) CLOSE else link, lie, Face(size, PageLie.weight(link)), 20 * lie.letters, size = size, colour = ink)
}

private const val CLOSE = "Close"

/** The little angle before "Now" and "Details", in the size of their letters. */
@Composable
private fun Chevron(size: Float, ink: Color, back: Boolean, down: Boolean = false) = Canvas(Modifier.width((SIGN * size).dp).height(size.dp)) {
    val dp = density
    val arm = .42f * size * dp * .7071f
    val at = Offset(arm + 1.2f * dp, this.size.height / 2 + (if (back) .1f else .16f) * size * dp)
    val path = Path().apply {
        if (back) { moveTo(at.x + arm / 2, at.y - arm); lineTo(at.x - arm / 2, at.y); lineTo(at.x + arm / 2, at.y + arm) }
        else (if (down) -1 else 1).let { d -> moveTo(at.x - arm, at.y + d * arm / 2); lineTo(at.x, at.y - d * arm / 2); lineTo(at.x + arm, at.y + d * arm / 2) }
    }
    drawPath(path, ink, style = Stroke(1.15f * dp, cap = StrokeCap.Square))
}
