package zone.disinfo.wx.map.paint

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import zone.disinfo.wx.deviceArtifactDirectory
import zone.disinfo.wx.print.Drawn
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta
import zone.disinfo.wx.ui.RadarPixels

/**
 * The painted map on a real chip, with a storm made up here and no network: heavy rain in the west, none in the east, no
 * radar in the south. In the press lane, for an emulator's chip is not a phone's.
 */
@RunWith(AndroidJUnit4::class)
class PaintDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val at = RadarBounds(-85.4, 32.8, -83.4, 34.8)

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    @After
    fun asBefore() {
        PaintStage.forced = false
    }

    private fun scan(time: Long): PaintScan {
        val n = 200
        val rain = ByteArray(n * n * 3)
        val flow = ByteArray(n * n * 3)
        for (j in 0 until n) for (i in 0 until n) {
            val o = (j * n + i) * 3
            rain[o] = if (j > 180) -1 else if (i < 90) 156.toByte() else 0
            flow[o] = 128.toByte()
            flow[o + 1] = 128.toByte()
        }
        return PaintScan("$time", time, RadarPixels(n, n, 3, rain, at), RadarPixels(n, n, 3, flow, at))
    }

    private val scene get() = PaintScene(PaintTimeline(listOf(scan(1_000_000), scan(1_000_360))), 1_000_200.0)

    /** Mean lightness, 0 to 255, of a piece of [b] around a spot given in parts of its width and height. */
    private fun light(b: Bitmap, x: Float, y: Float): Double {
        var sum = 0.0
        for (j in -20..20) for (i in -20..20) {
            val c = b.getPixel((b.width * x).toInt() + i, (b.height * y).toInt() + j)
            sum += (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 3.0
        }
        return sum / (41 * 41)
    }

    private fun save(b: Bitmap, name: String) =
        File(deviceArtifactDirectory(context), "paint-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** One picture of [scene] from the chip, without any land. */
    private fun picture(scene: PaintScene): Bitmap {
        val thread = HandlerThread("test").apply { start() }
        val w = 824
        val h = 1400
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val came = AtomicReference<Bitmap>()
        val wrong = AtomicReference<Throwable>()
        val done = CountDownLatch(1)
        Handler(thread.looper).post {
            try {
                PaintGlass.open({ name -> context.assets.open("paint/$name").use { it.readBytes().decodeToString() } }, Handler(thread.looper), null, came = {}).use { chip ->
                    chip.window(reader.surface, w, h)
                    val camera = PaintCamera.at(33.9, -84.4, 9.0, w / 2f, h / 2f)
                    val start = SystemClock.elapsedRealtimeNanos()
                    assertEquals(Drawn.Shown, chip.draw(scene, camera, 2f, true, null, 1f))
                    Log.i("PaintDeviceTest", "first picture ${(SystemClock.elapsedRealtimeNanos() - start) / 1_000_000} ms")
                    var image = reader.acquireLatestImage()
                    val end = SystemClock.uptimeMillis() + 20_000
                    while (image == null && SystemClock.uptimeMillis() < end) {
                        Thread.sleep(5)
                        image = reader.acquireLatestImage()
                    }
                    image?.use {
                        val plane = it.planes[0]
                        val across = plane.rowStride / plane.pixelStride
                        came.set(Bitmap.createBitmap(across, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) })
                    }
                }
            } catch (e: Throwable) {
                wrong.set(e)
            }
            done.countDown()
        }
        assertTrue(done.await(90, TimeUnit.SECONDS))
        thread.quitSafely()
        reader.close()
        wrong.get()?.let { throw it }
        return checkNotNull(came.get()) { "nothing arrived" }
    }

    @Test
    fun theChipPaintsWetWhereTheReaderSaysWet() {
        val b = picture(scene)
        save(b, "chip")
        val wet = light(b, .25f, .4f)
        val dry = light(b, .8f, .4f)
        assertTrue("wet $wet, dry $dry", dry > 215 && wet < dry - 40)
    }

    /** Colder than freezing in the west, warm in the east, and none known in the south: blue, orange, bare paper. */
    @Test
    fun theChipWashesTheWarmthInItsColours() {
        val m = RadarGridMeta(-88.0, 37.0, .1, 71, 71, 1.0, "°", false, false)
        val grid = RadarGrid(m, ByteArray(m.nx * m.ny) { i -> if (i / m.nx > 33) -128 else (45 + (i % m.nx - 36) * 8).coerceIn(12, 72).toByte() })
        val hour = PaintWarmth.of(AirGround.around(PaintCamera.at(33.9, -84.4, 9.0, 412f, 700f)), grid)
        val b = picture(PaintScene(PaintTimeline(emptyList()), 0.0, still = true, air = PaintAir(PaintAir.Kind.WARMTH, listOf(AirMinute(hour, null, 0f) to 1f))))
        save(b, "warmth")
        /** Middle red less blue of a square of dots: above nothing where it is warm. */
        fun warm(x: Int, y: Int): Double {
            var sum = 0.0
            for (v in y until y + 40) for (u in x until x + 40) sum += b.getPixel(u, v).let { android.graphics.Color.red(it) - android.graphics.Color.blue(it) }
            return sum / 1600
        }
        val cold = warm(20, 500)
        val mild = warm(740, 500)
        val paper = warm(400, 1330)
        assertTrue("cold $cold, paper $paper, warm $mild", cold < paper - 8 && mild > paper + 25)
        assertEquals("paper where nothing is known", 24.0, paper, 6.0)
    }

    /** Wind from the west over all of it, and none known in the south: hairs that lie across, bare paper, and an end. */
    @Test
    fun theChipDrawsTheWindAlongItsWay() {
        val m = RadarGridMeta(-88.0, 37.0, .1, 71, 71, 1.0, " mph", false, true)
        val n = m.nx * m.ny
        val grid = RadarGrid(m, ByteArray(2 * n) { i -> if (i % n / m.nx > 33) -128 else if (i < n) 24 else 0 })
        val hour = PaintWind.of(AirGround.around(PaintCamera.at(33.9, -84.4, 9.0, 412f, 700f)), grid)
        val b = picture(PaintScene(PaintTimeline(emptyList()), 0.0, still = true, air = PaintAir(PaintAir.Kind.WIND, listOf(AirMinute(hour, null, 0f) to 1f))))
        save(b, "wind")
        fun red(x: Int, y: Int) = android.graphics.Color.red(b.getPixel(x, y))
        // Along the wind the paint goes on, across it it is another after a few dots.
        var along = 0L
        var across = 0L
        var sum = 0L
        for (y in 100 until 700) for (x in 100 until 700) {
            val here = red(x, y)
            sum += here
            along += kotlin.math.abs(red(x + 6, y) - here)
            across += kotlin.math.abs(red(x, y + 6) - here)
        }
        assertTrue("${sum / 360_000} of 244 is left of the paper", sum / 360_000 in 90..190)
        assertTrue("$along along the wind, $across across it", across > 1.5 * along)
        // 33.6 degrees and below nothing is known.
        assertTrue("paint where nothing is known", (1250 until 1390).none { y -> (100 until 700).any { x -> red(x, y) < 215 } })
    }

    /** The land here is one black bar across the middle: it must be seen above paint and paper, whichever way it comes. */
    private val land = """{"version":8,"sources":{"bar":{"type":"geojson","data":{"type":"Polygon","coordinates":[[[-90,33.88],[-80,33.88],[-80,33.92],[-90,33.92],[-90,33.88]]]}}},"layers":[{"id":"bar","type":"fill","source":"bar","paint":{"fill-color":"#000000"}}]}"""

    private class Page(val activity: ComponentActivity, val scene: PaintScene, val land: String) {
        @Volatile var state: PaintLoop.State = PaintLoop.State.Blank
        @Volatile var apart = false
        val map: MapView
        val stage: PaintStage
        init {
            MapLibre.getInstance(activity)
            map = MapView(activity, PaintStage.options(activity)).apply { onCreate(Bundle()) }
            stage = PaintStage(activity, map, { apart = true }) { state = it }
            activity.setContentView(FrameLayout(activity).apply {
                addView(stage.view, FrameLayout.LayoutParams(-1, -1))
                addView(map, FrameLayout.LayoutParams(-1, -1))
            })
            stage.scene = scene
            map.getMapAsync {
                // The painted map never tilts.
                it.uiSettings.isTiltGesturesEnabled = false
                it.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(33.9, -84.4), 9.0))
                it.setStyle(Style.Builder().fromJson(land))
                stage.ready(it)
            }
            front()
        }

        fun front() {
            map.onStart()
            map.onResume()
            stage.resume()
        }

        fun back() {
            stage.pause()
            map.onPause()
            map.onStop()
        }

        fun close() {
            back()
            stage.close()
            map.onDestroy()
        }
    }

    /** For the log of a failure: what the map's thread holds and does, which no picture tells. */
    private fun whereTheMapStands(page: Page): String {
        fun of(what: Any?, from: Class<*>?, name: String): Any? = generateSequence(from) { it.superclass }
            .firstNotNullOfOrNull { c -> runCatching { c.getDeclaredField(name).apply { isAccessible = true } }.getOrNull() }?.get(what)
        val renderer = of(page.stage, page.stage.javaClass, "inner") as? Thread ?: return "no thread of the map"
        val egl = of(renderer, renderer.javaClass, "eglHolder")
        val given = of(page.stage, page.stage.javaClass, "given") as? android.graphics.SurfaceTexture
        val face = page.map.renderView as android.view.TextureView
        return listOf("surfaceTexture", "width", "height", "requestRender", "paused", "destroySurface", "destroyContext", "eventQueue")
            .joinToString { "$it=${of(renderer, renderer.javaClass, it)}" } +
            ", eglSurface=${of(egl, egl?.javaClass, "eglSurface")}, eglContext=${of(egl, egl?.javaClass, "eglContext")}" +
            ", given=$given released=${given?.isReleased} time=${given?.timestamp}, face=${face.surfaceTexture} ${face.visibility} ${face.width} x ${face.height}" +
            " accelerated=${face.isHardwareAccelerated} layer=${of(face, android.view.TextureView::class.java, "mLayer")}" +
            ", thread ${renderer.state} at " + renderer.stackTrace.take(12).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
    }

    private fun await(what: String, seconds: Long = 40, test: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + seconds * 1000
        while (!test()) {
            assertTrue(what, SystemClock.uptimeMillis() < end)
            Thread.sleep(50)
        }
    }

    private fun copy(page: Page): Bitmap {
        val view = page.stage.view
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = -1
        PixelCopy.request(view, b, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, result)
        return b
    }

    private fun <T> onMain(what: () -> T): T {
        val out = AtomicReference<T>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync { out.set(what()) }
        return out.get()
    }

    @Test
    fun landAndPaintComeInOnePictureAndComeBackFromTheBackground() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var page: Page
            scenario.onActivity { page = Page(it, scene, land) }
            fun sound(name: String) {
                await("$name: never live, ${page.state}") { page.state == PaintLoop.State.Live }
                var b = copy(page)
                await("$name: the land never came") { b = copy(page); light(b, .8f, .5f) < 60 }
                save(b, name)
                // Black over dry paper and over heavy paint alike.
                assertTrue(light(b, .2f, .5f) < 60)
                assertTrue(light(b, .8f, .3f) > light(b, .2f, .3f) + 40)
            }
            sound("one")
            assertTrue("this phone parts map and paint", !page.apart)
            onMain { page.back() }
            Thread.sleep(6_000)
            onMain { page.front() }
            sound("back")
            scenario.moveToState(Lifecycle.State.CREATED)
            Thread.sleep(1_000)
            scenario.moveToState(Lifecycle.State.RESUMED)
            sound("again")
            onMain { page.close() }
        }
    }

    @Test
    fun aGlassThatStaysEmptyIsPartedAndTheMapIsStillThere() {
        PaintStage.forced = true
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var page: Page
            scenario.onActivity { page = Page(it, scene, land) }
            await("never parted") { page.apart }
            // Beyond the time in which the second way must show something: it is not given up.
            Thread.sleep(6_000)
            assertEquals(whereTheMapStands(page), PaintLoop.State.Live, page.state)
            val b = copy(page)
            save(b, "apart")
            assertTrue("the paint is there without the land", light(b, .8f, .3f) > light(b, .2f, .3f) + 40)
            val ink = onMain { (page.map.renderView as android.view.TextureView).bitmap }
            assertNotNull(ink)
            save(ink!!, "apart-land")
            val bar = light(ink, .8f, .5f)
            val solid = android.graphics.Color.alpha(ink.getPixel(ink.width / 2, ink.height / 2))
            assertTrue("the land is not on its glass: lightness $bar, opacity $solid, ${ink.width} x ${ink.height}; ${whereTheMapStands(page)}", bar < 60 && solid > 200)
            onMain { page.close() }
        }
    }

    // Under the finger

    /** Black squares on the land, [STEP] degrees apart to the east and as far to the south, each [SIDE] degrees wide. */
    private val squares: String by lazy {
        fun lat(j: Double) = PaintCamera.lat(PaintCamera.at(33.9, 0.0, 0.0, 1f, 1f).y + j / 360)
        val all = (-30..30).flatMap { i ->
            (-30..30).map { j ->
                val (w, e) = listOf(-SIDE / 2, SIDE / 2).map { -84.4 + i * STEP + it }
                val (n, s) = listOf(-SIDE / 2, SIDE / 2).map { lat(j * STEP + it) }
                "[[[$w,$s],[$e,$s],[$e,$n],[$w,$n],[$w,$s]]]"
            }
        }
        """{"version":8,"sources":{"squares":{"type":"geojson","data":{"type":"MultiPolygon","coordinates":$all}}},"layers":[{"id":"squares","type":"fill","source":"squares","paint":{"fill-color":"#000000"}}]}"""
    }

    /**
     * The live projection of the picture of the land itself: for each square that is whole on [b], how many of its dots it lies away from where
     * [c] puts it.
     */
    private fun astray(b: Bitmap, c: PaintCamera): List<Double> {
        val dots = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val home = PaintCamera.at(33.9, -84.4, c.zoom, c.width, c.height)
        val across = b.width / c.width
        val down = b.height / c.height
        val a = Math.toRadians(c.bearing)
        val pitch = STEP / 360 * c.scale
        // As far round each as leaves out its neighbours.
        val reach = (min(across, down) * min(pitch * (.5 - SIDE / STEP), 100.0)).toInt()
        val area = (SIDE / 360 * c.scale).let { it * it } * across * down
        val out = ArrayList<Double>()
        for (i in -30..30) for (j in -30..30) {
            val east = (home.x - c.x) * c.scale + i * pitch
            val south = (home.y - c.y) * c.scale + j * pitch
            val x = b.width / 2 + (east * cos(a) + south * sin(a)) * across
            val y = b.height / 2 + (south * cos(a) - east * sin(a)) * down
            if (x < reach || y < reach || x > b.width - reach - 1 || y > b.height - reach - 1) continue
            var n = 0
            var sx = 0.0
            var sy = 0.0
            for (v in floor(y).toInt() - reach..floor(y).toInt() + reach) for (u in floor(x).toInt() - reach..floor(x).toInt() + reach) {
                if (android.graphics.Color.green(dots[v.coerceIn(0, b.height - 1) * b.width + u.coerceIn(0, b.width - 1)]) > 110) continue
                n++
                sx += u + .5
                sy += v + .5
            }
            // A square that is cut, or whose tile is still to come, has no middle.
            if (n > area * .85 && n < area * 1.15) out += hypot(sx / n - x, sy / n - y)
        }
        return out
    }

    /** One move of fingers over the glass. The events go the way of real ones: through the system, the window and MapLibre's own gestures. */
    private class Fingers(private val left: Int, private val top: Int) {
        private var down = 0L
        private var last = emptyList<Pair<Double, Double>>()

        private fun send(action: Int, at: List<Pair<Double, Double>>) {
            val who = Array(at.size) { n -> MotionEvent.PointerProperties().apply { id = n; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val where = Array(at.size) { n -> MotionEvent.PointerCoords().apply { x = left + at[n].first.toFloat(); y = top + at[n].second.toFloat(); pressure = 1f; size = 1f } }
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.size, who, where, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            // Not waited for: a finger does not wait for the picture either.
            assertTrue("the finger does not reach the glass", InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(e, false))
            e.recycle()
        }

        /** [way]: where the fingers are after so many seconds; a hundred and twenty times a second, until [enough]. */
        fun go(way: (Double) -> List<Pair<Double, Double>>, enough: (Double) -> Boolean) {
            down = SystemClock.uptimeMillis()
            last = way(0.0)
            send(MotionEvent.ACTION_DOWN, last.take(1))
            if (last.size > 1) send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), last)
            while (true) {
                Thread.sleep(8)
                val t = (SystemClock.uptimeMillis() - down) / 1000.0
                if (enough(t)) break
                last = way(t)
                send(MotionEvent.ACTION_MOVE, last)
            }
            if (last.size > 1) send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), last)
            send(MotionEvent.ACTION_UP, last.take(1))
        }
    }

    /**
     * A finger drags the map fast, throws it, and two fingers zoom and turn it. After each picture has gone to the glass the paint's thread stands still
     * until it is copied, so the copy and the camera for which the paint was laid belong together; the copy tells where the land really is. The
     * camera that MapLibreMap remembers is that of the step before: with it this fails by the way of the finger in one picture, a hundred dots and more.
     */
    @Test
    fun underAFastFingerAThrowAndAPinchThePaintStaysOnItsLand() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var page: Page
            scenario.onActivity { page = Page(it, PaintScene.Paper, squares) }
            await("never live, ${page.state}") { page.state == PaintLoop.State.Live }
            assertTrue("this phone parts map and paint", !page.apart)
            var rest = emptyList<Double>()
            await("the land never came") {
                val c = onMain { page.stage.camera() }
                rest = if (c == null) emptyList() else astray(copy(page), c)
                rest.size > 2
            }
            assertTrue("at rest land and paint are ${rest.max()} dots apart", rest.max() < NEAR)

            val copies = HandlerThread("copies").apply { start() }
            val copier = Handler(copies.looper)
            val view = page.stage.view
            val surface: Surface = view.holder.surface
            val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val wrong = AtomicReference<String>()
            val lock = Any()
            var name = ""
            var before: PaintCamera? = null
            var fastest = 0.0
            var least = 99.0
            var most = 0.0
            val found = LinkedHashMap<String, MutableList<Double>>()
            page.stage.watch = watch@{ c ->
                val old = before
                before = c
                // Only pictures of a map that moves.
                if (old == null || old == c || wrong.get() != null) return@watch
                // The picture stands on the glass until this returns. A busy emulator lets the system's copy run out of time now and then; then the same picture is copied again.
                var result = PixelCopy.ERROR_TIMEOUT
                for (tries in 1..3) if (result == PixelCopy.ERROR_TIMEOUT) {
                    val done = CountDownLatch(1)
                    val said = AtomicReference<Int>()
                    PixelCopy.request(surface, b, { said.set(it); done.countDown() }, copier)
                    result = if (done.await(10, TimeUnit.SECONDS)) said.get() else -1
                }
                if (result != PixelCopy.SUCCESS) {
                    wrong.set("no copy of the glass: $result")
                    return@watch
                }
                val off = astray(b, c)
                synchronized(lock) {
                    if (name == "pinch") {
                        least = min(least, c.zoom)
                        most = maxOf(most, c.zoom)
                    }
                    if (off.isNotEmpty()) found.getOrPut(name) { ArrayList() } += off.max()
                    fastest = maxOf(fastest, hypot(c.x - old.x, c.y - old.y) * c.scale)
                    if (off.any { it >= NEAR } && wrong.get() == null) {
                        wrong.set("$name: the land is ${off.max()} dots away from its paint, after ${found[name]}")
                        save(b, "astray")
                    }
                }
            }
            val corner = IntArray(2)
            onMain { view.getLocationOnScreen(corner) }
            val fingers = Fingers(corner[0], corner[1])
            val w = view.width.toDouble()
            val h = view.height.toDouble()
            fun many(n: Int) = synchronized(lock) { wrong.get() != null || (found[name]?.size ?: 0) >= n }

            synchronized(lock) { name = "drag" }
            // To and fro twice a second, up to five thousand dots a second.
            fingers.go({ t -> listOf(w / 2 + w * .36 * sin(4 * PI * t) to h / 2 + h * .15 * sin(2.6 * PI * t)) }) { t -> t > 2 && many(12) || t > 30 }
            Thread.sleep(1_000)
            synchronized(lock) { name = "throw" }
            val end = SystemClock.uptimeMillis() + 40_000
            var turn = 0
            while (!many(12) && SystemClock.uptimeMillis() < end) {
                val side = if (turn++ % 2 == 0) 1 else -1
                fingers.go({ t -> listOf(w / 2 + side * w * (.35 - t * 5) to h / 2) }) { t -> t > .13 }
                // It glides on by itself.
                Thread.sleep(1_200)
            }
            synchronized(lock) { name = "pinch" }
            fingers.go({ t ->
                val far = w * (.26 - .14 * cos(2.4 * PI * t))
                val a = .5 * sin(1.7 * PI * t)
                listOf(w / 2 - far * cos(a) to h / 2 - far * sin(a), w / 2 + far * cos(a) to h / 2 + far * sin(a))
            }) { t -> t > 2 && many(12) || t > 30 }
            Thread.sleep(1_000)
            page.stage.watch = null
            synchronized(lock) {
                for ((move, off) in found) Log.i("PaintDeviceTest", "$move: ${off.size} pictures, land and paint at most ${off.max()} dots apart")
                Log.i("PaintDeviceTest", "the map went up to $fastest dp from one picture to the next, zoom $least to $most")
                wrong.get()?.let { throw AssertionError(it) }
                for (move in listOf("drag", "throw", "pinch")) assertTrue("$move: only ${found[move]?.size} moving pictures", (found[move]?.size ?: 0) >= 5)
                assertTrue("the map hardly moved: $fastest dp", fastest > 4)
                assertTrue("the pinch does not zoom: $least to $most", most - least > .2)
            }
            copies.quitSafely()
            onMain { page.close() }
        }
    }

    private companion object {
        /** Degrees. */
        const val STEP = .2
        const val SIDE = .02
        /** Dots that land and paint may be apart: one, and what the rim of a square leaves open. */
        const val NEAR = 1.5
    }
}
