package zone.disinfo.wx.city.press

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/**
 * A day laid over a city. Both dresses are made for this test by the kit (proof/dress.js), none is to be shown: a lantern on the bank until one in the morning, somebody who walks by, in a coat when it is
 * cold, a shell in four drawings. Over the proving city it has fewer places for its inks than it needs, so that seven lie where another lies at other hours. Over Washington, where the usual company comes by
 * the weather, it sends that away. `values-dress-<city>.json.gz` is what the web press makes of them, from scripts/cities/kit_golden.js.
 */
class CityDressTest {
    private class Dressed(val name: String, val bytes: ByteArray) {
        val pack = CityPack.open(bytes, CityStore.sha256(bytes))
        val own = CityNumbers.of(pack)
        val file = checkNotNull(javaClass.getResourceAsStream("/dress-$name.dress")).readBytes()
        val dress = CityDress.of(CityPack.open(file, CityStore.sha256(file)), pack, own)
        val numbers = own.wearing(dress)
    }

    private val proving by lazy { Dressed("proving", File("src/androidTest/assets/press/proving.pack").readBytes()) }
    private val dc by lazy { Dressed("dc", PackKit.file("dc")) }

    @Test
    fun everyNumberOfADressedHourIsThatOfTheWebPress() {
        val web = WebValues()
        for (d in listOf(proving, dc)) {
            val told = web.told("dress-${d.name}")
            assertEquals("values of another dress", CityStore.sha256(d.file), told.getString("dress"))
            web.hold(d.name, d.bytes, d.numbers, told, dressed = true)
        }
        assertTrue("${web.wrong.size} are wrong:\n${web.wrong.take(60).joinToString("\n")}", web.wrong.isEmpty())
    }

    @Test
    fun whatTheDressSaysIsRead() {
        assertEquals("lantern", dc.dress.day)
        assertArrayEquals(doubleArrayOf(17.0, 1.0), dc.dress.quiet, 0.0)
        assertEquals(setOf("grille", "flag") to setOf("plant0"), dc.dress.stay to dc.dress.gone)
        assertEquals("they keep their numbers", dc.own.figures.map { it.name }, dc.numbers.figures.take(dc.own.figures.size).map { it.name })
        assertEquals(dc.own.inks, dc.numbers.inks.take(dc.own.inks.size))
        assertEquals(dc.own.figures.size, dc.numbers.dress!!.first)
        // Four places were free in the proving city. The other seven inks sit where somebody of its two sample days is printed, who is in no forecast.
        assertEquals(52 to 56, proving.own.inks.size to proving.numbers.inks.size)
        assertEquals(7, proving.dress.places.count { it <= 52 })
        assertEquals(setOf(38, 39, 40), proving.numbers.dress!!.shares.keys)
        assertTrue("one place has two of them", proving.numbers.dress!!.shares.values.any { it.size > 1 })
    }

    private val warmths = listOf(20.0, 60.0, 90.0)
    private val page = PressPage(PressLay(824, 1450, 0f, 0f, 2f, 1f), null, null, null, null)

    private fun hours(numbers: CityNumbers, weather: Weather, warmth: Double, dressed: (Double) -> Boolean) =
        Hours.of(0.0, List(48) { HourSky(weather, .7, null, warmth) }, listOf(DayLight(numbers.city.sunrise, numbers.city.sunset)), dressed = dressed)

    /** On a day that is not kept, the city that has a dress on is the city without one: everybody, every ink, the camera. */
    @Test
    fun undressedAllIsAsWithoutADress() {
        for (d in listOf(proving, dc)) for (weather in Weather.entries) {
            for (warmth in warmths) {
                val told = hours(d.own, weather, warmth) { false }
                val bare = CityCast(d.own)
                val cast = CityCast(d.numbers)
                fun List<Actor>.all() = map { listOf(it.figure, it.x, it.y, it.pose, it.flat, it.flip, it.bend, it.size) }
                for (h in 0..94) assertEquals("${d.name} $weather at ${h / 2.0}", bare.at(told, h / 2.0, Company.Weather).all(), cast.at(told, h / 2.0, Company.Weather).all())
                for (h in 0..23) assertEquals("near", bare.near(told, h.toDouble(), null, Company.Weather, 3.0, 47.0), cast.near(told, h.toDouble(), null, Company.Weather, 3.0, 47.0))
            }
            val told = hours(d.own, weather, 60.0) { false }
            val bare = CityMind(d.own, told)
            val mind = CityMind(d.numbers, told)
            val inks = d.own.inks.size
            for (h in listOf(3.0, 12.0, 19.5)) {
                val a = bare.frame(PressMoment(h, 9.0, true), page)
                val b = mind.frame(PressMoment(h, 9.0, true), page)
                for (y in 0 until PressFrame.PALETTE_HEIGHT) {
                    val most = if (y in INKS) inks + 1 else PressFrame.PALETTE_WIDTH
                    val row = y * PressFrame.PALETTE_WIDTH * 4
                    assertArrayEquals("${d.name} $weather at $h, row $y", a.palette.copyOfRange(row, row + most * 4), b.palette.copyOfRange(row, row + most * 4), 0f)
                }
                assertArrayEquals(a.wx1, b.wx1, 0f)
                assertArrayEquals(a.lp, b.lp, 0f)
                assertEquals(a.figures.map { it.figure to it.x }, b.figures.map { it.figure to it.x })
            }
        }
        // And its own two days know nothing of holidays, whatever anybody says.
        val own = proving.own.example().let { Hours(it.start, it.spells, it.days, temperatures = it.temperatures, story = it.story, dressed = { true }) }
        for (h in 0..47) assertEquals(CityCast(proving.own).at(own, h.toDouble(), Company.Story).map { it.figure }, CityCast(proving.numbers).at(own, h.toDouble(), Company.Story).map { it.figure })
    }

    @Test
    fun aDressNeverMovesTheCamera() {
        for (d in listOf(proving, dc)) {
            fun boxes(numbers: CityNumbers, dressed: Boolean) = CameraScene.of(numbers, hours(numbers, Weather.Clear, 60.0) { dressed }).boxes.map { Triple(it.name, it.flat, it.box.toList()) }
            assertEquals(boxes(d.own, false), boxes(d.numbers, true))
        }
    }

    private fun Dressed.names(hours: Hours, hour: Double) = CityCast(numbers).at(hours, hour, Company.Weather).map { numbers.figures[it.figure].name }.toSet()

    @Test
    fun theDayBeginsAndEndsWithTheHoursThatAreKept() {
        // The second day of the page is kept.
        val told = hours(dc.own, Weather.Clear, 60.0) { it >= 24 }
        assertEquals("the tree stands", setOf("flag", "grille", "plant0"), dc.names(told, 19.0) - setOf("two"))
        assertTrue("who walks the dogs in the evening does so today", "two" in dc.names(told, 19.0))
        assertEquals(setOf("flag", "grille", "lantern.post", "lantern.walk", "cat"), dc.names(told, 43.0))
        assertFalse("at noon the usual company is there, but not the tree", "plant0" in dc.names(told, 36.0))
        assertTrue("read" in dc.names(told, 36.0))
        // Quiet passes midnight, and so does the lantern; but the night before is not kept.
        val next = hours(dc.own, Weather.Clear, 60.0) { it < 24 + 3 }
        assertTrue("lantern.post" in dc.names(next, 24.5))
        assertEquals(setOf("flag", "grille"), dc.names(next, 25.5))
    }

    @Test
    fun theyAreDressedForTheWarmthAndHaveTheirWeather() {
        fun at(weather: Weather, warmth: Double, hour: Double) = dc.names(hours(dc.own, weather, warmth) { true }, hour).filter { it.startsWith("lantern") && it != "lantern.post" }
        assertEquals(listOf("lantern.walk"), at(Weather.Clear, 60.0, 19.0))
        assertEquals(listOf("lantern.coat"), at(Weather.Clear, 20.0, 19.0))
        assertEquals(listOf("lantern.rain"), at(Weather.Rain, 60.0, 19.0))
        assertEquals(emptyList<String>(), at(Weather.Thunder, 60.0, 19.0))
        assertEquals(listOf("lantern.shell"), at(Weather.Clear, 60.0, 21.5))
    }

    /** Somebody of the day is asked for before his hour, but never on a day that is not kept. */
    @Test
    fun whoComesSoonIsKnownBefore() {
        val first = dc.numbers.dress!!.first
        fun near(hour: Double, dressed: Boolean) = CityCast(dc.numbers).near(hours(dc.own, Weather.Clear, 60.0) { dressed }, hour, null, Company.Weather, 3.0, 47.0).filterKeys { it >= first }
        assertEquals(emptyMap<Int, Double>(), near(12.0, true))
        assertEquals(mapOf("lantern.post" to 1.0, "lantern.walk" to 2.0), near(16.0, true).mapKeys { dc.numbers.figures[it.key].name })
        assertEquals(emptyMap<Int, Double>(), near(16.0, false))
    }

    /** Two inks of one place are never called for together, at no hour, in no weather and warmth. */
    @Test
    fun nobodySitsOnAnother() {
        val worn = proving.numbers.dress!!
        for (weather in Weather.entries) for (warmth in warmths) {
            val told = hours(proving.own, weather, warmth) { true }
            for (q in 0 until 96) {
                val there = CityCast(proving.numbers).at(told, q / 4.0, Company.Weather).mapTo(HashSet()) { it.figure }
                for ((place, guests) in worn.shares) {
                    val called = guests.count { g -> g.figures.any { it in there } }
                    val host = there.any { place + 1 in proving.numbers.figures[it].inks && guests.none { g -> it in g.figures } }
                    assertTrue("place ${place + 1}, $weather at ${q / 4.0}", called + (if (host) 1 else 0) <= 1)
                }
            }
        }
    }

    private fun refused(what: String, why: Refusal, work: () -> Unit) {
        try {
            work()
        } catch (e: PackRefused) {
            return assertEquals("$what, ${e.message}", why, e.why)
        }
        fail("$what was taken")
    }

    private fun open(file: ByteArray, over: Dressed = proving) = CityDress.of(CityPack.open(file, CityStore.sha256(file)), over.pack, over.own)

    @Test
    fun aForeignABrokenAndANewerOneAreRefused() {
        val file = proving.file
        refused("the dress of another city", Refusal.Checksum) { open(file, dc) }
        fun table(change: JSONObject.() -> Unit) = PackKit.file(PackKit.table(file).apply(change).toString(), PackKit.body(file))
        assertNotNull(open(table { }))
        refused("one over another version", Refusal.Checksum) { open(table { getJSONObject("over").put("sha256", "0".repeat(64)) }) }
        refused("one that does not say over what", Refusal.Head) { open(table { remove("over") }) }
        refused("no checksum", Refusal.Head) { open(table { getJSONObject("over").put("sha256", "proving") }) }
        refused("one for a newer app", Refusal.Engine) { open(table { put("dress", CityPack.DRESS + 1) }) }
        refused("one for a newer press", Refusal.Engine) { open(table { put("engine", CityPack.ENGINE + 1) }) }
        refused("a city", Refusal.Head) { open(proving.bytes) }
        refused("a dress for a city", Refusal.Engine) { CityNumbers.of(CityPack.open(file)) }
        refused("a file that ends too soon", Refusal.Length) { open(file.copyOf(file.size - 9)) }
        // A block is only read when it is needed. That it is broken must be known before.
        refused("a broken block", Refusal.Damaged) { open(file.copyOf().also { it[it.size - 50] = (it[it.size - 50] + 1).toByte() }) }
    }

    @Test
    fun whatMakesNoSenseIsRefused() {
        val text = proving.dress.pack.text(CityNumbers.PART)
        fun take(change: JSONObject.() -> Unit) = CityDress.read(proving.dress.pack, JSONObject(text).apply(change).toString(), proving.own)
        fun no(what: String, why: Refusal = Refusal.Table, change: JSONObject.() -> Unit) = refused(what, why) { take(change) }
        fun JSONObject.ink(i: Int) = getJSONArray("inks").getJSONObject(i)
        fun JSONObject.person(i: Int) = getJSONArray("people").getJSONObject(i)
        take { }
        take { remove("quiet"); remove("stay"); remove("gone") }
        no("an ink in the place of the land") { ink(0).put("at", 3) }
        no("an ink behind all places") { ink(0).put("at", 251) }
        no("a place where nobody sits") { ink(0).put("at", 60) }
        no("an ink without a place", Refusal.Missing) { ink(0).remove("at") }
        no("the light of a room") { ink(0).put("as", "cast") }
        no("an ink called rain") { ink(0).put("key", "rain") }
        no("a second Ben") { getJSONArray("figs").getJSONObject(0).put("name", "ben") }
        no("a tree") { getJSONArray("figs").getJSONObject(0).put("kind", "plant").put("x", 1).put("y", 1).put("size", 1) }
        no("an ink that nobody has") { getJSONArray("figs").getJSONObject(0).put("ids", JSONArray("[64]")) }
        no("somebody who is not drawn") { person(0).put("who", "castle") }
        no("somebody in the air") { person(0).put("on", "castle") }
        no("somebody who comes in no weather", Refusal.Missing) { person(0).apply { remove("wx"); put("from", 17).put("to", 24) } }
        no("a weather nobody knows") { person(0).put("wx", JSONArray("[\"frogs\"]")) }
        no("half a quiet") { put("quiet", JSONArray("[17]")) }
    }

    /** The blocks of both lie on one shelf, each read from its own file. */
    @Test
    fun theShelfHasTheBlocksOfBoth() = shelf(proving.file).use { shelf ->
        val n = proving.numbers.figures
        assertEquals(n.size, shelf.weights.size)
        n.forEachIndexed { i, f ->
            val b = checkNotNull(shelf.figure(i)) { f.name }
            assertEquals(f.name, f.width * f.columns to f.height * f.rows, b.width to b.height)
            assertEquals("${f.name} weighs what was said", shelf.weights[i].toDouble(), b.bytes.toDouble(), b.bytes * .1)
        }
        assertEquals("far", proving.own.flats[0].name)
        assertNotNull(shelf.flat(1))
    }

    private fun shelf(file: ByteArray, refused: (PackRefused) -> Unit = { throw it }) =
        DressedShelf(PlaneShelf(CityPack.open(proving.bytes, CityStore.sha256(proving.bytes)), proving.own, null), proving.own, Dressing(open(file), proving.own, refused))

    /** One after the other, whether its part must be there or not: whoever asks gets nobody, the dress is refused, and the city gives all of its own. */
    @Test
    fun aBlockThatTheDressCannotGiveIsSaidToBeTheDresses() {
        val parts = PackKit.sections(PackKit.table(proving.file)).filter { it["type"] == "sheets" }
        assertTrue(parts.isNotEmpty())
        for (part in parts) for (must in 0..1) {
            // Six bytes of it are left, with a right checksum: it ends too early.
            val file = PackKit.spoilt(proving.file) { p, b -> if (p["id"] == part["id"]) b.copyOf(6).also { p.put("must", must) } else b }
            val refused = ArrayList<Refusal>()
            shelf(file) { refused += it.why }.use { shelf ->
                val blocks = PackKit.blocks(part)
                val first = proving.own.figures.size
                proving.numbers.figures.forEachIndexed { f, it ->
                    val isHit = f >= first && "people.${it.name}" in blocks
                    val before = refused.size
                    assertEquals("${part["id"]}, must $must: ${it.name}", !isHit, shelf.figure(f) != null)
                    assertEquals(it.name, if (isHit) 1 else 0, refused.size - before)
                }
            }
            assertTrue("${refused.toSet()}", refused.isNotEmpty() && refused.all { it == Refusal.Damaged })
        }
    }

    /** The small picture of a day is made anew when its look changes. A dress that brings nobody, and only takes a tree away, must change it too. */
    @Test
    fun theLookOfADaySaysWhatIsWorn() {
        val text = JSONObject(dc.dress.pack.text(CityNumbers.PART)).put("people", JSONArray()).put("figs", JSONArray()).put("inks", JSONArray()).put("gone", JSONArray("[\"plant0\"]")).apply { remove("quiet") }
        val worn = dc.own.wearing(CityDress.read(dc.dress.pack, text.toString(), dc.own))
        fun look(numbers: CityNumbers, isOn: Boolean) = CityDays.look(numbers, hours(numbers, Weather.Clear, 60.0) { isOn }, Company.Weather, 14, page.lay)
        assertEquals("on any other day it is that of the city", look(dc.own, false), look(worn, false))
        assertEquals(CityStore.sha256(dc.file), look(worn, true).dress)
        assertTrue(look(worn, true) != look(worn, false))
        assertTrue("and another dress is another look", look(proving.numbers, true).dress != look(worn, true).dress)
    }

    /** Somebody switches the days off while the picture stands still: whose ink lies in a place that two have must be asked again, though the light is the same. */
    @Test
    fun whoeverHasLentAPlaceGetsItBack() {
        val inks = proving.own.inks.size
        var hits = 0
        for (q in 0 until 96) {
            var isOn = true
            val told = hours(proving.own, Weather.Clear, 60.0) { isOn }
            fun CityMind.inks() = frame(PressMoment(q / 4.0, 9.0, true), page).palette.let { all -> INKS.flatMap { y -> (4 until (inks + 1) * 4).map { all[y * PressFrame.PALETTE_WIDTH * 4 + it] } } }
            val mind = CityMind(proving.numbers, told)
            val dressed = mind.inks()
            isOn = false
            val bare = CityMind(proving.numbers, told).inks()
            if (dressed != bare) hits++
            assertEquals("off at ${q / 4.0}", bare, mind.inks())
            isOn = true
            assertEquals("and on again", dressed, mind.inks())
        }
        assertTrue("nobody has lent a place at any hour", hits > 0)
    }

    private companion object {
        /** Rows of the palette with a dot for each ink. */
        val INKS = setOf(0, 1, 2, 5, 6)
    }
}
