package zone.disinfo.wx.map.screen

import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.ValueAnimator
import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Density
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import zone.disinfo.wx.data.DisplayCache
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WeatherHttpClient
import zone.disinfo.wx.deviceArtifactDirectory
import zone.disinfo.wx.map.MapLibrary
import zone.disinfo.wx.map.paint.PaintPlan

/**
 * The page of the painted map as a person has it: opened, touched, played, zoomed, read in large type and turned sideways. Storm and land are
 * made up here ([InventedStorm], [InventedLand]) and every question to a server is answered in this process, so that no network is needed.
 * It looks at the whole screen, as the system shows it, and finds the signs of the page where TalkBack finds them. In the press lane.
 */
@RunWith(AndroidJUnit4::class)
class PaintedMapDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val glass: UiAutomation get() = instrumentation.uiAutomation

    private val born = System.currentTimeMillis() / 1000
    private val host = "painted-map-$born-${System.nanoTime()}.invalid"
    private val place = Place("invented", "Midmap, Nowhere", 33.75, -84.39)
    private val storm = InventedStorm(place.lon, place.lat, born)
    private val land = InventedLand(place.lon, place.lat)
    private var scale: String? = null
    @Volatile private var located = 0
    private var type by mutableFloatStateOf(1f)
    @Volatile private var refused = false

    @Before
    fun onlyInThePressLane() {
        assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")
        // The emulator is started without animations, and then the map goes from scan to scan. Here the storm shall run.
        scale = Settings.Global.getString(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE)
        shell("settings put global animator_duration_scale 1")
        glass.serviceInfo?.let { glass.serviceInfo = it.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS } }
        context.getSharedPreferences("painted_map", Context.MODE_PRIVATE).edit().clear().commit()
        DisplayCache.initialize(context)
        // Without any network the page asks only for what was saved.
        runBlocking { DisplayCache.write("radar-frames", "https://$host/api/radar/frames", storm.frames(born).toByteArray()) }
        saveAir("wind", "gust", "tmp")
        worlds[host] = storm
        answerHere()
        instrumentation.runOnMainSync {
            MapLibrary.open(context)
            // The map asks its tiles from here too, whatever the phone thinks of its network.
            MapLibre.setConnected(true)
            HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder().addInterceptor(Tiles(host, land)).build())
        }
    }

    @After
    fun asBefore() {
        warned.remove(host)
        smoky.remove(host)
        if (worlds.remove(host) == null) return
        glass.setRotation(UiAutomation.ROTATION_FREEZE_0)
        glass.setRotation(UiAutomation.ROTATION_UNFREEZE)
        shell(scale?.let { "settings put global animator_duration_scale $it" } ?: "settings delete global animator_duration_scale")
        instrumentation.runOnMainSync {
            HttpRequestUtil.setOkHttpClient(null)
            MapLibre.setConnected(null)
        }
    }

    /** Of the air too only what was saved is asked for when the phone has no network. */
    private fun saveAir(vararg fields: String) = runBlocking {
        for (field in fields) for (mode in listOf("now", "hourly")) {
            val list = InventedAir.list(field, mode, born) ?: continue
            DisplayCache.write("radar-frames", "https://$host/api/radar/field?mode=$mode&field=$field", list.toByteArray())
            val frames = org.json.JSONObject(list).getJSONArray("frames")
            for (i in 0 until frames.length()) frames.getJSONObject(i).run {
                val path = "/field/$field/${getString("src")}/${getString("date")}/${getString("cycle")}/${getInt("fh")}/grid.bin"
                DisplayCache.write("radar-assets", "https://$host/api/radar$path?v=3", checkNotNull(InventedAir.answer(path, emptyMap())))
            }
        }
    }

    // What the tests do

    @Test
    fun landAndPaintAreOnTheGlassAndATouchTellsTheRain() = page { scenario ->
        val seen = sound("open")
        assertFalse("land and paint do not come in one picture on this phone", parted(scenario))
        val time = timeInk(checkNotNull(shot()))
        assertTrue("the time over the knob is no writing: $time of it is ink", time in .08..<.55)
        assertFalse("a storm is painted where none is: ${seen.east}", seen.east.painted > .05)
        assertEquals("Play the rain", said("map_play"))
        await("the page does not say what the rain does: ${said("map_spoken")}") { said("map_spoken").orEmpty().startsWith("Midmap.") }
        tap(seen.width * .2f, seen.height * .45f)
        var heard: String? = null
        await("the touched spot says nothing", 15) { heard = said("map_reading"); heard != null }
        look("touched")
        assertTrue("in the middle of the storm it says: $heard", heard!!.startsWith("At this spot: ") && "dry" !in heard!!.lowercase() && "radar" !in heard!!.lowercase())
        sane("touched")
    }

    @Test
    fun playingMovesTheScaleAndTheStorm() = page {
        val before = sound("before-play")
        val live = knob()
        press("map_play")
        await("the sign does not turn into a pause") { said("map_play") == "Pause the rain" }
        // From afar and at a city's zoom alike it soon stands elsewhere, and goes on from there.
        await("the scale does not move in play") { abs(knob() - live) > .04 }
        val early = knob()
        await("the scale stands still in play") { abs(knob() - early) > .02 }
        look("playing")
        press("map_play")
        await("the sign does not turn into play") { said("map_play") == "Play the rain" }
        // Two hours earlier the storm is not here yet: whatever was painted is paper again.
        seek(storm.over - 6000)
        val then = watch("two-hours-ago") { it.west.painted < .1 }
        assertTrue("land ${then.west}", then.west.land > LAND)
        assertTrue("it was painted before: ${before.west}", before.west.painted > PAINTED)
        val held = knob()
        Thread.sleep(3_000)
        assertEquals("a held scale moves", held, knob(), .012f)
        sane("play")
    }

    @Test
    fun fromAfarThePlayGoesOnAndBeginsAgain() {
        // As the page was left the last time: with half a country on the glass, where a run goes through all scans.
        MapSeat(context, "https://$host", place).run {
            zoom = FAR
            save(place)
        }
        page {
            watch("far") { it.west.painted > PAINTED && it.east.painted < .1 }
            assertEquals(FAR, MapSeat(context, "https://$host", place).zoom, .1)
            press("map_play")
            await("the sign does not turn into a pause") { said("map_play") == "Pause the rain" }
            repeat(2) { round ->
                var most = knob()
                var here = most
                await("round $round: the play does not begin again, it stands at $here after $most", 90) {
                    here = knob()
                    most = maxOf(most, here)
                    here < most - .3f
                }
                // Two hours ago is where it must not stay.
                val from = here
                await("round $round: it has gone back to $from and stays there") { knob() > from + .1f }
            }
            look("far-playing")
            press("map_play")
            sane("far")
        }
    }

    @Test
    fun closeByTheEdgeOfTheRainIsClearAndNoStormRuns() = page {
        val open = sound("before-zoom")
        fun zoom() = MapSeat(context, "https://$host", place).zoom
        val from = zoom()
        // Three times two fingers' worth; a double tap that a slow machine takes for two single ones is done again.
        for (turn in 1..10) {
            val now = zoom()
            if (now >= CLOSE) break
            tap(open.width / 2f, open.height * .45f, twice = true)
            val end = SystemClock.uptimeMillis() + 6_000
            while (zoom() < now + .5 && SystemClock.uptimeMillis() < end) Thread.sleep(200)
            Thread.sleep(600)
        }
        val zoom = zoom()
        assertTrue("two taps do not bring the map nearer: from $from to $zoom", zoom >= CLOSE)
        // The minute at which the front goes over the middle of the glass.
        seek(storm.over)
        watch("close") { it.west.painted > PAINTED && it.east.painted < .1 && it.west.land + it.east.land > LAND && it.edge > CLEAR }

        press("map_play")
        await("the sign does not turn into a pause") { said("map_play") == "Pause the rain" }
        val start = knob()
        val drift = InventedStorm.SPEED * 512 * Math.pow(2.0, zoom) / 360
        val fastest = PaintPlan.GLASS / drift
        var least = start
        var most = start
        var last = start
        var gone = 0.0
        val began = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < began + 30_000) {
            Thread.sleep(1_000)
            val here = knob()
            gone += (here - last).coerceAtLeast(0f) * (MapSpan.BACK + MapSpan.AHEAD)
            least = minOf(least, here)
            most = maxOf(most, here)
            last = here
        }
        val seconds = (SystemClock.elapsedRealtime() - began) / 1000.0
        // The scale tells whole minutes: that is the minute and a half, once for the whole time.
        assertTrue("$gone seconds of weather in $seconds, no more than $fastest a second may be", gone <= fastest * seconds * 1.1 + 90)
        look("close-playing")
        press("map_play")
        Log.i(TAG, "close by at zoom $zoom the scale went from $start between $least and $most, $gone seconds of weather in $seconds at $fastest a second")
        assertTrue("close by the scale does not move in play: $start to $most", most - start > .01)
        // It begins again where it started, and not with the first scan.
        assertTrue("from $start it has gone back to $least", least > start - .02)
        sane("close")
    }

    @Test
    fun largeTypeAndAPhoneTurnedSidewaysKeepLandPaintAndSigns() = page { scenario ->
        sound("usual-type")
        instrumentation.runOnMainSync { type = 2f }
        Thread.sleep(1_500)
        sound("large-type")
        signs("large type")
        var upright: ComponentActivity? = null
        scenario.onActivity { upright = it }
        assertTrue("the glass does not turn", glass.setRotation(UiAutomation.ROTATION_FREEZE_90))
        // Turned, the activity is a new one, as the app's own is. Between the two there is none.
        await("the page does not turn", 30) {
            var turned = false
            runCatching { scenario.onActivity { turned = it !== upright && it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE } }
            turned
        }
        show(scenario)
        val seen = sound("sideways-large-type")
        assertTrue("${seen.width} x ${seen.height}", seen.width > seen.height)
        signs("sideways in large type")
        instrumentation.runOnMainSync { type = 1f }
        Thread.sleep(1_500)
        sound("sideways")
        signs("sideways")
        press("map_play")
        val from = knob()
        await("sideways the scale does not move in play") { abs(knob() - from) > .02 }
        press("map_play")
        sane("sideways")
    }

    /** Share of the dots, in the middle of the glass, that are of the teal of the wind: more blue than red, and more green too. */
    private fun Bitmap.teal(): Double {
        val x0 = width / 8
        val y0 = height / 4
        val all = IntArray(width * 3 / 4 * (height * 2 / 5))
        getPixels(all, 0, width * 3 / 4, x0, y0, width * 3 / 4, height * 2 / 5)
        return all.count { Color.blue(it) > Color.red(it) + 18 && Color.green(it) > Color.red(it) + 8 }.toDouble() / all.size
    }

    /** The word top left opens the choice; [layer] is chosen, and stands there afterwards. [shown]: one that is there though not every server has it. */
    private fun choose(layer: String, shown: String? = null) {
        press("map_layer")
        val finger = 48 * context.resources.displayMetrics.density - 2
        // The others are offered only where the server has something of them.
        for (one in MapLayer.entries.filter { it.always || it.name.lowercase() == shown }) {
            val room = Rect().also { need("map_choice_${one.name.lowercase()}").getBoundsInScreen(it) }
            assertTrue("$one at $room is too small", room.width() >= finger && room.height() >= finger)
        }
        look("choice")
        press("map_choice_$layer")
        await("the $layer does not come: ${said("map_layer")}") { said("map_layer") == "Map of the $layer" }
    }

    /** Middle red less blue between the names and roads: how ochre the paper is. */
    private fun Bitmap.ochre(): Double {
        val all = IntArray(width * 3 / 4 * (height * 2 / 5))
        getPixels(all, 0, width * 3 / 4, width / 8, height / 4, width * 3 / 4, height * 2 / 5)
        return all.filter { Color.green(it) > 190 }.map { Color.red(it) - Color.blue(it) }.average()
    }

    @Test
    fun theTemperatureIsAWashWithItsDegrees() = page {
        sound("before-temperature")
        val before = checkNotNull(shot())
        val paper = before.ochre()
        choose("temperature")
        var now = 0.0
        // Fifty-four degrees are a pale ochre.
        await("no wash of the temperature: $now, before it $paper", 90) { now = shot()?.ochre() ?: 0.0; now > paper + 12 }
        await("the page does not say it: ${said("map_spoken")}") { said("map_spoken").orEmpty().startsWith("Temperature. Midmap. 54°.") }
        tap(before.width * .3f, before.height * .45f)
        var heard: String? = null
        await("the touched spot says nothing", 15) { heard = said("map_reading"); heard != null }
        assertTrue("it says: $heard", heard!!.startsWith("At this spot: 54°"))
        assertEquals("Play the temperature", said("map_play"))
        signs("temperature")
        choose("rain")
        sound("after-temperature")
        sane("temperature")
    }

    /**
     * Share of the dots, in the middle of the glass, that are of the sepia of the smoke. In pictures of the same shaders, 80 millionths of a gram over Atlanta at this
     * zoom, it is .83, on bare paper under the same land .01, and under rain up to .14.
     */
    private fun Bitmap.sepia(): Double {
        val all = IntArray(width * 3 / 4 * (height * 2 / 5))
        getPixels(all, 0, width * 3 / 4, width / 8, height / 4, width * 3 / 4, height * 2 / 5)
        return all.count { Color.green(it) in 141..214 && Color.red(it) > Color.blue(it) + 28 && Color.red(it) > Color.green(it) + 10 }.toDouble() / all.size
    }

    /** The smoke was looked at last time. The map opens with it, and beside it stands nothing of which this server has none. */
    @Test
    fun theSmokeOfLastTimeIsThereAndWhatTheServerLacksIsNotOffered() {
        smoky += host
        saveAir("smoke")
        MapSeat(context, "https://$host", place).layer = MapLayer.SMOKE
        page {
            await("the smoke is forgotten: ${said("map_layer")}") { said("map_layer") == "Map of the smoke" }
            var sepia = 0.0
            await("no wash of the smoke: $sepia", 90) { sepia = shot()?.sepia() ?: 0.0; sepia > .5 }
            await("the page does not say it: ${said("map_spoken")}") { said("map_spoken").orEmpty().startsWith("Smoke. Midmap. Unhealthy, 80 micrograms per cubic meter.") }
            look("smoke")
            signs("smoke")
            // The place is a chosen one: for the person's own position the phone is asked.
            press("map_here")
            await("nobody asks where the person is") { located == 1 }
            press("map_layer")
            need("map_choice_smoke")
            for (none in listOf("cloud", "snow", "lightning")) assertEquals(null, find("map_choice_$none"))
            press("map_choice_smoke")
            choose("rain", shown = "smoke")
            await("the smoke stays: $sepia") { sepia = shot()?.sepia() ?: 1.0; sepia < .3 }
            sane("smoke")
        }
    }

    @Test
    fun theWindIsAWashOverAllAndTheChoiceIsKept() = page { scenario ->
        val rain = sound("before-wind")
        assertEquals("Map of the rain", said("map_layer"))
        val none = checkNotNull(shot()).teal()
        choose("wind")
        var ink = 0.0
        await("no wash of the wind: $ink, before it $none", 90) { ink = shot()?.teal() ?: 0.0; ink > none + .08 }
        // The same wind blows everywhere, and its pale teal counts as paint here too: with the rain gone the west is no more painted than the east.
        val seen = watch("wind") { abs(it.west.painted - it.east.painted) < .25 && it.west.land > LAND }
        val rained = rain.west.painted - rain.east.painted
        assertTrue("the rain is still there: ${seen.west} and ${seen.east}, before $rained more", abs(seen.west.painted - seen.east.painted) < rained / 2)
        await("the page does not say the wind: ${said("map_spoken")}") { said("map_spoken").orEmpty().startsWith("Wind. Midmap. 22 mph, from the west, gusts 34.") }
        tap(seen.width * .3f, seen.height * .45f)
        var heard: String? = null
        await("the touched spot says nothing", 15) { heard = said("map_reading"); heard != null }
        assertTrue("it says: $heard", heard!!.startsWith("At this spot: 22 mph. from the west, gusts 34"))
        assertEquals("Play the wind", said("map_play"))
        press("map_play")
        val from = knob()
        await("the scale does not move in play") { abs(knob() - from) > .04 }
        press("map_play")
        assertEquals(MapLayer.WIND, MapSeat(context, "https://$host", place).layer)
        // As it was left it opens again.
        scenario.recreate()
        show(scenario)
        await("the wind is forgotten: ${said("map_layer")}") { said("map_layer") == "Map of the wind" }
        signs("wind")
        choose("rain")
        // The play came to rest hours ago, before the storm was here; the rain is looked for now.
        seek(System.currentTimeMillis() / 1000.0)
        sound("after-wind")
        sane("wind")
    }

    /**
     * An advisory for a whole county, as the server sends one: many small pieces with sounds between them, from beyond the eastern and the northern
     * rim of the glass to its western third, and in the south only a little beyond the middle. Within it a warning for a narrow strip. The rain
     * stands west of the lake, so what is red here is only the hatching. The page asks for warnings only where the phone has a network.
     */
    @Test
    fun anAdvisoryIsRedLinesOnTheLandAndNoneOnTheLake() {
        fun ground(pieces: List<Pair<Double, Double>>, wide: Double, high: Double) = pieces.joinToString(",") { (x, y) ->
            "[[[$x,$y],[${x + wide - .002},${y + .001}],[${x + wide},${y + high - .002}],[${x + .002},${y + high}],[$x,$y]]]"
        }
        val county = ground((0 until 18).flatMap { i -> (-3..12).map { j -> place.lon - .12 + i * .04 to place.lat + j * .04 } }, .036, .035)
        // A kilometre and a half wide, in two pieces, north of the lake.
        val strip = ground(listOf(place.lon + .02 to place.lat + .118, place.lon + .19 to place.lat + .118), .166, .014)
        fun warnings(until: Long) = listOf("Coastal Flood Advisory" to county, "High Wind Warning" to strip).joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { (title, pieces) ->
            """{"type":"Feature","properties":{"title":"$title issued today","severity":"Minor","expires":$until},"geometry":{"type":"MultiPolygon","coordinates":[$pieces]}}"""
        }
        /** Share of red dots between these degrees from the place, and not at the very border of that. */
        fun Bitmap.red(west: Double, south: Double, east: Double, north: Double): Double {
            val dp = context.resources.displayMetrics.density
            val seat = MapSeat(context, "https://$host", place)
            val degree = 512 * Math.pow(2.0, seat.zoom) / 360 * dp
            val up = degree / Math.cos(Math.toRadians(place.lat))
            val x0 = (width / 2 + (place.lon + west - seat.lon) * degree + 5 * dp).toInt().coerceAtLeast(0)
            val y0 = (height / 2 - (place.lat + north - seat.lat) * up + 5 * dp).toInt()
            val wide = (width / 2 + (place.lon + east - seat.lon) * degree - 5 * dp).toInt().coerceAtMost(width) - x0
            val high = (height / 2 - (place.lat + south - seat.lat) * up - 5 * dp).toInt() - y0
            val all = IntArray(wide * high)
            getPixels(all, 0, wide, x0, y0, wide, high)
            return all.count { Color.red(it) > Color.green(it) + 35 && Color.red(it) > Color.blue(it) + 35 }.toDouble() / all.size
        }
        warned[host] = warnings(born + 24 * 3600)
        page {
            // The red lines in the east are coloured dots too, so whether it is dry there cannot be asked here.
            watch("advisory-open") { it.west.painted > PAINTED && it.east.land > LAND && it.west.land > LAND }
            seek(storm.over)
            var inside = 0.0
            await("no red lines on the land: $inside") { inside = shot()?.red(.10, -.02, .17, .03) ?: 0.0; inside > HATCHED }
            // The lines come in less than half a second; then all of them are there.
            Thread.sleep(1_500)
            val b = checkNotNull(shot())
            save(b, "advisory")
            inside = b.red(.10, -.02, .17, .03)
            // The lake of InventedLand, the southern border of the advisory, what lies beyond it, and the strip under the warning.
            val lake = b.red(.10, .05, .17, .10)
            val rim = b.red(.10, -.115, .17, -.09)
            val free = b.red(.10, -.17, .17, -.135)
            val grave = b.red(.10, .115, .17, .135)
            val all = "red dots: inside $inside, lake $lake, border $rim, beyond it $free, warning $grave"
            Log.i(TAG, all)
            assertTrue("the lake is hatched, $all", lake < HATCHED / 20)
            assertTrue("free land is hatched, $all", free < HATCHED / 20)
            assertTrue("the lines are no lines, $all", rim < .5 && inside < .35)
            assertTrue("the border is not crossed, $all", rim > inside * 1.4)
            assertTrue("the warning has no border of its own, $all", grave > inside * 1.4)

            // Nearer, and another piece of the world: the lines are there again, and still none south of the advisory.
            val from = MapSeat(context, "https://$host", place).zoom
            for (turn in 1..5) {
                tap(b.width / 2f, b.height * .45f, twice = true)
                val end = SystemClock.uptimeMillis() + 6_000
                while (MapSeat(context, "https://$host", place).zoom < from + .5 && SystemClock.uptimeMillis() < end) Thread.sleep(200)
                if (MapSeat(context, "https://$host", place).zoom >= from + .5) break
            }
            assertTrue("two taps do not bring the map nearer", MapSeat(context, "https://$host", place).zoom >= from + .5)
            var close = 0.0
            await("nearer there are no red lines: $close", 30) { close = shot()?.red(.04, -.02, .09, .03) ?: 0.0; close > HATCHED }
            look("advisory-nearer")

            // The next answer comes within two minutes and says that it ends soon; then it goes with its own minute, or with that answer.
            warned[host] = warnings(System.currentTimeMillis() / 1000 + 130)
            await("run out, and still red: $close", 300) { Thread.sleep(1_000); close = shot()?.red(.04, -.02, .09, .03) ?: 1.0; close == 0.0 }
            look("advisory-over")
            sane("advisory")
        }
    }

    // The page

    private fun page(what: (ActivityScenario<ComponentActivity>) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            await("the phone keeps its animations off") { ValueAnimator.areAnimatorsEnabled() }
            show(scenario)
            what(scenario)
            // So the log says which of the two ways the pictures are of.
            parted(scenario)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun show(scenario: ActivityScenario<ComponentActivity>) = scenario.onActivity { activity ->
        activity.enableEdgeToEdge()
        activity.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, type)) {
                // The names of the parts are read from outside, as another app would.
                Box(Modifier.semantics { testTagsAsResourceId = true }) {
                    PaintedMapScreen(
                        "https://$host", place, "America/New_York", UnitPreferences(), null,
                        MapDoors(listOf(place), {}, {}, { located++ }, {}, {}), onRefused = { refused = true },
                    )
                }
            }
        }
    }

    // What is on the glass

    /** Of a piece of the screen: the share of coloured pixels that rain leaves, and of the blue ink of the land's waters. */
    private class Piece(val painted: Double, val land: Double) {
        override fun toString() = "%.3f painted, %.4f land".format(painted, land)
    }

    private class Seen(val width: Int, val height: Int, val west: Piece, val east: Piece, edge: () -> Double) {
        /** See [clear]; only worked out where somebody asks. */
        val edge by lazy(edge)
    }

    private fun shot(): Bitmap? {
        val b = glass.takeScreenshot() ?: return null
        return if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun save(b: Bitmap, name: String) =
        File(deviceArtifactDirectory(context), "map-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun look(name: String) = shot()?.let { save(it, name) }

    /** From [x0] to [x1] of the width; high enough to be free of the scale and low enough for the clock and the upper signs. */
    private fun piece(b: Bitmap, x0: Double, x1: Double): Piece {
        val west = (b.width * x0).toInt()
        val wide = (b.width * x1).toInt() - west
        val top = (b.height * .26).toInt()
        val high = (b.height * .6).toInt() - top
        val all = IntArray(wide * high)
        b.getPixels(all, 0, wide, west, top, wide, high)
        var painted = 0
        var land = 0
        for (c in all) {
            val r = Color.red(c)
            val g = Color.green(c)
            val l = Color.blue(c)
            // The waters' ink is #1a567e; no rain is that dark and that blue. Paper is r 244, g 237, b 220.
            if (l > r + 55 && r < 110) land++
            else if (maxOf(r, g, l) >= 100 && (g > r + 6 && g > l + 4 || r > l + 45)) painted++
        }
        return Piece(painted.toDouble() / all.size, land.toDouble() / all.size)
    }

    /** The share of ink in the middle of the shown time, which stands over the knob. Letters are mostly paper; a third at most was seen of good ones. */
    private fun timeInk(b: Bitmap): Double {
        val d = context.resources.displayMetrics.density
        val room = Rect().also { need("map_time").getBoundsInScreen(it) }
        val middle = room.left + 8 * d + knob() * (room.width() - 35 * d)
        val foot = room.bottom - 16 * d
        val all = IntArray((40 * d).toInt() * (9 * d).toInt())
        b.getPixels(all, 0, (40 * d).toInt(), (middle - 20 * d).toInt(), (foot - 9 * d).toInt(), (40 * d).toInt(), (9 * d).toInt())
        return all.count { maxOf(Color.red(it), Color.green(it), Color.blue(it)) < 110 }.toDouble() / all.size
    }

    /**
     * The share of the rows of the glass in which the rain ends in the east with one clear edge: within six dp the bare paper has become as dark as
     * the wash is behind it, and the paper before it is flat. The land's ink does not count.
     */
    private fun clear(b: Bitmap): Double {
        val density = context.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val row = IntArray(b.width)
        val paint = IntArray(b.width + 1)
        val plain = IntArray(b.width + 1)
        // How much darker than paper, or INK.
        val dark = IntArray(b.width)
        fun middle(from: Int, to: Int) = dark.copyOfRange(from, to).filter { it != INK }.sorted().let { if (it.isEmpty()) INK else it[it.size / 2] }
        var good = 0
        var all = 0
        for (y in (b.height * .28).toInt() until (b.height * .58).toInt() step dp(3)) {
            all++
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for ((i, c) in row.withIndex()) {
                val r = Color.red(c)
                val g = Color.green(c)
                val l = Color.blue(c)
                val ink = l > r + 14 || maxOf(r, g, l) < 100
                dark[i] = if (ink) INK else 244 - r
                plain[i + 1] = plain[i] + if (ink) 0 else 1
                paint[i + 1] = paint[i] + if (!ink && (g > r + 6 && g > l + 4 || r > l + 45)) 1 else 0
            }
            var x = (b.width * .97).toInt()
            val end = (b.width * .06).toInt() + dp(36)
            // From the east to the first 12 dp of which most are painted: the edge lies about five dp west of their eastern end.
            while (x > end && paint[x] - paint[x - dp(12)] < .6 * (plain[x] - plain[x - dp(12)]).coerceAtLeast(1)) x--
            if (x <= end) continue
            val at = x - dp(5)
            val wash = middle(at - dp(30), at - dp(12))
            if (wash > 20 && middle(at - dp(7), at - dp(1)) >= .75 * wash && middle(at + dp(4), at + dp(16)) in -20..8) good++
        }
        return good.toDouble() / all
    }

    private fun seen(b: Bitmap) = Seen(b.width, b.height, piece(b, .06, .32), piece(b, .82, .97)) { clear(b) }

    /** Whether the map shows itself above the paint, as the second best way: its own glass is only then visible. */
    private fun parted(scenario: ActivityScenario<ComponentActivity>): Boolean {
        fun find(v: View): TextureView? = v as? TextureView ?: (v as? ViewGroup)?.children?.firstNotNullOfOrNull(::find)
        var seen: Boolean? = null
        scenario.onActivity { seen = find(it.window.decorView)?.let { glass -> glass.visibility == View.VISIBLE } }
        Log.i(TAG, "land and paint come ${when (seen) { null -> "without a glass of the map"; true -> "parted, one above the other"; else -> "in one picture" }}")
        return checkNotNull(seen) { "the map has no glass" }
    }

    /** Waits until the glass shows what is asked, and saves it either way. */
    private fun watch(name: String, seconds: Long = 150, good: (Seen) -> Boolean): Seen {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (true) {
            assertFalse("$name: this phone is said to be unable to paint", refused)
            val b = shot()
            val s = b?.let(::seen)
            if (s != null && good(s)) {
                Log.i(TAG, "$name: west ${s.west}, east ${s.east}")
                save(b, name)
                return s
            }
            if (SystemClock.uptimeMillis() > end) {
                if (b != null) save(b, "$name-failed")
                throw AssertionError("$name: west ${s?.west}, east ${s?.east}, a clear edge in ${s?.edge} of the rows, the page says ${said("map_notice")}")
            }
            Thread.sleep(700)
        }
    }

    /** Rain in the west, none in the east, and land under both. */
    private fun sound(name: String) = watch(name) { it.west.painted > PAINTED && it.east.painted < .1 && it.east.land > LAND && it.west.land > LAND }

    private fun sane(where: String) {
        assertFalse("$where: this phone is said to be unable to paint", refused)
        val says = said("map_notice")
        assertFalse("$where: the page says $says", says != null && ("could not be loaded" in says || "cannot be reached" in says || "No radar" in says))
        assertEquals("asked of nobody", emptyList<String>(), strangers.filter { "openfreemap" in it || host in it })
    }

    // The signs of the page, as TalkBack finds them

    private fun find(tag: String): AccessibilityNodeInfo? {
        fun AccessibilityNodeInfo.search(): AccessibilityNodeInfo? {
            if (viewIdResourceName == tag) return this
            for (i in 0 until childCount) getChild(i)?.search()?.let { return it }
            return null
        }
        // Never what was known a moment ago.
        return glass.rootInActiveWindow?.search()?.takeIf { it.refresh() }
    }

    private fun need(tag: String): AccessibilityNodeInfo {
        var found: AccessibilityNodeInfo? = null
        await("$tag is not on the page", 20) { found = find(tag); found != null }
        return found!!
    }

    private fun said(tag: String): String? = find(tag)?.contentDescription?.toString()

    /** Where the scale stands, 0 at its beginning and 1 at its end. */
    private fun knob(): Float = checkNotNull(need("map_time").rangeInfo) { "the scale says no time" }.current

    private fun seek(time: Double) {
        val now = System.currentTimeMillis() / 1000.0
        val to = (time - (now - MapSpan.BACK)) / (MapSpan.BACK + MapSpan.AHEAD)
        val how = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, to.toFloat()) }
        assertTrue("the scale cannot be set", need("map_time").performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, how))
        // The scale tells whole minutes, and may itself be ten seconds late.
        await("the scale does not go to $to, it stands at ${knob()}") { abs(knob() - to) < 100 / (MapSpan.BACK + MapSpan.AHEAD) }
    }

    private fun press(tag: String) {
        val room = Rect().also { need(tag).getBoundsInScreen(it) }
        tap(room.exactCenterX(), room.exactCenterY())
    }

    /** Every sign is on the glass, large enough for a finger, and none lies over another. */
    private fun signs(where: String) {
        val all = listOf("map_layer", "map_search", "map_settings", "map_play", "map_time", "map_mark", "map_here").associateWith { tag -> Rect().also { need(tag).getBoundsInScreen(it) } }
        val screen = checkNotNull(shot()).let { Rect(-2, -2, it.width + 2, it.height + 2) }
        val finger = 48 * context.resources.displayMetrics.density - 2
        for ((tag, room) in all) {
            assertTrue("$where: $tag at $room leaves the glass $screen", screen.contains(room))
            assertTrue("$where: $tag at $room is too small", room.width() >= finger && room.height() >= finger)
            for ((other, next) in all) if (tag < other) {
                val shared = Rect()
                assertFalse("$where: $tag at $room lies over $other at $next", shared.setIntersect(room, next) && shared.width() > 3 && shared.height() > 3)
            }
        }
    }

    // Fingers and waiting

    private fun tap(x: Float, y: Float, twice: Boolean = false) {
        repeat(if (twice) 2 else 1) { n ->
            if (n > 0) Thread.sleep(70)
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                e.source = InputDevice.SOURCE_TOUCHSCREEN
                assertTrue("the finger does not reach the glass", glass.injectInputEvent(e, true))
                e.recycle()
            }
        }
    }

    private fun await(what: String, seconds: Long = 60, test: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!test()) {
            if (SystemClock.uptimeMillis() > end) {
                look("failed")
                throw AssertionError(what)
            }
            Thread.sleep(100)
        }
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(glass.executeShellCommand(command)).use { it.readBytes() }

    // The servers

    /** The tiles of the land, asked by the map's own code. */
    private class Tiles(private val host: String, private val land: InventedLand) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val url = request.url
            fun answer(code: Int, type: String, bytes: ByteArray) =
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 200) "OK" else "Not found")
                    .header("Cache-Control", "no-store").body(bytes.toResponseBody(type.toMediaType())).build()
            if (url.host == "tiles.openfreemap.org" && url.encodedPath == "/planet")
                return answer(200, "application/json", land.about("https://$host/land/{z}/{x}/{y}.pbf").toByteArray())
            val at = url.pathSegments
            if (url.host == host && at.size == 4 && at[0] == "land")
                return answer(200, "application/x-protobuf", land.tile(at[1].toInt(), at[2].toInt(), at[3].substringBefore('.').toInt()))
            strangers += url.toString()
            return answer(404, "text/plain", ByteArray(0))
        }
    }

    /** One question of the app to the weather server. */
    private class Asked(url: URL) : HttpURLConnection(url) {
        private var crop: String? = null
        private var body: ByteArray? = null
        private var asked = false

        private fun answer() {
            if (asked) return
            asked = true
            val storm = worlds[url.host]
            if (storm == null) {
                strangers += url.host
                throw IOException("No network in this test")
            }
            val path = url.path.removePrefix("/api/radar")
            val query = url.query.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            when {
                path == "/frames" -> body = storm.frames(System.currentTimeMillis() / 1000).toByteArray()
                path == "/alerts" -> body = (warned[url.host] ?: """{"type":"FeatureCollection","features":[]}""").toByteArray()
                // A server of the time before these layers: it says so, and the map does without them.
                path == "/offers" || path == "/cloud/frames" || path == "/strikes" || query["field"] == "snowdep" || query["field"] == "smoke" && url.host !in smoky -> Unit
                path.startsWith("/field") -> InventedAir.answer(path, query)?.let { body = it } ?: run { strangers += url.toString() }
                else -> storm.picture(path, query)?.let { (png, rims) -> body = png; crop = rims } ?: run { strangers += url.toString() }
            }
        }

        override fun connect() = answer()
        override fun disconnect() = Unit
        override fun usingProxy() = false

        override fun getResponseCode(): Int {
            answer()
            return if (body == null) HTTP_NOT_FOUND else HTTP_OK
        }

        override fun getInputStream(): InputStream {
            answer()
            return ByteArrayInputStream(body ?: throw IOException("Not found"))
        }

        override fun getHeaderField(name: String?): String? = if (name.equals("X-Crop", ignoreCase = true)) crop else null
    }

    private companion object {
        const val TAG = "PaintedMapDeviceTest"
        /** Shares of the glass: rain leaves little paper; the waters' lines are thin. */
        const val PAINTED = .5
        const val LAND = .002
        const val CLOSE = 12.0
        const val FAR = 6.0
        /**
         * Share of the rows with a clear edge. Of the same storm drawn by a script close by it is .84, blurred by six dp .49, and at a city's
         * zoom .16; the ring of the place and an arrival time, which that drawing has not, may take some rows.
         */
        const val CLEAR = .55
        const val INK = -1000
        /** Share of red dots where single lines stand: a line of .55 dp every 6 to 9 dp, at half strength. */
        const val HATCHED = .02

        val worlds = ConcurrentHashMap<String, InventedStorm>()
        /** The warnings of a server, none unless a test has some. */
        val warned = ConcurrentHashMap<String, String>()
        /** The servers that have smoke. */
        val smoky: MutableSet<String> = ConcurrentHashMap.newKeySet()
        /** What nobody here could answer. */
        val strangers = CopyOnWriteArrayList<String>()

        /** From now on every question of the app, for words as for pictures, is answered by [Asked], and it stays so for the process. */
        fun answerHere() {
            WeatherHttpClient.answers = Interceptor { chain ->
                val request = chain.request()
                val asked = Asked(request.url.toUrl())
                val code = asked.responseCode
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 200) "OK" else "Not found")
                    .apply { asked.getHeaderField("X-Crop")?.let { header("X-Crop", it) } }
                    .body((if (code == 200) asked.inputStream.readBytes() else ByteArray(0)).toResponseBody()).build()
            }
        }
    }
}
