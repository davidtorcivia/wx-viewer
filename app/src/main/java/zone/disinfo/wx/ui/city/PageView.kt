package zone.disinfo.wx.ui.city

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlinx.coroutines.launch
import zone.disinfo.wx.city.press.CityFacts
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.print.hourSwipe
import zone.disinfo.wx.ui.land.rememberMotion

internal val PAPER = Color(0xfff0e8d0)
internal val SUMI = Color(0xff071426)
/** The number where it stands on paper. */
private val NUMBER = Color(0xff1e426c)
/** Beside the picture. */
private val WALL = Color(0xffe0d6ba)

internal val WordInk.colour get() = Color(red, green, blue)

/** What lies over the page: nothing, or one of its own two sheets. */
internal enum class PageSheet { None, Details, TenDays }

/**
 * The whole page, but not what prints: [picture] is the window of the city, and [page] what the two tell each other. So it can be drawn without a chip.
 * It holds no forecast and starts nothing; all it knows is the [story].
 */
@Composable
internal fun PageView(story: PageStory, turn: PageTurn, page: CityPage, doors: PageDoors, modifier: Modifier = Modifier, picture: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val motion = rememberMotion()
    val scope = rememberCoroutineScope()
    val numeral = remember { Numeral.of(context) }
    var sheet by rememberSaveable { mutableStateOf(PageSheet.None) }
    SideEffect { turn.swipe.still = !motion }
    BoxWithConstraints(modifier.fillMaxSize().background(WALL)) {
        val insets = WindowInsets.safeDrawing
        val lie = PageLie(maxWidth.value, maxHeight.value, insets.getTop(density) / density.density, insets.getBottom(density) / density.density, density.fontScale)
        val measure = remember(lie, story, density.density) { measure(lie, story, numeral, density.density) }
        LaunchedEffect(measure, turn) {
            turn.lies(lie.width - lie.panel, density.density)
            page.measure = measure
        }
        Box(Modifier.offset(x = lie.panel.dp).width((lie.width - lie.panel).dp).fillMaxHeight(), content = picture)

        DayWall(lie, turn)
        val view = page.view
        val city = view?.numbers?.city
        // Of the hour that the press prints, not of the whole one the words speak of: letters turn with the sky behind them.
        val inks by remember(view, turn) { derivedStateOf { view?.light(turn.hour, page.wish)?.let { view.words(it).colour to view.top(it).colour } ?: (WordInk.Pale.colour to WordInk.Pale.colour) } }
        val ink = if (lie.beside) SUMI else inks.first
        val stop = story.stops[turn.stop]
        Box(Modifier.fillMaxSize().hourSwipe(turn.swipe, story.place) { stop.spoken }) {
            Words(lie, city, stop, story.warning.takeIf { turn.stop == 0 }, ink) { doors.onPage("Alerts") }
            val number = stop.number
            if (number != null) {
                val beside = lie.numberBeside(wordsFoot(lie, city))
                val placed = view?.placed
                if (beside != null) Number(numeral, number, beside, null, lie.panel - lie.left, lie.foot - 12 - beside, NUMBER)
                else if (placed?.numberHeight != null) Number(numeral, number, placed.numberHeight.toFloat(), placed.numberLeft?.plus(lie.panel)?.toFloat(), lie.panel + (placed.numberRight ?: 0.0).toFloat(), placed.numberTop!!.toFloat(), inks.first)
            }
        }
        PlacesRow(lie, doors, if (lie.beside) SUMI else inks.second)
        val low = if (lie.beside) SUMI else PAPER
        HourStrip(lie, story, turn, view?.strip, low)
        doors.notice?.let { Notice(lie, it, ink) }
        PagesRow(lie, turn.stop > 0, low, doors, { scope.launch { turn.swipe.go(0) } }, { sheet = PageSheet.Details }) { sheet = PageSheet.TenDays }
        when (sheet) {
            PageSheet.None -> Unit
            PageSheet.Details -> DetailsSheet(lie, stop) { sheet = PageSheet.None }
            PageSheet.TenDays -> TenDays(lie, story, { sheet = PageSheet.None }) { day ->
                sheet = PageSheet.None
                scope.launch { turn.to(day.at.toFloat()) }
            }
        }
        BackHandler(sheet != PageSheet.None) { sheet = PageSheet.None }
    }
}

/** The lower edge of the words, with room for two lines and the small one at every stop: so the picture never jumps while the hours turn. */
private fun wordsFoot(lie: PageLie, city: CityFacts?) = lie.lead(city) + 2 * lie.leadLine + if (lie.low) 0f else lie.lineAir + 20 * lie.letters

private fun measure(lie: PageLie, story: PageStory, numeral: Numeral, dots: Float) = CityPage.Measure { numbers, _ ->
    val city = numbers.city
    val widest = story.stops.mapNotNull { it.number }.distinct().maxOfOrNull(numeral::width)?.toDouble() ?: 0.0
    val high = if (widest == 0.0) 0.0 else PageLayout.numberHeight(city, lie.width.toDouble(), lie.height.toDouble())
    val printed = min(2f, dots).toDouble()
    if (lie.beside) PressWindow((lie.width - lie.panel).toDouble(), lie.height.toDouble(), printed, 0.0, 0.0, lie.height.toDouble(), widest, if (lie.numberBeside(wordsFoot(lie, city)) != null) 0.0 else min(high, lie.height * .3))
    else PressWindow(lie.width.toDouble(), lie.height.toDouble(), printed, wordsFoot(lie, city).toDouble(), lie.namesFoot.toDouble(), lie.foot.toDouble(), widest, high)
}

/** [high] dp, from [left] on, or up to [right] if that is null. */
@Composable
private fun Number(numeral: Numeral, value: Int, high: Float, left: Float?, right: Float, top: Float, ink: Color) {
    val dots = LocalDensity.current.density
    val path = remember(numeral, value, high, dots) { numeral.path(value, high * dots) }
    val x = left ?: (right - numeral.width(value) * high)
    Canvas(Modifier.fillMaxSize()) { translate(x * density, top * density) { drawPath(path, ink) } }
}
