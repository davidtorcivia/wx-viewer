package zone.disinfo.wx.ui.rooms

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
 * Plumes: the runs of the forecast as a river through the picture of the place. A finger on it reads an hour, and the light of the picture goes with it. All charts, earlier runs, another station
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
    var now by remember { mutableStateOf(hourOf(System.currentTimeMillis())) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(ENSEMBLE_HOUR - System.currentTimeMillis() % ENSEMBLE_HOUR)
            now = hourOf(System.currentTimeMillis())
        }
    }
    val runs = rememberRuns(state.settings.serverUrl, station, state.networkAvailability, state.refreshRevision, System.currentTimeMillis())
    var wanted by rememberSaveable { mutableStateOf(Subject.Temperature) }
    val snows = remember(runs.data[Subject.Snow], now) { runs.data[Subject.Snow]?.snowAhead(now) == true }
    val subjects = Subject.entries.filter { it != Subject.Snow || snows }
    val subject = wanted.takeIf { it in subjects } ?: Subject.Temperature
    var read by rememberSaveable(place.id) { mutableIntStateOf(NOBODY) }
    val units = state.settings.displayUnits
    val zone = state.forecast?.timeZone ?: ZoneId.systemDefault().id
    val data = runs.data[subject]
    val river = remember(data, subject, units, now) { data?.let { River.of(it, subject, units, now) } }
    val hour = if (read == NOBODY) null else read.coerceAtMost(river?.last ?: read)
    val shown = hour ?: river?.rest ?: 0
    // The picture stands in the light of the hour that is read; at rest it is now.
    val light = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(hour) { light.floatValue = (hour ?: 0).toFloat() }
    val says = riverState(station != null, nearest != null, river != null, runs.building, subject in runs.failed || data != null && river == null, data?.let(::ensembleSavedAge).orEmpty())
    val numeral = LocalContext.current.let { remember { Numeral.of(it) } }

    Room(state, doors, "Plumes", onTop, { light.floatValue }, words = { number(it) + big(it) + FINGER }) { at ->
        val lie = at.lie
        val big = big(lie)
        val row = number(lie) + big + 6 * lie.grow
        Box(Modifier.width(lie.room.dp).offset(y = (lie.date + 8.5f * lie.letters - FINGER / 2).dp).height(FINGER.dp).padding(horizontal = lie.left.dp)) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (hour != null) RoomWord("Now", at, "plume_now", Modifier.padding(end = 14.dp)) { read = NOBODY }
                val notice = doors.notice
                if (notice != null) {
                    RoomText(notice.says, at, Face.DATE, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, lines = 1)
                    notice.act?.let { (word, act) -> RoomWord(word, at, "room_notice", Modifier.padding(end = 14.dp), onClick = act) }
                } else if (river != null) RoomText(riverWhen(subject, shown, now, units, zone), at, Face.DATE, Modifier.weight(1f).testTag("plume_when"), lines = 1) else Spacer(Modifier.weight(1f))
                RoomWord("All charts", at, "plume_charts") { charts = true }
            }
        }
        Row(Modifier.width(lie.room.dp).offset(y = number(lie).dp).padding(horizontal = lie.left.dp).height((big + 4).dp)) {
            val value = river?.at(shown.toFloat())?.value
            if (value != null) {
                val figures = subject.figures(value, units)
                val degrees = subject == Subject.Temperature
                val high = big
                Canvas(
                    Modifier.size((numeral.width(figures, degrees) * high).dp, high.dp).testTag("plume_value").semantics { contentDescription = subject.says(value, units) }
                ) { drawPath(numeral.path(figures, degrees, size.height), at.ink) }
                RoomText(subject.unit(units), at, Face.LINE, Modifier.align(Alignment.Bottom).padding(start = 6.dp))
            }
            if (says != null) RoomText(
                says, at, if (river == null) Face.HEAD else Face.HOUR,
                Modifier.weight(1f).align(Alignment.Bottom).padding(start = if (value == null) 0.dp else 16.dp).testTag(if (river == null) "plume_state" else "plume_saved").semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Subjects(at, Modifier.offset(y = row.dp), subjects, subject) { wanted = it }
        val x = at.panel
        val top = if (x > 0) lie.names else row + max(FINGER, 22 * lie.letters) + 8
        // The hours stand on the dark ground of the foot; beside the words that ground is their own.
        val under = if (x > 0) lie.bottom else 0f
        val marks = 46 * min(lie.letters, 1.4f) + under
        val foot = if (x > 0) lie.height else at.foot
        Box(Modifier.offset(x.dp, top.dp).width((lie.width - x).dp).height(max(60f, foot - top).dp).then(if (river != null) Modifier.mist(at.over) else Modifier)) {
            if (river != null) RiverView(at.over.mist, under, river, units, zone, hour, marks) { read = it ?: NOBODY }
            else if (station == null) RoomWord("Choose a station", at.over, "plume_station_missing", Modifier.padding(horizontal = lie.left.dp)) { charts = true }
        }
    }
}

private const val NOBODY = -1

private fun hourOf(time: Long) = time - Math.floorMod(time, ENSEMBLE_HOUR)

/** Where the big number begins, clear of the line over it. */
private fun number(lie: PageLie) = lie.headline + 7 * lie.letters

/** The height of the big number, in dp. */
private fun big(lie: PageLie) = if (lie.beside) min(66f, lie.height * .16f) else (if (lie.letters > 1.2f) 60f else 66f) * min(1f, lie.grow + .04f)

/** The subjects in one row that can be pulled aside. */
@Composable
private fun Subjects(at: RoomLie, modifier: Modifier, subjects: List<Subject>, chosen: Subject, onChoose: (Subject) -> Unit) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val high = max(FINGER, 22 * at.lie.letters)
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
private fun RiverView(at: RoomLie, low: Float, river: River, units: DisplayUnits, zone: String, hour: Int?, marks: Float, onRead: (Int?) -> Unit) {
    val measurer = rememberTextMeasurer(64)
    val motion = rememberMotion()
    val seen = remember { Animatable(1f) }
    LaunchedEffect(river.subject) {
        if (!motion) return@LaunchedEffect
        seen.snapTo(0f)
        seen.animateTo(1f, tween(260))
    }
    val read by rememberUpdatedState(onRead)
    val letters = min(at.lie.letters, 1.4f)
    val aside = rememberCoroutineScope()
    val sheet = remember { WashSheet(aside) }
    val label = roomStyle(at, Face.HOUR, 14f * letters)
    val strong = roomStyle(at, Face.TEMPERATURE, 16f * letters)
    val under = remember(river, units, zone) { riverMarks(river.now, river.last, units, zone).map { (h, word) -> Triple(h, word, river.at(h.toFloat())?.let { river.subject.says(it.value, units) }.orEmpty()) } }
    val value = river.at((hour ?: river.rest).toFloat())?.let { riverWhen(river.subject, hour ?: river.rest, river.now, units, zone) + ", " + river.subject.says(it.value, units) }.orEmpty()
    val peakWord = remember(river, units, zone) { river.peak?.let { "${river.subject.says(it.value, units)} at ${units.hourText(river.now + (it.hour * ENSEMBLE_HOUR).toLong(), zone)}" } }
    Canvas(
        Modifier.fillMaxSize().clipToBounds().testTag("plume_river")
            .pointerInput(river) {
                fun at(x: Float) = RiverAxis(size.width / density, river.last, letters).hour(x / density)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var pulled = false
                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                        pulled = true
                        read(at(change.position.x))
                    }
                    if (slop != null) horizontalDrag(slop.id) {
                        it.consume()
                        read(at(it.position.x))
                    } else if (!pulled && currentEvent.changes.none { it.pressed }) read(at(down.position.x).takeIf { it > 0 })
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
            .focusable()
            .clearAndSetSemantics {
                contentDescription = "Hour"
                stateDescription = value
                progressBarRangeInfo = ProgressBarRangeInfo((hour ?: 0).toFloat(), 0f..river.last.toFloat())
                setProgress { to -> true.also { read(to.roundToInt().coerceIn(0, river.last).takeIf { h -> h > 0 }) } }
            }
            .graphicsLayer { alpha = seen.value }
    ) { river(river, RiverInk.of(at), units, hour, marks.dp.toPx(), low.dp.toPx(), letters, measurer, label, strong, under, sheet, peakWord) }
}
