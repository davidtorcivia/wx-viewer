package zone.disinfo.wx.map.screen

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import java.util.Locale
import kotlin.math.abs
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
import org.maplibre.android.style.sources.GeoJsonSource
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.location.isSamePlace
import zone.disinfo.wx.map.land.LandStyle
import zone.disinfo.wx.map.paint.PaintGap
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
import zone.disinfo.wx.map.words.Surroundings
import zone.disinfo.wx.map.words.SurveyType
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.map.words.gaps
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarMapCache
import zone.disinfo.wx.ui.loadRadarFrames
import zone.disinfo.wx.ui.loadRadarGrid
import zone.disinfo.wx.ui.loadRadarPixels
import zone.disinfo.wx.ui.nativeWeatherJson
import zone.disinfo.wx.ui.radarAwayFrom
import zone.disinfo.wx.ui.radarClock
import zone.disinfo.wx.ui.radarPointLines

/** What a finger asked of the map: a warning's words, or the weather at a spot. */
internal data class MapSaid(val lines: List<String>, val spot: Pair<Double, Double>?)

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

    var said by mutableStateOf<MapSaid?>(null)
        private set

    var away by mutableStateOf(false)
        private set

    var trouble by mutableStateOf(MapRain.Trouble.NONE)
        private set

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

    /** The map stands above the paint, so paper must be laid under the words by the screen itself. */
    var apart by mutableStateOf(false)
        private set

    // Set by the screen.
    var zone: PlaceClock = PlaceClock(java.time.ZoneId.systemDefault())
    lateinit var units: DisplayUnits
    var nowcast: RainNowcast? = null
    var still = false
    var largeType = 1f
    /** Boxes of the foot on the glass, dp. */
    var foot: Box? = null
        set(value) {
            if (field == value) return
            field = value
            ask()
            rooms(true)
        }

    val map: MapView
    private val stage: PaintStage
    val view: FrameLayout

    private var libre: MapLibreMap? = null
    private var style: Style? = null
    private val sheet = LandStyle.read(context)
    private val layers = LandStyle.names(sheet)
    private var names = emptyList<LandBox>()
    private var settled = false
    private var middle: Pair<Double, Double>? = null
    private var warnings = MapWarnings.NONE
    private var warningsAt: LatLng? = null
    private var warningsJob: Job? = null
    private var warningsAsked = false
    private val haste = Haste()
    private var known: RainNowcast? = null
    private var frostJob: Job? = null
    private var frostFor: Any? = null
    private var reading: Job? = null
    private var closed = false
    private var started = false
    private var resumed = false
    private var lastRooms = 0L
    private var sight: RadarBounds? = null
    private var roomsFor: List<Any?>? = null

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
        map.addOnCameraIsChangingListener {
            ask()
            rooms(false)
        }
        map.addOnDidFailLoadingMapListener { if (style == null) bare = true }
        map.addOnDidBecomeIdleListener { idle() }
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
            // The credits are behind the map's own mark.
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
        ready.setStyle(Style.Builder().fromJson(if (apart) LandStyle.onPaper(sheet) else sheet)) {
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

    private fun spots() =
        put(LandStyle.SPOTS, LandStyle.spots(marks()))

    /** What the map marks: the person's place, the spot a finger chose, and the middle where the headline speaks for that. */
    private fun marks() = listOfNotNull(place.lon to place.lat, said?.spot, middle)

    private fun wall() = System.currentTimeMillis() / 1000.0

    private fun ask() {
        beat.trySend(Unit)
    }

    private fun taken() {
        trouble = rain.trouble
        savedAt = rain.savedAt
        chill()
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
                val c = libre?.cameraPosition
                if (!clock.live || rain.rain == null || !span.fresh || still) {
                    // Nothing creeps; only the words and the scale follow the minute.
                    delay(2_000)
                    if (++quiet < 8) continue
                } else delay(MapClock.creep(c?.zoom ?: 9.0, c?.target?.latitude ?: 40.0))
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
        val c = stage.camera() ?: return false
        val camera = Camera(c.x, c.y, c.zoom, c.width, c.height, c.bearing)
        val passed = if (before == 0L) 0.0 else (nanos - before) / 1e9
        before = nanos
        val line = rain.timeline
        val now = MapSpan(wall(), line.last?.toDouble(), line.first?.toDouble(), rain.whole, rain.moves)
        clock.tick(passed, now, still, c.zoom)
        rain.shown = clock.shown
        // The scale is drawn anew only when it differs to the eye.
        if (abs(now.now - span.now) > 10 || now.scan != span.scan || now.loaded != span.loaded || now.whole != span.whole || now.moves != span.moves) span = now
        if (nowcast !== known) {
            known = nowcast
            rain.know(MapFrost.known(nowcast, place.lon, place.lat), nowcast?.timeMillis ?: 0)
        }
        val calm = haste.of(camera, passed)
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
        val moment =
            rain.rain?.let {
                RainMoment(
                    it, camera, occasion,
                    World.x(spot.lon), World.y(spot.lat),
                    Surroundings(listOfNotNull(foot), names + marks().map { (lon, lat) -> LandBox(World.x(lon), World.y(lat), -MARK, -MARK, MARK, MARK) }),
                    largeType = largeType, settled = settled, still = still,
                )
            }
        val f = words.draw(moment, occasion, SystemClock.uptimeMillis(), waiting, calm)
        val gaps = ArrayList<PaintGap>(12)
        foot?.let { gaps += beneath(it, camera) }
        // The ring of the place stands on paper; the land's own ink, the ring, stays.
        for ((lon, lat) in marks()) {
            val x = camera.screenX(World.x(lon), World.y(lat)) - c.width / 2
            val y = camera.screenY(World.x(lon), World.y(lat)) - c.height / 2
            if (abs(x) < c.width / 2 + 20 && abs(y) < c.height / 2 + 20) gaps += PaintGap(x, y, RING, RING, hush = 0f, soft = 4f)
        }
        gaps += f.paper.gaps(camera)
        if (moment == null) words.headlineBox?.let { gaps += under(it, camera) }
        val old = stage.scene
        val runs = clock.playing || clock.leading
        if (old.timeline !== line || old.time != clock.shown || old.gaps != gaps || old.running != runs || old.still != still)
            stage.scene = PaintScene(line, clock.shown, gaps, running = runs, still = still)
        return clock.playing || clock.leading || f.moving || calm < 1f
    }

    private class Spot(val name: String, val lon: Double, val lat: Double, val own: Boolean)

    /**
     * Where the headline speaks for: the spot a finger chose, the person's place, or the middle of
     * the map when neither lies on the ground that was fetched. Of ground nobody looked at it must
     * not say that no radar sees it.
     */
    private fun spot(): Spot {
        val seen = rain.timeline.scans.lastOrNull()?.wide?.bounds
        fun known(lon: Double, lat: Double) =
            seen == null || lon > seen.west + RIM && lon < seen.east - RIM && lat > seen.south + RIM && lat < seen.north - RIM
        val chosen = said?.spot
        val s = when {
            chosen != null && known(chosen.first, chosen.second) -> Spot("At the mark", chosen.first, chosen.second, false)
            known(place.lon, place.lat) -> Spot(place.name.substringBefore(','), place.lon, place.lat, true)
            else -> Spot("Middle of the map", seat.lon, seat.lat, false)
        }
        val now = if (s.name == "Middle of the map") s.lon to s.lat else null
        if (now != middle) {
            middle = now
            spots()
        }
        return s
    }

    /** Bare paper under the headline while no rain is there to be kept from it. */
    private fun under(b: Box, c: Camera) =
        PaintGap(
            (b.left + b.right) / 2 - c.width / 2,
            (b.top + b.bottom) / 2 - c.height / 2 + 3,
            (b.right - b.left) / 2 + 9,
            (b.bottom - b.top) / 2 + 9,
        )

    /** Towards the foot the paint runs out softly, and is all gone where the words of the scale begin. The gap reaches far beyond the glass, so that only its upper rim is seen. */
    private fun beneath(b: Box, c: Camera): PaintGap {
        val h = b.bottom - b.top
        return PaintGap((b.left + b.right - c.width) / 2, b.top + FOOT + h * 2 - c.height / 2, (b.right - b.left) * 2, h * 2, soft = FADE)
    }

    private fun camera(): Camera? = stage.camera()?.let { Camera(it.x, it.y, it.zoom, it.width, it.height, it.bearing) }

    /** Names make room for the words. While a finger moves the map a few times a second are enough: the land's ink is hushed there anyway. */
    private fun rooms(at: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (style == null || !at && now - lastRooms < 160) return
        val c = camera() ?: return
        val boxes = listOfNotNull(words.headlineBox?.let { it.copy(it.left - 8, it.top - 6, it.right + 8, it.bottom + 8) }, foot)
        val key = listOf(c, boxes)
        if (key == roomsFor) return
        roomsFor = key
        lastRooms = now
        put(LandStyle.ROOMS, LandStyle.rooms(boxes, c))
    }

    /** The camera stands still. */
    private fun rested() {
        val ready = libre ?: return
        val c = ready.cameraPosition
        val at = c.target ?: return
        seat.lat = at.latitude
        seat.lon = at.longitude
        seat.zoom = c.zoom
        seat.save(place)
        away = radarAwayFrom(place, seat.lat, seat.lon, seat.zoom)
        rooms(true)
        val b = ready.projection.visibleRegion.latLngBounds
        runCatching { RadarBounds(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth) }
            .getOrNull()
            ?.let {
                sight = it
                rain.look(it, c.zoom)
                chill()
            }
        val last = warningsAt
        if (last == null || abs(last.latitude - seat.lat) > 3 || abs(last.longitude - seat.lon) > 3) warn()
        // The names come with the map's idle state; without its tiles that may never be.
        scope.launch {
            delay(900)
            if (!closed && libre?.cameraPosition == c && !settled) {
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
        val found = runCatching { MapNames.read(ready, layers, map.width, map.height, type) }.getOrDefault(names)
        if (found == names && settled) return
        names = found
        settled = true
        ask()
    }

    /** The headline has another size. */
    fun laid() {
        rooms(true)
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
    }

    /** Asks how cold the air is, but only where snow is about, and once for a scan and a sight. */
    private fun chill() {
        val line = rain.timeline
        val view = sight ?: return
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
        if (!isSamePlace(old, to) && followed) libre?.moveCamera(CameraUpdateFactory.newLatLng(LatLng(to.lat, to.lon)))
        ask()
    }

    /** A finger is on the map or it still glides. */
    private fun clockwork() = libre != null && !settled

    /** The spot chosen before the screen was made anew. */
    fun choose(lat: Double, lon: Double) = touch(LatLng(lat, lon))

    private fun touch(at: LatLng) {
        reading?.cancel()
        val warning = warnings.at(at.longitude, at.latitude, System.currentTimeMillis() / 1000)
        val spot = at.longitude to at.latitude
        val first =
            listOfNotNull(
                warning?.let {
                    if (it.expires > 0) "${it.title}, until ${radarClock(it.expires, zone.zone.id, units, weekday = true)}"
                    else it.title
                }
            )
        said = MapSaid(first, spot)
        spots()
        ask()
        reading = scope.launch {
            try {
                val now = clock.shown.toLong()
                val field = loadRadarFrames(server, "temp", "now").frames.minByOrNull { abs(it.time - now) } ?: return@launch
                val json =
                    nativeWeatherJson(
                        "$server/api/radar/field/${field.field}/point?lat=${"%.4f".format(Locale.US, at.latitude)}&lon=${"%.4f".format(Locale.US, at.longitude)}"
                    )
                val lines = radarPointLines(json, field, zone.zone.id, units)
                if (said?.spot == spot) said = MapSaid(first + lines, spot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The sentence above already speaks for the spot; there is only nothing more to say.
            }
        }
    }

    /** The headline speaks for the place again. */
    fun forget() {
        reading?.cancel()
        said = null
        spots()
        ask()
    }

    fun home() {
        forget()
        val to = CameraUpdateFactory.newLatLng(LatLng(place.lat, place.lon))
        if (still) libre?.moveCamera(to) else libre?.animateCamera(to, 600)
    }

    fun play() {
        if (clock.playing) clock.pause() else if (span.scan != null) clock.play(span, libre?.cameraPosition?.zoom ?: MapClock.FAR)
        before = 0
        ask()
    }

    fun seek(time: Double) {
        // Three dp of the scale: close enough to mean now.
        clock.seek(time, span, 150.0)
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
        /** Degrees within the rim of the fetched ground: beyond, the rain has nowhere to come from. */
        const val RIM = .15
        /** dp on each side of a mark of the map that belong to it. */
        const val MARK = 14f
        const val RING = 6f
        /** dp over which the paint runs out above the foot, and where within it the last of it is gone. */
        const val FADE = 72f
        const val FOOT = 6f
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
        frostJob?.cancel()
        reading?.cancel()
        // The paint lets go of the map's glass first, or the map's thread would wait for nobody.
        stage.close()
        map.onDestroy()
    }
}
