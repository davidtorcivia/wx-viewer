package zone.disinfo.wx.ui.city

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.sheet.PageLook
import zone.disinfo.wx.sheet.SceneInks
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.land.stepsTo

/** What lies over the page: nothing, or one of its own two sheets. */
internal enum class PageSheet { None, Details, TenDays }

/**
 * The whole page, but not what prints: [picture] is the window of the city, told which hour belongs into it and whether anybody sees it, and [page] what the two tell each other. So it can be drawn without a chip.
 * It holds no forecast and starts nothing; all it knows is the [story].
 *
 * While the hours turn nothing here is composed but the words, when they change: whatever follows the finger reads [turn] where it is drawn.
 */
@Composable
internal fun PageView(story: PageStory, turn: PageTurn, page: CityPage, doors: PageDoors, modifier: Modifier = Modifier, /** The picture of the last time, on which the page stands until there is a scene. */ seen: PageLook? = null, /** Told whether Ten days lies over the picture. */ onWall: (Boolean) -> Unit = {}, /** False while another tab sits over this page: keeps the GL woodblock press resident without intercepting input or Back. */ active: Boolean = true, picture: @Composable BoxScope.(hour: () -> Float, isSeen: Boolean) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val dark = Wx.colors.dark
    val motion = rememberMotion()
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer(0)
    val fibres = rememberFibres()
    val numeral = remember { Numeral.of(context) }
    var sheet by rememberSaveable { mutableStateOf(PageSheet.None) }
    val pull = remember { PagePull(sheet == PageSheet.Details) }
    val reading = remember(turn) { PageReading(turn) }
    LaunchedEffect(reading) { reading.follow() }
    val seat = remember(turn, page) { GlassSeat(turn, page) }
    LaunchedEffect(seat) { seat.follow() }
    // Subtle printmaker tick when dragging across hour/day stops.
    LaunchedEffect(turn, active) {
        if (!active) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { turn.stop }.distinctUntilChanged().drop(1).collect {
            if (!turn.rests) hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    SideEffect {
        turn.still = !motion
        pull.still = !motion
    }
    fun details(open: Boolean) {
        // Without a forecast there is nothing in it.
        if (open && story.stops.size < 2) return
        sheet = if (open) PageSheet.Details else PageSheet.None
        pull.go(scope, open)
    }
    // Another page of the app may have asked for the days.
    LaunchedEffect(doors.wantsDays, story.stops.size > 1) {
        if (!doors.wantsDays || story.stops.size < 2) return@LaunchedEffect
        sheet = PageSheet.TenDays
        doors.onDays()
    }
    LaunchedEffect(pull.open) { if (pull.open) sheet = PageSheet.Details else if (sheet == PageSheet.Details) sheet = PageSheet.None }
    val days = remember(story) { story.stops.filterIsInstance<PageDay>().map { it.day.toEpochDay() } }
    /** All that takes room. A new story that says the same moves nothing. */
    val said = remember(story) { story.stops.map { Triple(it.headline, it.line, it.number) } }
    val widths = remember(density) { Widths(ruler(measurer, density, PageLie(0f, 0f, 0f, 0f, density.fontScale))) }
    val margin = if (dark) NIGHT_WALL else WALL
    // On its side the phone has its three buttons at one edge and its camera at the other: there is bare paper, and no word, door or picture of the page,
    // not even while the days pass and the glass hangs half beyond the edge.
    BoxWithConstraints(modifier.fillMaxSize().drawBehind { paper(margin, fibres) }.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).clipToBounds()) {
        val insets = WindowInsets.safeDrawing
        // A warning has the place of the date, so what is wrong besides needs that of the small line.
        val isBoth = PageLines(story.warning, doors).isBoth
        val both = remember(maxWidth, maxHeight, insets.getTop(density), insets.getBottom(density), density, said, isBoth) {
            fun fit(beam: Boolean) = PageLie.fit(
                maxWidth.value, maxHeight.value, insets.getTop(density) / density.density, insets.getBottom(density) / density.density, density.fontScale, beam, story.stops, widths, isBoth,
            )
            PageMeasure(fit(false), fit(true), story, numeral, density.density)
        }
        // Also for a new [page]: two places may lie alike and have the same hours, and a page without a measure is never printed.
        LaunchedEffect(both, turn, page) {
            turn.lies(both.plain.width - both.plain.panel)
            if (page.measure != both) page.measure = both
        }
        // For the moment before there is a city the page is paper. If the moment is long, the words do not wait for it.
        val scene = page.scene
        val view: PageLook? = scene ?: seen
        val isLate by produceState(false, view == null) {
            value = false
            if (view == null) {
                delay(LATE)
                value = true
            }
        }
        val lie = both.lie(view?.beam == true)
        val broad = lie.width - lie.panel
        val onPicture = view != null && !lie.beside
        val inks = remember(view, turn) { PageInks(view, seat, page) }
        val away by remember(turn) { derivedStateOf { turn.stop > 0 } }
        val paperEdge = if (dark) NIGHT_EDGE else EDGE
        val paperInk = if (dark) NIGHT_INK else SUMI
        val paperNumber = if (dark) NIGHT_NUMBER else NUMBER
        val low = if (onPicture) PAPER else paperInk
        /** Letters that begin [left] dp from the edge of the page: in the ink of the picture, and on paper in one of their own. */
        val inked = remember(inks, lie, fibres) {
            { left: Float, ink: () -> Color, onPaper: Color, parted: () -> Parted? ->
                Modifier.inked(ink, onPaper, left * density.density, lie.width * density.density, parted) { if (lie.beside && left < lie.panel) 0f else turn.wall(broad) * density.density }
            }
        }
        // A line has the ink of that side of a storm's edge on which its middle lies.
        val middle = lie.left + (lie.room - 2 * lie.left) * .4f
        val wordInk = remember(inked, onPicture, paperInk) { { y: Float -> inked(0f, if (onPicture) ({ inks.words(middle, y) }) else ({ paperInk }), paperInk) { null } } }
        val nameInk = remember(inked, onPicture, paperInk) { inked(0f, if (onPicture) ({ inks.top(lie.width / 2, lie.names + 11 * lie.letters) }) else ({ paperInk }), paperInk) { null } }
        val links = remember(turn, doors) { PageLinks({ turn.travel(scope, 0) }, doors.onPage, { sheet = PageSheet.TenDays; pull.go(scope, false) }) }
        val touches by rememberUpdatedState(
            PageTouches(
                { at -> story.stops.size > 1 && !pull.open && at.y / density.density < lie.foot && at.x / density.density > lie.panel },
                { details(true) },
                { if (pull.open) details(false) },
                {
                    doors.onRefresh?.let {
                        hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        it()
                    }
                },
            )
        )

        val wall = remember { Animatable(if (sheet == PageSheet.TenDays) 1f else 0f) }
        LaunchedEffect(sheet) {
            val target = if (sheet == PageSheet.TenDays) 1f else 0f
            if (motion) wall.animateTo(target, spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMedium))
            else wall.snapTo(target)
        }
        val walled by rememberUpdatedState(onWall)
        LaunchedEffect(sheet) { walled(sheet == PageSheet.TenDays) }
        val daysSeen by remember { derivedStateOf { wall.value > 0 } }
        val daysAlone by remember { derivedStateOf { wall.value >= 1 } }

        Box(Modifier.fillMaxSize().then(if (active) Modifier.pageStrokes(turn, pull, scope) { touches } else Modifier).then(if (!active || sheet == PageSheet.TenDays) Modifier.clearAndSetSemantics {} else Modifier)) {
            val frames = remember(lie, view) { DayFrames(lie, if (lie.beside) 0f else view?.seat?.run { top + height }?.toFloat() ?: lie.words) }
            Box(
                Modifier.offset(x = lie.panel.dp).width(broad.dp).fillMaxHeight().graphicsLayer {
                    val place = seat.at
                    val hangs = place != null && frames.isThere
                    val at = if (hangs) frames.corner(turn.day, turn.wall(broad)) else Offset.Zero
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = if (hangs) frames.scale else 1f
                    scaleY = scaleX
                    translationX = if (hangs) (at.x - lie.panel) * this.density else 0f
                    translationY = at.y * this.density
                },
            ) { picture(seat::hour, active && !daysAlone) }
            if (active) {
                DayWall(lie, turn, days, frames, page, seat, motion)
                if (lie.beside || view == null) Canvas(Modifier.width((if (lie.beside) lie.panel + 8 else lie.width).dp).fillMaxHeight()) {
                    val wide = (if (lie.beside) lie.panel else lie.width) * this.density
                    paper(margin, fibres, size = size.copy(width = wide))
                    if (lie.beside) {
                        drawRect(paperEdge, Offset(wide, 0f), size.copy(width = this.density))
                        shade(wide + this.density, 7 * this.density, size.height)
                    }
                }
                Hours(story, turn, Modifier.offset(x = lie.panel.dp).width(broad.dp).height((if (lie.beside) lie.height else lie.foot).dp)) { details(it) }
                if (view != null || lie.beside || isLate) Told(lie, story, reading, doors, motion, wordInk) { stop ->
                    numberPlace(lie, story.stops[stop], numeral, view)?.let { digits ->
                        val ink = remember(inked, digits.start, digits.onPaper, paperInk, paperNumber) {
                            inked(digits.start, if (digits.onPaper) ({ paperNumber }) else inks::number, if (lie.beside && !digits.onPaper) paperInk else paperNumber) {
                                if (digits.onPaper || seat.at != null) null else inks.parted(digits.start - lie.panel, digits.top, density.density)
                            }
                        }
                        // Not half behind the sheet of Details.
                        Number(lie, digits, Modifier.graphicsLayer { alpha = if (!lie.beside && pull.open && lie.foot - pull.high < digits.top + digits.high + 2) 0f else 1f }.then(ink))
                    }
                }
                PlacesRow(lie, doors, nameInk)
                HourStrip(lie, story, turn, scene?.strip, low, if (onPicture || dark) NOW_ON_DARK else NOW_ON_PAPER, motion)
                if (lie.rows == FootRows.One && !lie.beside) Canvas(Modifier.offset(y = (lie.foot + lie.reel).dp).width(lie.width.dp).height(1.dp)) {
                    drawRect(low.copy(alpha = .22f), Offset(PageLie.SIDE * this.density, 0f), size.copy(width = size.width - 2 * PageLie.SIDE * this.density))
                }
                PagesRow(lie, PageLie.WEATHER, story.stops.size > 1, away, low, links::go)
                if (story.stops.size > 1 && !pull.open) DetailsDoor(lie, wordInk(lie.date + 8.5f * lie.letters)) { details(true) }
                if (pull.seen) Box(Modifier.offset(x = lie.panel.dp).width(broad.dp).height((if (lie.beside) lie.height else lie.foot).dp).clipToBounds()) {
                    Box(
                        Modifier.align(Alignment.BottomStart).heightIn(max = (if (lie.beside) lie.height - 20 else lie.foot - lie.namesFoot - 14).dp)
                            .onSizeChanged { pull.high = it.height / density.density }.offset { IntOffset(0, ceil((1 - pull.at) * 1.02f * pull.high * this.density).roundToInt()) },
                    ) {
                        val number = view?.seat?.run { top + height }?.toFloat()?.takeIf { !lie.beside && lie.type <= 1.4f }
                        DetailsSheet(lie, { story.stops[reading.number.coerceIn(story.stops.indices)] }, fibres, inks::sky, if (number == null) Float.MAX_VALUE else lie.foot - number - 4, onClose = { details(false) }, onLink = doors.onPage)
                    }
                }
            }
        }
        val dayPrints = remember(story, scene?.strip) { DayPrints(story.days, scene?.strip) }
        if (active && daysSeen) Box(Modifier.fillMaxSize().graphicsLayer { alpha = wall.value }) {
            TenDays(lie, story, doors, dayPrints, fibres, { sheet = PageSheet.None }) { day ->
                sheet = PageSheet.None
                turn.travel(scope, if (day === story.days.first()) 0 else turn.stopAt(day.at.toFloat()))
            }
        }
        BackHandler(active && sheet != PageSheet.None) { if (sheet == PageSheet.Details) details(false) else sheet = PageSheet.None }
    }
}

/** The words of the hour, and [number]; at Now with what is in force, or wrong. All that is composed while the hours turn, and only when another hour is read. */
@Composable
private fun Told(lie: PageLie, story: PageStory, reading: PageReading, doors: PageDoors, motion: Boolean, ink: (Float) -> Modifier, number: @Composable (Int) -> Unit) {
    val words = reading.words.coerceIn(story.stops.indices)
    val lines = if (words == 0) PageLines(story.warning, doors) else null
    val told = story.stops.size > 1
    val whole = lie.room - 2 * lie.left
    Words(lie, story.stops[words], if (lines?.isBoth == true) null else story.stops[words].line, lines?.run { isFirst || second != null } == true, reading.flies && !lie.beside, motion, ink)
    @Composable
    fun line(top: Float, notice: PageNotice) = Says(lie, top, if (told && top == lie.date) lie.dateRoom else whole, notice.says, notice.act?.first, notice.act?.first.orEmpty(), ink, notice.act?.second)
    lines?.warning?.let { Says(lie, lie.date, if (told) lie.dateRoom else whole, if (lie.dateRoom / lie.letters < 262) it.short else it.says, null, "Read the warning", ink) { doors.onPage("Alerts") } }
    lines?.unwarned?.let { line(lie.date, it) }
    lines?.second?.let { line(if (lines.isFirst) lie.words - 20 * lie.letters else lie.date, it) }
    number(reading.number.coerceIn(story.stops.indices))
}

/** What has been measured once need not be measured for every story again. */
private class Widths(private val ruler: PageLie.Companion.Ruler) : PageLie.Companion.Ruler {
    private val known = HashMap<Triple<String, Float, Int>, Float>()

    override fun width(text: String, size: Float, face: Face) = known.getOrPut(Triple(text, size, face.weight)) { ruler.width(text, size, face) }
}

/** Milliseconds after which the words are printed on bare paper. */
private const val LATE = 700L

/** The inks of the hour that the press prints, not of the whole one the words speak of: letters turn with the sky behind them. */
private class PageInks(private val view: PageLook?, private val seat: GlassSeat, private val page: CityPage) {
    private data class All(val words: Color, val number: Color, val top: Color, val sky: Color)

    private val all by derivedStateOf {
        view?.inks(seat.hour(), page.wish)?.run { All(Color(words), Color(number), Color(top), Color(sky)) }
            ?: All(WordInk.Pale.colour, WordInk.Pale.colour, WordInk.Pale.colour, SUMI)
    }

    /** Null as long as no edge of a storm stands over the page. */
    private val front by derivedStateOf { view?.front(seat.hour(), page.wish) }

    /** What lies behind that edge at this place, in dp of the picture's window; null before it. */
    private fun behind(x: Float, y: Float): SceneInks? = front?.run { if ((x < edge(y)) == isLeft) behind else null }

    fun words(x: Float, y: Float) = behind(x, y)?.let { Color(it.words) } ?: all.words

    /** The large number may stand on another ground than the words. */
    fun number() = all.number

    /** That edge as it goes through something that stands [left], [top] dp from the corner of the picture's window. */
    fun parted(left: Float, top: Float, dots: Float): Parted? = front?.run { Parted(Color(behind.number), isLeft) { y -> (edge(top + y / dots) - left) * dots } }

    fun top(x: Float, y: Float) = behind(x, y)?.let { Color(it.top) } ?: all.top

    /** Of the highest sky. */
    fun sky() = all.sky
}

/** What the page tells the press of itself. Two that say the same are one, so the picture is not laid again for nothing. */
private data class PageMeasure(val plain: PageLie, private val beam: PageLie, private val widest: Float, private val dots: Float) : CityPage.Measure {
    constructor(plain: PageLie, beam: PageLie, story: PageStory, numeral: Numeral, dots: Float) :
        // Without a forecast there is room for a number all the same: the picture shall not move when it comes.
        this(plain, beam, (story.stops.mapNotNull { it.number }.ifEmpty { listOf(USUAL) }).distinct().maxOf(numeral::width), dots)

    fun lie(isBeam: Boolean) = if (isBeam) beam else plain

    override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = lie(city.city.lintel != null).let { window(it, PageLayout.numberHeight(city.city, it.width.toDouble(), it.height.toDouble())) }

    override fun window(number: Double): PressWindow = window(plain, PageLayout.numberHeight(number, plain.width.toDouble(), plain.height.toDouble()))

    private fun window(lie: PageLie, number: Double): PressWindow {
        val high = number * NUMBER
        // Half a line stays free under the words.
        val words = lie.words + 10.0 * lie.letters
        val printed = min(2f, dots).toDouble()
        val broad = (lie.width - lie.panel).toDouble()
        val tall = lie.height.toDouble()
        return if (lie.beside) PressWindow(broad, tall, printed, 0.0, 0.0, tall, widest.toDouble(), if (lie.numberBeside != null) 0.0 else min(high, tall * .3))
        // On the lowest pages it is as high as there is room: the camera makes it smaller only for what is in the picture.
        else PressWindow(broad, tall, printed, words, lie.namesFoot.toDouble(), lie.foot.toDouble(), widest.toDouble(), min(high, max(LEAST_NUMBER, lie.foot - words - 6)))
    }

    private companion object {
        const val USUAL = 58
        /** Against the number that the drawing of a city asks for on its own. */
        const val NUMBER = .76
        const val LEAST_NUMBER = 24.0
    }
}

/** The hours as one thing for a screen reader and for keys: it has a value that can be raised and lowered, and says all there is to say of the hour as one sentence. */
@Composable
private fun Hours(story: PageStory, turn: PageTurn, modifier: Modifier, onDetails: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val last = story.stops.lastIndex
    Box(
        modifier.onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (e.key) {
                Key.DirectionRight -> turn.step(scope, 1)
                Key.DirectionLeft -> turn.step(scope, -1)
                Key.DirectionUp -> true.also { onDetails(true) }
                Key.DirectionDown -> false.also { onDetails(false) }
                Key.MoveHome -> true.also { turn.travel(scope, 0) }
                Key.MoveEnd -> true.also { turn.travel(scope, last) }
                else -> false
            }
        }.focusable().semantics {
            contentDescription = story.place
            stateDescription = story.stops[turn.stop].spoken
            if (last > 0) {
                progressBarRangeInfo = ProgressBarRangeInfo(turn.stop.toFloat(), 0f..last.toFloat(), (last - 1).coerceAtLeast(0))
                setProgress { turn.step(scope, stepsTo(it, turn.stop)) }
                customActions = listOfNotNull(
                    if (turn.stop < last) CustomAccessibilityAction(if (turn.stop < story.hours.lastIndex) "Next hour" else "Next day") { turn.step(scope, 1) } else null,
                    if (turn.stop > 0) CustomAccessibilityAction(if (turn.stop < story.hours.size) "Previous hour" else "Previous day") { turn.step(scope, -1) } else null,
                )
            }
        }
    )
}

/** The number and where it hangs, all in dp. */
private class Digits(val path: Numeral, val value: Int, val left: Float, val top: Float, val high: Float, val onPaper: Boolean, /** "high" stands before it, so many dp broad. */ val word: Float = 0f) {
    val broad = path.width(value) * high
    /** Where the word begins, or the number where there is none. */
    val start = left - word
}

private fun numberPlace(lie: PageLie, stop: PageStop, numeral: Numeral, view: PageLook?): Digits? {
    val value = stop.number ?: return null
    // Of a day it is the highest one, and says so: before the number, for behind it the page ends.
    val word = if (stop is PageDay && lie.letters < 1.4f && !lie.beside) HIGH_ROOM * lie.letters else 0f
    fun ending(right: Float, top: Float, high: Float, onPaper: Boolean) = Digits(numeral, value, right - numeral.width(value) * high, top, high, onPaper, word)
    lie.numberBeside?.let { return ending(lie.panel - lie.left, lie.foot - 12 - it, it, true) }
    // Without a picture it stands under the words, on paper.
    if (view == null) return (lie.foot - lie.words - 40).takeIf { it > 40 }?.let { ending(lie.width - lie.left, lie.words + 18, min(it, 86 * lie.grow), true) }
    val seat = view.seat ?: return null
    val high = seat.height.toFloat()
    val top = seat.top.toFloat()
    // Over a framed print it stands inside of the margin; over paper it ends where the prints end.
    val isDay = stop is PageDay
    val inside = if (isDay && lie.beside) 22f else 0f
    seat.left?.let { return Digits(numeral, value, lie.panel + it.toFloat() + inside + word, top + inside, high, false, word) }
    return ending(if (isDay) lie.width - lie.left - inside else lie.panel + (seat.right ?: return null).toFloat(), top + inside, high, false)
}

@Composable
private fun Number(lie: PageLie, digits: Digits, inked: Modifier) {
    val density = LocalDensity.current
    val dots = density.density
    val path = remember(digits.value, digits.high, dots) { digits.path.path(digits.value, digits.high * dots) }
    val line = 18 * lie.letters
    val seat = PageLie.WORDS_SEAT * Face.DATE.size * lie.letters
    val style = lie.style(density, Face.DATE, line)
    Box(Modifier.offset(digits.start.dp, digits.top.dp).then(inked)) {
        Canvas(Modifier.padding(start = digits.word.dp).width((digits.broad + 2).dp).height((digits.high + 2).dp)) { drawPath(path, Color.Black) }
        if (digits.word > 0) Box(Modifier.offset(y = (digits.high - line).dp).width((digits.word - 9).dp), Alignment.CenterEnd) {
            BasicText(HIGH, Modifier.lines(line, seat).clearAndSetSemantics {}, style, softWrap = false, maxLines = 1)
        }
    }
}

private const val HIGH = "high"

/** Dp that the word takes, with the air behind it. */
private const val HIGH_ROOM = 46f
