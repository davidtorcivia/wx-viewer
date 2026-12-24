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
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import zone.disinfo.wx.map.land.LandStyle
import zone.disinfo.wx.map.paint.PaintGap
import zone.disinfo.wx.map.paint.PaintLoop
import zone.disinfo.wx.map.paint.PaintScene
import zone.disinfo.wx.map.paint.PaintStage
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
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
import zone.disinfo.wx.ui.loadRadarPixels
import zone.disinfo.wx.ui.nativeWeatherJson
import zone.disinfo.wx.ui.radarAwayFrom
import zone.disinfo.wx.ui.radarClock
import zone.disinfo.wx.ui.radarPointLines

/** Where the map of a place was left; it belongs to the place as the old radar's does. */
internal class MapSeat(context: Context, key: String, private val place: Place) {
    private val prefs = context.getSharedPreferences("painted_map", Context.MODE_PRIVATE)
    private val prefix = key.hashCode().toString()
    var lat = read("lat", place.lat)
    var lon = read("lon", place.lon)
    var zoom = read("zoom", HOME)
    var speed: Int
        get() = prefs.getInt("speed", 0)
        set(value) = prefs.edit().putInt("speed", value).apply()

    private fun read(name: String, instead: Double) =
        java.lang.Double.longBitsToDouble(prefs.getLong("$prefix-$name", java.lang.Double.doubleToLongBits(instead)))

    fun save() =
        prefs.edit()
            .putLong("$prefix-lat", java.lang.Double.doubleToLongBits(lat))
            .putLong("$prefix-lon", java.lang.Double.doubleToLongBits(lon))
            .putLong("$prefix-zoom", java.lang.Double.doubleToLongBits(zoom))
            .apply()

    companion object {
        /** A city and its suburbs. */
        const val HOME = 9.4
    }
}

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
    val place: Place,
    val seat: MapSeat,
) {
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
    private var reading: Job? = null
    private var closed = false
    private var started = false
    private var resumed = false
    private var lastRooms = 0L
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
        put(LandStyle.SPOTS, LandStyle.spots(listOfNotNull(place.lon to place.lat, said?.spot, middle)))

    private fun wall() = System.currentTimeMillis() / 1000.0

    private fun ask() {
        beat.trySend(Unit)
    }

    private fun taken() {
        trouble = rain.trouble
        savedAt = rain.savedAt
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
        val now = MapSpan(wall(), line.last?.toDouble(), line.first?.toDouble(), rain.whole)
        clock.tick(passed, now, still)
        rain.shown = clock.shown
        // The scale is drawn anew only when it differs to the eye.
        if (abs(now.now - span.now) > 10 || now.scan != span.scan || now.loaded != span.loaded || now.whole != span.whole) span = now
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
                    Surroundings(listOfNotNull(foot), names),
                    largeType = largeType, settled = settled, still = still,
                )
            }
        val f = words.draw(moment, occasion, SystemClock.uptimeMillis(), waiting)
        val gaps = ArrayList<PaintGap>(8)
        gaps += f.paper.gaps(camera)
        if (moment == null) words.headlineBox?.let { gaps += under(it, camera) }
        foot?.let { gaps += beneath(it, camera) }
        val old = stage.scene
        if (old.timeline !== line || old.time != clock.shown || old.gaps != gaps)
            stage.scene = PaintScene(line, clock.shown, gaps)
        return clock.playing || f.moving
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

    /** The brush stops above the foot. The gap reaches far beyond the glass, so that only its upper rim is seen. */
    private fun beneath(b: Box, c: Camera): PaintGap {
        val h = b.bottom - b.top
        return PaintGap((b.left + b.right - c.width) / 2, b.top + h - c.height / 2, b.right - b.left, h)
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
        seat.save()
        away = radarAwayFrom(place, seat.lat, seat.lon, seat.zoom)
        rooms(true)
        val b = ready.projection.visibleRegion.latLngBounds
        runCatching { RadarBounds(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth) }
            .getOrNull()
            ?.let { rain.look(it, c.zoom) }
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
                put(LandStyle.WARNINGS, warnings.geoJson)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                warningsAt = null
            }
        }
    }

    private fun touch(at: LatLng) {
        reading?.cancel()
        val warning = warnings.at(at.longitude, at.latitude)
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
        if (clock.playing) clock.pause() else if (span.scan != null) clock.play(span)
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
    }

    fun close() {
        if (closed) return
        pause()
        stop()
        closed = true
        rain.close()
        warningsJob?.cancel()
        reading?.cancel()
        // The paint lets go of the map's glass first, or the map's thread would wait for nobody.
        stage.close()
        map.onDestroy()
    }
}
