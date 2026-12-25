package zone.disinfo.wx.print

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.media.ImageReader
import android.opengl.GLES30
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.press.AssetStock
import zone.disinfo.wx.city.press.CameraScene
import zone.disinfo.wx.city.press.CityMind
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Company
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PlaneShelf
import zone.disinfo.wx.city.press.PressHand
import zone.disinfo.wx.city.press.PressMoment
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.deviceArtifactDirectory

/**
 * Boston out of its pack on a real device: six moments held against the prints of the web press, and how long everything takes. Run by
 * scripts/run-press-device.sh, in the press lane; the prints and the times are saved with it.
 */
@RunWith(AndroidJUnit4::class)
class CityPressDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val planes get() = File(context.cacheDir, "city-press-test")

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    /** One city as an app would hold it. */
    private inner class Boston(private val workers: ExecutorService) : AutoCloseable {
        val pack: CityPack
        val numbers: CityNumbers
        val shelf: PlaneShelf
        private val mind: CityMind
        private var moment = PressMoment(0.0)

        init {
            val bytes = context.assets.open("cities/door.pack").use { it.readBytes() }
            pack = CityPack.open(bytes, CityStore.sha256(bytes))
            numbers = CityNumbers.of(pack)
            shelf = PlaneShelf(pack, numbers, planes)
            mind = CityMind(numbers, numbers.example(), Company.Story, shelf.weights)
        }

        /** The window of the stored prints: 412 x 725 dp, with the words, the number and the strip of the web page. */
        private val page = PageLayout.place(PressWindow(412.0, 725.0, 2.0, 172.0, 46.22, 605.0, 200.68 / 116, 116.0), CameraScene.of(numbers, numbers.example(), Company.Story)).page
        val hand = PressHand(mind, shelf, AssetStock(context), { _, _ -> page }, workers) {}

        /** The loop knows hours, this test chosen weathers too. */
        val press = object : ScenePress by hand {
            override fun print(hour: Float, step: Int, width: Int, height: Int) = printBetween(hour, step.toDouble(), width, height)
            override fun printBetween(hour: Float, step: Double, width: Int, height: Int) = hand.print(if (step < 0) moment else PressMoment(moment.hour, step, true, moment.wish), page)
        }

        fun turnTo(moment: PressMoment) {
            this.moment = moment
        }

        fun isWhole() = mind.needs(moment).now.all(hand::shows)

        override fun close() = shelf.close()
    }

    /** Pictures that nobody takes out of the [ImageReader] would hold up the next ones. */
    private fun ImageReader.empty() {
        while (acquireLatestImage()?.close() != null) Unit
    }

    /** Works until everybody is in the picture, as the loop does. */
    private fun LiveStage.shown(boston: Boston, what: String, reader: ImageReader) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (true) {
            reader.empty()
            val drawn = draw(0f, -1)
            if (drawn == Drawn.Shown && boston.isWhole()) return
            assertTrue("$what: $drawn", (drawn == Drawn.NotReady || drawn == Drawn.Shown) && System.nanoTime() < end)
            work()
            Thread.sleep(1)
        }
    }

    @Test
    fun theChipPrintsBostonAsTheWebPressDoes() {
        planes.deleteRecursively()
        val workers = PlaneShelf.workers()
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        try {
            Boston(workers).use { boston ->
                LiveStage.open { boston.press }.use { stage ->
                    stage.window(reader.surface, W, H)
                    val far = ArrayList<String>()
                    for ((name, moment) in MOMENTS) {
                        boston.turnTo(moment)
                        stage.shown(boston, name, reader)
                        // Those that were drawn before must all have arrived and gone.
                        GLES30.glFinish()
                        Thread.sleep(100)
                        reader.empty()
                        assertTrue(stage.draw(0f, -1) == Drawn.Shown)
                        val printed = checkNotNull(picture(reader)) { "nothing arrived for $name" }
                        File(deviceArtifactDirectory(context), "boston-$name.png").outputStream().use { printed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val want = instrumentation.context.assets.open("press/boston-$name.webp").use(BitmapFactory::decodeStream)
                        val (mean, worst) = difference(printed, want)
                        say("$name: mean %.3f, worst square %.2f of 255".format(mean, worst))
                        if (mean > MEAN || worst > SQUARE) {
                            far += "$name: mean $mean, worst square $worst"
                            tell(name, printed)
                        }
                    }
                    say("textures: ${boston.hand.chip.bytes} bytes, at most ${boston.hand.chip.most}")
                    assertTrue("$far", far.isEmpty())
                }
            }
        } finally {
            reader.close()
            workers.shutdownNow()
        }
    }

    @Test
    fun theTimesOfBostonAreTold() {
        val grain = File(context.cacheDir, "press-grain.1")
        grain.delete()
        planes.deleteRecursively()
        val workers = PlaneShelf.workers()
        try {
            for (from in listOf("pack", "cache")) {
                var at = System.nanoTime()
                fun took() = ((System.nanoTime() - at) / 1e6).also { at = System.nanoTime() }
                Boston(workers).use { boston ->
                    say("open: %.0f ms".format(took()))
                    val now = listOf(3, 4, 9)
                    val asks = boston.numbers.flats.indices.map { Callable<Any?> { boston.shelf.flat(it + 1) } } + now.map { Callable<Any?> { boston.shelf.figure(it) } }
                    workers.invokeAll(asks).forEach { it.get() }
                    say("all flats and three figures from the $from: %.0f ms".format(took()))
                }
            }
            // The first ever, with nothing in the cache; then as on every later day.
            for (again in listOf("the first time", "later")) {
                if (again != "later") planes.deleteRecursively()
                val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
                val begun = System.nanoTime()
                Boston(workers).use { boston ->
                    boston.turnTo(PressMoment(0.0))
                    LiveStage.open { boston.press }.use { stage ->
                        stage.window(reader.surface, W, H)
                        while (stage.draw(0f, -1) != Drawn.Shown) {
                            assertTrue("no picture", System.nanoTime() - begun < 120e9)
                            stage.work()
                            Thread.sleep(1)
                        }
                        GLES30.glFinish()
                        say("first living picture $again: %.0f ms".format((System.nanoTime() - begun) / 1e6))
                        stage.shown(boston, again, reader)
                        for ((name, moment) in listOf(MOMENTS[0], MOMENTS[3])) {
                            boston.turnTo(moment)
                            stage.shown(boston, name, reader)
                            GLES30.glFinish()
                            val from = System.nanoTime()
                            repeat(PICTURES) { step ->
                                stage.draw(0f, step)
                                GLES30.glFinish()
                                reader.empty()
                            }
                            say("one picture of $name: %.1f ms".format((System.nanoTime() - from) / 1e6 / PICTURES))
                        }
                    }
                }
                reader.close()
            }
        } finally {
            workers.shutdownNow()
        }
    }

    private fun say(what: String) = Log.i("CityPressDeviceTest", what)

    /** The picture in half its size, in lines of the log: whoever reads of a difference wants to see it. */
    private fun tell(name: String, picture: Bitmap) {
        val bytes = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        Bitmap.createScaledBitmap(picture, picture.width / 2, picture.height / 2, true).compress(Bitmap.CompressFormat.WEBP, 80, bytes)
        val lines = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP).chunked(3000)
        lines.forEachIndexed { i, line -> say("PICTURE $name ${i + 1}/${lines.size} $line") }
    }

    /** The last picture that came. */
    private fun picture(reader: ImageReader): Bitmap? {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < end) {
            reader.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val across = plane.rowStride / plane.pixelStride
                val all = Bitmap.createBitmap(across, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
                return Bitmap.createBitmap(all, 0, 0, image.width, image.height)
            }
            Thread.sleep(5)
        }
        return null
    }

    /** The mean of all dots and that of the worst square of 6 x 6, of 255. [small] is [large] with every 4 x 4 dots as one. */
    private fun difference(large: Bitmap, small: Bitmap): Pair<Double, Double> {
        val dots = IntArray(large.width * large.height).also { large.getPixels(it, 0, large.width, 0, 0, large.width, large.height) }
        val want = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        val across = (small.width + 5) / 6
        val squares = DoubleArray(across * ((small.height + 5) / 6))
        var sum = 0.0
        for (y in 0 until small.height) for (x in 0 until small.width) {
            var d = 0.0
            for (shift in intArrayOf(0, 8, 16)) {
                var v = 0
                for (k in 0 until 16) v += dots[(y * 4 + k / 4) * large.width + x * 4 + k % 4] shr shift and 255
                d += abs(v / 16.0 - (want[y * small.width + x] shr shift and 255)) / 3
            }
            sum += d
            squares[y / 6 * across + x / 6] += d / 36
        }
        return sum / want.size to squares.max()
    }

    private companion object {
        const val W = 824
        const val H = 1450
        const val PICTURES = 20
        /** The stored prints are rounded to whole steps, which alone is .25; the kit's own software renderer is .02 off the web. */
        const val MEAN = 1.0
        const val SQUARE = 6.0
        val MOMENTS = listOf(
            "h00" to PressMoment(0.0), "h05" to PressMoment(5.0), "h20" to PressMoment(20.0),
            "rain-13" to PressMoment(0.0, wish = Wish(Weather.Rain, 13.0, .7)), "snow-21" to PressMoment(0.0, wish = Wish(Weather.Snow, 21.0, .7)), "smoke-20" to PressMoment(0.0, wish = Wish(Weather.Smoke, 20.0, .7)),
        )
    }
}
