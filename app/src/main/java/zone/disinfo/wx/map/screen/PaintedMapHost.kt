package zone.disinfo.wx.map.screen

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.location.isSamePlace
import zone.disinfo.wx.map.land.LandStyle
import zone.disinfo.wx.map.paint.PaintArea
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintGap
import zone.disinfo.wx.map.paint.PaintHatch
import zone.disinfo.wx.map.paint.PaintLoop
import zone.disinfo.wx.map.paint.PaintScene
import zone.disinfo.wx.map.paint.PaintStage
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Haste
import zone.disinfo.wx.map.words.LandBox
import zone.disinfo.wx.map.words.MapNames
import zone.disinfo.wx.map.words.Occasion
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainMoment
import zone.disinfo.wx.map.words.RainWordsState
import zone.disinfo.wx.map.words.SpotWords
import zone.disinfo.wx.map.words.Surroundings
import zone.disinfo.wx.map.words.SurveyType
import zone.disinfo.wx.map.words.Touched
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarMapCache
import zone.disinfo.wx.ui.loadRadarFrames
import zone.disinfo.wx.ui.loadRadarGrid
import zone.disinfo.wx.ui.loadRadarPixels
import zone.disinfo.wx.ui.nativeWeatherJson
import zone.disinfo.wx.ui.radarAwayFrom

/** The spot a finger asked about. [heard]: what TalkBack says of it, once. */
internal data class MapTouch(val words: Touched, val heard: String)

/**
 * Joins the map, the paint and the words of one place. All on the main thread. One picture is made
 * by [draw], and only when something asked for it; at rest nothing runs.
 */
@Stable
internal class PaintedMapHost(
    context: Context,
    private val scope: CoroutineScope,
    val clock: MapClock,
    private val server: String,
    place: Place,
    val seat: MapSeat,
) {
    /** For the person's own position it changes while the map lives, see [moved]. */
    var place by mutableStateOf(place)
        private set

    private val app = context.applicationContext
    val type = SurveyType(context)
    val words = RainWordsState(scope, type)

    var paint by mutableStateOf<PaintLoop.State>(PaintLoop.State.Blank)
        private set

    /** For the time scale; follows the minute, not the picture. */
    var span by mutableStateOf(MapSpan(wall(), null, whole = false))
        private set

    var touched by mutableStateOf<MapTouch?>(null)
        private set

    /** The map does not stand at the person's place. */
    private var away = false

    /** The place is no longer seen at all: only then is there a sign that leads back. */
    var strayed by mutableStateOf(false)
        private set

    private var sight by mutableStateOf(MapSayings.Sight.WHOLE)

    var trouble by mutableStateOf(MapRain.Trouble.NONE)
        private set

    private var missed by mutableStateOf(0)

    /** Saved pictures are shown: when they were saved. */
    var savedAt by mutableStateOf<Long?>(null)
        private set

    /** Nothing has come from the server yet. */
    var waiting by mutableStateOf(true)
        private set

    /** When the warnings on the map were had; null when they could not be. */
    var warnedAt by mutableStateOf<Long?>(null)
        private set

    /** Something falls in sight through air near freezing: the radar cannot tell what. */
    var frost by mutableStateOf(false)
        private set

    /** The map's own files could not be had. */
    var bare by mutableStateOf(false)
        private set

    /** The map stands above the paint: they are two pictures and not one. */
    var apart by mutableStateOf(false)
        private set

    // Set by the screen.
    var zone: PlaceClock = PlaceClock(java.time.ZoneId.systemDefault())
    var nowcast: RainNowcast? = null
    var still = false
    /** Where the words and signs of the page lie. */
    var frame = MapFrame(0f, 0f)
        set(value) {
            if (field == value) return
            field = value
            stray()
            furnish()
        }
    /** A line stands above the scale. */
    var noticed = false
        set(value) {
            if (field == value) return
            field = value
            furnish()
        }
    /** The land's makers are named in full. */
    var naming = false
        set(value) {
            if (field == value) return
            field = value
            furnish()
        }
    /** The words and signs of the page on the glass, dp. */
    private var furniture = emptyList<Box>()

    val map: MapView
    private val stage: PaintStage
    val view: FrameLayout

    private var libre: MapLibreMap? = null
    private var style: Style? = null
    private val sheet = LandStyle.read(context)
    private val layers = LandStyle.names(sheet)
    private var names = emptyList<LandBox>()
    private var settled = false
    private var warnings = MapWarnings.NONE
    private var warningsAt: LatLng? = null
    private var warningsJob: Job? = null
    private var warningsAsked = false
    /** The hatched ground, for which piece of the world and which warnings it was made, and the work on the next one. */
    private var hatch: PaintHatch? = null
    private var hatchFor: Pair<PaintHatch.Ground, List<PaintArea>>? = null
    private var hatchJob: Job? = null
    private val haste = Haste()
    private var known: RainNowcast? = null
    private var frostJob: Job? = null
    private var frostFor: Any? = null
    private var reading: Job? = null
    private var closed = false
    private var started = false
    private var resumed = false
    private var lastRooms = 0L
    private var ground: RadarBounds? = null
    private var sightJob: Job? = null
    private var roomsFor: List<Any?>? = null

    private val main = Handler(context.mainLooper)
    private val idling = Runnable { idle() }
    private val beat = Channel<Unit>(Channel.CONFLATED)
    private var before = 0L

    private val rain =
        MapRain(
            scope,
            { savedOnly -> loadRadarFrames(server, "radar", "now", savedOnly) },
            { url -> loadRadarPixels(url) },
            server,
            { System.currentTimeMillis() / 1000 },
        ) { taken() }

    init {
        MapLibre.getInstance(context)
        RadarMapCache.initialize(context)
        map = MapView(context, PaintStage.options(context)).apply { onCreate(Bundle()) }
        stage = PaintStage(context, map, { apart = true; dress() }) { paint = it }
        view =
            FrameLayout(context).apply {
                addView(stage.view, FrameLayout.LayoutParams(-1, -1))
                addView(map, FrameLayout.LayoutParams(-1, -1))
            }
        words.onChanged = ::ask
        rain.thin = sparing()
        // The first is told while the map glides by itself, only the second while a finger drags it.
        map.addOnCameraIsChangingListener(::moves)
        map.addOnCameraDidChangeListener { moves() }
        map.addOnDidFailLoadingMapListener { if (style == null) bare = true }
        // In a message of its own: MapLibre tells it before the camera of a finger's step is handed over, and until then its thread, which has to
        // answer for the names, stands at the note of that camera ([PaintNotes]).
        map.addOnDidBecomeIdleListener {
            main.removeCallbacks(idling)
            main.post(idling)
        }
        map.setOnTouchListener { _, _ ->
            map.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        map.getMapAsync { ready -> if (!closed) open(ready) }
    }

    /** Data Saver, or a phone with little memory: half as many scans, without the near radars' finer picture. */
    private fun sparing(): Boolean {
        val net = app.getSystemService(ConnectivityManager::class.java)
        val saver =
            runCatching {
                net.isActiveNetworkMetered &&
                    net.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            }.getOrDefault(false)
        return saver || app.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    }

    private fun open(ready: MapLibreMap) {
        libre = ready
        with(ready.uiSettings) {
            isCompassEnabled = false
            // The page has its own credits, and a sign that leads to all of them.
            isAttributionEnabled = false
            isLogoEnabled = false
            isTiltGesturesEnabled = false
        }
        ready.setMinZoomPreference(3.0)
        ready.setMaxZoomPreference(17.5)
        ready.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(seat.lat, seat.lon), seat.zoom))
        ready.addOnCameraMoveStartedListener { settled = false }
        ready.addOnCameraIdleListener { rested() }
        ready.addOnMapClickListener { at ->
            touch(at)
            true
        }
        stage.ready(ready)
        dress()
        rested()
    }

    /** Puts the land's style on, and again when the map had to be parted from the paint or could not be read. */
    fun dress() {
        val ready = libre ?: return
        if (closed) return
        style = null
        bare = false
        // The new land knows nothing yet of the rooms that were kept free on the old one.
        roomsFor = null
        ringed = place
        val land = LandStyle.round(sheet, place.lon, place.lat)
        ready.setStyle(Style.Builder().fromJson(if (apart) LandStyle.onPaper(land) else land)) {
            if (closed) return@setStyle
            style = it
            put(LandStyle.WARNINGS, warnings.geoJson)
            spots()
            rooms(true)
            ask()
        }
    }

    private fun put(source: String, json: String) {
        style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(json)
    }

    /** The ring of the place, and which names may step aside for it. */
    private fun spots() {
        put(LandStyle.SPOTS, LandStyle.spots(listOf(place.lon to place.lat)))
        val now = style ?: return
        val old = ringed
        if (old != null && hypot(place.lat - old.lat, (place.lon - old.lon) * cos(Math.toRadians(place.lat))) * 111_200 < STEP) return
        ringed = place
        for ((layer, filter) in LandStyle.filters(LandStyle.round(sheet, place.lon, place.lat)))
            now.getLayerAs<SymbolLayer>(layer)?.setFilter(Expression.raw(filter))
    }

    /** The place for which the names of the land were last sorted. */
    private var ringed: Place? = null

    private fun wall() = System.currentTimeMillis() / 1000.0

    private fun moves() {
        ask()
        rooms(false)
    }

    private fun ask() {
        beat.trySend(Unit)
    }

    private fun taken() {
        trouble = rain.trouble
        savedAt = rain.savedAt
        missed = rain.missed
        chill()
        look()
        if (rain.timeline.scans.isNotEmpty() || rain.whole) waiting = false
        ask()
    }

    /** Runs while the screen is in front: draws when asked, creeps on with the clock, asks the server once a minute. */
    suspend fun run() = coroutineScope {
        launch {
            while (true) {
                rain.thin = sparing()
                rain.refresh()
                if (warningsAt == null) warn()
                fade()
                delay(60_000)
            }
        }
        launch {
            while (true) {
                delay(120_000)
                warn()
            }
        }
        launch {
            var quiet = 0
            while (true) {
                val c = stage.camera()
                if (!clock.live || rain.rain == null || !span.fresh || still) {
                    // Nothing creeps; only the words and the scale follow the minute.
                    delay(2_000)
                    if (++quiet < 8) continue
                } else delay(MapClock.creep(c?.zoom ?: 9.0, c?.let { PaintCamera.lat(it.y) } ?: 40.0))
                quiet = 0
                ask()
            }
        }
        before = 0
        ask()
        while (true) {
            beat.receive()
            withFrameNanos { if (draw(it)) ask() else before = 0 }
        }
    }

    /** One picture. True while something still moves by itself. */
    private fun draw(nanos: Long): Boolean {
        val live = stage.camera() ?: return false
        // Words and lines lie on the ground that will be on the glass when they are.
        val c = stage.glass(nanos) ?: live
        val camera = seen(c)
        val passed = if (before == 0L) 0.0 else (nanos - before) / 1e9
        before = nanos
        val line = rain.timeline
        val now = MapSpan(wall(), line.last?.toDouble(), line.first?.toDouble(), rain.whole, rain.moves)
        clock.tick(passed, now, still, c.zoom, if (clock.playing) drift(c, now) else 0.0)
        rain.shown = clock.shown
        // The scale is drawn anew only when it differs to the eye.
        if (abs(now.now - span.now) > 10 || now.scan != span.scan || now.loaded != span.loaded || now.whole != span.whole || now.moves != span.moves) span = now
        if (nowcast !== known) {
            known = nowcast
            rain.know(MapFrost.known(nowcast, place.lon, place.lat), nowcast?.timeMillis ?: 0)
        }
        val calm = haste.of(seen(live), passed)
        val spot = spot()
        val occasion =
            Occasion(
                spot.name,
                zone,
                (now.now * 1000).toLong(),
                (clock.shown * 1000).toLong(),
                clock.live,
                nowcast.takeIf { spot.own },
            )
        val homeX = World.x(place.lon)
        val homeY = World.y(place.lat)
        val moment =
            RainMoment(
                rain.rain, camera, occasion,
                World.x(spot.lon), World.y(spot.lat),
                Surroundings(furniture, names + LandBox(homeX, homeY, -MARK, -MARK, MARK, MARK)),
                largeType = frame.type, settled = settled, still = still, touched = touched?.words,
                until = (now.until * 1000).toLong(), room = frame.left(noticed),
            )
        val reads = words.frame.reading != null
        val f = words.draw(moment, SystemClock.uptimeMillis(), waiting, calm)
        if (reads != (f.reading != null)) rooms(true)
        // The paint leaves the ring of the place its paper, and nothing else: it runs on under every word.
        // It is a spot of the ground: where that lies on the glass is for each picture of the land to say.
        val gaps = listOf(PaintGap(homeX, homeY, RING, RING))
        hatch(live)
        val old = stage.scene
        val runs = clock.playing || clock.leading
        if (old.timeline !== line || old.time != clock.shown || old.gaps != gaps || old.running != runs || old.still != still || old.bar != frame.top || old.hatch !== hatch)
            stage.scene = PaintScene(line, clock.shown, gaps, running = runs, still = still, bar = frame.top, hatch = hatch)
        return clock.playing || clock.leading || f.moving || calm < 1f || stage.behind
    }

    /**
     * Sees to it that the hatched ground reaches beyond the glass on all sides. It is worked out beside the main thread, one piece after the
     * other, and until the new one is there the old one stands.
     */
    private fun hatch(c: PaintCamera) {
        val areas = warnings.areas
        if (areas.isEmpty()) {
            hatchJob?.cancel()
            hatchJob = null
            hatchFor = null
            hatch = null
            return
        }
        // The server's next answer mostly says the same again: compared once, and not with every picture.
        hatchFor?.let { (ground, of) -> if (of !== areas && of == areas) hatchFor = ground to areas }
        if (hatchJob?.isActive == true || hatchFor?.let { (ground, of) -> of === areas && ground.serves(c) } == true) return
        val ground = PaintHatch.around(c)
        hatchJob = scope.launch {
            val made = withContext(Dispatchers.Default) { PaintHatch.of(ground, areas) }
            hatch = made
            hatchFor = ground to areas
            hatchJob = null
            ask()
        }
    }

    private class Spot(val name: String, val lon: Double, val lat: Double, val own: Boolean)

    /**
     * What the spoken sentence is about: the person's place, or the middle of the map when the place does not lie on the
     * ground that was fetched. Of ground nobody looked at it must not say that no radar sees it.
     */
    private fun spot(): Spot {
        val seen = rain.timeline.scans.lastOrNull()?.wide?.bounds
        val known = seen == null || place.lon > seen.west + RIM && place.lon < seen.east - RIM && place.lat > seen.south + RIM && place.lat < seen.north - RIM
        return if (known) Spot(place.name.substringBefore(','), place.lon, place.lat, true)
        else Spot("Middle of the map", seat.lon, seat.lat, false)
    }

    /** What the rain does, for those who cannot see it: another text only when the weather is another. */
    fun spoken(): String = words.told?.let { "${it.place}. ${it.spoken}" } ?: "The radar is on its way."

    /** All that may be wrong with the map; [MapSayings.notice] makes a line of it. */
    fun troubles(offline: Boolean, zone: PlaceClock): MapSayings.Trouble {
        val now = System.currentTimeMillis()
        fun clock(ms: Long) = MapSayings.clock(ms, now, zone)
        val scan = span.scan
        val empty = scan == null
        return MapSayings.Trouble(
            offline, savedAt?.let(::clock), trouble,
            // One answer that is missing while the radar is fresh is nothing to speak of.
            missed = missed > if (span.fresh && savedAt == null) 1 else 0,
            newest = scan?.let { clock(it.toLong() * 1000) }.orEmpty(), aside = aside,
            bare = bare, empty = empty, waiting = waiting, sight = if (empty) MapSayings.Sight.WHOLE else sight, span = span,
            warnings = if (warningsOld(now)) warnedAt?.let(::clock).orEmpty() else null, frost = frost,
        )
    }

    /** The knob stands at another minute than that of the newest scan. */
    private val aside by derivedStateOf { !clock.live && span.scan.let { it != null && abs(clock.shown - it) >= 60 } }

    private fun furnish() {
        furniture = frame.taken(noticed, strayed, naming)
        ask()
        rooms(true)
    }

    private fun stray() {
        val c = camera() ?: return
        val now = frame.lost(c, World.x(place.lon), World.y(place.lat))
        if (now == strayed) return
        strayed = now
        furnish()
    }

    private fun camera(): Camera? = stage.camera()?.let(::seen)

    /** For words and lines: they are set in the true dp of the glass. */
    private fun seen(c: PaintCamera): Camera {
        val density = app.resources.displayMetrics.density
        return Camera(c.x, c.y, c.zoom, map.width / density, map.height / density, c.bearing)
    }

    /** No name of the land stands under a word of the page or of a reading. While a finger moves the map a few times a second are enough. */
    private fun rooms(at: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (style == null || !at && now - lastRooms < 160) return
        val c = camera() ?: return
        val boxes = furniture + listOfNotNull(words.frame.reading)
        val key = listOf(c, boxes)
        if (key == roomsFor) return
        roomsFor = key
        lastRooms = now
        put(LandStyle.ROOMS, LandStyle.rooms(boxes, c))
    }

    /** The camera stands still. */
    private fun rested() {
        val ready = libre ?: return
        // Before it has a size the map only knows where it was sent.
        val c = stage.camera()
        val at = if (c != null) LatLng(PaintCamera.lat(c.y), c.x * 360 - 180) else ready.cameraPosition.target ?: return
        seat.lat = at.latitude
        seat.lon = at.longitude
        seat.zoom = ready.zoom
        seat.save(place)
        away = radarAwayFrom(place, seat.lat, seat.lon, seat.zoom)
        stray()
        rooms(true)
        val b = ready.projection.visibleRegion.latLngBounds
        runCatching { RadarBounds(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth) }
            .getOrNull()
            ?.let {
                ground = it
                rain.look(it, seat.zoom)
                chill()
                look()
            }
        val last = warningsAt
        if (last == null || abs(last.latitude - seat.lat) > 3 || abs(last.longitude - seat.lon) > 3) warn()
        // The names come with the map's idle state; without its tiles that may never be.
        scope.launch {
            delay(900)
            if (!closed && (c == null || stage.camera()?.stands(c) == true) && !settled) {
                settled = true
                ask()
            }
        }
        ask()
    }

    /** The map has placed all its names. */
    private fun idle() {
        val ready = libre ?: return
        if (closed || style == null) return
        rooms(true)
        val found = runCatching { MapNames.read(ready, layers, map.width, map.height, app.resources.displayMetrics.density, type) }.getOrDefault(names)
        if (found == names && settled) return
        names = found
        settled = true
        ask()
    }

    private fun warn() {
        if (!DisplayCache.isOnline()) return
        val at = LatLng(seat.lat, seat.lon)
        warningsAt = at
        warningsJob?.cancel()
        warningsJob = scope.launch {
            try {
                val json =
                    nativeWeatherJson(
                        "$server/api/radar/alerts?lat=${"%.2f".format(Locale.US, at.latitude)}&lon=${"%.2f".format(Locale.US, at.longitude)}&radius=700"
                    )
                warnings = MapWarnings.parse(json, System.currentTimeMillis() / 1000)
                warnedAt = System.currentTimeMillis()
                ask()
                put(LandStyle.WARNINGS, warnings.geoJson)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                warningsAt = null
            }
            warningsAsked = true
        }
    }

    /** Whether the lines of the warnings on the map are to be trusted. */
    fun warningsOld(now: Long) = warningsAsked && warnedAt.let { it == null || now - it > OLD }

    /** What has run out leaves the map within the minute, and not with the next answer of the server. */
    private fun fade() {
        val left = warnings.at(System.currentTimeMillis() / 1000)
        if (left === warnings) return
        warnings = left
        put(LandStyle.WARNINGS, left.geoJson)
        ask()
    }

    /** Asks how cold the air is, but only where snow is about, and once for a scan and a sight. */
    private fun chill() {
        val line = rain.timeline
        val view = ground ?: return
        val key = listOf(line.last?.div(600), view)
        if (key == frostFor || line.scans.isEmpty()) return
        frostFor = key
        frostJob?.cancel()
        if (!MapFrost.snow(line)) {
            frost = false
            return
        }
        frostJob = scope.launch {
            try {
                val frame = loadRadarFrames(server, "temp", "now").frames.filter { it.grid != null }.maxByOrNull { it.time } ?: return@launch
                val air = loadRadarGrid(server, frame) ?: return@launch
                frost = withContext(Dispatchers.Default) { MapFrost.doubtful(line, view, line.last!!.toDouble()) { lon, lat -> air.scalar(lon, lat) } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                frost = false
            }
        }
    }

    /** Looks how much of the glass lies beyond every radar, or on ground that is still to come. */
    private fun look() {
        val read = rain.rain ?: return
        val c = camera() ?: return
        sightJob?.cancel()
        sightJob = scope.launch {
            sight = withContext(Dispatchers.Default) { MapSayings.sight(read, c, read.lastScan) }
        }
    }

    /**
     * The phone has found its position anew. The map goes along only if it stood at the person's place, and only when that
     * is really another one.
     */
    fun moved(to: Place) {
        val old = place
        if (to == old || closed) return
        place = to
        spots()
        val followed = !away && !clockwork()
        away = radarAwayFrom(to, seat.lat, seat.lon, seat.zoom)
        stray()
        if (!isSamePlace(old, to) && followed) libre?.moveCamera(CameraUpdateFactory.newLatLng(LatLng(to.lat, to.lon)))
        ask()
    }

    /** A finger is on the map or it still glides. */
    private fun clockwork() = libre != null && !settled

    /** A finger touched the map: what lies there is told at that very spot, until the next touch or for some seconds. */
    private fun touch(at: LatLng) {
        reading?.cancel()
        val c = camera() ?: return
        val old = touched
        val again = old != null &&
            hypot(
                c.screenX(old.words.x, old.words.y) - c.screenX(World.x(at.longitude), World.y(at.latitude)),
                c.screenY(old.words.x, old.words.y) - c.screenY(World.x(at.longitude), World.y(at.latitude)),
            ) < NEAR
        touched = null
        ask()
        // A second touch on the same spot only takes it away.
        if (again) return
        val now = System.currentTimeMillis()
        val warning = warnings.at(at.longitude, at.latitude, now / 1000)
        val spot = Touched(World.x(at.longitude), World.y(at.latitude), warning?.let { MapSayings.warning(it.title, it.expires, now, zone) })
        touched = MapTouch(spot, MapSayings.reading(SpotWords.of(rain.rain, spot, (clock.shown * 1000).toLong())))
        reading = scope.launch {
            delay(patience())
            touched = null
            ask()
        }
    }

    /** How long a reading stands: longer for those who have asked their phone for more time. */
    private fun patience(): Long =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) STANDS
        else
            app.getSystemService(AccessibilityManager::class.java)
                ?.getRecommendedTimeoutMillis(STANDS.toInt(), AccessibilityManager.FLAG_CONTENT_TEXT)?.toLong() ?: STANDS

    fun home() {
        val to = CameraUpdateFactory.newLatLng(LatLng(place.lat, place.lon))
        if (still) libre?.moveCamera(to) else libre?.animateCamera(to, 600)
    }

    fun play() {
        if (clock.playing) clock.pause() else if (span.scan != null) startPlaying()
        before = 0
        ask()
    }

    private fun startPlaying() {
        val c = stage.camera()
        clock.play(span, c?.zoom ?: libre?.zoom ?: MapClock.FAR, c?.let { drift(it, span) } ?: 0.0)
    }

    /** dp that the rain goes over the glass in a second of weather. With little motion pictures only follow each other, and nothing runs. */
    private fun drift(c: PaintCamera, span: MapSpan) =
        if (still) 0.0 else rain.rain?.drift(c, clock.shown.coerceIn(span.first, span.until)) ?: 0.0

    /** [first]: the finger has just come down. Then the mark of now is as wide as a fingertip, afterwards a few dp. */
    fun seek(time: Double, first: Boolean) {
        clock.seek(time, span, if (first) 300.0 else 150.0)
        ask()
    }

    /** Back online, or a tap on Try again. */
    fun again() {
        if (bare || style == null) dress()
        scope.launch { rain.refresh() }
        warn()
    }

    fun start() {
        if (closed || started) return
        started = true
        map.onStart()
    }

    fun resume() {
        if (closed || resumed) return
        resumed = true
        map.onResume()
        stage.resume()
    }

    fun pause() {
        if (closed || !resumed) return
        resumed = false
        stage.pause()
        map.onPause()
    }

    fun stop() {
        if (closed || !started) return
        started = false
        map.onStop()
    }

    fun trim() {
        if (!closed) map.onLowMemory()
    }

    private companion object {
        /** Metres the ring may move before the names round it are sorted anew. */
        const val STEP = 60.0
        /** Degrees within the rim of the fetched ground: beyond, the rain has nowhere to come from. */
        const val RIM = .15
        /** dp on each side of a mark of the map that belong to it. */
        const val MARK = 14f
        const val RING = 6f
        /** dp between two touches that mean the same spot. */
        const val NEAR = 40f
        /** Milliseconds for which a reading stands. */
        const val STANDS = 8_000L
        /** Milliseconds after which warnings are no longer today's news. */
        const val OLD = 10 * 60_000L
    }

    fun close() {
        if (closed) return
        pause()
        stop()
        closed = true
        rain.close()
        warningsJob?.cancel()
        hatchJob?.cancel()
        frostJob?.cancel()
        sightJob?.cancel()
        reading?.cancel()
        main.removeCallbacks(idling)
        // The paint lets go of the map's glass first, or the map's thread would wait for nobody.
        stage.close()
        map.onDestroy()
    }
}
