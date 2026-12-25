package zone.disinfo.wx.sheet

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.SheetPaper
import zone.disinfo.wx.sheet.press.SheetPictures
import zone.disinfo.wx.sheet.press.SheetPress
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * Every setting that is in the app, whichever they are: read to its last part but the dots of its pictures, which no reader here knows, and printed by the app's own press through two days of July and two of January, on the
 * window of a large phone and on a chip of paper that counts what lies on it.
 */
class SheetPacksTest {
    private val folder = File("src/main/assets/sheets")

    /** The size of a picture is true, its dots are grey. */
    private class Plain(file: ByteArray) : SheetPictures {
        private val parts = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).getInt(12).let { JSONObject(String(file, 16, it)) }.getJSONArray("parts")

        override fun read(file: ByteArray, part: Int, shrink: Int): Dots {
            val w = parts.getJSONObject(part).getInt("w") / shrink
            val h = parts.getJSONObject(part).getInt("h") / shrink
            return Dots(w, h, ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()).apply { while (hasRemaining()) putInt(-0x7f7f80); flip() })
        }
    }

    @Test
    fun everySettingIsPrintedThroughSummerAndWinterWithinTheMemoryOfAPhone() {
        val lands = checkNotNull(folder.list()).filter { it.endsWith(".sheets") }.sorted()
        assertTrue(lands.isNotEmpty())
        for (name in lands) SheetPaper().use { paper ->
            val bytes = File(folder, name).readBytes()
            SheetReader.open(bytes, name, Plain(bytes)).use { pack ->
                for (light in pack.table.lights) for (tall in listOf(false, true)) light.cuts(tall)?.let(pack::cuts)
                val seat = SheetCamera.place(PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 85.9), pack)
                var most = 0L
                for (hours in listOf(JULY, JANUARY)) {
                    val told = SheetHours(hours, 40.0)
                    val press = pack.press(object : SheetMind {
                        override fun state(hour: Float) = told.state(hour)
                        override fun place(width: Int, height: Int) = seat.place
                    }, Executor { it.run() }) {} as SheetPress
                    press.open()
                    var hour = 0f
                    var step = 0
                    while (hour < 47) {
                        var tries = 0
                        while (!press.printBetween(hour, (step++).toDouble(), 824, 1784)) {
                            press.work()
                            assertTrue("$name has no picture of $hour", tries++ < 2000)
                        }
                        repeat(3) { press.work() }
                        most = maxOf(most, press.bytes)
                        assertTrue("$name takes ${press.bytes} bytes at $hour", press.bytes < LIMIT)
                        pack.strip(told.state(hour))?.let { assertTrue(it.sky.isNotEmpty()) }
                        hour += 1.3f
                    }
                    paper.lose()
                }
                // On the chip lies what the press says; the window's own canvas is not of the paper.
                println("$name: at most ${paper.most / 1_000_000} MB on the chip, ${most / 1_000_000} with the canvas of the window")
                assertTrue("$name: ${paper.most}", paper.most < LIMIT)
            }
        }
    }

    /** One that no place would ever get has no business in the app; and one without a line of its own on the strip should have it drawn. */
    @Test
    fun everySettingIsOneThatPlacesHave() {
        val list = checkNotNull(SheetCatalogue.read(File(folder, SheetCatalogue.FILE).readText())).entries.map { it.land }
        assertEquals(emptyList<String>(), list - Setting.entries.map { it.land }.toSet())
        assertEquals(emptyList<String>(), list - SheetSkyline.lands)
    }

    private companion object {
        const val LIMIT = 120_000_000L

        fun two(vararg of: Pair<Int, HourSky>, day: Int, light: DayLight) = Hours.of(5.0, of.flatMap { (n, sky) -> List(n) { sky } }, listOf(light), listOf(MoonNight(.5, 19.0, 30.0)), day = day)

        val JULY = two(
            8 to HourSky(Weather.Clear, .1, 6.0, 75.0), 4 to HourSky(Weather.Thunder, .9, 25.0, 70.0), 6 to HourSky(Weather.Few, .4, 9.0, 65.0), 8 to HourSky(Weather.Fog, .7, 2.0, 60.0), 6 to HourSky(Weather.Rain, .95, 12.0, 60.0),
            8 to HourSky(Weather.Heat, .5, 3.0, 99.0), 8 to HourSky(Weather.Wind, .6, 28.0, 75.0), day = 200, light = DayLight(5.8, 20.6),
        )
        val JANUARY = two(
            4 to HourSky(Weather.Overcast, .7, 9.0, 34.0), 8 to HourSky(Weather.Snow, .7, 14.0, 26.0), 14 to HourSky(Weather.Snowy, .3, 5.0, 20.0), 8 to HourSky(Weather.Clear, .1, 6.0, 40.0), 6 to HourSky(Weather.Ice, .6, 8.0, 31.0),
            8 to HourSky(Weather.Drizzle, .5, 7.0, 38.0), day = 15, light = DayLight(7.3, 16.9),
        )
    }
}
