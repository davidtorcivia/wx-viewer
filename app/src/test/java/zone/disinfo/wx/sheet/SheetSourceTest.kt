package zone.disinfo.wx.sheet

import android.graphics.Bitmap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayAt
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.Strokes
import zone.disinfo.wx.sheet.press.SheetKit
import zone.disinfo.wx.sheet.press.SheetPaper

/** A small land through the door that the page uses: finished pictures, the press, another hour, another weather, the days, and gone again. The chip is of paper. */
class SheetSourceTest {
    private val paper = SheetPaper()
    private val made = ArrayList<Pixels>()
    private val pictures = object : PictureCase {
        override fun read(file: ByteArray): Pixels? = null
        override fun bitmap(file: ByteArray): Bitmap? = null
        override fun bitmap(picture: Pixels): Bitmap = noBitmap().also { synchronized(made) { made += picture } }
        override fun file(picture: Pixels) = ByteArray(0)
    }
    private val page = CityPage()
    private var woken = 0
    private val open = ArrayList<SheetSource>()
    private var opened = 0

    @After
    fun close() {
        open.forEach { it.close() }
        paper.close()
    }

    /** From noon: six clear hours, four of rain, a night. */
    private fun told(first: Weather = Weather.Clear) = CityForecast(
        Hours.of(12.0, List(6) { HourSky(first, .1, 5.0, 70.0) } + List(4) { HourSky(Weather.Rain, .6, 12.0, 60.0) } + List(38) { HourSky(Weather.Clear, 0.0, 4.0, 60.0) }, listOf(DayLight(6.0, 20.0)), day = 200),
        days = listOf(DayAt(20_000, 0), DayAt(20_001, 24), DayAt(DayAt.EVE, 47)),
    )

    private fun source(file: ByteArray = SheetKit.sample()) = SheetSource("sample", 40.0, { opened++; SheetKit.open(file) }, page, { told() }, pictures).also { open += it }

    private fun window(width: Double = 412.0, height: Double = 892.0, foot: Double = height - 140) = measure { PressWindow(width, height, 2.0, 172.0, 46.0, foot, 1.612, 78.88) }

    private fun ScenePress.whole(hour: Float = 0f, step: Double = 0.0, width: Int = W, height: Int = H) {
        until("no picture of $hour") {
            work()
            printBetween(hour, step, width, height)
        }
    }

    private fun until(what: String, isDone: () -> Boolean) {
        val end = System.nanoTime() + 60_000_000_000
        while (!isDone()) {
            check(System.nanoTime() < end) { what }
            Thread.sleep(1)
        }
    }

    @Test
    fun beforeThePageHasASizeThereIsNoPictureAndNoFault() {
        val s = source()
        assertTrue(s.fills)
        assertNull(s.still(s.still(0f)))
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        repeat(3) { press.work() }
        assertFalse(press.print(0f, 0, W, H))
        assertNull(page.sheet)
        assertTrue(page.printed.isNaN())
        woken = 0
        page.measure = window()
        assertTrue("whoever sleeps is woken", woken > 0)
        press.whole()
        assertNotNull(page.sheet)
        assertSame(page.sheet, page.scene)
        assertEquals(0f, page.printed, 0f)
        assertEquals("one pack for all", 1, opened)
    }

    /** Asked with the checksum of the file that was opened, once, and never before that is open. */
    @Test
    fun theDressIsAskedForOnceWithTheOpenPack() {
        val asked = ArrayList<String>()
        val s = SheetSource("sample", 40.0, { SheetKit.open(SheetKit.sample()) }, page, { told() }, pictures, dress = { asked += it; SheetDress("") { error("read before an hour is dressed") } }).also { open += it }
        assertEquals(0, asked.size)
        page.measure = window()
        s.still(s.still(0f))
        s.still(s.still(7f))
        s.press({ it.run() }) {}.run { open(); whole() }
        assertEquals(listOf("sha"), asked)
    }

    @Test
    fun theFirstPictureFillsTheWindowAndChangesWithTheHour() {
        val s = source()
        page.measure = window()
        val first = s.still(0f)
        s.still(first)
        val picture = synchronized(made) { made.first() }
        assertEquals("the shape of the window", 412.0 / 892, picture.width.toDouble() / picture.height, .01)
        assertEquals(first, s.still(.1f))
        val rain = s.still(7f)
        assertNotEquals(first, rain)
        page.wish = Wish(Weather.Snow, 12.0, .7)
        val snow = s.still(7f)
        assertNotEquals(rain, snow)
        assertEquals("under a chosen weather its own clock counts", snow, s.still(9f))
        assertNotNull(s.still(snow))
        page.wish = null
        assertEquals(rain, s.still(7f))
        page.forecast = told(Weather.Snow)
        assertNotEquals("another forecast is another picture", rain, s.still(7f))
        val all = (1..40).map { s.still(it / 1f) }
        assertNull("an old look is forgotten", s.still(first))
        assertNotNull(s.still(all.last()))
    }

    /** The dress of a day comes in by two words: its bytes, and a yes or no for every hour. */
    @Test
    fun aKeptHourWearsTheDressAfterTheFirstPicture() {
        val kit = SheetKit().apply { picture(20, 20, 0xff4020ff.toInt()) }
        val dress = kit.file(fourth)
        var asked = 0
        val refused = ArrayList<Refusal>()
        // The days on the wall are made by another worker meanwhile.
        val here = Thread.currentThread()
        var last: Pixels? = null
        val mine = object : PictureCase by pictures {
            override fun bitmap(picture: Pixels): Bitmap = pictures.bitmap(picture).also { if (Thread.currentThread() === here) last = picture }
        }
        fun source(bytes: ByteArray) = SheetSource(
            "sample", 40.0, { SheetKit.open(SheetKit.sample()) }, page, { told() }, mine, dress = { SheetDress("", { refused += it.why }) { asked++; bytes } }, kept = { told -> assertEquals(12.0, told.hours.start, 0.0); { h -> h < 3 } },
        ).also { open += it }
        fun SheetSource.dot(hour: Float): String {
            assertNotNull(still(still(hour)))
            return checkNotNull(last).let { SheetKit.colour(it.dots[(it.height * 400 / 892) * it.width + it.width * 200 / 412]) }
        }
        page.measure = window()
        val s = source(dress)
        assertNotEquals("the first picture waits for no dress", "ff4020", s.dot(0f))
        assertEquals(0, asked)
        assertEquals("ff4020", s.dot(1f))
        assertNotEquals("and at four it is any day", "ff4020", s.dot(4f))
        assertEquals(1, asked)
        assertEquals(emptyList<Refusal>(), refused)
        s.close()
        val broken = source(dress.copyOf(40))
        broken.dot(0f)
        assertNotEquals("one that cannot be worn is none", "ff4020", broken.dot(1f))
        assertEquals("and whoever keeps it hears of it once", 1, refused.size)
    }

    private val fourth = SheetKit.json("""{"kind":"dress","land":"sample","day":"fourth","over":{"id":"sample","sha256":"sha"},"months":[7],"company":[{"id":"fourth.man","who":"woman","part":13,"at":[100,300,200,200],"step":3,"tint":0,"over":1}]}""")

    /** Its table is sound, and only when it is printed does it show that a picture is not. The land must not be blamed, and the dress must hear of it. */
    @Test
    fun aDressWithABrokenPictureIsRefusedWhenAFinishedPictureIsMade() {
        val dress = SheetKit().apply { picture(20, 20, 0xff4020ff.toInt()) }.file(fourth) { getJSONArray("parts").getJSONObject(0).put("len", 39) }
        val refused = ArrayList<Refusal>()
        val blamed = ArrayList<Refusal>()
        val s = SheetSource("sample", 40.0, { SheetKit.open(SheetKit.sample()) }, page, { told() }, pictures, dress = { SheetDress("", { synchronized(refused) { refused += it.why } }) { dress } }, kept = { { true } }).also { open += it }
        val scene = zone.disinfo.wx.print.PackScene(s) { blamed += it.why }
        page.measure = window()
        for (h in 0..3) assertNotNull(scene.still(scene.still(h.toFloat())))
        assertEquals(listOf(Refusal.Damaged), synchronized(refused) { refused.toList() })
        assertEquals(emptyList<Refusal>(), blamed)
    }

    /** The prints of the days stay on the page when a new forecast comes. They must know what was worn, or a dress that is switched off hangs there until tomorrow. */
    @Test
    fun aDayIsHungAgainWhenItsDressGoesOrComes() {
        val dress = SheetKit().apply { picture(20, 20, 0xff4020ff.toInt()) }.file(fourth)
        var isOn = true
        // The day at the end of the page is not kept, so its print need not change.
        val s = SheetSource("sample", 40.0, { SheetKit.open(SheetKit.sample()) }, page, { told() }, pictures, dress = { SheetDress("d1", { throw it }) { dress } }, kept = { { h -> isOn && h < 46 } }).also { open += it }
        page.measure = window()
        val press = s.press({ it.run() }) {}
        press.open()
        press.whole()
        fun worn(day: Long) = page.prints[day]?.look?.dress
        fun both(day: Long) = page.prints[day]?.look?.copy(dress = null)
        until("the days are not dressed: ${page.prints.mapValues { it.value.look.dress }}") { page.prints.size == 3 && worn(20_000) == "d1" && worn(20_001) == "d1" }
        assertNull(worn(DayAt.EVE))
        val before = page.prints.toMap()
        isOn = false
        page.forecast = told()
        press.whole(1f)
        until("the dress still hangs there") { worn(20_000) == null && worn(20_001) == null }
        assertEquals("nothing else is other than it was", before.getValue(20_000).look.copy(dress = null), both(20_000))
        assertSame(before[DayAt.EVE], page.prints[DayAt.EVE])
        isOn = true
        page.forecast = told()
        press.whole(2f)
        until("it does not come back") { worn(20_000) == "d1" && worn(20_001) == "d1" }
    }

    /** On a phone without a press the days may be printed just before the first picture stands, and until then no dress is read. Such a print must not be filed as dressed, or it would hang there bare for good. */
    @Test
    fun aPrintMadeWithoutTheDressIsNotFiledAsDressed() {
        val dress = SheetKit().apply { picture(20, 20, 0xff4020ff.toInt()) }.file(fourth)
        val here = Thread.currentThread()
        val printed = CountDownLatch(1)
        val stands = CountDownLatch(1)
        val slow = object : PictureCase by pictures {
            override fun bitmap(picture: Pixels): Bitmap {
                // The first picture stands between the print of the first day and its filing.
                if (Thread.currentThread() === here) printed.await(60, TimeUnit.SECONDS)
                else if (printed.count > 0) {
                    printed.countDown()
                    stands.await(60, TimeUnit.SECONDS)
                }
                return pictures.bitmap(picture)
            }
        }
        val s = SheetSource("sample", 40.0, { SheetKit.open(SheetKit.sample()) }, page, { told() }, slow, dress = { SheetDress("d1", { throw it }) { dress } }, kept = { { true } }).also { open += it }
        page.measure = window()
        assertNotNull(s.still(s.still(0f)))
        stands.countDown()
        until("the days do not hang") { page.prints.size == 3 }
        assertEquals("the first is bare, and those after it are not", listOf(1, 2), page.prints.values.groupBy { it.look.dress }.let { listOf(it[null]?.size, it["d1"]?.size) })
    }

    /** What the letters ask of the first hour is read before the page has the land, and that of every other hour by a worker soon after, with a press or without one: the page itself never waits for it. */
    @Test
    fun whatTheLettersAskIsReadBeforehand() {
        page.measure = window()
        for (isPressed in listOf(true, false)) {
            val file = SheetKit.open(SheetKit.twoTrees())
            val s = SheetSource("sample", 40.0, { file }, page, { told() }, pictures).also { open += it }
            s.still(s.still(0f))
            assertTrue(file.smalls.isNotEmpty())
            val scene = checkNotNull(page.sheet)
            scene.inks(0f, null)
            if (isPressed) s.press({ it.run() }) {}.run { open(); whole() }
            until("the letters' ground is not read") { file.smalls.keys == file.table.lights.map { it.plate }.toSet() + 6 }
            for (h in 0..47) scene.inks(h.toFloat(), null)
            s.close()
            // One picture of the screen may still ask when the land has gone.
            for (h in 0..47) assertTrue(scene.inks(h.toFloat(), null).words != 0 || scene.isTopPale(h.toFloat(), null))
        }
    }

    @Test
    fun turningTheHourGoesFromPictureToPicture() {
        val s = source()
        page.measure = window()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        assertEquals(Moves.Nothing, press.moves)
        val scene = checkNotNull(page.sheet)
        // Slid to the rain and on into the night: every place between is printed at once or a moment later, by the same press.
        for (k in 0..60) press.whole(k / 5f, k.toDouble())
        assertEquals(12f, page.printed, 0f)
        press.whole(8f, 61.0)
        assertTrue("rain moves", press.moves == Moves.Falls || press.moves == Moves.Lives)
        assertSame("the page is the same", scene, page.sheet)
        page.wish = Wish(Weather.Clear, 12.0, .1)
        assertTrue("there is something new to print", press.work())
        press.whole(8f, 62.0)
        assertEquals(Moves.Nothing, press.moves)
    }

    /** As for a city: another forecast is printed where the last one was, and not for a moment is the glass without it. */
    @Test
    fun aNewForecastLaysNothingAnew() {
        val s = source()
        page.measure = window()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        fun at() = (page.sheet as SheetScene).lie.run { listOf<Any?>(scale, width, height, foot, place.left, place.top, place.width, place.height, place.foot, number?.left, number?.right, number?.top, number?.height) }
        val first = at()
        for (weather in listOf(Weather.Few, Weather.Overcast, Weather.Snow, Weather.Clear)) {
            val before = page.sheet
            page.forecast = told(weather)
            press.work()
            press.whole()
            assertTrue("$weather has come", before !== page.sheet)
            assertEquals("$weather", first, at())
        }
    }

    /** A finished picture can come over the living print of a page that only rests: when there is little memory, or when a new light needs plates that are not there yet. */
    @Test
    fun aFinishedPictureLiesWhereThePrintLies() {
        var most = 0.0
        for ((w, h) in listOf(360.0 to 640.0, 360.0 to 780.0, 384.0 to 832.0, 393.0 to 851.0, 412.0 to 725.0, 412.0 to 892.0, 430.0 to 932.0, 820.0 to 1180.0)) {
            val asked = ArrayList<Triple<SheetPlace, Int, Int>>()
            val here = Thread.currentThread()
            val s = SheetSource("sample", 40.0, {
                val pack = SheetKit.open(SheetKit.sample())
                object : SheetPack by pack {
                    // The days on the wall are made by another worker meanwhile.
                    override fun still(state: SheetState, place: SheetPlace, width: Int, height: Int) = pack.still(state, place, width, height).also { if (Thread.currentThread() === here) asked += Triple(place, width, height) }
                }
            }, page, { told() }, pictures).also { open += it }
            page.measure = window(w, h)
            assertNotNull(s.still(s.still(0f)))
            val print = (page.sheet as SheetScene).lie
            val (place, dotsWide, dotsHigh) = asked.single()
            // As the page hangs it: as large as the glass, in the middle, from its lower edge.
            val by = maxOf(w / dotsWide, h / dotsHigh)
            for (share in listOf(0.0, .25, .5, 1.0)) {
                val x = (dotsWide / 2.0 + (share - .5) * w / by) / dotsWide * place.width + place.left
                val y = (dotsHigh - (1 - share) * h / by) / dotsHigh * place.height + place.top
                most = maxOf(most, Math.abs(print.x(x) - share * w), Math.abs(print.y(y) - share * h))
            }
            s.close()
        }
        assertTrue("$most dp off", most < .05)
    }

    /** It was only to time the chip. Then the page must not think that there is a print. */
    @Test
    fun aPictureThatNobodySawIsNoPrint() {
        page.measure = window()
        val press = source().press({ it.run() }) {}
        press.open()
        press.whole()
        assertEquals(0f, page.printed, 0f)
        press.unseen()
        assertTrue(page.printed.isNaN())
    }

    @Test
    fun strokesFallOverAStillWhereRainFalls() {
        val s = source()
        assertNull("nobody knows where yet", s.strokes(7f))
        page.measure = window()
        s.still(s.still(0f))
        assertNull(s.strokes(0f))
        val rain = checkNotNull(s.strokes(7f))
        assertEquals(1.0, rain.scale, 1e-6)
        assertFalse(rain.snows)
        assertEquals(Strokes.BY_DAY, rain.colour)
        page.wish = Wish(Weather.Rain, 1.0, .7)
        assertEquals("by night they are paler", Strokes.BY_NIGHT, checkNotNull(s.strokes(7f)).colour)
        page.wish = Wish(Weather.Snow, 12.0, .7)
        assertTrue(checkNotNull(s.strokes(0f)).snows)
        page.wish = Wish(Weather.Clear, 12.0, .1)
        assertNull(s.strokes(7f))
    }

    @Test
    fun theDaysAreHungAndHungAgainOnlyWhereTheyChanged() {
        val s = source()
        page.measure = window()
        val press = s.press({ it.run() }) {}
        press.open()
        press.whole()
        until("no days") { page.prints.size == 3 }
        val scene = checkNotNull(page.scene)
        assertNotNull(scene.hour(20_000))
        assertNull(scene.hour(7))
        // The strip lies over the foot of a day's picture, so that part is not printed; of the last hour all is seen.
        assertEquals(752f / 892, page.prints.getValue(20_001).share, .001f)
        assertEquals(1f, page.prints.getValue(DayAt.EVE).share, 0f)
        assertTrue(page.prints.values.all { it.printed })
        assertNotNull(scene.cut(0, 20_000, 1.1f, 412f, 892f))
        assertSame(scene.cut(0, 20_000, 1.1f, 412f, 892f), scene.cut(0, 20_000, 1.1f, 412f, 892f))
        val before = page.prints.toMap()
        // A little cloud makes another picture of today, and no other light: so tomorrow keeps the hour it had. The days hang one after another, the last hour first.
        page.forecast = told(Weather.Few)
        press.whole(1f)
        until("the first day is still the old one") { page.prints[20_000] !== before[20_000] }
        Thread.sleep(1500)
        assertSame(before[20_001], page.prints[20_001])
    }

    /** The chip has lost everything: the page falls back to the finished picture, which is still to be had, until another press has printed. */
    @Test
    fun aLostChipLeavesTheStill() {
        val s = source()
        page.measure = window()
        val press = s.press({ it.run() }) {}
        press.open()
        press.whole(7f)
        paper.lose()
        val next = s.press({ it.run() }) {}
        next.open()
        assertTrue("nothing of the press is on the glass", page.printed.isNaN())
        val still = s.still(7f)
        assertNotNull(s.still(still))
        assertNotNull("rain goes on falling over it", s.strokes(7f))
        next.whole(7f)
        assertEquals(7f, page.printed, 0f)
    }

    @Test
    fun aClosedLandHoldsNothingAndItsPressRefuses() {
        page.measure = window()
        val s = source()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        s.close()
        s.close()
        assertNull(page.sheet)
        assertTrue(page.printed.isNaN())
        woken = 0
        page.wish = Wish(Weather.Rain, 3.0)
        assertEquals("it no longer listens", 0, woken)
        assertThrows(PackRefused::class.java) { s.press({ it.run() }) {} }
        assertThrows(ChipRefused::class.java) { press.open() }
    }

    @Test
    fun aSlowThreadBringsNothingBack() {
        val s = source()
        page.measure = measure { s.close(); PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 78.88) }
        assertThrows(PackRefused::class.java) { s.still(s.still(0f)) }
        assertNull("a land that has gone is on the page", page.sheet)
    }

    @Test
    fun theNextLandOfTheSamePageIsNotTakenAwayByTheOldOne() {
        page.measure = window()
        val old = source().also { it.still(it.still(0f)) }
        val new = source().also { it.still(it.still(0f)) }
        val scene = page.sheet
        old.close()
        assertSame(scene, page.sheet)
        new.close()
        assertNull(page.sheet)
    }

    /** Without a chip nobody waits for a press that never prints, and what is seen is made finer. */
    @Test
    fun withoutAPressTheFinishedPictureGrowsFiner() {
        page.measure = window()
        val s = source()
        val first = s.still(0f)
        s.still(first)
        val rough = synchronized(made) { made.first().width }
        until("never finer") { s.still(0f) != first }
        s.still(s.still(0f))
        assertTrue(synchronized(made) { made.last().width } > rough)
    }

    private fun measure(window: () -> PressWindow) = object : CityPage.Measure {
        override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = error("this is no city")
        override fun window(number: Double) = window()
    }

    private companion object {
        const val W = 206
        const val H = 446

        /** Android's own class is hollow here, and has no door that a test may use. */
        fun noBitmap(): Bitmap = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null).let {
            it.javaClass.getMethod("allocateInstance", Class::class.java).invoke(it, Bitmap::class.java) as Bitmap
        }
    }
}
