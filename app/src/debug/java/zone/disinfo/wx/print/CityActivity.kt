package zone.disinfo.wx.print

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.concurrent.CountDownLatch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.CityView
import zone.disinfo.wx.city.press.Company
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.ui.baseTypeface
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.textFace
import zone.disinfo.wx.ui.webFont

/**
 * Boston from its pack, behind the same door that a page will use: the two days the city was drawn with, to swipe through, and every weather to
 * choose. Debug app only; the city itself is only in there, too. This screen is no page: it has what the press must lie right with, the
 * words, the number and something at the bottom, and shows them in the simplest way that is true.
 */
class CityActivity : ComponentActivity() {
    /** Reaches zero when the press has printed, or cannot. */
    internal val done = CountDownLatch(1)
    @Volatile internal var state: LiveLoop.State = LiveLoop.State.Blank
        private set
    internal val page = CityPage()
    internal val swipe = HourSwipe(CityWords.COUNT - 1)
    /** Null: the weather of the two days. */
    internal val weather = mutableStateOf<Weather?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val begun = SystemClock.elapsedRealtime()
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val river = RiverSource(this)
        // The two days are known to nobody but this line.
        val engine = SceneEngine.here(this, page) { CityForecast(it.example(), Company.Story) }
        setContent {
            Boston(river, engine, page, swipe, weather) {
                state = it
                if (it !is LiveLoop.State.Blank && done.count > 0 && page.view != null) {
                    Log.i("City", "$it after ${SystemClock.elapsedRealtime() - begun} ms")
                    done.countDown()
                }
            }
        }
    }
}

internal val BOSTON = Place("boston", "Boston", 42.355, -71.07)

private val SHEET = Color(0xffe0d6ba)
private val SUMI = Color(0xff071426)

private val WordInk.colour get() = Color(red, green, blue)

/** Where the words stand, in dp: `head` of the web page. */
private class Head(val width: Float, height: Float, inset: Float, fonts: Float, beside: Boolean) {
    private val tight = (height / 770).coerceIn(.88f, 1f)
    private val large = if (beside) (min(width, height) / 640).coerceIn(1f, 1.25f) else 1f
    val top = max(if (beside) 20f else 29.8f * tight * .86f, inset + 10)
    val names = top + 22 * fonts
    val date = names + 19 * tight
    val headline = date + 17 * fonts * large
    val size = 31 * tight * large
    val left = 26f

    private fun style(size: Float, weight: Int, line: Float) =
        TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), fontFamily = webFont(size, weight))

    val nameStyle = style(16.5f, 620, 22f)
    val dateStyle = style(15 * large, 600, 17 * large)
    val headlineStyle = style(size, 580, size * 1.129f).copy(letterSpacing = (-.012).em)
    val lineStyle = style(16 * large, 460, 20 * large)
    val gap = 6 * tight
}

/** The number as the web page has it: an outline, so high as the camera says, whatever size of type the phone is set to. */
private class Numeral(context: android.content.Context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = textFace(baseTypeface(context), 500, 72f)
        textSize = 1000f
    }
    private val high = bounds("0").height()

    private fun outline(text: String) = Path().also { paint.getTextPath(text, 0, text.length, 0f, 0f, it) }

    private fun bounds(text: String) = RectF().also { outline(text).computeBounds(it, true) }

    /** In shares of its height. */
    fun width(text: String): Float = bounds(text).width() / high

    /** [text] with its upper left corner at 0, 0 and digits of [height]. */
    fun path(text: String, height: Float) = outline(text).apply {
        val box = bounds(text)
        val scale = height / high
        transform(android.graphics.Matrix().apply { setTranslate(-box.left, -box.top); postScale(scale, scale) })
    }
}

@Composable
private fun Boston(river: RiverSource, engine: SceneEngine, page: CityPage, swipe: HourSwipe, chosen: MutableState<Weather?>, onState: (LiveLoop.State) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val motion = rememberMotion()
    val numeral = remember { Numeral(context) }
    var weather by chosen
    SideEffect { swipe.still = !motion }
    BoxWithConstraints(Modifier.fillMaxSize().background(SHEET)) {
        val width = maxWidth.value
        val height = maxHeight.value
        val scale = density.fontScale
        val top = WindowInsets.safeDrawing.getTop(density) / density.density
        val foot = height - max(12f, WindowInsets.safeDrawing.getBottom(density) / density.density) - 48 * max(1f, scale)
        val panel = PageLayout.panel(width.toDouble(), height.toDouble()).toFloat()
        val beside = panel > 0
        val head = remember(width, height, top, scale, beside) { Head(if (beside) panel else width, height, top, scale, beside) }
        // On a low page the words need the whole panel, and the number goes over the picture.
        val numberBeside = beside && height >= 420 * scale
        val measure = remember(head, foot, density, fonts, numberBeside) {
            CityPage.Measure { city, forecast ->
                val words = CityWords(city, forecast.hours)
                val widest = (0 until CityWords.COUNT).map { words.temperature(it) }.distinct().maxOf { numeral.width("$it°") }.toDouble()
                val high = PageLayout.numberHeight(city.city, width.toDouble(), height.toDouble())
                val dots = min(2f, density.density).toDouble()
                if (beside) PressWindow((width - panel).toDouble(), height.toDouble(), dots, 0.0, 0.0, height.toDouble(), widest, if (numberBeside) 0.0 else min(high, height * .3))
                else PressWindow(width.toDouble(), height.toDouble(), dots, lowest(head, words, Density(density.density, scale), fonts), head.names.toDouble(), foot.toDouble(), widest, high)
            }
        }
        LaunchedEffect(measure) {
            swipe.way = SwipeLaw.hour(width - panel)
            swipe.density = density.density
            page.measure = measure
        }
        // The hour goes on under a chosen weather, as its clock.
        LaunchedEffect(weather, page.view) {
            val wanted = weather
            val hours = page.view?.forecast?.hours
            if (wanted == null || hours == null) page.wish = null
            else snapshotFlow { hours.clock(swipe.hour.toDouble()) }.collect { page.wish = Wish(wanted, it, CityWords.AMOUNT) }
        }

        LivingPlace(river, BOSTON, { swipe.hour }, Modifier.offset(panel.dp).width((width - panel).dp).fillMaxHeight(), motion, engine = engine, onState = onState)
        val view = page.view
        val words = remember(view) { view?.let { CityWords(it.numbers, it.forecast.hours) } }
        // The headline changes at the half hour. While the hours fly by nobody could read it, so it is away until they rest.
        var shown by remember { mutableIntStateOf(swipe.stop) }
        val strength = remember { Animatable(1f) }
        LaunchedEffect(swipe) {
            var last = 0L
            snapshotFlow { swipe.stop }.collectLatest { stop ->
                val now = SystemClock.uptimeMillis()
                val fast = now - last < FAST && !swipe.still
                last = now
                if (fast) {
                    strength.snapTo(0f)
                    delay(150)
                }
                shown = stop
                if (strength.value < 1) strength.animateTo(1f, tween(220))
            }
        }
        Box(
            Modifier.fillMaxSize().hourSwipe(swipe, "Boston by the hour") {
                words?.let { w -> said(w, weather, swipe.stop, view!!).let { "${w.date(swipe.stop)}. ${it.first.headline.joinToString(" ")}. ${it.second} degrees" } } ?: "Not here yet"
            },
        ) {
            if (view != null && words != null) {
                // Of the hour that the press prints, not of the whole one the words speak of: letters turn with the sky behind them.
                val inks by remember(view) { derivedStateOf { view.light(swipe.hour, page.wish).let { Triple(view.words(it), view.top(it), view.number(it)) } } }
                Words(view, words, weather, shown, head, if (beside) SUMI else inks.first.colour, if (beside) SUMI else inks.second.colour, strength.value)
                Number(view, words, weather, swipe.stop, numeral, head, panel, if (numberBeside) foot else 0f, if (numberBeside) SUMI else inks.third.colour)
            }
        }
        Weathers(
            weather, if (beside) SUMI else WordInk.Pale.colour,
            Modifier.offset(y = foot.dp).width(if (beside) panel.dp else maxWidth).height((48 * max(1f, scale)).dp),
        ) { weather = it }
    }
}

/** Milliseconds: an hour that is gone sooner cannot be read. */
private const val FAST = 200

private fun said(words: CityWords, weather: Weather?, stop: Int, view: CityView): Pair<Said, Int> {
    if (weather == null) return words.at(stop) to words.temperature(stop)
    val clock = view.forecast.hours.clock(stop.toDouble())
    return words.chosen(weather, clock) to words.chosenTemperature(weather, clock)
}

/** The lower edge of the words at the hour, or in the chosen weather, that has most of them. On a worker, so with a measurer of its own. */
private fun lowest(head: Head, words: CityWords, density: Density, fonts: androidx.compose.ui.text.font.FontFamily.Resolver): Double {
    val measurer = TextMeasurer(fonts, density, LayoutDirection.Ltr, 0)
    val room = Constraints(maxWidth = ((head.width - 2 * head.left) * density.density).roundToInt().coerceAtLeast(1))
    fun high(texts: List<String>, style: TextStyle) = texts.distinct().maxOf { measurer.measure(it, style, constraints = room).size.height } / density.density
    val all = words.all()
    return (head.headline + high(all.map { it.headline.joinToString("\n") }, head.headlineStyle) + head.gap + high(all.map { it.line }, head.lineStyle)).toDouble()
}

@Composable
private fun Words(view: CityView, words: CityWords, weather: Weather?, stop: Int, head: Head, ink: Color, names: Color, strength: Float) {
    val said = said(words, weather, stop, view).first
    val at = Modifier.width((head.width - 2 * head.left).dp).clearAndSetSemantics {}
    BasicText(view.numbers.city.name, Modifier.offset(head.left.dp, head.top.dp).then(at), head.nameStyle.copy(names))
    BasicText(words.date(stop), Modifier.offset(head.left.dp, head.date.dp).then(at), head.dateStyle.copy(ink))
    androidx.compose.foundation.layout.Column(Modifier.offset(head.left.dp, head.headline.dp).then(at).alpha(strength)) {
        BasicText(said.headline.joinToString("\n"), style = head.headlineStyle.copy(ink))
        BasicText(said.line, Modifier.padding(top = head.gap.dp), head.lineStyle.copy(ink))
    }
}

/** Where the camera hangs it over the picture; with [foot], in the panel beside the picture, above that. */
@Composable
private fun Number(view: CityView, words: CityWords, weather: Weather?, stop: Int, numeral: Numeral, head: Head, panel: Float, foot: Float, ink: Color) {
    val placed = view.placed
    val text = "${said(words, weather, stop, view).second}°"
    val high = if (foot > 0) min(view.numbers.city.number.height.toFloat(), foot - head.headline - 150) else placed.numberHeight?.toFloat() ?: return
    if (high <= 0) return
    Canvas(Modifier.fillMaxSize()) {
        val left = if (foot > 0) head.left else panel + (placed.numberLeft?.toFloat() ?: (placed.numberRight!!.toFloat() - numeral.width(text) * high))
        val top = if (foot > 0) foot - 24 - high else placed.numberTop!!.toFloat()
        drawIntoCanvas {
            it.nativeCanvas.run {
                save()
                translate(left * density, top * density)
                drawPath(numeral.path(text, high * density), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.toArgb() })
                restore()
            }
        }
    }
}

@Composable
private fun Weathers(chosen: Weather?, ink: Color, modifier: Modifier, choose: (Weather?) -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        for (it in listOf<Weather?>(null) + Weather.entries) {
            val weight = if (it == chosen) 760 else 460
            Box(Modifier.selectable(it == chosen, role = Role.RadioButton) { choose(it) }.fillMaxHeight().padding(horizontal = 12.dp), Alignment.Center) {
                BasicText(
                    if (it == null) "Two days" else if (it == Weather.Few) "Some cloud" else if (it == Weather.Snowy) "Snow lies" else it.name,
                    style = TextStyle(ink, 15.sp, FontWeight(weight), fontFamily = webFont(15f, weight)), softWrap = false,
                )
            }
        }
    }
}
