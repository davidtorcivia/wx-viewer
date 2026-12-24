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
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.city.press.StripPainter

/** The strip of hours that is pulled past its pin, with hours and temperatures under it. */
@Composable
internal fun HourStrip(lie: PageLie, story: PageStory, turn: PageTurn, painter: StripPainter?, ink: Color) {
    val density = LocalDensity.current
    val pieces = remember(painter) { mutableStateListOf<ImageBitmap>() }
    LaunchedEffect(painter, story.stops.size == 1) {
        // Nobody has forecast a sky: bare paper.
        if (story.stops.size == 1) return@LaunchedEffect pieces.clear()
        val all = StripAxis.x(story.stops.last().at + 12f)
        for (i in 0 until ceil(all / PIECE).toInt()) pieces += withContext(Dispatchers.Default) {
            PictureCase.System.bitmap((painter ?: return@withContext null)?.paint(i * PIECE, PIECE, density.density) ?: return@withContext null).asImageBitmap()
        } ?: break
    }
    Box(Modifier.offset(y = lie.foot.dp).width(lie.room.dp).height(lie.reel.dp).clipToBounds().clearAndSetSemantics {}) {
        Canvas(Modifier.width(lie.room.dp).height(lie.strip.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val from = (StripAxis.PIN - StripAxis.x(turn.hour)) * this.density
            // On an upright page four dp of its sky are over the edge.
            val up = if (lie.beside) 0f else -4 * this.density
            pieces.forEachIndexed { i, p -> drawImage(p, IntOffset.Zero, IntSize(p.width, p.height), IntOffset((from + i * PIECE * this.density).roundToInt(), up.roundToInt()), IntSize(p.width, p.height)) }
            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - 10 * this.density, size.height), blendMode = BlendMode.DstIn)
        }
        val now = lie.hourStyle(density, true).copy(if (lie.beside) NOW_ON_PAPER else NOW)
        val hour = lie.hourStyle(density, false).copy(ink)
        val temperature = lie.temperatureStyle(density).copy(ink)
        if (story.stops.size > 1) for (stop in story.stops) {
            val says = when (stop) {
                is PageHour -> if (stop.at == 0 || (stop.at % 3 == 0)) stop.label else continue
                is PageDay -> stop.short
            }
            Label(lie, turn, stop.at, says, stop.number, if (stop.at == 0) now else hour, temperature)
        }
        // The pin.
        Canvas(Modifier.fillMaxSize()) {
            drawLine(PIN, Offset(StripAxis.PIN * this.density, this.density), Offset(StripAxis.PIN * this.density, (lie.strip - 4) * this.density), 2 * this.density)
        }
    }
}

@Composable
private fun Label(lie: PageLie, turn: PageTurn, at: Int, says: String, number: Int?, style: TextStyle, temperature: TextStyle) {
    val x = StripAxis.x(at.toFloat())
    Box(Modifier.offset { IntOffset(((x + StripAxis.PIN - StripAxis.x(turn.hour)) * density).roundToInt(), ((lie.strip - 1) * density).roundToInt()) }) {
        BasicText(says, style = style, softWrap = false)
        if (number != null) BasicText("$number°", Modifier.offset(y = (17 * lie.letters).dp), temperature, softWrap = false)
    }
}

/** The pages of the app, and the two that this page has itself. */
@Composable
internal fun PagesRow(lie: PageLie, away: Boolean, ink: Color, doors: PageDoors, onNow: () -> Unit, onDetails: () -> Unit, onDays: () -> Unit) {
    val density = LocalDensity.current
    val side = if (lie.room / lie.letters < 410) 18 else 24
    Row(
        Modifier.offset(y = (lie.foot + lie.reel).dp).width(lie.room.dp).height((lie.height - lie.foot - lie.reel - lie.bottom).dp).padding(horizontal = side.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val all = listOf<Pair<String, () -> Unit>>((if (away) "Now" else "Weather") to onNow) + PageDoors.PAGES.map { it to { doors.onPage(it) } } + listOf("Details" to onDetails, "Ten days" to onDays)
        all.forEachIndexed { i, (name, go) ->
            Box(Modifier.requiredHeight(48.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = go), Alignment.Center) {
                BasicText(name, style = lie.tabStyle(density, i == 0).copy(ink), softWrap = false)
            }
        }
    }
}

private const val PIECE = 256
private val NOW = Color(0xfff7b09f)
private val NOW_ON_PAPER = Color(0xff9c2a18)
private val PIN = Color(0xffc8412c)
