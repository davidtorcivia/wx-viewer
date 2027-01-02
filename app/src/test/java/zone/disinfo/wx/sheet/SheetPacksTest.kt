package zone.disinfo.wx.sheet

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.abs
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
import zone.disinfo.wx.sheet.press.Amount
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.Kind
import zone.disinfo.wx.sheet.press.SheetFile
import zone.disinfo.wx.sheet.press.SheetHour
import zone.disinfo.wx.sheet.press.SheetMix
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
    fun everySettingIsPrintedThroughSummerAndWinterWithinTheMemoryOfAPhone() = printed(PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 85.9), 824, 1784, 1.3f)

    /** On the largest canvas that the app asks for. */
    @Test
    fun andOfATablet() = printed(PressWindow(800.0, 1280.0, 2.0, 200.0, 50.0, 1130.0, 1.612, 160.0), 1275, 2040, 3.1f)

    private fun printed(window: PressWindow, width: Int, height: Int, every: Float) {
        val lands = checkNotNull(folder.list()).filter { it.endsWith(".sheets") }.sorted()
        assertTrue(lands.isNotEmpty())
        for (name in lands) SheetPaper().use { paper ->
            val bytes = File(folder, name).readBytes()
            SheetReader.open(bytes, name, Plain(bytes)).use { pack ->
                for (light in pack.table.lights) for (tall in listOf(false, true)) light.cuts(tall)?.let(pack::cuts)
                val seat = SheetCamera.place(window, pack)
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
                        while (!press.printBetween(hour, (step++).toDouble(), width, height)) {
                            press.work()
                            assertTrue("$name has no picture of $hour", tries++ < 2000)
                        }
                        repeat(3) { press.work() }
                        most = maxOf(most, press.bytes)
                        assertTrue("$name takes ${press.bytes} bytes at $hour", press.bytes < LIMIT)
                        pack.strip(told.state(hour))?.let { assertTrue(it.sky.isNotEmpty()) }
                        hour += every
                    }
                    paper.lose()
                }
                // On the chip lies what the press says; the window's own canvas is not of the paper.
                println("$name $width x $height: at most ${paper.most / 1_000_000} MB on the chip, ${most / 1_000_000} with the canvas of the window")
                assertTrue("$name: ${paper.most}", paper.most < LIMIT)
            }
        }
    }

    private fun open(name: String): SheetFile = File(folder, name).readBytes().let { SheetReader.open(it, name, Plain(it)) }

    private fun lands() = checkNotNull(folder.list()).filter { it.endsWith(".sheets") }.sorted()

    /** What an hour is told to be is what is printed, in every month: by a light of that weather, or, where the library has not drawn one, under a closed sky. Whoever draws one takes it off the list. */
    @Test
    fun theWeatherThatIsToldIsPrintedInEveryMonth() {
        val under = sortedSetOf<String>()
        for (name in lands()) open(name).use { pack ->
            val land = name.substringBefore('.')
            val seat = SheetCamera.place(PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 85.9), pack)
            for (month in 1..12) for ((weather, kind) in listOf(Weather.Thunder to Kind.Storm, Weather.Snow to Kind.Snow, Weather.Fog to Kind.Fog, Weather.Smoke to Kind.Fog)) {
                val hours = Hours.of(12.0, List(8) { HourSky(weather, .8, 12.0, if (kind == Kind.Snow) 25.0 else 60.0) }, listOf(DayLight(6.5, 18.5)), day = month * 30 - 15)
                val m = pack.mix(SheetHour.of(SheetHours(hours, 40.0).state(1f)), seat.place)
                val kinds = m.weights.map { it.light.kind } + listOfNotNull(m.front?.light?.kind)
                // Banks of fog that lie under a clear sky are fog as well.
                val isBank = kind == Kind.Fog && m.wants().values.any { c -> c.sheet != null && c.whens.any { q -> q.amounts.any { (a, span) -> a == Amount.Fog && span.from > 0 } } }
                if (kind !in kinds && !isBank) {
                    assertEquals("$land $month $weather", setOf(Kind.Grey), kinds.toSet())
                    assertEquals("$land $month $weather casts a shadow", 0.0, m.clear, 1e-9)
                    under += "$land ${kind.word}" + if (land == "plains") " $month" else ""
                }
            }
        }
        assertEquals(sortedSetOf("alaska snow", "california snow", "florida snow", "hawaii snow", "south snow", "southwest snow", "plains storm 1", "plains storm 2", "plains storm 3", "plains storm 12"), under)
    }

    /**
     * Snow that lies leaves by day and by night and comes again: company never changes its light at once. Asked where a land has one light of snow for the sun; between two of them the front brings the nearer and the land is
     * then mixed of both, a small step of the land itself.
     */
    @Test
    fun nobodyChangesItsLightAtOnce() {
        for (name in lands()) open(name).use { pack ->
            val seat = SheetCamera.place(PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 85.9), pack).place
            for (sun in listOf(-14.0, 30.0)) for (month in listOf(1, 4)) for (goes in listOf(false, true)) {
                var last: Map<String, SheetMix.Lit>? = null
                for (i in 0..200) {
                    val white = (if (goes) 200 - i else i) / 200.0
                    val m = pack.mix(SheetHour(sun, false, null, null, 0.0, 0.0, 0.0, 0.0, 0.0, white, 0.0, .3, month, 1.0, 30.0, false, goes, 0.0, null, null), seat)
                    // Those of step 3 turn with the tree, on a beat.
                    val now = pack.table.company.filter { it.step < 3 && !it.ownInk && it.sheet != null }.associate { it.id to m.lit(it) }
                    last?.let { l -> for ((who, a) in now) l.getValue(who).let { b ->
                        val by = maxOf(abs(a.night - b.night), (0..2).maxOf { abs(a.tint[it] - b.tint[it]).toDouble() })
                        assertTrue("$name $who $month $sun $white: $by", by < .1)
                    } }
                    last = now
                }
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
