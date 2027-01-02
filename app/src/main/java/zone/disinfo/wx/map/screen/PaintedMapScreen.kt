package zone.disinfo.wx.map.screen

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import kotlinx.coroutines.delay
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.NetworkConnectivity
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.map.paint.PaintLoop
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainWordsLayer
import zone.disinfo.wx.ui.RadarSessions
import zone.disinfo.wx.ui.radarRecenterLabel
import zone.disinfo.wx.ui.skyMotionAllowed

/** So long, in milliseconds, the wish to be shown one's position holds while the phone looks for it, and so long a position counts as today's. */
private const val ASKED = 120_000L
private const val FRESH = 300_000L

/** What leads away from the map. */
internal data class MapDoors(
    val places: List<Place>,
    val onPlace: (Place) -> Unit,
    val onSearch: () -> Unit,
    val onLocate: () -> Unit,
    val onSettings: () -> Unit,
    /** The radar as it was, on this layer. */
    val onLayer: (String) -> Unit,
)

/** The search for the person's position, or what went wrong with it and what can be done. */
internal data class MapSearchState(val says: String, val actions: List<Pair<String, () -> Unit>> = emptyList())

/**
 * The map is the whole screen, behind the system's bars and behind every word. On it lie, each with a thin rim of paper,
 * the signs for search and settings, a hairline time scale with the time over its knob, a small © and, only when something
 * is wrong, one short line. Where they lie is told by [MapFrame]. The page words are [zone.disinfo.wx.ui]'s own.
 */
@Composable
internal fun PaintedMapScreen(
    serverUrl: String,
    place: Place,
    timeZone: String,
    units: DisplayUnits,
    nowcast: RainNowcast?,
    doors: MapDoors,
    /** This phone cannot paint: show the radar as it was. */
    onRefused: () -> Unit,
    modifier: Modifier = Modifier,
    locating: MapSearchState? = null,
    active: Boolean = true,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val server = remember(serverUrl) { normalizeServerUrl(serverUrl) }
    // The person's own position is one place wherever it is: a new fix must not make a new map.
    val placeKey = "$server|${if (place.isCurrent) "here" else place.id}"
    // The person asked for the map of their position, at this time; it opens or goes there as soon as that is the place.
    var asked by rememberSaveable { mutableLongStateOf(0L) }
    val seat = remember(placeKey) {
        MapSeat(context, server, place).also { if (place.isCurrent && System.currentTimeMillis() - asked in 0..ASKED) it.closeTo(place) }
    }
    val clock = rememberSaveable(server, saver = ClockSaver) { MapClock(speed = seat.speed) }
    val hand = Survey.now
    // Keep one live PaintedMapHost per server so switching tabs OR saved places never tears down MapLibre + 14 GLSL shaders.
    val host = remember(context, server) { PaintedMapHost(context, scope, clock, server, place, seat, hand.night) }
    LaunchedEffect(host, place, seat) { host.switchTo(place, seat) }
    val motion = skyMotionAllowed()
    val zone = remember(timeZone, units) {
        PlaceClock(
            runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.systemDefault()),
            units.clockFormat,
            ZoneId.systemDefault(),
        )
    }
    SideEffect {
        host.night = hand.night
        host.zone = zone
        host.units = units
        host.nowcast = nowcast
        host.still = !motion
    }

    val isActive by rememberUpdatedState(active)
    var lifecycleStarted by remember(host) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var lifecycleResumed by remember(host) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(host, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    lifecycleStarted = true
                    if (isActive) host.start()
                }
                Lifecycle.Event.ON_RESUME -> lifecycleResumed = true
                Lifecycle.Event.ON_PAUSE -> lifecycleResumed = false
                Lifecycle.Event.ON_STOP -> {
                    lifecycleStarted = false
                    host.pause()
                    host.stop()
                }
                Lifecycle.Event.ON_DESTROY -> host.close()
                else -> Unit
            }
        }
        val memory = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Older systems still call it")
            override fun onLowMemory() = host.trim()

            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) host.trim()
            }
        }
        context.registerComponentCallbacks(memory)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterComponentCallbacks(memory)
            host.close()
        }
    }
    LaunchedEffect(host, lifecycleStarted, lifecycleResumed, active) {
        if (active && lifecycleStarted) host.start()
        if (active && lifecycleResumed) host.resume() else host.pause()
    }
    LaunchedEffect(host, lifecycle, active) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { host.run() }
    }
    val network by
        remember(context) { NetworkConnectivity.observe(context) }
            .collectAsStateWithLifecycle(initialValue = remember(context) { NetworkConnectivity.status(context) })
    val offline = network == NetworkAvailability.OFFLINE
    var wasOffline by remember(host) { mutableStateOf(false) }
    LaunchedEffect(host, offline, active) {
        if (active && !offline && wasOffline) host.again()
        wasOffline = offline
    }
    val refused by rememberUpdatedState(onRefused)
    LaunchedEffect(host, host.paint) { if (host.paint is PaintLoop.State.Refused) refused() }
    var open by rememberSaveable { mutableStateOf(false) }
    // A map opens with nothing on it: only when it takes longer than a moment is that worth a word.
    var late by remember(host) { mutableStateOf(false) }
    LaunchedEffect(host) {
        delay(2_000)
        late = true
    }
    // The licence of the land asks that its makers are named when the map opens; after that the sign will do.
    var credited by rememberSaveable(server) { mutableStateOf(false) }
    LaunchedEffect(host, active) {
        if (!active || credited) return@LaunchedEffect
        delay(6_000)
        credited = true
    }
    // The land lies as it lies and time runs to the right, whatever the language reads.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.fillMaxSize().then(if (active) Modifier.background(hand.sheet).testTag("painted_map") else Modifier)) {
            val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
            val whole = with(density) {
                MapFrame(
                    maxWidth.value, maxHeight.value, bars.getTop(this).toDp().value, WindowInsets.navigationBars.getBottom(this).toDp().value,
                    bars.getLeft(this, LayoutDirection.Ltr).toDp().value, bars.getRight(this, LayoutDirection.Ltr).toDp().value, fontScale, letters = maxOf(5, host.layer.word.length),
                )
            }
            val notice = MapSayings.notice(host.troubles(offline, zone)).takeIf { late || !host.waiting }
            val measurer = rememberTextMeasurer()
            // Where the line does not fit in the size the person reads, it is broken in two.
            val frame = remember(whole, notice?.text, density) {
                with(density) {
                    val wide = notice?.let { measurer.measure(it.text, mapType(whole.noticeSize, 560), softWrap = false).size.width.toDp().value } ?: 0f
                    if (wide > whole.notice.right - whole.notice.left) whole.copy(noticeLines = 2) else whole
                }
            }
            SideEffect {
                host.frame = frame
                host.noticed = notice != null
                host.naming = !credited
            }
            androidx.compose.runtime.key(host) {
                AndroidView(
                    factory = {
                        host.setVisible(active)
                        host.view
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = { _ ->
                        host.setVisible(active)
                        host.map.contentDescription =
                            "Weather map near ${place.name}. Double tap for the weather at its middle. " +
                                "Scroll by dragging two fingers. Zoom by pinching two fingers."
                    },
                )
            }
            if (!active) return@BoxWithConstraints
            // Until the first picture stands, the sheet is bare and not black.
            if (host.paint !is PaintLoop.State.Live && !host.apart) Box(Modifier.fillMaxSize().background(hand.sheet))
            RainWordsLayer({ if (host.layer == MapLayer.RAIN) host.words.frame else host.airWords.frame }, host.type, hand.night, Modifier.fillMaxSize())
            // Not to be seen: what the rain does, said to those who cannot see the map. It lets every finger through.
            val spoken by remember(host) { derivedStateOf { host.spoken() } }
            Box(
                Modifier.at(frame.spoken).testTag("map_spoken").semantics {
                    contentDescription = spoken
                    heading()
                    // While it plays or is dragged TalkBack is not talked over.
                    if (clock.live) liveRegion = LiveRegionMode.Polite
                }
            )
            Heard(host, frame)
            LayerChoice(host.layer, host.offered, host.choosing, frame, host.under, onOpen = host::choose, onLayer = host::show)
            MapSign(Signs.search, "Find a place", frame.search, Modifier.testTag("map_search"), onClick = doors.onSearch)
            MapSign(Signs.settings, "Settings", frame.settings, Modifier.testTag("map_settings"), onClick = doors.onSettings)
            MapSign(Signs.here, "Zoom to your location", frame.here, Modifier.testTag("map_here"), middle = MapFrame.LOW) {
                asked = System.currentTimeMillis()
                if (place.isCurrent) host.here()
                // Where that is not known, or not lately, the phone is asked; what comes of it stands over the sign.
                if (!place.isCurrent || asked - place.updatedAt !in 0..FRESH) doors.onLocate()
            }
            if (host.strayed)
                MapSign(Signs.home, radarRecenterLabel(place), frame.home, Modifier.testTag("map_home"), middle = MapFrame.LOW, onClick = host::home)
            Credit(frame, whole = !credited) { open = true }
            if (credited && notice == null && frame.width >= 340f && host.scaleMetersPerDp > 0.0) {
                ScaleBar(host.scaleMetersPerDp, units, frame, hand)
            }
            if (notice != null)
                Box(Modifier.at(frame.notice), Alignment.CenterStart) {
                    val said = notice.spoken
                    Fitted(
                        notice.text, frame.noticeSize, frame.notice.right - frame.notice.left, frame.noticeLines, 560,
                        Modifier.testTag("map_notice").clearAndSetSemantics {
                            contentDescription = said
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                }
            TimeScale(clock, host.span, zone, frame, host.layer, onPlay = host::play, onSeek = host::seek)
            if (locating != null) Locating(locating, frame, if (host.strayed) frame.home.top else frame.here.top)
        }
    }
    if (active && open)
        MapSheet(
            place,
            doors,
            onLayer = {
                // The other maps open where this one stands.
                RadarSessions.get(context, serverUrl, place).apply {
                    latitude = seat.lat
                    longitude = seat.lon
                    zoom = seat.zoom.coerceAtMost(13.0)
                    save()
                }
                doors.onLayer(it)
            },
            clock.speed,
            onSpeed = {
                clock.faster(it)
                seat.speed = it
            },
            onAgain = host::again.takeIf { host.bare || host.trouble != MapRain.Trouble.NONE },
            onClose = { open = false },
        )
}

/** What the map shows, as a word on the land; a touch opens the others beneath it. Only while they are open is there more than one. */
@Composable
internal fun LayerChoice(layer: MapLayer, offered: List<MapLayer>, open: Boolean, frame: MapFrame, ground: Int, onOpen: (Boolean) -> Unit, onLayer: (MapLayer) -> Unit) {
    BackHandler(open) { onOpen(false) }
    val style = with(LocalDensity.current) { mapType(frame.layerSize, 640) }
    val words = if (open) offered else listOf(layer)
    val hand = Survey.now
    // The open choice is written on bare paper: the paint and the land end in a soft edge before they reach it.
    val bare by animateFloatAsState(if (open) 1f else 0f, tween(if (skyMotionAllowed()) 180 else 0), label = "bare paper")
    if (bare > 0f)
        Canvas(Modifier.fillMaxSize()) {
            val rooms = frame.choices(offered.size)
            margin(rooms.maxOf { it.right }.dp.toPx(), rooms.maxOf { it.bottom }.dp.toPx(), bare, hand.paper)
        }
    for ((one, room) in words.zip(frame.choices(words.size)))
        Box(
            Modifier.at(room)
                .then(
                    if (open) Modifier.selectable(one == layer, remember { MutableInteractionSource() }, null, role = Role.RadioButton) { onLayer(one) }
                    else Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Choose what the map shows", role = Role.Button) { onOpen(true) }
                )
                .testTag(if (open) "map_choice_${one.name.lowercase()}" else "map_layer")
                // Set and not added: beside a child of its own a button would hand the sentence to a node beneath it.
                .clearAndSetSemantics { contentDescription = if (open) one.word else "Map of the ${one.said}" },
            Alignment.CenterStart,
        ) {
            Clearing(one.word, style, Modifier.absolutePadding(left = 12.dp), underlined = open && one == layer, opens = !open, ground = if (open) hand.paper else Color(ground))
        }
}

/** Paper from the upper left corner to [right] and [foot], with an edge that runs out as a wash does. */
private fun DrawScope.margin(right: Float, foot: Float, there: Float, paper: Color) {
    val soft = 72.dp.toPx()
    val far = Size(right + soft, foot + soft)
    val fade = arrayOf(0f to 1f, .3f to .86f, .65f to .34f, 1f to 0f)
    val stops = fade.map { (at, much) -> at to paper.copy(alpha = .98f * there * much) }.toTypedArray()
    drawRect(paper, size = Size(right, foot), alpha = .98f * there)
    drawRect(Brush.horizontalGradient(*stops, startX = right, endX = far.width), Offset(right, 0f), Size(soft, foot))
    drawRect(Brush.verticalGradient(*stops, startY = foot, endY = far.height), Offset(0f, foot), Size(right, soft))
    drawRect(Brush.radialGradient(*stops, center = Offset(right, foot), radius = soft), Offset(right, foot), Size(soft, soft))
}

/** What a touched spot says, in a node of its own: it is told once when it comes, and nothing when it goes. */
@Composable
private fun Heard(host: PaintedMapHost, frame: MapFrame) {
    val touched = host.touched ?: return
    val room = (if (host.layer == MapLayer.RAIN) host.words.frame else host.airWords.frame).reading ?: frame.spoken
    Box(
        Modifier.at(room).testTag("map_reading").semantics {
            contentDescription = touched.heard
            liveRegion = LiveRegionMode.Polite
        }
    )
}

/** Words as large as the person reads, in [lines]; smaller only where even so they are wider than the glass. */
@Composable
private fun Fitted(text: String, size: Float, width: Float, lines: Int, weight: Int, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = remember(text, size, width, lines, density) {
        with(density) {
            var s = size
            while (s > size / 2) {
                val laid = measurer.measure(
                    text, mapType(s, weight), softWrap = lines > 1, constraints = if (lines > 1) Constraints(maxWidth = width.dp.roundToPx()) else Constraints(),
                )
                if (laid.lineCount <= lines && laid.size.width <= width.dp.toPx() + 1) break
                s *= .96f
            }
            mapType(s, weight)
        }
    }
    HaloText(text, style, modifier, maxLines = lines)
}

/** Whose land this is: in full while the map opens, then the sign that leads to it. */
@Composable
private fun Credit(frame: MapFrame, whole: Boolean, onOpen: () -> Unit) {
    val room = frame.credit
    if (whole) {
        val each = frame.owners.let { (it.bottom - it.top) / frame.ownersLines }
        val names = if (frame.ownersLines == 1) listOf(OWNERS.joinToString("  ")) else OWNERS
        for ((i, name) in names.withIndex())
            Box(Modifier.at(frame.owners.copy(top = frame.owners.top + i * each, bottom = frame.owners.top + (i + 1) * each)), Alignment.CenterEnd) {
                Fitted(name, frame.ownersSize, frame.owners.right - frame.owners.left, 1, 460)
            }
    }
    val style = with(LocalDensity.current) { mapType(17f * frame.type.coerceAtMost(1.3f), 460) }
    Box(
        Modifier.at(room)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onOpen)
            .testTag("map_mark")
            .semantics { contentDescription = "Sources, other maps, speed of the rain and your location" },
        Alignment.Center,
    ) {
        if (!whole) HaloText("\u00a9", style, Modifier.absoluteOffset(y = (MapFrame.LOW - 24).dp).clearAndSetSemantics {})
    }
}

/** The person is waiting for it, so it may stand in the way for a while. */
@Composable
private fun BoxWithConstraintsScope.Locating(state: MapSearchState, frame: MapFrame, over: Float) {
    val style = with(LocalDensity.current) { mapType(frame.noticeSize, 560) }
    Column(
        Modifier.align(Alignment.BottomStart)
            .absolutePadding(left = frame.notice.left.dp, right = 64.dp, bottom = (frame.height - over + 4).dp)
            .testTag("location_status"),
    ) {
        HaloText(state.says, style, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 5)
        if (state.actions.isNotEmpty())
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for ((word, act) in state.actions)
                    MapWord(word, Modifier.heightIn(min = 48.dp).wrapContentHeight(), size = frame.noticeSize, onClick = act)
            }
    }
}

/** Whisper-quiet 1-dp paper-etched cartographic distance scale bar tucked cleanly beside the lower controls. */
@Composable
private fun ScaleBar(metersPerDp: Double, units: DisplayUnits, frame: MapFrame, hand: Survey) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = remember(density, frame.type) { with(density) { mapType(11f * frame.type.coerceAtMost(1.2f), 520) } }
    val availDp = (frame.credit.left - frame.here.right - 24f).coerceAtMost(84f)
    if (availDp < 36f) return
    val (barDp, label) = remember(metersPerDp, units.metric, availDp) { scaleStep(metersPerDp, units.metric, availDp) } ?: return
    val leftDp = frame.here.right + 12f
    val baselineDp = frame.here.top + MapFrame.LOW + 4f
    Canvas(Modifier.fillMaxSize()) {
        val d = 1.dp.toPx()
        val x0 = leftDp * d
        val x1 = x0 + barDp * d
        val y = baselineDp * d
        val tick = 3.5f * d
        if (hand.night) {
            val dye = Color(Halo.DYE)
            drawLine(dye, Offset(x0, y), Offset(x1, y), 3.6f * d, StrokeCap.Round, alpha = .55f)
            drawLine(dye, Offset(x0, y - tick), Offset(x0, y), 3.6f * d, StrokeCap.Round, alpha = .55f)
            drawLine(dye, Offset(x1, y - tick), Offset(x1, y), 3.6f * d, StrokeCap.Round, alpha = .55f)
        } else for ((wide, thick) in Halo.rims) {
            drawLine(hand.paper, Offset(x0, y), Offset(x1, y), (wide + 0.8f) * d, StrokeCap.Round, alpha = thick)
            drawLine(hand.paper, Offset(x0, y - tick), Offset(x0, y), (wide + 0.8f) * d, StrokeCap.Round, alpha = thick)
            drawLine(hand.paper, Offset(x1, y - tick), Offset(x1, y), (wide + 0.8f) * d, StrokeCap.Round, alpha = thick)
        }
        val ink = hand.ink.copy(alpha = .78f)
        drawLine(ink, Offset(x0, y), Offset(x1, y), 1.15f * d, StrokeCap.Butt)
        drawLine(ink, Offset(x0, y - tick), Offset(x0, y), 1.15f * d, StrokeCap.Butt)
        drawLine(ink, Offset(x1, y - tick), Offset(x1, y), 1.15f * d, StrokeCap.Butt)
        val laid = measurer.measure(label, style, softWrap = false, maxLines = 1)
        val tx = x0 + (x1 - x0 - laid.size.width) / 2f
        val ty = y - tick - laid.size.height - 1.5f * d
        haloed(laid, hand, Offset(tx, ty))
    }
}

private val SCALE_STEPS = doubleArrayOf(
    1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0,
    1_000.0, 2_000.0, 5_000.0, 10_000.0, 20_000.0, 50_000.0,
    100_000.0, 200_000.0, 500_000.0, 1_000_000.0, 2_000_000.0,
)

private fun scaleStep(metersPerDp: Double, metric: Boolean, maxDp: Float): Pair<Float, String>? {
    val maxMeters = metersPerDp * maxDp
    if (metric) {
        val m = SCALE_STEPS.lastOrNull { it <= maxMeters } ?: return null
        val dp = (m / metersPerDp).toFloat()
        val text = if (m >= 1000.0) "${(m / 1000.0).toInt()} km" else "${m.toInt()} m"
        return dp to text
    }
    val maxFeet = maxMeters * 3.28084
    return if (maxFeet < 2640.0) {
        val ft = SCALE_STEPS.lastOrNull { it <= maxFeet } ?: return null
        val dp = ((ft / 3.28084) / metersPerDp).toFloat()
        dp to "${ft.toInt()} ft"
    } else {
        val maxMiles = maxMeters / 1609.344
        val mi = SCALE_STEPS.lastOrNull { it <= maxMiles } ?: return null
        val dp = ((mi * 1609.344) / metersPerDp).toFloat()
        dp to "${mi.toInt()} mi"
    }
}

/** As OpenFreeMap words it. */
private val OWNERS = listOf("OpenFreeMap \u00a9 OpenMapTiles", "Data from OpenStreetMap")

private val ClockSaver =
    listSaver<MapClock, Any>(save = { it.saved() }, restore = { MapClock.restored(it) })
