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
import android.view.PixelCopy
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

    @Test
    fun theChipPaintsWetWhereTheReaderSaysWet() {
        val thread = HandlerThread("test").apply { start() }
        val w = 824
        val h = 1400
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val came = AtomicReference<Bitmap>()
        val wrong = AtomicReference<Throwable>()
        val done = CountDownLatch(1)
        Handler(thread.looper).post {
            try {
                PaintGlass.open({ name -> context.assets.open("paint/$name").use { it.readBytes().decodeToString() } }, Handler(thread.looper), null) {}.use { chip ->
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
        val b = checkNotNull(came.get()) { "nothing arrived" }
        save(b, "chip")
        val wet = light(b, .25f, .4f)
        val dry = light(b, .8f, .4f)
        assertTrue("wet $wet, dry $dry", dry > 215 && wet < dry - 40)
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
}
