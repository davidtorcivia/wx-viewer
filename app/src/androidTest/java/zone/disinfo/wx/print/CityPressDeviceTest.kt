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
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityCatalogue
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.QuickPack
import zone.disinfo.wx.city.press.AssetStock
import zone.disinfo.wx.city.press.CameraScene
import zone.disinfo.wx.city.press.CityMind
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Company
import zone.disinfo.wx.city.press.PageLayout
import zone.disinfo.wx.city.press.PlaneShelf
import zone.disinfo.wx.city.press.PressChip
import zone.disinfo.wx.city.press.PressHand
import zone.disinfo.wx.city.press.PressLay
import zone.disinfo.wx.city.press.PressMoment
import zone.disinfo.wx.city.press.PressPage
import zone.disinfo.wx.city.press.PressPrograms
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.deviceArtifactDirectory

/**
 * Boston out of its pack on a real device: the chance of the chip to the last bit, six moments held against the prints of the web press, and how
 * long everything takes. New York, Atlanta and Los Angeles are printed for what only they ask of a chip. And the proving city, which has clouds of its own, fronts and windows one by one, so that both long texts of the last
 * pass run on a chip. Run by scripts/run-press-device.sh, in the press lane; the prints and the times are saved with it.
 */
@RunWith(AndroidJUnit4::class)
class CityPressDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val planes get() = File(context.cacheDir, "city-press-test")

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    /** One city as an app would hold it. [bare]: 412 x 725 dp from the corner of the drawing with the land so far to the side, without words, as the web press printed every city but Boston. */
    private inner class Boston(private val workers: ExecutorService, bytes: ByteArray = context.assets.open("cities/door.pack").use { it.readBytes() }, bare: Float? = null, quick: QuickPack? = null) : AutoCloseable {
        val pack: CityPack
        val numbers: CityNumbers
        val shelf: PlaneShelf
        private val mind: CityMind
        private var moment = PressMoment(0.0)

        init {
            pack = CityPack.open(bytes, CityStore.sha256(bytes), quick)
            numbers = CityNumbers.of(pack)
            shelf = PlaneShelf(pack, numbers, planes)
            mind = CityMind(numbers, numbers.example(), Company.Story, shelf.weights)
        }

        /** The window of the stored prints: 412 x 725 dp, with the words, the number and the strip of the web page. */
        private val page = if (bare != null) PressPage(PressLay(W, H, 0f, 0f, 2f, bare), null, null, null, null, 412.0) else PageLayout.place(PressWindow(412.0, 725.0, 2.0, 172.0, 46.22, 605.0, 200.68 / 116, 116.0), CameraScene.of(numbers, numbers.example(), Company.Story)).page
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

    /** Nothing but a context: what is to be done there is done by the test. */
    private object Bare : ScenePress {
        override fun open() = Unit
        override fun work() = false
        override fun print(hour: Float, step: Int, width: Int, height: Int) = false
        override fun spare() = Unit
    }

    /** One dot for every question, its red, green and blue the 24 bits of the answer. The values are those of the web press; ChanceTest has them too. */
    @Test
    fun theChanceOfTheChipIsThatOfTheWebPress() {
        val places = listOf(
            listOf(0, 0, 0) to 0, listOf(1, 0, 0) to 2121476, listOf(0, 1, 0) to 4608125, listOf(-1, -1, 1) to 8053950, listOf(17, -43, 4) to 6180258,
            listOf(1000, 2000, 32) to 16083257, listOf(-70000, 3, 91) to 8373569,
        )
        // x, y and 0 for n2, x and 1 for vn.
        val between = listOf(
            floatArrayOf(.5f, .5f, 0f) to .30957884, floatArrayOf(3.25f, -7.75f, 0f) to .55050157, floatArrayOf(-12.3f, 40.9f, 0f) to .74151463,
            floatArrayOf(0f, 0f, 1f) to .69724667, floatArrayOf(.5f, 0f, 1f) to .48018977, floatArrayOf(-3.3f, 0f, 1f) to .66119165, floatArrayOf(145.2f, 0f, 1f) to .52003893,
        )
        val text = PressPrograms.HEAD + PressPrograms.CHANCE + """uniform ivec3 places[7];
uniform vec3 between[7];
out vec4 o;
void main() {
  int i = int(gl_FragCoord.x); vec3 b = between[i];
  float f = gl_FragCoord.y < 1. ? hc(places[i].xy, places[i].z) : b.z < .5 ? n2(b.xy) : vn(b.x);
  uint v = uint(f*16777216.); o = vec4(float(v >> 16), float(v >> 8 & 255u), float(v & 255u), 255.)/255.;
}
"""
        LiveStage.open { Bare }.use {
            val chip = PressChip().apply { open() }
            val program = chip.program("chance", PressPrograms.WHOLE, text)
            chip.finish(program)
            GLES30.glUniform3iv(program.at("places"), places.size, places.flatMap { it.first }.toIntArray(), 0)
            program.three("between", between.flatMap { it.first.toList() }.toFloatArray(), between.size)
            chip.aim(chip.sheet(places.size, 2))
            chip.draw()
            val bytes = ByteBuffer.allocateDirect(places.size * 2 * 4)
            GLES30.glReadPixels(0, 0, places.size, 2, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, bytes)
            chip.check("chance")
            fun dot(x: Int, y: Int) = (0..2).fold(0) { v, k -> v shl 8 or (bytes.get((y * places.size + x) * 4 + k).toInt() and 255) }
            say("chance: ${places.indices.map { dot(it, 0) }} between: ${between.indices.map { dot(it, 1) / 16777216.0 }}")
            // Whole numbers: the same on every chip, to the last bit.
            assertEquals(places.map { it.second }, places.indices.map { dot(it, 0) })
            // Between them a chip may round its own way.
            between.forEachIndexed { i, (_, value) -> assertEquals("between $i", value, dot(i, 1) / 16777216.0, 1e-5) }
        }
    }

    @Test
    fun theChipPrintsBostonAsTheWebPressDoes() = prints("boston", MOMENTS) { Boston(it) }

    /** Its first and its last moment need the longer text of the last pass, the second the shorter one: the hand goes from one to the other and back. */
    @Test
    fun theChipPrintsCloudsFrontsAndWindowsAsTheWebPressDoes() {
        val bytes = instrumentation.context.assets.open("press/proving.pack").use { it.readBytes() }
        prints("proving", PROVING) { Boston(it, bytes, bare = .5f) }
    }

    /** What the later engines brought: strokes and shafts of rain, a low sun in a wet street, steam. */
    @Test
    fun theChipPrintsTheStormOfNewYorkAsTheWebPressDoes() = city("ny", 0f, listOf(3.0, 29.0).map { "h%02.0f".format(Locale.ROOT, it) to PressMoment(it) })

    /** A lamp lights the porch from behind a window, and those who sit there throw a shadow. */
    @Test
    fun theChipPrintsTheLampOfAtlantaAsTheWebPressDoes() = city("atl", 1f, listOf("h08" to PressMoment(8.0)))

    /** Seams of flats, lamps in the fog of a valley, snow that lies on the far range alone. */
    @Test
    fun theChipPrintsLosAngelesAsTheWebPressDoes() = city("la", 1f, listOf("h05" to PressMoment(5.0), "snow-12" to PressMoment(0.0, wish = Wish(Weather.Snow, 12.0, .7))))

    private fun city(city: String, slide: Float, moments: List<Pair<String, PressMoment>>) {
        val bytes = context.assets.open("cities/$city.pack").use { it.readBytes() }
        prints(city, moments) { Boston(it, bytes, bare = slide) }
    }

    /** Each of the [moments] must be as near to the stored print of it as [MEAN] and [SQUARE] say. */
    private fun prints(city: String, moments: List<Pair<String, PressMoment>>, open: (ExecutorService) -> Boston) {
        planes.deleteRecursively()
        val workers = PlaneShelf.workers()
        val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        try {
            open(workers).use { boston ->
                LiveStage.open { boston.press }.use { stage ->
                    stage.window(reader.surface, W, H)
                    val far = ArrayList<String>()
                    for ((name, moment) in moments) {
                        boston.turnTo(moment)
                        stage.shown(boston, name, reader)
                        // Those that were drawn before must all have arrived and gone.
                        GLES30.glFinish()
                        Thread.sleep(100)
                        reader.empty()
                        assertTrue(stage.draw(0f, -1) == Drawn.Shown)
                        val printed = checkNotNull(picture(reader)) { "nothing arrived for $name" }
                        File(deviceArtifactDirectory(context), "$city-$name.png").outputStream().use { printed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val want = instrumentation.context.assets.open("press/$city-$name.webp").use(BitmapFactory::decodeStream)
                        val (mean, worst) = difference(printed, want)
                        say("$city $name: mean %.3f, worst square %.2f of 255".format(mean, worst))
                        if (mean > MEAN || worst > SQUARE) {
                            far += "$name: mean $mean, worst square $worst"
                            tell("$city-$name", printed)
                        }
                    }
                    say("$city textures: ${boston.hand.chip.bytes} bytes, at most ${boston.hand.chip.most}")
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

    /** Every built-in city twice with nothing in the cache: first laid open, as the app reads it, then out of its pack alone. So the open one has no gain from code that the other warmed up. */
    @Test
    fun aCityLaidOpenStandsSoonerThanOutOfItsPack() {
        val assets = context.assets
        val cities = checkNotNull(CityCatalogue.read(assets.open("cities/catalogue.json").use { it.readBytes().decodeToString() })).entries.filter { it.around != null }
        assertTrue("no city", cities.isNotEmpty())
        val workers = PlaneShelf.workers()
        val sums = DoubleArray(2)
        try {
            for (entry in cities) {
                val took = listOf(true, false).map { open ->
                    planes.deleteRecursively()
                    val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
                    val begun = System.nanoTime()
                    val bytes = assets.open("cities/${entry.city}.pack").use { it.readBytes() }
                    val quick = if (open) checkNotNull(QuickPack.of(entry.sha256) { assets.open("cities/${entry.city}${QuickPack.ENDING}") }) { "${entry.city} does not lie open" } else null
                    Boston(workers, bytes, .5f, quick).use { city ->
                        LiveStage.open { city.press }.use { stage ->
                            stage.window(reader.surface, W, H)
                            while (stage.draw(0f, -1) != Drawn.Shown) {
                                assertTrue("no picture of ${entry.city}", System.nanoTime() - begun < 120e9)
                                stage.work()
                                Thread.sleep(1)
                            }
                            GLES30.glFinish()
                            val first = (System.nanoTime() - begun) / 1e6
                            stage.shown(city, entry.city, reader)
                            first to (System.nanoTime() - begun) / 1e6
                        }
                    }.also { reader.close() }
                }
                say("${entry.city}: first living picture %.0f ms laid open, %.0f out of the pack; with everybody in it %.0f and %.0f".format(took[0].first, took[1].first, took[0].second, took[1].second))
                took.forEachIndexed { i, t -> sums[i] += t.first }
            }
        } finally {
            workers.shutdownNow()
        }
        assertTrue("laid open ${sums[0]} ms, out of the packs ${sums[1]} ms", sums[0] < sums[1])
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
        /** Before a front of light over the land; no cloud and no front; clouds and lit windows; rain far off; a change of weather halfway over the sheet. */
        val PROVING = listOf(3.0, 8.5, 17.0, 19.4, 22.5, 35.0).map { "h${"%04.1f".format(Locale.ROOT, it).removeSuffix(".0").replace('.', '_')}" to PressMoment(it) }
    }
}
