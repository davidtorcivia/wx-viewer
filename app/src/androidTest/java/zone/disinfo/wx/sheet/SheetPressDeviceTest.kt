package zone.disinfo.wx.sheet

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.opengl.GLES30
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.deviceArtifactDirectory
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Drawn
import zone.disinfo.wx.print.LiveStage
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.sheet.press.SheetPress
import zone.disinfo.wx.sheet.press.SheetReader

/** The settings of the app on a real chip, through the door that the page uses. Run by scripts/run-press-device.sh, in the press lane; pictures and times are saved with it. */
@RunWith(AndroidJUnit4::class)
class SheetPressDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before
    fun onlyInThePressLane() = assumeTrue("Runs in the press lane: -e press true", InstrumentationRegistry.getArguments().getString("press") == "true")

    /** From five in the morning of a day in July: clear, a storm from two to five in the afternoon, clear again, and rain on the next morning. */
    private val hours = Hours.of(
        5.0,
        List(9) { HourSky(Weather.Clear, .1, 6.0, 80.0) } + List(3) { HourSky(Weather.Thunder, .9, 24.0, 70.0) } + List(14) { HourSky(Weather.Clear, .1, 5.0, 65.0) } + List(10) { HourSky(Weather.Rain, .6, 12.0, 60.0) },
        listOf(DayLight(5.9, 20.6)), listOf(MoonNight(.45, 19.0, 29.0)), day = 200,
    )

    private fun page() = CityPage().apply {
        measure = object : CityPage.Measure {
            override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = error("this is no city")
            override fun window(number: Double) = PressWindow(W / 2.0, H / 2.0, 2.0, 172.0, 46.0, H / 2.0 - 140, 1.612, 85.9)
        }
    }

    private fun source(page: CityPage, land: String = "plains", lat: Double = 39.0): SceneSource = Sheets.of(context).run {
        assertTrue("$land is not in the app", catalogue[land] != null)
        source(land, lat, page) { CityForecast(hours) }
    }

    /** The glass: what is printed is taken out of it as from a screen. */
    private class Glass(open: () -> ScenePress) : AutoCloseable {
        private val reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        val stage = LiveStage.open(open).apply { window(reader.surface, W, H) }

        /** Pictures that nobody takes would hold up the next ones. */
        private fun empty() {
            while (reader.acquireLatestImage()?.close() != null) Unit
        }

        /** Works until the hour is printed, as the loop does, and then until nothing more comes into it. */
        fun whole(hour: Float, step: Double = -1.0): Bitmap {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
            var quiet = 0
            while (quiet < 30) {
                empty()
                val drawn = stage.draw(hour, step)
                assertTrue("$hour: $drawn", (drawn == Drawn.Shown || drawn == Drawn.NotReady) && System.nanoTime() < end)
                quiet = if (stage.work() || drawn != Drawn.Shown || stage.hurries) 0 else quiet + 1
                Thread.sleep(2)
            }
            return print(hour, step)
        }

        fun print(hour: Float, step: Double): Bitmap {
            // Those that were drawn before must all have arrived and gone.
            GLES30.glFinish()
            Thread.sleep(50)
            empty()
            assertEquals(Drawn.Shown, stage.draw(hour, step))
            return checkNotNull(taken()) { "nothing arrived for $hour" }
        }

        private fun taken(): Bitmap? {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (System.nanoTime() < end) {
                reader.acquireLatestImage()?.use { image ->
                    val plane = image.planes[0]
                    val all = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
                    return Bitmap.createBitmap(all, 0, 0, image.width, image.height)
                }
                Thread.sleep(5)
            }
            return null
        }

        override fun close() {
            stage.close()
            reader.close()
        }
    }

    /** How many of a hundred dots are others: over the strip of hours, for under it the page has its own. */
    private fun changed(a: Bitmap, b: Bitmap): Double {
        var n = 0
        var all = 0
        for (y in 0 until a.height * 84 / 100 step 3) for (x in 0 until a.width step 3) {
            all++
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            if (intArrayOf(0, 8, 16).any { abs((p shr it and 255) - (q shr it and 255)) > 6 }) n++
        }
        return n * 100.0 / all
    }

    /** The mean of all dots, of 255. */
    private fun far(a: Bitmap, b: Bitmap): Double {
        var sum = 0.0
        var all = 0
        for (y in 4 until a.height * 84 / 100 step 5) for (x in 4 until a.width - 4 step 5) for (k in intArrayOf(0, 8, 16)) {
            sum += abs((a.getPixel(x, y) shr k and 255) - (b.getPixel(x, y) shr k and 255))
            all++
        }
        return sum / all
    }

    private fun save(name: String, b: Bitmap) = File(deviceArtifactDirectory(context), "sheet-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    private fun say(what: String) = Log.i("SheetPressDeviceTest", what)

    /** The finished picture comes first, then the press prints the same land in its place. */
    @Test
    fun aSheetOpensAndLives() {
        val page = page()
        val begun = System.nanoTime()
        fun took() = "%.0f ms".format((System.nanoTime() - begun) / 1e6)
        source(page).use { s ->
            val still = checkNotNull(s.still(s.still(7f)))
            say("a finished picture of the plains after ${took()}, ${still.width} x ${still.height}")
            assertNotNull("the page knows the land", page.scene)
            Glass { s.press(PLAIN) {} }.use { glass ->
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
                while (glass.stage.draw(7f, -1) != Drawn.Shown) {
                    assertTrue("no picture", System.nanoTime() < end)
                    glass.stage.work()
                    Thread.sleep(1)
                }
                GLES30.glFinish()
                say("the plains live after ${took()}")
                val printed = glass.whole(7f)
                save("plains-noon", printed)
                val far = far(printed, Bitmap.createScaledBitmap(still, W, H, true))
                say("press and finished picture are $far of 255 apart")
                assertTrue("$far apart", far < 6)
                assertEquals(7f, page.printed, 0f)
            }
        }
    }

    @Test
    fun rainAndWindMove() {
        source(page()).use { s ->
            Glass { s.press(PLAIN) {} }.use { glass ->
                // In the rain of the next morning, and in the storm, where the grass is bent too.
                for ((name, hour) in listOf("rain" to 28f, "storm" to 10.5f)) {
                    glass.whole(hour, 0.0)
                    assertTrue("$name: ${glass.stage.moves}", glass.stage.moves == Moves.Falls || glass.stage.moves == Moves.Lives)
                    var before = glass.print(hour, 1.0)
                    save(name, before)
                    for (step in 2..5) {
                        val now = glass.print(hour, step.toDouble())
                        val moved = changed(before, now)
                        say("$name, step $step: $moved of a hundred dots are others")
                        assertTrue("$name stands still at step $step", moved > .1)
                        before = now
                    }
                }
                assertNotNull("and strokes fall over a finished picture", s.strokes(28f))
            }
        }
    }

    @Test
    fun theHoursTurnFromPictureToPicture() {
        source(page()).use { s ->
            Glass { s.press(PLAIN) {} }.use { glass ->
                // One hour of the storm: at its height it is one picture, however long it stands.
                val pictures = listOf(7f, 10.5f, 15f, 19f, 28f).map { hour -> glass.whole(hour).also { save("plains-$hour", it) } }
                pictures.zipWithNext { a, b -> assertTrue("another hour is the same picture", changed(a, b) > 5) }
                // Slid through the evening by twenty minutes: everything there is laid already or comes with the finger, and no step of the light is a jump.
                var before = glass.whole(13f)
                var hour = 13f
                while (hour < 17f) {
                    hour += 1 / 3f
                    val now = glass.whole(hour)
                    assertTrue("from ${hour - 1 / 3f} to $hour the page jumps by ${far(before, now)}", far(before, now) < 25)
                    before = now
                }
            }
        }
    }

    /** With its context everything on the chip has gone. The finished picture is still to be had, and another press prints when there is a chip again. */
    @Test
    fun aLostChipGivesTheFinishedPicture() {
        val page = page()
        source(page).use { s ->
            val before = Glass { s.press(PLAIN) {} }.use { it.whole(7f) }
            try {
                LiveStage.open { throw ChipRefused("a test") }.close()
                throw AssertionError("a chip that refuses was opened")
            } catch (e: ChipRefused) {
                // The loop then shows what is asked for here.
            }
            val still = checkNotNull(s.still(s.still(7f)))
            assertTrue("the finished picture is another one", far(before, Bitmap.createScaledBitmap(still, W, H, true)) < 6)
            assertNotNull(s.strokes(28f))
            Glass { s.press(PLAIN) {} }.use { assertTrue("it comes back as it was", far(before, it.whole(7f)) < 1) }
        }
    }

    /** Every land through its storm, a night and a snow: textures, corners and the canvas of the window together. */
    @Test
    fun memoryStaysUnderTheLimit() {
        val told = SheetHours(hours, 40.0)
        for (entry in Sheets.of(context).catalogue.entries) {
            val bytes = context.assets.open("${SheetCatalogue.FOLDER}/${entry.file}").use { it.readBytes() }
            SheetReader.open(bytes, entry.sha256).use { pack ->
                val seat = SheetCamera.place(PressWindow(W / 2.0, H / 2.0, 2.0, 172.0, 46.0, H / 2.0 - 140, 1.612, 85.9), pack)
                var wish: Wish? = null
                val mind = object : SheetMind {
                    override fun state(hour: Float) = told.state(hour, wish)
                    override fun place(width: Int, height: Int) = seat.place
                }
                val press = pack.press(mind, PLAIN) {} as SheetPress
                var most = 0L
                Glass { press }.use { glass ->
                    for (hour in listOf(7f, 9.4f, 10.5f, 15f, 19f)) {
                        glass.whole(hour).let { if (hour == 7f || hour == 10.5f) save("${entry.land}-$hour", it) }
                        most = maxOf(most, press.bytes)
                    }
                    wish = Wish(Weather.Snow, 12.0, .7)
                    save("${entry.land}-snow", glass.whole(7f))
                    most = maxOf(most, press.bytes)
                }
                say("${entry.land}: at most ${most / 1_000_000} MB")
                assertTrue("${entry.land} takes $most bytes", most < LIMIT)
            }
        }
    }

    private companion object {
        const val W = 824
        const val H = 1784
        /** Aimed at are 70 MB; more than this it must never be. */
        const val LIMIT = 120_000_000L
        /** What the worker of the loop would do is done at once. */
        val PLAIN = Executor { it.run() }
    }
}
