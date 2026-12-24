package zone.disinfo.wx.map.screen

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.NetworkConnectivity
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.map.paint.PaintLoop
import zone.disinfo.wx.map.words.Box as GlassBox
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainHeadline
import zone.disinfo.wx.map.words.RainWordsLayer
import zone.disinfo.wx.ui.RadarSessions
import zone.disinfo.wx.ui.radarClock
import zone.disinfo.wx.ui.radarRecenterLabel
import zone.disinfo.wx.ui.skyMotionAllowed

/** What leads away from the map; all of it is behind the one mark. */
internal class MapDoors(
    val places: List<Place>,
    val onPlace: (Place) -> Unit,
    val onSearch: () -> Unit,
    val onLocate: () -> Unit,
    val onSettings: () -> Unit,
    /** The radar as it was, on this layer. */
    val onLayer: (String) -> Unit,
)

/**
 * One continuous sheet from the status bar to the tabs: land, paint and words, a thin time scale at
 * its foot and one small mark. [footInset]: height of the tabs, which stand on the same bare paper.
 */
@Composable
internal fun PaintedMapScreen(
    serverUrl: String,
    place: Place,
    timeZone: String,
    units: DisplayUnits,
    nowcast: RainNowcast?,
    doors: MapDoors,
    footInset: Dp,
    /** This phone cannot paint: show the radar as it was. */
    onRefused: () -> Unit,
    modifier: Modifier = Modifier,
    /** Finding the position, and what went wrong with it. */
    status: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val server = remember(serverUrl) { normalizeServerUrl(serverUrl) }
    // The person's own position is one place wherever it is: a new fix must not make a new map.
    val key = "$server|${if (place.isCurrent) "here" else place.id}"
    val seat = remember(key) { MapSeat(context, server, place) }
    val clock = rememberSaveable(key, saver = ClockSaver) { MapClock(speed = seat.speed) }
    val host = remember(context, key) { PaintedMapHost(context, scope, clock, server, place, seat) }
    LaunchedEffect(host, place) { host.moved(place) }
    // The spot a finger chose outlives a turned phone.
    var chosen by rememberSaveable(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(host) {
        chosen?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { host.choose(it[1], it[0]) }
        snapshotFlow { host.said?.spot }.collect { s -> chosen = s?.let { "${it.first},${it.second}" } }
    }
    val motion = skyMotionAllowed()
    val zone = remember(timeZone, units) {
        PlaceClock(
            runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.systemDefault()),
            units.clockFormat,
            ZoneId.systemDefault(),
        )
    }
    SideEffect {
        host.zone = zone
        host.units = units
        host.nowcast = nowcast
        host.still = !motion
        host.largeType = density.fontScale.coerceIn(1f, 1.6f)
    }

    DisposableEffect(host, lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> host.start()
                Lifecycle.Event.ON_RESUME -> host.resume()
                Lifecycle.Event.ON_PAUSE -> host.pause()
                Lifecycle.Event.ON_STOP -> host.stop()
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
    LaunchedEffect(host, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { host.run() } }
    val network by
        remember(context) { NetworkConnectivity.observe(context) }
            .collectAsStateWithLifecycle(initialValue = remember(context) { NetworkConnectivity.status(context) })
    val offline = network == NetworkAvailability.OFFLINE
    var wasOffline by remember(host) { mutableStateOf(false) }
    LaunchedEffect(host, offline) {
        if (!offline && wasOffline) host.again()
        wasOffline = offline
    }
    val refused by rememberUpdatedState(onRefused)
    LaunchedEffect(host, host.paint) { if (host.paint is PaintLoop.State.Refused) refused() }
    LaunchedEffect(host) { snapshotFlow { host.words.headlineBox }.collect { host.laid() } }

    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier.fillMaxSize().background(Survey.paper).testTag("painted_map")) {
        androidx.compose.runtime.key(host) {
            AndroidView(
                factory = { host.view },
                modifier = Modifier.fillMaxSize(),
                update = {
                    host.map.contentDescription =
                        "Weather map near ${place.name}. Scroll by dragging two fingers. Zoom by pinching two fingers."
                },
            )
        }
        // Until the first picture stands, the sheet is bare and not black.
        if (host.paint !is PaintLoop.State.Live && !host.apart) Box(Modifier.fillMaxSize().background(Survey.paper))
        RainWordsLayer(host.words, host.type, Modifier.fillMaxSize())
        RainHeadline(
            host.words,
            Modifier.align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 18.dp, top = 10.dp, end = 18.dp)
                .paperWhen(host.apart)
                .testTag("map_headline"),
            live = clock.live,
            below = {
                Column {
                    host.said?.lines?.forEachIndexed { i, line ->
                        Quiet(line, if (i == 0) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                    }
                    notice(host, offline, zone, units)?.let {
                        Quiet(it, Modifier.testTag("map_notice").semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    status()
                }
            },
        )
        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onGloballyPositioned {
                    val b = it.boundsInParent()
                    val d = density.density
                    host.foot = GlassBox(b.left / d, b.top / d, b.right / d, b.bottom / d)
                }
                .then(
                    // Parted from the paint the land's ink cannot be kept from the foot: real paper lies there then.
                    if (host.apart)
                        Modifier.background(Brush.verticalGradient(0f to Color.Transparent, .16f to Survey.paper))
                    else Modifier
                )
                .padding(bottom = footInset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (host.away || host.said != null)
                MapWord(
                    radarRecenterLabel(place),
                    radarRecenterLabel(place),
                    Modifier.testTag("map_home").align(Alignment.Start).padding(start = 18.dp),
                    size = 17f,
                    italic = true,
                    onClick = host::home,
                )
            TimeScale(
                clock,
                host.span,
                zone,
                onPlay = host::play,
                onSeek = host::seek,
                Modifier.widthIn(max = 640.dp).padding(horizontal = 6.dp),
            ) {
                MapWord(
                    "Places\n\u00a9",
                    "Places, other maps and sources",
                    Modifier.testTag("map_mark"),
                    size = 16f,
                    onClick = { open = true },
                )
            }
        }
    }
    if (open)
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

/** What keeps the map from being whole, in one line; null when nothing does. The age of the radar is in the headline. */
private fun notice(host: PaintedMapHost, offline: Boolean, zone: PlaceClock, units: DisplayUnits): String? {
    val saved = host.savedAt
    return when {
        offline && saved != null ->
            "Offline. Saved ${radarClock(saved / 1000, zone.zone.id, units, weekday = true)}, only where the map was seen"
        offline -> "Offline. No radar has been saved here"
        host.trouble == MapRain.Trouble.OUT_OF_REACH -> "The radar cannot be reached"
        host.trouble == MapRain.Trouble.OTHER_SOURCE -> "Only the plain radar can be had now. It is behind Places"
        host.bare -> "The land could not be loaded"
        host.span.fresh && !host.span.moves -> "The movement of the rain is not known yet, so there is no forecast"
        host.warningsOld(System.currentTimeMillis()) ->
            host.warnedAt?.let { "Warnings as of ${radarClock(it / 1000, zone.zone.id, units)}" } ?: "Warnings cannot be had now"
        host.frost -> "Some of this may be sleet or freezing rain. The radar cannot tell them apart"
        else -> null
    }
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val size = with(density) { (15.5f * minOf(fontScale, 1.75f)).dp.toSp() }
    Text(
        text,
        modifier.padding(top = 3.dp),
        style = TextStyle(
            color = Survey.soft, fontFamily = Survey.roman, fontStyle = FontStyle.Normal, fontSize = size, lineHeight = size * 1.25f,
        ),
    )
}

private fun Modifier.paperWhen(apart: Boolean): Modifier =
    if (!apart) this
    else background(Brush.radialGradient(0f to Survey.paper, .8f to Survey.paper, 1f to Color.Transparent, center = Offset.Unspecified))

private val ClockSaver =
    listSaver<MapClock, Any>(save = { it.saved() }, restore = { MapClock.restored(it) })
