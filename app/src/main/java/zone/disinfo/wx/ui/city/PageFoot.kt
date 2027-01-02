package zone.disinfo.wx.ui.city

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
internal class PageLinks(val onNow: () -> Unit, val onPage: (String) -> Unit, val onDays: () -> Unit) {
    fun go(link: String) = when (link) {
        PageLie.NOW, PageLie.WEATHER -> onNow()
        PageLie.TEN_DAYS -> onDays()
        else -> onPage(link)
    }
}

/** Measures letters as they will be printed. */
internal fun ruler(measurer: TextMeasurer, density: Density, lie: PageLie) = PageLie.Companion.Ruler { text, size, face ->
    measurer.measure(text, lie.style(density, face, size * 1.2f, size), softWrap = false, maxLines = 1).size.width / density.density
}

/**
 * The foot of a page: five signs with their words, the one of [own], the page that is open, on its red seal. [away] from the present hour, the first word leads back to it. No
 * sign moves when another one changes. As long as no forecast is [told], Ten days is not there. In very large letters the words stand alone, three over two.
 */
@Composable
internal fun PagesRow(lie: PageLie, own: String, told: Boolean, away: Boolean, ink: Color, go: (String) -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val spots = remember(lie, away, told, density) {
        linkSpots(lie, away) { text, size, weight -> ruler(measurer, density, lie).width(text, size, Face(size, weight)) }.filter { told || it.link != PageLie.TEN_DAYS }
    }
    val signed = lie.rows == FootRows.One
    // Each sign stays itself when Ten days comes in before it with the forecast: a finger that lies on Radar just then is on Radar still.
    for (spot in spots) key(if (spot.link == PageLie.NOW) PageLie.WEATHER else spot.link) {
        val isOwn = spot.link == own || spot.link == PageLie.NOW && own == PageLie.WEATHER
        Box(
            Modifier.offset(spot.from.dp, (lie.foot + spot.top).dp).size((spot.to - spot.from).dp, spot.high.dp)
                .selectable(isOwn, remember { MutableInteractionSource() }, null, role = Role.Tab) { go(spot.link) }.testTag("tab_${spot.link.lowercase()}")
                .padding(start = if (signed) 0.dp else (spot.x - spot.from).dp),
            if (signed) Alignment.Center else Alignment.CenterStart,
        ) {
            val word = @Composable { Seated(spot.link, lie, Face(spot.size, if (isOwn) 700 else 500), spot.size * 1.3f, size = spot.size, colour = ink) }
            if (signed) SignedWord(spot.link, isOwn, ink, PageLie.SIGN) { word() } else word()
        }
    }
}

/** Where a word of the foot stands and where a finger finds it, in dp from the left end and from the upper edge of the foot: its letters begin at [x], and [from], [to], [top] and [high] tell the place that answers. */
internal class LinkSpot(val link: String, val x: Float, val from: Float, val to: Float, val top: Float, val high: Float, val size: Float)

/** Five columns of one breadth, each word in the middle of its own; or, in very large letters, three over two. */
internal fun linkSpots(lie: PageLie, away: Boolean, broad: (text: String, size: Float, weight: Int) -> Float): List<LinkSpot> {
    val size = lie.linkSize
    val top = lie.reel + lie.links
    /** Now takes the place of Weather, which is the broader word. */
    fun word(link: String) = if (away && link == PageLie.WEATHER) PageLie.NOW else link
    if (lie.rows == FootRows.One) {
        val links = PageLie.links(false)
        return links.mapIndexed { i, link ->
            val from = PageLie.FOOT_SIDE + i * lie.cell
            LinkSpot(word(link), from + (lie.cell - broad(word(link), size, 700)) / 2, from, from + lie.cell, top, PageLie.FOOT_ROW, size)
        }
    }
    val broads = PageLie.PILLAR.map { all -> all.maxOf { broad(it, size, 620) } }
    val gap = max(0f, lie.room - 2 * lie.footSide - broads.sum()) / 2
    return (0..1).flatMap { row ->
        PageLie.PILLAR.mapIndexedNotNull { i, all ->
            val x = lie.footSide + broads.take(i).sum() + i * gap
            all.getOrNull(row)?.let { LinkSpot(word(it), x, max(0f, x - gap / 2), min(lie.room, x + broads[i] + gap / 2), top + row * lie.fold, lie.fold, size) }
        }
    }
}
