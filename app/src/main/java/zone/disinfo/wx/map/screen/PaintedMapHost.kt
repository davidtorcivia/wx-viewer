package zone.disinfo.wx.map.screen

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.location.isSamePlace
import zone.disinfo.wx.map.MapLibrary
import zone.disinfo.wx.map.land.LandStyle
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.paint.CloudSheet
import zone.disinfo.wx.map.paint.PaintArea
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintCloud
import zone.disinfo.wx.map.paint.PaintGap
import zone.disinfo.wx.map.paint.PaintHatch
import zone.disinfo.wx.map.paint.PaintLoop
import zone.disinfo.wx.map.paint.PaintPalette
import zone.disinfo.wx.map.paint.PaintScene
import zone.disinfo.wx.map.paint.PaintStage
import zone.disinfo.wx.map.paint.WarmLines
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.Haste
import zone.disinfo.wx.map.words.LandBox
import zone.disinfo.wx.map.words.MapNames
import zone.disinfo.wx.map.words.Occasion
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainInks
import zone.disinfo.wx.map.words.RainMoment
import zone.disinfo.wx.map.words.RainWordsState
import zone.disinfo.wx.map.words.SpotWords
import zone.disinfo.wx.map.words.Surroundings
import zone.disinfo.wx.map.words.SurveyType
import zone.disinfo.wx.map.words.Touched
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarMapCache
import zone.disinfo.wx.ui.askInRounds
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
    seat: MapSeat,
    night: Boolean = false,
) {
    var seat: MapSeat = seat
        private set
    /** The map is printed on the paper of the night. Paint and land change together: when the new land is there. */
    var night = night
        set(value) {
            if (field == value) return
            field = value
            if (libre == null) printed() else dress()
            ask()
        }
    private var palette = PaintPalette.Approved

    /** For the person's own position it changes while the map lives, see [moved]. */
    var place by mutableStateOf(place)
        private set

    private val app = context.applicationContext
    val type = SurveyType(context)
    val words = RainWordsState(scope, type)

    /** What the map shows. */
    var layer by mutableStateOf(seat.layer)
        private set
    /** The colour on which the word of the layer stands: a wash of the temperature, and else paper. */
    var under by mutableStateOf(Halo.PAPER)
        private set
    /** The choice of layers stands open. */
    var choosing by mutableStateOf(false)
        private set
    /** The words of what lies there in place of the rain. */
    val airWords = AirWords(type)
    /** What the layer says of the place, for TalkBack. */
    private var airTold by mutableStateOf<String?>(null)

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

    /** Metres on the ground per dp at the settled camera center, updated on camera rest so zero 60 fps recomposition. */
    var scaleMetersPerDp by mutableDoubleStateOf(0.0)
        private set

    // Set by the screen.
    var zone: PlaceClock = PlaceClock(java.time.ZoneId.systemDefault())
    var units: DisplayUnits = UnitPreferences()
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
    private val sheetByNight by lazy { LandStyle.night(sheet) }
    private val filterTemplates by lazy { LandStyle.filters(sheet) }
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
    private var driftJob: Job? = null
    private var driftKey: Any? = null
    private var driftAtMs = 0L
    private var cachedDrift = 0.0
    private var roomsFor: List<Any?>? = null

    private val main = Handler(context.mainLooper)
    private val idling = Runnable { idle() }
    /** A finger lies on the map: nothing is begun that could hold it up. [owed]: the names are to be read when it has gone. */
    private var held = false
    private var owed = false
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

    private val air =
        MapAir(
            scope,
            { field, part, savedOnly -> loadRadarFrames(server, field, part, savedOnly) },
            { frame -> loadRadarGrid(server, frame) },
            { System.currentTimeMillis() / 1000 },
        ) { aired() }
    private val airSheet = AirSheet(scope, air, ::ask)
    private val bolts = MapStrikes(scope, ::loadStrikes, { System.currentTimeMillis() / 1000 }) { struck() }
    private val offer = MapOffer(scope, ::something, { System.currentTimeMillis() / 1000 }, ::somethingAll) { offers() }
    /** The layers of which there is something to show; one that was shown last time stands there until it is known. */
    var offered by mutableStateOf(offer.offered(layer))
        private set
    /** Nobody has chosen yet: the layer is the one of last time. */
    private var kept = true
    /** Where the numbers of the layer stand, and for what they were set there. */
    private var spots = emptyList<Pair<Double, Double>>()
    private var spotsFor: Any? = null
    private val desk = NumberDesk(scope)
    /** The numbers on the lines of the warmth, and the minute for which they were set there. */
    private var numbers = emptyList<AirMark>()
    private var numbersAt = 0.0
    /** When a finger last asked something of the map: some time after that the wind comes to rest. */
    private var stirred = SystemClock.uptimeMillis()

    init {
        MapLibrary.open(context)
        RadarMapCache.initialize(context)
        map = MapView(context, PaintStage.options(context)).apply { onCreate(Bundle()) }
        stage = PaintStage(context, map, { apart = true; dress() }) { paint = it }
        view =
            FrameLayout(context).apply {
                addView(stage.view, FrameLayout.LayoutParams(-1, -1))
                addView(map, FrameLayout.LayoutParams(-1, -1))
            }
        printed()
        words.onChanged = ::ask
        air.cut = ::cut
        near()
        rain.thin = sparing()
        air.thin = rain.thin
        air.show(layer)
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
        map.setOnTouchListener { _, event ->
            stirred = SystemClock.uptimeMillis()
            hold(event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL)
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

    /** The next pictures are on this paper. */
    private fun printed() {
        palette = PaintPalette.of(night)
        if (stage.scene === PaintScene.Paper) stage.scene = PaintScene.paper(night)
    }

    /** Puts the land's style on, and again when the map had to be parted from the paint or could not be read. */
    fun dress() {
        val ready = libre ?: return
        if (closed) return
        style = null
        bare = false
        // The new land knows nothing yet of the rooms that were kept free on the old one.
        roomsFor = null
        written = emptyList()
        idleAt = null
        ringed = place
        val land = LandStyle.round(if (night) sheetByNight else sheet, place.lon, place.lat)
        ready.setStyle(Style.Builder().fromJson(if (apart) LandStyle.onPaper(land) else land)) {
            if (closed) return@setStyle
            style = it
            printed()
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
        idleAt = null
        for ((layer, template) in filterTemplates)
            now.getLayerAs<SymbolLayer>(layer)?.setFilter(Expression.raw(LandStyle.round(template, place.lon, place.lat)))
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

    /** Something of a layer of the air has come. */
    private fun aired() {
        if (closed) return
        savedAt = air.savedAt
        if (air.row.isNotEmpty() || air.whole) waiting = false
        offering()
        ask()
    }

    /** Another layer: the same ground and the same minute, and something else on it. */
    fun show(to: MapLayer) {
        choose(false)
        stir()
        kept = false
        seat.layer = to
        if (to != layer) change(to)
    }

    private fun change(to: MapLayer) {
        layer = to
        offers()
        touched = null
        reading?.cancel()
        spots = emptyList()
        numbers = emptyList()
        spotsFor = null
        desk.stop()
        airSheet.clear()
        airWords.clear()
        write(emptyList(), null)
        airTold = null
        waiting = true
        savedAt = null
        air.show(to)
        if (to.wet) {
            words.clear()
            ground?.let { rain.look(it, seat.zoom) }
            if (to == MapLayer.LIGHTNING) bolts.refresh()
            taken()
            scope.launch { rain.refresh() }
        } else ground?.let { air.look(it, seat.zoom) }
        ask()
    }

    /** What there is to choose from is another thing, or it is known now whether what was shown last time can be shown again. */
    private fun offers() {
        if (closed) return
        // What was chosen last stays the person's choice for another day; today there is none of it.
        if (kept && offer.has(layer) == false) {
            kept = false
            return change(MapLayer.RAIN)
        }
        val now = offer.offered(layer)
        if (now == offered) return
        offered = now
        if (choosing) furnish()
    }

    private fun offering() {
        if (!rain.thin && if (layer.wet) rain.whole else air.whole) offer.refresh(layer)
    }

    /** The land on which it counts whether there is something of a layer: what is on the glass and what is about the place. */
    private fun near() {
        val g = ground
        val west = min(place.lon - ABOUT, g?.west ?: 180.0)
        val east = max(place.lon + ABOUT, g?.east ?: -180.0)
        val south = min(place.lat - ABOUT, g?.south ?: 85.0)
        val north = max(place.lat + ABOUT, g?.north ?: -85.0)
        offer.look(RadarBounds(west.coerceIn(-180.0, 179.0), south.coerceIn(-85.0, 84.0), east.coerceIn(-179.0, 180.0), north.coerceIn(-84.0, 85.0)))
        offers()
    }

    /** Single-shot server check (`GET /api/radar/offers`), replacing 6 requests + 350 KB grid downloads. */
    private suspend fun somethingAll(bounds: RadarBounds): Map<MapLayer, Boolean?>? {
        MapOfferWarmCache.take(server, bounds)?.let { return it }
        if (!DisplayCache.isOnline()) throw IOException("Offline")
        val query = "w=%.2f&s=%.2f&e=%.2f&n=%.2f".format(Locale.US, bounds.west, bounds.south, bounds.east, bounds.north)
        val obj = nativeWeatherJson("$server/api/radar/offers?$query", 8_000)
        fun optBool(key: String): Boolean? = if (obj.isNull(key) || !obj.has(key)) null else obj.opt(key) as? Boolean
        return mapOf(
            MapLayer.CLOUD to optBool("cloud"),
            MapLayer.LIGHTNING to optBool("lightning"),
            MapLayer.SNOW to optBool("snow"),
            MapLayer.SMOKE to optBool("smoke"),
        ).also { MapOfferWarmCache.put(server, bounds, it) }
    }

    /** The server's answer for one layer. */
    private suspend fun something(of: MapLayer): Something = when (of) {
        MapLayer.CLOUD -> loadRadarFrames(server, "sky", "now").frames.maxOfOrNull { it.time }.let { newest ->
            if (newest != null && newest > wall() - CLOUDS) Something { it.west < PaintCloud.WHOLE.east && it.east > PaintCloud.WHOLE.west && it.north > PaintCloud.WHOLE.south && it.south < PaintCloud.WHOLE.north }
            else MapOffer.NOTHING
        }
        MapLayer.LIGHTNING -> loadStrikes().let { s ->
            bolts.take(s)
            if (s.count == 0) MapOffer.NOTHING else Something { s.any(it, System.currentTimeMillis() / 1000) }
        }
        MapLayer.SNOW, MapLayer.SMOKE -> {
            val now = wall()
            val frame = loadRadarFrames(server, checkNotNull(of.field), "hourly").frames.filter { it.grid != null }.minByOrNull { abs(it.time - now) }
            val grid = frame?.takeIf { abs(it.time - now) < 2 * 3600 }?.let { loadRadarGrid(server, it) }
            if (grid == null) MapOffer.NOTHING else MapOffer.of(grid, if (of == MapLayer.SNOW) SOME_SNOW else SOME_SMOKE)
        }
        else -> MapOffer.NOTHING
    }

    private suspend fun loadStrikes(): Strikes {
        if (!DisplayCache.isOnline()) throw IOException("Offline")
        val json = nativeWeatherJson("$server/api/radar/strikes", 12_000)
        return withContext(Dispatchers.Default) { Strikes.parse(json) }
    }

    private fun struck() {
        if (closed || layer != MapLayer.LIGHTNING) return
        ask()
    }

    /** Cuts a piece of a layer out of the server's sheet; null where it can only send the whole. */
    private suspend fun cut(frame: RadarFrame, area: AirArea): AirPiece? {
        if (frame.source != RadarFrame.SKY) return loadRadarGrid(server, frame, area.bounds, area.step)?.let { AirPiece(near = it, area = area) }
        val b = area.bounds
        val query = "w=%.2f&s=%.2f&e=%.2f&n=%.2f&step=%d".format(Locale.US, b.west, b.south, b.east, b.north, area.step.toInt())
        val from = "$server/api/radar/cloud/${frame.time}"
        val tops = loadRadarPixels("$from/crop.png?$query")
        // Without it the clouds go over into each other where they stand.
        val way = try {
            loadRadarPixels("$from/flow.png?$query")
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }
        if (tops.channels != 3) throw IOException("The picture of the clouds is of another kind")
        return AirPiece(clouds = CloudSheet(frame.time, tops, way?.takeIf { it.channels == 3 }), area = area)
    }

    fun choose(open: Boolean) {
        if (choosing == open) return
        choosing = open
        // With Data Saver nothing is asked for that nobody wants to see.
        if (open) offer.refresh(layer)
        stir()
        furnish()
    }

    private fun hold(now: Boolean) {
        if (now == held) return
        held = now
        if (now) {
            if (desk.stop()) spotsFor = null
            return
        }
        if (owed) {
            owed = false
            main.removeCallbacks(idling)
            main.post(idling)
        }
        ask()
    }

    private fun stir() {
        stirred = SystemClock.uptimeMillis()
        ask()
    }

    private fun taken() {
        if (!layer.wet) return
        trouble = rain.trouble
        savedAt = rain.savedAt
        missed = rain.missed
        if (layer == MapLayer.RAIN) chill()
        offering()
        look()
        if (rain.timeline.scans.isNotEmpty() || rain.whole) waiting = false
        ask()
    }

    /** Runs while the screen is in front: draws when asked, creeps on with the clock, asks the server once a minute. */
    suspend fun run() = coroutineScope {
        launch {
            while (true) {
                rain.thin = sparing()
                air.thin = rain.thin
                if (layer.wet) rain.refresh() else air.refresh()
                if (layer == MapLayer.LIGHTNING) bolts.refresh()
                // What is on the glass comes first; then it is asked what else there is.
                if (kept && !layer.always) offer.refresh(layer, alone = true) else offering()
                fade()
                delay(60_000)
                // The request for the warnings failed: once more, and not only with the next round.
                if (warningsAt == null) warn()
            }
        }
        launch { askInRounds { warn() } }
        launch {
            var quiet = 0
            while (true) {
                val c = stage.camera()
                if (!clock.live || layer != MapLayer.RAIN || rain.rain == null || !span.fresh || still) {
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
        val wet = layer.wet
        val now = if (wet) MapSpan(wall(), line.last?.toDouble(), line.first?.toDouble(), rain.whole, rain.moves && layer == MapLayer.RAIN) else air.span(wall())
        clock.tick(passed, now, still, c.zoom, if (clock.playing && wet) drift(c, now) else 0.0)
        rain.shown = clock.shown
        // The scale is drawn anew only when it differs to the eye.
        if (abs(now.now - span.now) > 10 || now.scan != span.scan || now.loaded != span.loaded || now.whole != span.whole || now.moves != span.moves) span = now
        if (nowcast !== known) {
            known = nowcast
            rain.know(MapFrost.known(nowcast, place.lon, place.lat), nowcast?.timeMillis ?: 0)
        }
        val calm = haste.of(seen(live), passed)
        if (layer != MapLayer.RAIN) return airy(live, camera, passed, calm)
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
                RainInks.of(night),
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
        if (old.timeline !== line || old.time != clock.shown || old.gaps != gaps || old.running != runs || old.still != still || old.bar != frame.top || old.hatch !== hatch || old.palette !== palette)
            stage.scene = PaintScene(line, clock.shown, gaps, palette = palette, running = runs, still = still, bar = frame.top, hatch = hatch)
        return clock.playing || clock.leading || f.moving || calm < 1f || stage.behind
    }

    /** One picture of a layer of the air. */
    private fun airy(live: PaintCamera, camera: Camera, passed: Double, calm: Float): Boolean {
        val time = clock.shown
        val home = LandBox(World.x(place.lon), World.y(place.lat), -MARK, -MARK, MARK, MARK)
        // The faint wide name of a state goes where a number stands. If the numbers went out of its way they would chase each other.
        val around = Surroundings(furniture, names.filterNot { it.yields } + home)
        val rested = stirred + BLOWS - SystemClock.uptimeMillis()
        val blows = !still && rested > 0 && layer == MapLayer.WIND
        val sheet = if (layer == MapLayer.LIGHTNING) airSheet.storm(bolts.strikes?.strokes) else airSheet.draw(live, time, passed, still, blows, units.temperatureUnit == TemperatureUnit.C)
        settle(camera, around, time)
        val touch = touched?.let { it.words to airWords(it.words, time) }
        val marks = marks(time)
        write(marks, live)
        // Without a land there is nothing on which they could stand.
        val f = airWords.draw(if (style == null) marks else emptyList(), camera, around, touch, frame.type, SystemClock.uptimeMillis(), still, calm, RainInks.of(night))
        if (hadReading != (f.reading != null)) {
            hadReading = f.reading != null
            rooms(true)
        }
        air.beside(time)
        if (settled && !clock.playing && !clock.leading) air.closer(time)
        tell(time)
        val gaps = listOf(PaintGap(home.x, home.y, RING, RING))
        hatch(live)
        val old = stage.scene
        val runs = clock.playing || clock.leading
        if (old.air !== sheet || old.time != time || old.gaps != gaps || old.running != runs || old.still != still || old.bar != frame.top || old.hatch !== hatch || old.palette !== palette)
            stage.scene = PaintScene(rain.timeline, time, gaps, palette = palette, running = runs, still = still, bar = frame.top, hatch = hatch, air = sheet)
        // Once more when the wind shall come to rest.
        main.removeCallbacks(resting)
        if (blows) main.postDelayed(resting, rested + 1)
        return runs || f.moving || airSheet.moving || calm < 1f || stage.behind
    }

    /** The numbers on the land, as they were last given to it. */
    private var written = emptyList<AirMark>()
    /** Nothing but numbers has been given to the map since it was idle under [idleAt]: the names stand as they stood and need not be read again. */
    private var onlyNumbers = false
    private var idleAt: PaintCamera? = null

    private fun write(marks: List<AirMark>, camera: PaintCamera?) {
        if (style == null || held || marks == written) return
        written = marks
        onlyNumbers = true
        put(LandStyle.NUMBERS, LandStyle.numbers(marks, frame.type, camera?.bearing ?: 0.0, LandStyle.Figures.of(night, layer == MapLayer.SNOW)))
    }

    private val resting = Runnable { ask() }
    private var hadReading = false
    private var spotsZoom = 0.0

    /** The numbers for this minute. Those of the warmth stand on its lines, and go before these have wandered off under them. */
    private fun marks(time: Double) = when (layer) {
        MapLayer.WIND -> WindWords.marks(spots, air, time, units, spotsZoom)
        MapLayer.SNOW -> Soundings.marks(spots, air, time, spotsZoom, AirInks.Snow, SnowWords.INK, lies(time), SnowWords.unit(units)) { SnowWords.number(it, units) }
        MapLayer.SMOKE -> Soundings.marks(spots, air, time, spotsZoom, AirInks.Smoke, SmokeWords.INK, SmokeWords.UNIT, null, SmokeWords::number)
        else -> if (abs(time - numbersAt) < STAND) numbers else emptyList()
    }

    /** Chooses anew where numbers stand, when the map rests elsewhere or the hour is another. */
    private fun settle(camera: Camera, around: Surroundings, time: Double) {
        if (!settled || held || clock.playing || clock.leading || airSheet.moving) return
        val strikes = bolts.strikes.takeIf { layer == MapLayer.LIGHTNING }
        val moment = air.at(time)
        if (moment == null && strikes == null) return
        val warm = airSheet.minute.takeIf { layer == MapLayer.TEMPERATURE }
        val key = listOf(
            layer, camera, around, Math.round(time / if (layer == MapLayer.WIND) 1200.0 else STAND), units.windLabel, units.temperatureUnit, frame.type,
            units.metric, moment?.a?.key, warm?.a, warm?.b, strikes, if (layer.finer) moment?.let { air.piece(it.a) } else null,
        )
        if (key == spotsFor) return
        spotsFor = key
        val named = around.names.map { it.on(camera) }
        val signs = around.furniture
        val large = frame.type
        fun lon(x: Float, y: Float) = World.lon(camera.worldX(x, y))
        fun lat(x: Float, y: Float) = World.lat(camera.worldY(x, y))
        val inks = inks
        under = inks?.let { AirGrounds.under(it, frame.layer, camera.zoom) { x, y -> number(lon(x, y), lat(x, y), time) } } ?: Halo.PAPER
        if (strikes != null) {
            // These stand on their strokes and ask nothing of the land.
            numbersAt = time
            numbers = StrikeWords.place(strikes, time, camera, airWords, large, signs, named) { x, y ->
                number(lon(x, y), lat(x, y), time)?.let { AirGrounds.at(checkNotNull(inks), it.toFloat(), zoom = camera.zoom) } ?: Halo.PAPER
            }
            return
        }
        // Single viewport road query on Main -> build local spatial grid off Main (zero IPC round-trips).
        val roadFeatures = snapshotRoads()
        val of = layer
        val units = units
        val here = air.look(time) ?: return
        fun value(x: Float, y: Float) = here.value(lon(x, y), lat(x, y))?.toFloat()
        fun marks(work: ((Box) -> Int) -> List<AirMark>) = desk.run({
            val index = RoadIndex.build(roadFeatures, camera)
            work(index::count)
        }) {
            numbersAt = time
            numbers = it
            ask()
        }
        fun spots(work: ((Box) -> Int) -> List<Pair<Double, Double>>) = desk.run({
            val index = RoadIndex.build(roadFeatures, camera)
            work(index::count)
        }) {
            spotsZoom = camera.zoom
            spots = it
            ask()
        }
        when (of) {
            MapLayer.TEMPERATURE -> marks { crossed ->
                warm?.let {
                    val most = AirSpots.soundings(camera.width, camera.height, ::value)
                    WarmWords.place(WarmLines.freezing(it), camera, airWords, large, units, signs, named, most, crossed)
                }.orEmpty()
            }
            MapLayer.CLOUD -> marks { crossed ->
                SkyWords.place(camera, airWords, large, signs, named, { x, y -> here.value(lon(x, y), lat(x, y)) }, crossed) { x, y ->
                    here.number(lon(x, y), lat(x, y))?.let { AirGrounds.at(AirInks.Cloud, it.toFloat(), zoom = camera.zoom) } ?: Halo.PAPER
                }
            }
            MapLayer.SNOW, MapLayer.SMOKE -> spots { crossed ->
                val snow = of == MapLayer.SNOW
                val all = AirSpots.soundings(camera.width, camera.height, if (snow) SnowWords.AGREES else SmokeWords.AGREES, ::value)
                val box = Soundings.box(airWords, large, if (snow) "00" else "000", SnowWords.unit(units).takeIf { snow }, AirWords.BELOW)
                AirSpots.place(all, camera, box, signs, named, if (snow) SnowWords.LEAST else SmokeWords.LEAST, crossed)
            }
            else -> spots { crossed ->
                WindWords.place(AirSpots.soundings(camera.width, camera.height, ::value), camera, WindWords.box(airWords, large, units), signs, named, WindWords.box(airWords, large, units, unit = false), crossed)
            }
        }
    }

    /** One viewport query for all rendered road/border features, later indexed off the main thread. */
    private fun snapshotRoads(): List<org.maplibre.geojson.Feature> {
        val m = libre
        if (closed || m == null || style == null || map.width <= 0 || map.height <= 0) return emptyList()
        return runCatching {
            m.queryRenderedFeatures(android.graphics.RectF(0f, 0f, map.width.toFloat(), map.height.toFloat()), *roads)
        }.getOrDefault(emptyList())
    }

    private val roads by lazy { LandStyle.roads(sheet).toTypedArray() }

    /** What a layer of the air says of a spot. There is room for one smaller line, and a warning comes before the way of the wind. */
    private fun airWords(at: Touched, time: Double): SpotWords {
        val (first, second) = said(World.lon(at.x), World.lat(at.y), time) ?: ((if (!heard) "On its way" else if (layer.always) "No ${layer.said}" else "Not known here") to null)
        val here = number(World.lon(at.x), World.lat(at.y), time)
        return SpotWords(first, at.warning ?: second, 0, PrecipKind.RAIN, here?.let { n -> inks?.let { AirGrounds.at(it, n.toFloat(), maxOf(it.lifted, READ), stage.camera()?.zoom) } } ?: Halo.PAPER)
    }

    /** The pigments of the layer, null for the rain, and its number at a spot. */
    private val inks get() = layer.kind?.inks

    private fun number(lon: Double, lat: Double, time: Double): Double? =
        if (layer != MapLayer.LIGHTNING) air.number(lon, lat, time)
        else rain.rain?.dbz(World.x(lon), World.y(lat), (time * 1000).toLong())?.let { checkNotNull(AirInks.Storm.shores).number(it.toFloat()).toDouble() }

    /** Everything that can say something of a spot is here. */
    private val heard get() = if (layer == MapLayer.LIGHTNING) bolts.strikes != null || bolts.missed else air.whole

    /** Null where nothing is known. Nothing known is never told as nothing there. */
    private fun said(lon: Double, lat: Double, time: Double) =
        if (layer == MapLayer.LIGHTNING) bolts.strikes?.near(lon, lat, time)?.let { StrikeWords.words(it, units) }
        else air.words(lon, lat, time, units)?.let { if (layer == MapLayer.SNOW) it.first to lies(time) else it }

    private fun lies(time: Double) = SnowWords.lies((time * 1000).toLong(), System.currentTimeMillis(), zone)

    /** For the ear: the layer, the place, what it is there, and the hour. In quarters of an hour, so that it is not said with every minute. */
    private fun tell(time: Double) {
        val spot = if (away) Spot("Middle of the map", seat.lon, seat.lat, false) else Spot(place.name.substringBefore(','), place.lon, place.lat, true)
        val says = airWords(Touched(World.x(spot.lon), World.y(spot.lat)), time)
        val hour = zone.full(Math.floorDiv(time.toLong(), 900L) * 900_000)
        val told = "${layer.word}. ${spot.name}. ${MapSayings.aloud(listOfNotNull(says.first, says.second).joinToString(", "))}. $hour."
        if (told != airTold) airTold = told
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
    fun spoken(): String = if (layer != MapLayer.RAIN) airTold ?: "${layer.word}." else words.told?.let { "${it.place}. ${it.spoken}" } ?: "The radar is on its way."

    /** All that may be wrong with the map; [MapSayings.notice] makes a line of it. */
    fun troubles(offline: Boolean, zone: PlaceClock): MapSayings.Trouble {
        val now = System.currentTimeMillis()
        fun clock(ms: Long) = MapSayings.clock(ms, now, zone)
        if (!layer.wet)
            return MapSayings.Trouble(
                offline, savedAt?.let(::clock), missed = air.missed && !span.fresh, newest = span.scan?.let { clock(it.toLong() * 1000) }.orEmpty(), aside = aside,
                bare = bare, empty = span.scan == null, waiting = waiting, span = span, warnings = if (warningsOld(now)) warnedAt?.let(::clock).orEmpty() else null,
                layer = layer.said,
            )
        val scan = span.scan
        val empty = scan == null
        return MapSayings.Trouble(
            offline, savedAt?.let(::clock), trouble,
            // One answer that is missing while the radar is fresh is nothing to speak of.
            missed = missed > (if (span.fresh && savedAt == null) 1 else 0) || layer == MapLayer.LIGHTNING && bolts.missed,
            newest = scan?.let { clock(it.toLong() * 1000) }.orEmpty(), aside = aside,
            bare = bare, empty = empty, waiting = waiting, sight = if (empty) MapSayings.Sight.WHOLE else sight, span = span,
            warnings = if (warningsOld(now)) warnedAt?.let(::clock).orEmpty() else null, frost = frost && layer == MapLayer.RAIN,
            layer = if (layer == MapLayer.RAIN) "radar" else layer.said,
        )
    }

    /** The knob stands at another minute than that of the newest scan. */
    private val aside by derivedStateOf { !clock.live && span.scan.let { it != null && abs(clock.shown - it) >= 60 } }

    private fun furnish() {
        furniture = frame.taken(noticed, strayed, naming, if (choosing) offered.size else 0)
        ask()
        rooms(true)
    }

    private fun stray() {
        val c = camera() ?: return
        // To the person's own position another sign leads, which is always there.
        val now = !place.isCurrent && frame.lost(c, World.x(place.lon), World.y(place.lat))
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
        val boxes = furniture + listOfNotNull(if (layer == MapLayer.RAIN) words.frame.reading else airWords.frame.reading)
        val key = listOf(c, boxes)
        if (key == roomsFor) return
        roomsFor = key
        onlyNumbers = false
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
        scaleMetersPerDp = 40_075_016.686 * cos(Math.toRadians(at.latitude)) / (PaintCamera.TILE * Math.pow(2.0, seat.zoom))
        away = radarAwayFrom(place, seat.lat, seat.lon, seat.zoom)
        stray()
        rooms(true)
        val b = ready.projection.visibleRegion.latLngBounds
        runCatching { RadarBounds(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth) }
            .getOrNull()
            ?.let {
                ground = it
                near()
                if (layer.wet) {
                    rain.look(it, seat.zoom)
                    if (layer == MapLayer.RAIN) chill()
                    look()
                } else air.look(it, seat.zoom)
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
        if (held) {
            owed = true
            return
        }
        val at = stage.camera()
        if (onlyNumbers && settled && at != null && at == idleAt) return
        rooms(true)
        idleAt = at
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

    /** Switches this live map to another place without tearing down MapLibre or the GL paint stage. */
    fun switchTo(to: Place, nextSeat: MapSeat) {
        if (closed) return
        if (to.id == place.id && to.isCurrent == place.isCurrent) {
            moved(to)
            return
        }
        seat.save(place)
        seat = nextSeat
        place = to
        touched = null
        reading?.cancel()
        spots = emptyList()
        numbers = emptyList()
        spotsFor = null
        desk.stop()
        away = radarAwayFrom(to, seat.lat, seat.lon, seat.zoom)
        scaleMetersPerDp = 40_075_016.686 * cos(Math.toRadians(seat.lat)) / (PaintCamera.TILE * Math.pow(2.0, seat.zoom))
        stray()
        libre?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(seat.lat, seat.lon), seat.zoom))
        near()
        spots()
        warn()
        ask()
    }

    /**
     * The phone has found its position anew. The map goes along only if it stood at the person's place, and only when that
     * is really another one.
     */
    fun moved(to: Place) {
        val old = place
        if (to == old || closed) return
        place = to
        near()
        spots()
        val followed = !away && !clockwork()
        away = radarAwayFrom(to, seat.lat, seat.lon, seat.zoom)
        scaleMetersPerDp = 40_075_016.686 * cos(Math.toRadians(seat.lat)) / (PaintCamera.TILE * Math.pow(2.0, seat.zoom))
        stray()
        if (!isSamePlace(old, to) && followed) libre?.moveCamera(CameraUpdateFactory.newLatLng(LatLng(to.lat, to.lon)))
        ask()
    }

    /** A finger is on the map or it still glides. */
    private fun clockwork() = libre != null && !settled

    /** A finger touched the map: what lies there is told at that very spot, until the next touch or for some seconds. */
    private fun touch(at: LatLng) {
        // A touch beside the open choice only closes it.
        if (choosing) return choose(false)
        stirred = SystemClock.uptimeMillis()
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
        touched = MapTouch(spot, MapSayings.reading(if (layer == MapLayer.RAIN) SpotWords.of(rain.rain, spot, (clock.shown * 1000).toLong()) else airWords(spot, clock.shown)))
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

    fun home() = fly(CameraUpdateFactory.newLatLng(LatLng(place.lat, place.lon)))

    /** Close to where the person is; whoever looks closer already stays as close. */
    fun here() {
        val map = libre ?: return seat.closeTo(place)
        fly(CameraUpdateFactory.newLatLngZoom(LatLng(place.lat, place.lon), maxOf(map.zoom, MapSeat.NEAR)))
    }

    private fun fly(to: CameraUpdate) {
        if (still) libre?.moveCamera(to) else libre?.animateCamera(to, 600)
    }

    fun play() {
        stirred = SystemClock.uptimeMillis()
        if (clock.playing) clock.pause() else if (span.scan != null) startPlaying()
        before = 0
        ask()
    }

    private fun startPlaying() {
        val c = stage.camera()
        clock.play(span, c?.zoom ?: libre?.zoom ?: MapClock.FAR, c?.let { drift(it, span) } ?: 0.0)
    }

    /** dp that the rain goes over the glass in a second of weather, cached off-Main to keep 60 fps smooth. */
    private fun drift(c: PaintCamera, span: MapSpan): Double {
        if (still || layer != MapLayer.RAIN) return 0.0
        val current = rain.rain ?: return 0.0
        val t = clock.shown.coerceIn(span.first, span.until)
        val key = listOf(current, (c.x * 1000).toInt(), (c.y * 1000).toInt(), (c.zoom * 4).toInt(), (t / 60.0).toLong())
        val nowMs = SystemClock.uptimeMillis()
        if (key != driftKey && (driftKey == null || nowMs - driftAtMs >= 400L) && driftJob?.isActive != true) {
            driftKey = key
            driftAtMs = nowMs
            driftJob = scope.launch {
                val speed = withContext(Dispatchers.Default) { current.drift(c, t) }
                if (!closed) cachedDrift = speed
            }
        }
        return cachedDrift
    }

    /** [first]: the finger has just come down. Then the mark of now is as wide as a fingertip, afterwards a few dp. */
    fun seek(time: Double, first: Boolean) {
        stirred = SystemClock.uptimeMillis()
        clock.seek(time, span, if (first) 300.0 else 150.0)
        ask()
    }

    /** Back online, or a tap on Try again. */
    fun again() {
        if (bare || style == null) dress()
        if (layer.wet) scope.launch { rain.refresh() } else air.refresh(atOnce = true)
        if (layer == MapLayer.LIGHTNING) bolts.refresh()
        warn()
    }

    fun setVisible(visible: Boolean) {
        val target = if (visible) android.view.View.VISIBLE else android.view.View.GONE
        if (stage.view.visibility == target && map.visibility == target && view.visibility == target) return
        val t0 = SystemClock.uptimeMillis()
        if (!visible) pause()
        val t1 = SystemClock.uptimeMillis()
        // SurfaceView tracks its own visibility (not its parent FrameLayout's); hide stage.view directly
        // so SurfaceFlinger destroys Radar's SurfaceControl instead of leaving a frozen frame over Weather.
        stage.view.visibility = target
        map.visibility = target
        view.visibility = target
        val t2 = SystemClock.uptimeMillis()
        WxDiag.onRadarSurface("vis=${if (visible) "VISIBLE" else "GONE"} pauseMs=${t1 - t0} setVisMs=${t2 - t1}")
    }

    fun start() {
        if (closed || started) return
        started = true
        val t0 = SystemClock.uptimeMillis()
        map.onStart()
        WxDiag.log("rd_host", "start ms=${SystemClock.uptimeMillis() - t0}")
    }

    fun resume() {
        if (closed || resumed) return
        resumed = true
        val t0 = SystemClock.uptimeMillis()
        map.onResume()
        val t1 = SystemClock.uptimeMillis()
        stage.resume()
        WxDiag.log("rd_host", "resume mapMs=${t1 - t0} stageMs=${SystemClock.uptimeMillis() - t1}")
    }

    fun pause() {
        if (closed || !resumed) return
        resumed = false
        val t0 = SystemClock.uptimeMillis()
        stage.pause()
        val t1 = SystemClock.uptimeMillis()
        map.onPause()
        WxDiag.log("rd_host", "pause stageMs=${t1 - t0} mapMs=${SystemClock.uptimeMillis() - t1}")
    }

    fun stop() {
        if (closed || !started) return
        started = false
        val t0 = SystemClock.uptimeMillis()
        map.onStop()
        WxDiag.log("rd_host", "stop ms=${SystemClock.uptimeMillis() - t0}")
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
        /** Milliseconds after the last touch for which the wind moves: a map left lying costs nothing. */
        const val BLOWS = 60_000L
        /** What is read of a touched spot is small and stands on a rim that is nearer to paper than that of the numbers. */
        const val READ = .70f
        /** Seconds of weather for which a number stays on its line. */
        const val STAND = 300.0
        /** Milliseconds after which warnings are no longer today's news. */
        const val OLD = 10 * 60_000L
        /** Degrees about the place in which something of a layer is worth offering it. */
        const val ABOUT = 6.0
        /** Seconds after which a picture of the clouds is none of today's sky. */
        const val CLOUDS = 5400
        /** Inches of snow and millionths of a gram of smoke from which on there is something to see. */
        const val SOME_SNOW = .5
        const val SOME_SMOKE = 4.0
    }

    fun close() {
        if (closed) return
        pause()
        stop()
        closed = true
        rain.close()
        air.close()
        bolts.close()
        offer.close()
        airSheet.clear()
        main.removeCallbacks(resting)
        warningsJob?.cancel()
        hatchJob?.cancel()
        frostJob?.cancel()
        sightJob?.cancel()
        driftJob?.cancel()
        reading?.cancel()
        main.removeCallbacks(idling)
        // The paint lets go of the map's glass first, or the map's thread would wait for nobody.
        stage.close()
        map.onDestroy()
    }
}
