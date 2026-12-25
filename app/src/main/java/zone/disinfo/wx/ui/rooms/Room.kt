package zone.disinfo.wx.ui.rooms

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import kotlin.math.min
import zone.disinfo.wx.WxState
import zone.disinfo.wx.ui.DialogBars
import zone.disinfo.wx.ui.WebText
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.city.CARD
import zone.disinfo.wx.ui.city.FINGER
import zone.disinfo.wx.ui.city.Face
import zone.disinfo.wx.ui.city.PAPER
import zone.disinfo.wx.ui.city.PageDoors
import zone.disinfo.wx.ui.city.PageLie
import zone.disinfo.wx.ui.city.PlacesRow
import zone.disinfo.wx.ui.city.SUMI
import zone.disinfo.wx.ui.city.Seated
import zone.disinfo.wx.ui.city.inked
import zone.disinfo.wx.ui.city.paper
import zone.disinfo.wx.ui.city.rememberFibres
import zone.disinfo.wx.ui.city.ruler

/*
 * The rooms of the app beside the weather: Plumes, Alerts, Your places and Settings. They have the names of the places, the letters and the paper of the
 * page of a city, and the four pages in their foot.
 */

/** Paper when the page is dark, a sheet on it, and the ink there. */
private val NIGHT_PAPER = Color(0xff202c39)
private val NIGHT_CARD = Color(0xff2a3745)
private val NIGHT_INK = Color(0xfff3ecd8)
/** What the four words stand on, whatever lies behind the room. */
internal val FOOT = Color(0xff122a32)
internal val SEAL = Color(0xffb93a22)

internal val roomPaper: Color @Composable get() = if (Wx.colors.dark) NIGHT_PAPER else PAPER
internal val roomCard: Color @Composable get() = if (Wx.colors.dark) NIGHT_CARD else CARD
internal val roomInk: Color @Composable get() = if (Wx.colors.dark) NIGHT_INK else SUMI

/** Where the things of a room stand, in dp, and in which ink. The words have [lie].room, beginning at 0, down to [foot]. */
internal class RoomLie(val lie: PageLie, val foot: Float, /** Of the room beside a panel of words; 0 where there is none. */ val panel: Float, val ink: Color, val isPale: Boolean, val onPicture: Boolean, /** Of the hour that is read; without a picture the page itself is dark. */ val isNight: Boolean, over: RoomLie? = null) {
    /** The same for what stands beside the panel of words: over the picture, if there is one. */
    val over: RoomLie = over ?: this
    /** Letters over a picture keep a breath of the other tone round them: nobody knows what is behind them. */
    val halo = if (onPicture) Shadow(if (isPale) Color(0xb0101c2c) else Color(0xb0faf3de), Offset.Zero, 9f) else null
    /** The same for letters on the dark ground that the foot stands on. */
    val ground get() = RoomLie(lie, foot, panel, PAPER, true, false, isNight)
    /** And for what is drawn on the mist. */
    val mist get() = if (onPicture) RoomLie(lie, foot, panel, if (isNight) PAPER else SUMI, isNight, false, isNight) else this
}

/** Mist lies over the picture where a river is drawn, as the plain does in a print, so that its water and its numbers are read before any land. */
internal fun Modifier.mist(at: RoomLie) = if (!at.onPicture) this else (if (at.isNight) NIGHT_MIST else MIST).let { c ->
    drawBehind { drawRect(Brush.verticalGradient(0f to c.copy(alpha = 0f), 1f to c, startY = 0f, endY = 24.dp.toPx())) }
}

private val MIST = Color(0xd9e6dab8)
private val NIGHT_MIST = Color(0xd9243148)

/** The dark ground of the foot begins softly [soft] px over [from] and fills all under it. */
internal fun DrawScope.ground(from: Float, soft: Float) {
    drawRect(Brush.verticalGradient(0f to FOOT.copy(alpha = 0f), 1f to FOOT, startY = from - soft, endY = from), Offset(0f, from - soft), Size(size.width, soft))
    drawRect(FOOT, Offset(0f, from), Size(size.width, size.height - from))
}

/** The words of the foot, each with its place: from, top, width, height and the left edge of its letters. */
internal class RoomSpot(val word: String, val from: Float, val row: Int, val width: Float, val x: Float)

/** Four words in one row with equal air between them, or, where they do not fit, in two rows of two. */
internal fun roomSpots(room: Float, side: Float, broad: (String) -> Float): List<RoomSpot> {
    val words = listOf(PageLie.WEATHER) + PageDoors.PAGES
    val gap = (room - 2 * side - words.sumOf { broad(it).toDouble() }.toFloat()) / (words.size - 1)
    if (gap < LEAST_GAP) return words.mapIndexed { i, word -> RoomSpot(word, i % 2 * room / 2, i / 2, room / 2, side + i % 2 * (room - side) / 2) }
    var x = side
    return words.map { word ->
        val from = max(0f, x - gap / 2)
        RoomSpot(word, from, 0, min(room, x + broad(word) + gap / 2) - from, x).also { x += broad(word) + gap }
    }
}

private const val LEAST_GAP = 9f

/**
 * A room of the app: the picture of the place or paper, the names over it, the four pages under it, and [content] between. [own] is the page that this is.
 * [words] says where the lowest words over the picture end, so that nobody in the picture stands behind them.
 */
@Composable
internal fun Room(
    state: WxState,
    doors: PageDoors,
    own: String,
    onTop: (Boolean) -> Unit,
    hour: () -> Float = { 0f },
    words: (PageLie) -> Float = { it.words },
    content: @Composable BoxScope.(RoomLie) -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val fibres = rememberFibres()
    BoxWithConstraints(Modifier.fillMaxSize().testTag("room_${own.lowercase()}")) {
        val insets = WindowInsets.safeDrawing
        val top = insets.getTop(density) / density.density
        val bottom = insets.getBottom(density) / density.density
        val width = maxWidth.value
        val height = maxHeight.value
        val lie = remember(width, height, top, bottom, density) {
            PageLie.fit(width, height, top, bottom, density.fontScale, false, emptyList(), ruler(measurer, density, PageLie(0f, 0f, 0f, 0f, density.fontScale)))
        }
        val size = min(16.5f * lie.letters, lie.room * .075f)
        val spots = remember(lie, density) { roomSpots(lie.room, 24f) { ruler(measurer, density, lie).width(it, size, Face(size, 620)) } }
        val high = max(FINGER, size * 1.35f)
        val under = if (bottom > 0) bottom else 6f
        val foot = height - (spots.last().row + 1) * high - under
        val window = RoomWindow(width - lie.panel, height, if (lie.beside) 0f else lie.namesFoot, if (lie.beside) 0f else words(lie), if (lie.beside) height else foot, density.density)
        val picture = roomPicture(state, doors.here, window, hour)
        val pale = picture?.isPale?.invoke()
        val dark = Wx.colors.dark
        val over = RoomLie(lie, foot, lie.panel, if (pale == null) roomInk else if (pale) PAPER else SUMI, pale ?: dark, pale != null, if (pale == null) dark else picture.isNight())
        val at = if (lie.beside) RoomLie(lie, foot, lie.panel, roomInk, dark, false, dark, over) else over
        val ink = at.ink
        val isPale = at.isPale
        val says by rememberUpdatedState(onTop)
        LaunchedEffect(isPale) { says(isPale) }
        val paper = roomPaper
        Box(Modifier.fillMaxSize().drawBehind { paper(paper, fibres) })
        picture?.let { it.show(Modifier.padding(start = lie.panel.dp)) }
        content(at)
        PlacesRow(lie, doors, Modifier.inked({ ink }, ink, 0f, width * density.density) { 0f })
        // The foot is the last, so that a screen reader comes to it last.
        Box(Modifier.offset(y = foot.dp).width(lie.room.dp).height((height - foot).dp).background(FOOT)) {
            for (spot in spots) Box(
                Modifier.offset(spot.from.dp, (spot.row * high).dp).width(spot.width.dp).height(high.dp)
                    .selectable(spot.word == own, remember { MutableInteractionSource() }, null, role = Role.Tab) { doors.onPage(spot.word) }.testTag("tab_${spot.word.lowercase()}"),
                Alignment.CenterStart,
            ) { Seated(spot.word, lie, Face(size, if (spot.word == own) 620 else 460), size * 1.3f, Modifier.padding(start = (spot.x - spot.from).dp), size, PAPER) }
        }
    }
}

/** Letters of a room in one of the faces of the page. */
@Composable
internal fun RoomText(text: String, at: RoomLie, face: Face, modifier: Modifier = Modifier, size: Float = face.size * at.lie.letters, line: Float = size * 1.3f, link: Boolean = false, lines: Int = Int.MAX_VALUE) =
    BasicText(PageLie.glued(text), modifier, roomStyle(at, face, size, line).let { if (link) it.copy(textDecoration = TextDecoration.Underline) else it }, maxLines = lines)

@Composable
internal fun roomStyle(at: RoomLie, face: Face, size: Float = face.size * at.lie.letters, line: Float = size * 1.3f): TextStyle = at.lie.style(LocalDensity.current, face, line, size).copy(color = at.ink, shadow = at.halo)

/** A word that does something, a finger high. */
@Composable
internal fun RoomWord(text: String, at: RoomLie, tag: String, modifier: Modifier = Modifier, face: Face = Face.DATE, onClick: () -> Unit) =
    Box(modifier.heightIn(min = FINGER.dp).widthIn(min = FINGER.dp).clickable(role = Role.Button, onClick = onClick).testTag(tag), Alignment.CenterStart) { RoomText(text, at, face, link = true) }

/** A piece of a sentence. With [onClick] it is underlined and can be chosen. */
internal class Piece(val text: String, val onClick: (() -> Unit)? = null)

/** [pieces] as one text, and in it the words that can be chosen. */
@Composable
internal fun Sentence(pieces: List<Piece>, style: TextStyle, modifier: Modifier = Modifier) = BasicText(
    buildAnnotatedString {
        for (piece in pieces) {
            val text = PageLie.glued(piece.text)
            val click = piece.onClick
            if (click == null) append(text)
            else withLink(LinkAnnotation.Clickable(text, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { click() }) { append(text) }
        }
    },
    modifier, style,
)

/** A sheet that comes from below, over a room. [done] is the word that shuts it. */
@Composable
internal fun RoomSheet(title: String, onClose: () -> Unit, tag: String = "room_sheet", done: String = "Close", content: @Composable ColumnScope.() -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogBars(true)
        val fibres = rememberFibres()
        val card = roomCard
        Box(Modifier.fillMaxSize().background(Color(0x59071426)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = done, onClick = onClose), Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().padding(top = 56.dp).drawBehind { paper(card, fibres) }.clickable(remember { MutableInteractionSource() }, null, enabled = false) {}
                    .safeDrawingPadding().imePadding().widthIn(max = 640.dp).padding(horizontal = 26.dp).testTag(tag)
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    WebText(title, 24f, 580, Modifier.weight(1f).semantics { heading() }, roomInk)
                    SheetWord(done, "sheet_done", onClick = onClose)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 18.dp), content = content)
            }
        }
    }

/** A word on a sheet that does something. */
@Composable
internal fun SheetWord(text: String, tag: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.heightIn(min = FINGER.dp).widthIn(min = FINGER.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag), Alignment.CenterStart) {
        WebText(text, 16f, 600, color = roomInk.copy(alpha = if (enabled) 1f else .5f))
    }

/** One thing to choose, with a small seal before it when it is chosen. With [several] others may be chosen beside it. */
@Composable
internal fun Choice(text: String, chosen: Boolean, tag: String, several: Boolean = false, line: String = "", onChoose: (Boolean) -> Unit) {
    val choose = if (several) Modifier.toggleable(chosen, role = Role.Checkbox, onValueChange = onChoose) else Modifier.selectable(chosen, role = Role.RadioButton) { onChoose(true) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).then(choose).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(22.dp)) { if (chosen) Box(Modifier.size(9.dp).background(SEAL)) }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WebText(text, 20f, if (chosen) 600 else 460, color = roomInk)
            if (line.isNotEmpty()) WebText(line, 14.5f, color = roomInk)
        }
    }
}

/** The day's sky goes softly out into the paper under it, over a height of [high] px. */
internal fun wiped(sky: Color, high: Float) = Brush.verticalGradient(0f to sky, .55f to sky, 1f to sky.copy(alpha = 0f), startY = 0f, endY = high)
