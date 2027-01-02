package zone.disinfo.wx.ui.city

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.sheet.StripPrint
import zone.disinfo.wx.ui.rooms.cut
import zone.disinfo.wx.ui.rooms.roomInk
import zone.disinfo.wx.ui.rooms.roomPaper

/**
 * Where the days of Ten days stand, in dp: from [left], [broad] wide, between [top] and [foot], in [columns] of rows [high] high. All of them are seen at once wherever the letters
 * leave room for that; else the page is pulled.
 */
internal class DaysLie(lie: PageLie, days: Int, /** How high the line over them is, with its air. */ head: Float) {
    /** Beside the panel with the name of the place, if there is a page there that days have room on. */
    val isBeside = lie.beside && lie.width - lie.panel >= 300
    private val low = lie.height - max(lie.bottom, 10f)
    val left = if (isBeside) lie.panel + 20 else EDGE
    val broad = (if (isBeside) lie.width - 20 else lie.room - EDGE) - left
    val top = if (isBeside) max(12f, lie.top) else lie.namesFoot + 12 * lie.grow + head
    val foot = if (isBeside) low else lie.foot + lie.reel + lie.links - 2
    private val room = foot - top
    val columns = if (days > 5 && room / days < LEAST * lie.letters && broad / 2 >= 200 * lie.letters) 2 else 1
    val rows = (days + columns - 1) / columns
    val each = (broad - (columns - 1) * GAP) / columns
    /** The words of a day have a line of their own, under its name. */
    val isStacked = each / lie.letters < 240
    /** In two columns, on a phone on its side, there is one line of words and little air. */
    val isTight = isStacked && columns > 1
    val least = (if (isTight) 70f else if (isStacked) 82f else LEAST) * lie.letters
    /** How high the letters under and over a print are together, with their air. */
    private val words = (if (isTight) 54 else if (isStacked) 60 else 23) * lie.letters
    val high = (room / max(1, rows)).coerceIn(least, max(least, 80 * lie.letters))
    /** On a small phone the date stands beside the name, not under it. */
    val isLow = !isStacked && high < 60 * lie.letters
    /** Dp of plain letters that the name of a day takes. */
    val name = if (isLow) 64f else 54f
    /** The print of a day: as broad as its row leaves it, and as many hours of the day are seen. */
    val printHigh = (high - words).coerceIn(20f, min(DayPrints.HIGH, if (isTight) 24f else DayPrints.HIGH))
    val isWhole get() = high * rows <= room + .5f

    /** Dp that the print of a day has beside its name and its degrees; [high] is the highest of all of them, for three figures are broader. */
    fun printBroad(high: Int, letters: Float): Int = (if (isStacked) each else each - (name + 38 + 10 + if (high >= 100) 50 else 38) * letters).coerceIn(48f, (DayPrints.HOURS * StripAxis.HOUR).toFloat()).toInt()

    companion object {
        /** The lowest row whose print still shows the land. */
        const val LEAST = 45f
        const val EDGE = PageLie.SIDE
        const val GAP = 28f
    }
}

/**
 * The prints of the days: cuts of the strip of hours, each a day by itself from dawn to night, with its own sky, its rain at the hours when it falls, and the land under it. They are printed one
 * after the other as soon as somebody looks, and stay as long as the forecast does.
 */
internal class DayPrints(private val days: List<PageDay>, private val strip: StripPrint?) {
    private val made = mutableStateMapOf<Pair<Int, Int>, ImageBitmap>()

    /** That of day [i], [broad] dp broad. */
    operator fun get(i: Int, broad: Int): ImageBitmap? = made[i to broad]

    suspend fun print(broad: Int, dots: Float) {
        val strip = strip ?: return
        val pending = days.withIndex().filter { (i, day) -> made[i to broad] == null && day.sky != null }
        if (pending.isEmpty()) return
        // Paint days in parallel batches of 4 across CPU cores (~4x faster Ten Days open).
        for (batch in pending.chunked(4)) {
            val painted = coroutineScope {
                batch.map { (i, day) ->
                    async(Dispatchers.Default) {
                        val sky = day.sky ?: return@async i to null
                        // Noon and the hour after it stand in the middle. Of today what is still to come is seen, from now on.
                        val left = if (day.from == 0) StripAxis.PIN.toInt() else (StripAxis.x(13f - PageDay.DAWN) - broad / 2f).roundToInt()
                        i to strip.of(sky, day.from).paint(left, broad, dots).let(PictureCase.System::bitmap)?.asImageBitmap()
                    }
                }.map { it.await() }
            }
            for ((i, bmp) in painted) {
                if (bmp == null) return
                made[i to broad] = bmp
            }
        }
    }

    companion object {
        /** So much of a strip is seen at most, in dp, and where it ends: under that it is wiped away. */
        const val HIGH = 46f
        const val FOOT = 49f
        /** Hours that a print has at most, from dawn on. */
        const val HOURS = 16
    }
}

/** Ten days: each a row with its print, what falls, and its highest and lowest temperature. One of them, touched, is travelled to. The name of the place and the foot are those of every page. */
@Composable
internal fun TenDays(lie: PageLie, story: PageStory, doors: PageDoors, prints: DayPrints, fibres: Brush?, onClose: () -> Unit, onDay: (PageDay) -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val ink = roomInk
    val sheet = roomPaper
    // In one line if it need not be much smaller for that: the days have the height.
    val full = min(Face.HEAD.size * lie.letters, lie.room * .068f)
    val whole = story.tenDays.joinToString(" ")
    val share = remember(lie, whole, density) { (lie.room - 2 * DaysLie.EDGE) / ruler(measurer, density, lie).width(whole, full, Face.HEAD) * .98f }
    val lines = if (share >= .78f) listOf(whole) else story.tenDays
    val size = if (lines.size == 1) full * min(1f, share) else full
    val line = size * 1.2f
    val context = story.tenDaysContext
    val contextLine = 17f * lie.letters
    val headHeight = lines.size * line + (if (context != null) contextLine + 4f else 0f) + 8 * lie.grow
    val at = DaysLie(lie, story.days.size, headHeight)
    val broad = at.printBroad(story.days.maxOfOrNull { it.high ?: 0 } ?: 0, lie.letters)
    LaunchedEffect(prints, broad, density.density) { prints.print(broad, density.density) }
    Box(Modifier.fillMaxSize().drawBehind { paper(sheet, fibres) }.semantics { paneTitle = PageLie.TEN_DAYS }.testTag("ten_days")) {
        Column(Modifier.offset((if (at.isBeside) lie.left else DaysLie.EDGE).dp, (lie.namesFoot + 12 * lie.grow).dp).width((lie.room - 2 * DaysLie.EDGE).dp)) {
            BasicText(
                PageLie.glued(lines.joinToString("\n")),
                Modifier.semantics { heading() },
                lie.style(density, Face.HEAD, line, size).copy(ink),
            )
            if (context != null) {
                BasicText(
                    PageLie.glued(context),
                    Modifier.padding(top = 3.dp),
                    lie.style(density, Face.DATE, contextLine).copy(ink.copy(alpha = .72f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(Modifier.offset(at.left.dp, at.top.dp).width(at.broad.dp).height((at.foot - at.top).dp).verticalScroll(rememberScrollState(), enabled = !at.isWhole)) {
            Row(horizontalArrangement = Arrangement.spacedBy(DaysLie.GAP.dp)) {
                story.days.withIndex().chunked(max(1, at.rows)).forEach { column ->
                    Column(Modifier.width(at.each.dp)) { column.forEachIndexed { row, (i, day) -> DayRow(lie, at, day, ink, broad, row > 0, { prints[i, broad] }) { onDay(day) } } }
                }
            }
        }
        PlacesRow(lie, doors, Modifier.inked({ ink }, ink, 0f, lie.width * density.density) { 0f })
        Box(Modifier.offset(y = (lie.foot + lie.reel + lie.links).dp).width(lie.room.dp).height(1.dp).drawBehind { cut(ink, 0f) })
        PagesRow(lie, PageLie.TEN_DAYS, told = true, away = false, ink) { if (it == PageLie.WEATHER) onClose() else if (it != PageLie.TEN_DAYS) doors.onPage(it) }
    }
}

@Composable
private fun DayRow(lie: PageLie, at: DaysLie, day: PageDay, ink: Color, broad: Int, isCut: Boolean, print: () -> ImageBitmap?, onDay: () -> Unit) {
    val l = lie.letters
    val density = LocalDensity.current
    @Composable
    fun text(says: String, face: Face, modifier: Modifier = Modifier, size: Float = face.size * l, line: Float = size * 1.2f, colour: Color = ink, lines: Int = 1) =
        BasicText(PageLie.glued(says), modifier, lie.style(density, face, line, size).copy(colour), overflow = TextOverflow.Ellipsis, maxLines = lines, softWrap = lines > 1)
    val degrees = @Composable {
        text(day.high?.let { "$it°" } ?: "–", HIGH, line = HIGH.size * l * if (at.isTight) 1f else 1.2f)
        Box(Modifier.width((38 * l).dp), Alignment.CenterEnd) { day.low?.let { text("$it°", LOW, line = LOW.size * l * 1.1f, colour = ink.copy(alpha = .72f)) } }
    }
    val spoken = PageSpoken.of("${day.name}, ${PageWords.date(day.day)}", day.high?.let { "high $it°" }, listOfNotNull(day.low?.let { "low $it°" }, day.says))
    val name = if (day.name == "Today") "Today" else day.day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
    val short = if (name == "Today") name else "$name ${day.day.dayOfMonth}"
    // What is left of today can be less than a whole day: then its print is as short.
    val share = ((day.sky?.until ?: 0.0) * StripAxis.HOUR).toFloat().let { if (day.from == 0) min(broad.toFloat(), max(it, 3f * StripAxis.HOUR)) else broad.toFloat() }
    val picture = Modifier.width(share.dp).height(at.printHigh.dp).drawBehind { dayPrint(print(), ink) }
    Box(
        Modifier.fillMaxWidth().then(if (at.isStacked) Modifier.heightIn(min = at.high.dp) else Modifier.height(at.high.dp)).drawBehind { if (isCut) drawRect(ink.copy(alpha = .18f), Offset.Zero, Size(size.width, .8f * this.density)) }
            // One button that says the whole day. With anything under it, Android would hang what it says on a second node that cannot be touched.
            .testTag("day_${day.day}").clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick { onDay(); true }
            }.clickable(remember { MutableInteractionSource() }, null, onClick = onDay),
        Alignment.CenterStart,
    ) {
        if (at.isStacked) Column(Modifier.padding(vertical = (if (at.isTight) 2 else 6).dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                text(short, Face.HERE, Modifier.weight(1f), line = Face.HERE.size * l * 1.1f)
                degrees()
            }
            Box(picture)
            day.says?.let { text(it, Face.CARD, Modifier.padding(top = (if (at.isTight) 1 else 3).dp), lines = if (at.isTight) 1 else 2) }
        } else Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width((at.name * l).dp)) {
                    text(if (at.isLow) short else name, Face.HERE, line = Face.HERE.size * l * 1.12f)
                    if (!at.isLow) text(PageWords.date(day.day), DATE)
                }
                Box(Modifier.weight(1f)) { Box(picture) }
                degrees()
            }
            day.says?.let { text(it, Face.CARD, Modifier.padding(start = (at.name * l).dp, top = (if (at.isLow) 1 else 3).dp)) }
        }
    }
}

/** The lowest part of [strip], where its land stands, between two cuts, as the strip of hours lies on its page. Before it is printed there is its bare paper. */
private fun DrawScope.dayPrint(strip: ImageBitmap?, ink: Color) {
    drawRect(BARE)
    if (strip != null) clipRect { drawImage(strip, Offset(0f, size.height - DayPrints.FOOT * density)) }
    drawRect(ink.copy(alpha = .85f), Offset(0f, 0f), Size(size.width, density))
    drawRect(ink.copy(alpha = .85f), Offset(0f, size.height - density), Size(size.width, density))
    drawRect(ink.copy(alpha = .85f), Offset(0f, 0f), Size(density, size.height))
    drawRect(ink.copy(alpha = .85f), Offset(size.width - density, 0f), Size(density, size.height))
}

private val HIGH = Face(23f, 640, -.01f)
private val LOW = Face(18.5f, 440, -.01f)
private val DATE = Face(13f, 460)
