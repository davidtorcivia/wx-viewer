package zone.disinfo.wx.ui.rooms

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.ENSEMBLE_HOUR
import zone.disinfo.wx.data.EnsembleCycle
import zone.disinfo.wx.data.EnsembleData
import zone.disinfo.wx.data.EnsembleRepository
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.ui.PlumeScreen
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.city.FINGER
import zone.disinfo.wx.ui.city.Face
import zone.disinfo.wx.ui.city.Numeral
import zone.disinfo.wx.ui.city.PageDoors
import zone.disinfo.wx.ui.city.PageLie
import zone.disinfo.wx.ui.city.TAP
import zone.disinfo.wx.ui.city.WashSheet
import zone.disinfo.wx.ui.city.fading
import zone.disinfo.wx.ui.ensembleSavedAge
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.near

/** The newest run at a station, as far as it has come. */
private class Runs {
    val data = mutableStateMapOf<Subject, EnsembleData>()
    val failed = mutableStateMapOf<Subject, Boolean>()
    var building by mutableStateOf(false)
}

@Composable
private fun rememberRuns(server: String, station: String?, network: NetworkAvailability, revision: Int, hour: Long): Runs {
    val cycle = EnsembleCycle.latest(hour)
    val runs = remember(server, station) { Runs() }
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, server, station, cycle.epoch, network, revision) {
        if (station == null) return@LaunchedEffect
        for (subject in Subject.entries) if (subject !in runs.data) EnsembleRepository.peek(server, station, "refs", cycle, subject.of.api)?.let { runs.data[subject] = it }
        life.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Prime all plume parameters in ONE gzipped HTTP/2 request (/api/refs/:station/:run/all)
            // before launching per-subject observers, which then hit memory cache immediately.
            try {
                EnsembleRepository.fetchAllRefs(server, station, cycle, force = revision > 0)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Individual observers below handle building/fallback/error states cleanly.
            }
            coroutineScope {
                for (subject in Subject.entries) launch {
                    try {
                        EnsembleRepository.observe(server, station, "refs", cycle, subject.of.api, revision > 0, allowPreviousCycle = true, awaitBuild = true, onBuilding = { runs.building = true }).collect {
                            runs.data[subject] = it
                            runs.building = false
                            runs.failed.remove(subject)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        runs.failed[subject] = true
                        runs.building = false
                    }
                }
            }
        }
    }
    return runs
}

/**
 * Plumes: the runs of the forecast as a river of watercolour on paper. A touch reads an hour, a slide takes the line through the hours, and a quick stroke turns to the next river ([PlumeHand]). All charts, earlier runs, another station
 * and the pictures to save are one word away.
 */
@Composable
internal fun PlumesRoom(state: WxState, doors: PageDoors, onTop: (Boolean) -> Unit, onOpenMap: (String, Long) -> Unit) {
    val place = doors.here
    var charts by rememberSaveable { mutableStateOf(false) }
    val nearest = state.forecast?.station
    if (charts) {
        BackHandler { charts = false }
        val dark = Wx.colors.dark
        LaunchedEffect(dark) { onTop(dark) }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.End) { SheetWord("Close", "close_charts") { charts = false } }
            PlumeScreen(state.settings.serverUrl, place, state.settings.displayUnits, onOpenMap, state.networkAvailability, nearest, state.forecast?.timeZone)
        }
        return
    }
    val station = nearest?.id?.takeIf { nearest.near }
    // Anew with each opening of the app: a wait for the next hour stands still while the phone sleeps.
    var now by remember(state.openedAt) { mutableStateOf(hourOf(System.currentTimeMillis())) }
    LaunchedEffect(state.openedAt) {
        while (true) {
            delay(ENSEMBLE_HOUR - System.currentTimeMillis() % ENSEMBLE_HOUR)
            now = hourOf(System.currentTimeMillis())
        }
    }
    val runs = rememberRuns(state.settings.serverUrl, station, state.networkAvailability, state.refreshRevision, System.currentTimeMillis())
    var wanted by rememberSaveable { mutableStateOf(Subject.Temperature) }
    val snows = remember(runs.data[Subject.Snow], now) { runs.data[Subject.Snow]?.snowAhead(now) == true }
    val subjects = remember(snows) { Subject.entries.filter { it != Subject.Snow || snows } }
    val all by rememberUpdatedState(subjects)
    val pages = rememberPagerState(subjects.indexOf(wanted).coerceAtLeast(0)) { all.size }
    // A short stroke is enough: the page need not be pulled over half the glass.
    val lands = PagerDefaults.flingBehavior(pages, snapPositionalThreshold = .15f)
    val turning = rememberCoroutineScope()
    val motion = rememberMotion()
    fun turnTo(page: Int) {
        val to = page.coerceIn(0, all.lastIndex)
        turning.launch { if (motion) pages.animateScrollToPage(to) else pages.scrollToPage(to) }
    }
    // Snow comes into the row, or goes out of it, when its runs are there: the chosen one stays.
    LaunchedEffect(subjects) { subjects.indexOf(wanted).takeIf { it >= 0 && it != pages.currentPage }?.let { pages.scrollToPage(it) } }
    LaunchedEffect(pages) { snapshotFlow { pages.settledPage }.drop(1).collect { all.getOrNull(it)?.let { s -> wanted = s } } }
    val subject = subjects[pages.currentPage.coerceAtMost(subjects.lastIndex)]
    var read by rememberSaveable(place.id) { mutableIntStateOf(NOBODY) }
    val units = state.settings.displayUnits
    val zone = state.forecast?.timeZone ?: ZoneId.systemDefault().id
    val data = runs.data[subject]
    val rivers = subjects.associateWith { s -> key(s) { runs.data[s].let { d -> remember(d, units, now) { d?.let { River.of(it, s, units, now) } } } } }
    val river = rivers[subject]
    val hour = if (read == NOBODY) null else read.coerceAtMost(river?.last ?: read)
    val shown = hour ?: river?.rest ?: 0
    val says = riverState(station != null, nearest != null, river != null, runs.building, subject in runs.failed || data != null && river == null, data?.let(::ensembleSavedAge).orEmpty())
    val numeral = LocalContext.current.let { remember { Numeral.of(it) } }

    Room(doors, "Plumes", onTop) { at ->
        val lie = at.lie
        val big = big(lie)
        val row = number(lie) + big + 10 * lie.grow
        Box(Modifier.width(lie.room.dp).offset(y = (lie.date + 8.5f * lie.letters - FINGER / 2).dp).height(FINGER.dp).padding(horizontal = lie.left.dp)) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (hour != null) RoomWord("Now", at, "plume_now", Modifier.padding(end = 14.dp)) { read = NOBODY }
                val notice = doors.notice
                if (notice != null) {
                    RoomText(notice.says, at, Face.DATE, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, lines = 1)
                    notice.act?.let { (word, act) -> RoomWord(word, at, "room_notice", Modifier.padding(end = 14.dp), onClick = act) }
                } else if (river != null) RoomText(riverWhen(subject, shown, now, units, zone, short = lie.room / lie.letters < 370), at, Face.DATE, Modifier.weight(1f).testTag("plume_when"), lines = 1) else Spacer(Modifier.weight(1f))
                RoomWord("All charts", at, "plume_charts") { charts = true }
            }
        }
        Row(Modifier.width(lie.room.dp).offset(y = number(lie).dp).scrollable(pages, Orientation.Horizontal, reverseDirection = true, flingBehavior = lands).padding(horizontal = lie.left.dp).height((big + 4).dp)) {
            val value = river?.at(shown.toFloat())?.value
            if (value != null) {
                val figures = subject.figures(value, units)
                val degrees = subject == Subject.Temperature
                val high = big
                val highPx = with(LocalDensity.current) { high.dp.toPx() }
                val numeralPath = remember(numeral, figures, degrees, highPx) { numeral.path(figures, degrees, highPx) }
                Canvas(
                    Modifier.size((numeral.width(figures, degrees) * high).dp, high.dp).testTag("plume_value").semantics { contentDescription = subject.says(value, units) }
                ) { drawPath(numeralPath, at.ink) }
                RoomText(subject.unit(units), at, Face.LINE, Modifier.align(Alignment.Bottom).padding(start = 6.dp))
            }
            if (says != null) RoomText(
                says, at, if (river == null) Face.HEAD else Face.HOUR,
                Modifier.weight(1f).align(Alignment.Bottom).padding(start = if (value == null) 0.dp else 16.dp).testTag(if (river == null) "plume_state" else "plume_saved").semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Subjects(at, Modifier.offset(y = row.dp), subjects, subjects[pages.targetPage.coerceAtMost(subjects.lastIndex)]) {
            wanted = it
            turnTo(subjects.indexOf(it))
        }
        val x = at.panel
        val top = if (x > 0) lie.names else row + max(TAP, 22 * lie.letters) + 8
        // The hours stand over the foot; beside the words they have it to themselves.
        val under = if (x > 0) lie.bottom else 0f
        val marks = 46 * min(lie.letters, 1.4f) + under
        val foot = if (x > 0) lie.height else at.foot
        Box(Modifier.offset(x.dp, top.dp).width((lie.width - x).dp).height(max(60f, foot - top).dp)) {
            if (river != null || rivers.values.any { it != null }) HorizontalPager(pages, Modifier.fillMaxSize(), beyondViewportPageCount = 1, flingBehavior = lands, key = { subjects.getOrNull(it) ?: it }) { page ->
                val its = subjects.getOrNull(page)
                rivers[its]?.let { r -> RiverView(at, under, r, units, zone, if (read == NOBODY) null else read.coerceAtMost(r.last), marks, isHere = its == subject, onTurn = { turnTo(pages.currentPage + it) }) { read = it ?: NOBODY } }
            }
            else if (station == null) RoomWord("Choose a station", at, "plume_station_missing", Modifier.padding(horizontal = lie.left.dp)) { charts = true }
        }
    }
}

private const val NOBODY = -1

private fun hourOf(time: Long) = time - Math.floorMod(time, ENSEMBLE_HOUR)

/** Where the big number begins, clear of the line over it. */
private fun number(lie: PageLie) = lie.headline + 10 * lie.letters

/** The height of the big number, in dp. */
private fun big(lie: PageLie) = if (lie.beside) min(66f, lie.height * .16f) else (if (lie.letters > 1.2f) 60f else 66f) * min(1f, lie.grow + .04f)

/** The subjects in one row, each high enough for a thumb; it can be pulled aside where the letters are large. */
@Composable
private fun Subjects(at: RoomLie, modifier: Modifier, subjects: List<Subject>, chosen: Subject, onChoose: (Subject) -> Unit) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val high = max(TAP, 22 * at.lie.letters)
    Row(modifier.width(at.lie.room.dp).fading({ scroll.canScrollBackward }, { scroll.canScrollForward }, 26 * density).horizontalScroll(scroll).padding(horizontal = (at.lie.left - 10).dp)) {
        for (subject in subjects) {
            val isChosen = subject == chosen
            val ink = at.ink
            // The chosen one stands whole on a narrow page.
            val whole = remember { BringIntoViewRequester() }
            LaunchedEffect(isChosen) { if (isChosen) whole.bringIntoView() }
            Box(
                Modifier.bringIntoViewRequester(whole).height(high.dp).selectable(isChosen, remember { MutableInteractionSource() }, null, role = Role.Tab) { onChoose(subject) }.testTag("plume_subject_${subject.of.api}").padding(horizontal = 10.dp)
                    .drawBehind { if (isChosen) drawRect(ink, Offset(0f, size.height * .78f), Size(size.width, 2.dp.toPx())) },
                Alignment.Center,
            ) { RoomText(subject.word, at, if (isChosen) Face.HERE else Face.PLACE, lines = 1) }
        }
    }
}

/** The river itself with the hours under it, and for screen readers and keys one thing with a value: the hour. */
@Composable
private fun RiverView(at: RoomLie, low: Float, river: River, units: DisplayUnits, zone: String, hour: Int?, marks: Float, /** The page that is looked at, not one of its neighbours. */ isHere: Boolean, onTurn: (Int) -> Unit, onRead: (Int?) -> Unit) {
    val measurer = rememberTextMeasurer(64)
    val reading by rememberUpdatedState(hour)
    val read by rememberUpdatedState(onRead)
    val turn by rememberUpdatedState(onTurn)
    val letters = min(at.lie.letters, 1.4f)
    val touch = LocalHapticFeedback.current
    val view = LocalView.current
    val aside = rememberCoroutineScope()
    val sheet = remember { WashSheet(aside) }
    val label = roomStyle(at, Face.HOUR, 14f * letters)
    val strong = roomStyle(at, Face.TEMPERATURE, 16f * letters)
    val ink = RiverInk.of(at.isPale)
    val under = remember(river, units, zone) { riverMarks(river.now, river.last, units, zone).map { (h, word) -> Triple(h, word, river.at(h.toFloat())?.let { river.subject.says(it.value, units) }.orEmpty()) } }
    val value = river.at((hour ?: river.rest).toFloat())?.let { riverWhen(river.subject, hour ?: river.rest, river.now, units, zone) + ", " + river.subject.says(it.value, units) + if (hour == null) "" else ", ${river.subject.says(it.low, units)} to ${river.subject.says(it.high, units)}" }.orEmpty()
    val peakWord = remember(river, units, zone) { river.peak?.let { "${river.subject.says(it.value, units)} at ${units.hourText(river.now + (it.hour * ENSEMBLE_HOUR).toLong(), zone)}" } }
    Box(
        Modifier.fillMaxSize().clipToBounds().then(if (isHere) Modifier.testTag("plume_river") else Modifier)
            .pointerInput(river) {
                val axis = RiverAxis(size.width / density, river.last, letters)
                fun at(x: Float) = axis.hour(x / density)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val was = reading
                    val holds = PlumeHand.holds(down.position.x / density, down.position.y / density, was?.let { axis.x(it.toFloat()) }, size.height / density - marks)
                    // Since when it slides: a finger may rest a while before it sets off.
                    var since = down.uptimeMillis
                    var held = false
                    var slides: PointerInputChange? = null
                    while (slides == null) {
                        val event = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitPointerEvent() }
                        if (event == null) {
                            held = true
                            slides = down
                            break
                        }
                        val now = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if (now.isConsumed) return@awaitEachGesture
                        if (!now.pressed) return@awaitEachGesture read(at(down.position.x).takeIf { it > 0 })
                        val way = now.position - down.position
                        if (way.getDistance() < 2 * density) since = now.uptimeMillis
                        if (abs(way.y) > viewConfiguration.touchSlop && abs(way.y) >= abs(way.x)) return@awaitEachGesture
                        if (abs(way.x) <= viewConfiguration.touchSlop) continue
                        // Not taken here, the stroke is the pages'.
                        if (!holds && PlumeHand.turns(way.x / density, now.uptimeMillis - since)) return@awaitEachGesture
                        now.consume()
                        slides = now
                    }
                    val first = slides ?: return@awaitEachGesture
                    if (held) touch.performHapticFeedback(HapticFeedbackType.LongPress)
                    val sure = held || holds
                    var ticked = was
                    fun select(h: Int) {
                        if (h != ticked) {
                            ticked = h
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        read(h)
                    }
                    if (sure) select(at(first.position.x))
                    var last: PointerInputChange = first
                    // What is read is taken from the pages, up and down too.
                    val ended = drag(first.id) {
                        it.consume()
                        last = it
                        if (sure || it.uptimeMillis - since > PlumeHand.WAITS) select(at(it.position.x))
                    }
                    val flung = if (sure || !ended) 0 else PlumeHand.flung((last.position.x - down.position.x) / density, last.uptimeMillis - since)
                    if (flung != 0) {
                        read(was)
                        turn(flung)
                    } else read(at(last.position.x))
                }
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val from = hour ?: 0
                when (e.key) {
                    Key.DirectionRight -> read(min(river.last, from + 1))
                    Key.DirectionLeft -> read((from - 1).takeIf { it > 0 })
                    Key.MoveHome -> read(null)
                    Key.MoveEnd -> read(river.last)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(isHere)
            .clearAndSetSemantics {
                if (!isHere) return@clearAndSetSemantics
                contentDescription = "Hour"
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo((hour ?: 0).toFloat(), 0f..river.last.toFloat())
                setProgress { to -> true.also { read(to.roundToInt().coerceIn(0, river.last).takeIf { h -> h > 0 }) } }
            }
            .drawWithCache {
                val geometry = RiverGeometry.build(river, ink, units, size, marks.dp.toPx(), low.dp.toPx(), letters, density, measurer, label, strong, under, peakWord)
                onDrawBehind { drawRiver(geometry, hour, measurer, label, sheet) }
            }
    )
}
