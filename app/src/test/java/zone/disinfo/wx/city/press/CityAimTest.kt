package zone.disinfo.wx.city.press

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit

/** The camera over a page that lies open, over every city of the kit that the app has. */
class CityAimTest {
    @get:Rule val temporary = TemporaryFolder()

    private val cities by lazy {
        PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }.map { e -> PackKit.file(e.city).let { b -> CityPack.open(b, CityStore.sha256(b)).use { it.city to CityNumbers.of(it) } } }
    }

    private fun window(number: Double = 1.731, words: Double = 172.0, width: Double = 412.0, height: Double = 892.0) = PressWindow(width, height, 2.0, words, 46.0, height - 120, number, 78.88)

    /** Two days of one weather bring the people who go out in it. */
    private fun scene(numbers: CityNumbers, weather: Weather) =
        CameraScene.of(numbers, Hours.of(8.0, List(48) { HourSky(weather, .7, null, 60.0) }, listOf(DayLight(numbers.city.sunrise, numbers.city.sunset))), Company.Weather)

    private fun Placed.place() = page.lay.run { listOf(width, height, x0, y0, dots, slide) }
    private fun Placed.seat() = listOf(numberLeft, numberRight, numberTop, numberHeight)

    private val sha = "a".repeat(64)

    /** Rain, a clear night, snow: the picture and the number stay to the dot. */
    @Test
    fun aNewForecastMovesNothing() {
        var wouldMove = 0
        for ((city, numbers) in cities) {
            val scenes = listOf(Weather.Clear, Weather.Rain, Weather.Snow, Weather.Overcast, Weather.Heat).map { scene(numbers, it) }
            val aim = CityAim()
            val first = aim.place(city, sha, window()) { scenes[0] }
            for (scene in scenes) {
                val now = aim.place(city, sha, window()) { scene }
                assertEquals(city, first.place(), now.place())
                assertEquals(city, first.seat(), now.seat())
            }
            if (scenes.map { PageLayout.place(window(), it).run { place() + seat() } }.distinct().size > 1) wouldMove++
        }
        assertTrue("cities that these forecasts would lay elsewhere, each by itself: $wouldMove", wouldMove > 0)
    }

    /** Words that need more room than there is push the number, and never the city. */
    @Test
    fun longerWordsMoveTheNumberAlone() {
        for ((city, numbers) in cities) {
            val scene = scene(numbers, Weather.Few)
            val aim = CityAim()
            val first = aim.place(city, sha, window()) { scene }
            val longer = aim.place(city, sha, window(words = 222.0)) { error("the camera does not look for a place again") }
            assertEquals(city, first.place(), longer.place())
            assertTrue("$city: the number is clear of the words", longer.numberTop!! >= 222)
            assertEquals("and stays there", longer.seat(), aim.place(city, sha, window(words = 222.0)) { scene(numbers, Weather.Snow) }.seat())
        }
    }

    /** A page is laid before its forecast says a hundred degrees; the next opening has that one from the start, and its remembered picture lies where this one ended. */
    @Test
    fun whatGrewOnAnOpenPageIsRememberedForTheNextOpening() {
        var stayed = 0
        for ((city, numbers) in cities) {
            val scenes = listOf(Weather.Clear, Weather.Rain, Weather.Snow, Weather.Heat).map { scene(numbers, it) }
            for (wide in listOf(window(number = 2.3), window(words = 222.0))) for (then in scenes) for (now in scenes) {
                val folder = temporary.newFolder()
                val aim = CityAim(folder)
                aim.place(city, sha, window()) { then }
                val grown = aim.place(city, sha, wide) { error("the camera does not look for a place again") }
                val best = PageLayout.place(wide, now)
                val next = CityAim(folder).place(city, sha, wide) { now }
                if (next.place() == best.place()) continue
                assertEquals(city, grown.place(), next.place())
                stayed++
            }
        }
        // Without the note every one of them would be laid where it is best, and so elsewhere than before.
        assertTrue("$stayed openings lie where the last one ended", stayed > 0)
    }

    @Test
    fun anotherGlassOrAnotherPackIsLaidAnew() {
        val (city, numbers) = cities.first()
        val scene = scene(numbers, Weather.Few)
        val aim = CityAim()
        val first = aim.place(city, sha, window()) { scene }
        val low = window(width = 360.0, height = 640.0)
        assertEquals(PageLayout.place(low, scene).place(), aim.place(city, sha, low) { scene }.place())
        assertEquals(first.place(), aim.place(city, sha, window()) { scene }.place())
        var asked = 0
        aim.place(city, "b".repeat(64), window()) { scene.also { asked++ } }
        assertEquals(1, asked)
    }

    /** The remembered picture is there first, so the next opening goes where that one was, unless it would be much worse there. */
    @Test
    fun theNextOpeningLiesWhereTheLastOneLay() {
        val weathers = listOf(Weather.Clear, Weather.Rain, Weather.Snow, Weather.Overcast, Weather.Heat)
        var stayed = 0
        for ((city, numbers) in cities) {
            val scenes = weathers.map { scene(numbers, it) }
            for (then in scenes) for (now in scenes) {
                val folder = temporary.newFolder()
                val last = CityAim(folder).place(city, sha, window()) { then }
                val best = PageLayout.place(window(), now)
                val next = CityAim(folder).place(city, sha, window()) { now }
                if (next.place() + next.seat() != best.place() + best.seat()) {
                    assertEquals("$city: there or where it is best, and nowhere between", last.place() + last.seat(), next.place() + next.seat())
                    stayed++
                }
                assertTrue("$city: ${next.look.cost} against ${best.look.cost}", next.look.cost <= best.look.cost + 4.0)
                assertEquals("another glass asks for nothing of it", PageLayout.place(window(height = 800.0), now).place(), CityAim(folder).place(city, sha, window(height = 800.0)) { now }.place())
                assertEquals("nor another pack", best.place(), CityAim(folder).place(city, "b".repeat(64), window()) { now }.place())
            }
        }
        println("openings that stay where the last one was: $stayed")
    }

    @Test
    fun aBrokenNoteIsNoPlace() {
        val (city, numbers) = cities.first()
        val scene = scene(numbers, Weather.Few)
        val best = PageLayout.place(window(), scene).place()
        val folder = temporary.newFolder()
        CityAim(folder).place(city, sha, window()) { scene }
        val file = folder.listFiles()!!.single()
        val whole = file.readBytes()
        for (bytes in listOf(ByteArray(0), ByteArray(300) { 7 }, whole.copyOf(whole.size - 9), whole.copyOf(5000), whole.copyOf().also { it[whole.size - 30] = 0x7f })) {
            file.writeBytes(bytes)
            assertEquals(best, CityAim(folder).place(city, sha, window()) { scene }.place())
        }
        // Where nothing can be written the page is laid all the same.
        assertEquals(best, CityAim(File(file, "no folder")).place(city, sha, window()) { scene }.place())
    }

    /** The camera's cost of a place that is given is that of the same place when it was found. */
    @Test
    fun aPlaceThatIsGivenIsWeighedAsOneThatIsFound() {
        for ((city, numbers) in cities) {
            val scene = scene(numbers, Weather.Rain)
            val found = PageLayout.place(window(), scene)
            val given = PageLayout.place(window(), scene, found.look)
            assertEquals(city, found.look.cost, given.look.cost, 1e-9)
            assertEquals(city, found.place() + found.seat(), given.place() + given.seat())
            assertEquals(city, found.look.lost, given.look.lost)
        }
    }
}
