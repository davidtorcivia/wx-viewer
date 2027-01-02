package zone.disinfo.wx.dress

import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PackServer
import zone.disinfo.wx.city.Refusal

/** When a dress is fetched, when it goes, and what a page is given. To this door a dress is bytes with a checksum: only the presses read it. */
class DressesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val folder by lazy { File(temporary.root, "dresses") }
    private var clock = at("2027-10-20T12:00", "America/New_York")
    private var online = true
    private var metered = false
    private val network = object : CityNetwork {
        override fun isOnline() = online
        override fun isMetered() = metered
    }
    private val nyc = DressBase(DressKind.City, "nyc", "a1".repeat(32))
    private val rockies = DressBase(DressKind.Land, "rockies", "b2".repeat(32))
    private val built = HashMap<String, ByteArray>()
    private val store by lazy { CityStore(folder, Dresses.MAX_BYTES, { clock }, { 1_000_000_000L }, ending = DressEntry.ENDING) }
    private val dresses by lazy { door() }

    private fun door() = Dresses({ built[it]?.inputStream() ?: throw FileNotFoundException(it) }, store, Dresses.fetcher("https://packs.test/dresses", store, network, server.client(), { clock }, {}), scope) { clock }

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun at(text: String, zone: String) = LocalDateTime.parse(text).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    private fun page(text: String, zone: String = "America/New_York") = PageHours(at(text, zone), ZoneId.of(zone))
    private fun bytes(seed: Int, size: Int = 30_000) = ByteArray(size).also { java.util.Random(seed.toLong()).nextBytes(it) }

    private fun line(over: DressBase, day: String, on: String, b: ByteArray, version: Int = 1): JSONObject = JSONObject().put("place", over.place).put("kind", over.kind.word).put("day", day)
        .put("on", JSONArray(on)).put("over", over.sha256).put("bytes", b.size).put("sha256", PackKit.sha(b)).put("version", version)

    /** The next list that is made. It is that of a later day than the one before only if its number says so. */
    private var serial = 1

    private fun list(vararg lines: JSONObject) = JSONObject().put("format", 1).put("serial", serial).put("dresses", JSONArray(lines.toList())).toString().toByteArray()

    private val halloween = bytes(1)
    private val thanksgiving = bytes(2)
    private val snow = bytes(3)

    private fun host(vararg lines: Pair<JSONObject, ByteArray>) {
        server.files["/dresses/dresses.json"] = list(*lines.map { it.first }.toTypedArray())
        for ((l, b) in lines) server.files["/dresses/${l["place"]}-${l["day"]}.${l["version"]}.${PackKit.sha(b).take(12)}.dress"] = b
    }

    private fun hostAll() = host(
        line(nyc, "halloween", """[{"on": "10-31"}]""", halloween) to halloween,
        line(nyc, "thanksgiving", """[{"nth": [11, 4, 4]}]""", thanksgiving) to thanksgiving,
        line(rockies, "christmas", """[{"on": "12-24"}, {"on": "12-25"}]""", snow) to snow,
    )

    private fun here() = folder.list().orEmpty().filter { it.endsWith(".dress") }.map { it.substringBefore('.') }.toSet()
    private fun asked() = server.asked.map { it.path.substringAfterLast('/').substringBefore('.') }

    /** Looks and waits until that is done: a clearing would wait for it too, so what is left of the scope's work is joined. */
    private fun look(shown: DressBase? = nyc, saved: List<DressBase> = emptyList(), by: Dresses = dresses) {
        by.look(shown, saved)
        quiet()
    }

    private fun quiet() = runBlocking { withTimeout(20_000) { while (scope.coroutineContext[Job]!!.children.any()) delay(2) } }

    @Test
    fun fourteenDaysBeforeItComesAndWhenTheDayIsOverItGoes() {
        hostAll()
        dresses.keep(true)
        clock = at("2027-10-16T01:00", "America/New_York")
        look()
        assertEquals("too early", emptySet<String>(), here())
        clock = at("2027-10-17T00:00", "America/New_York")
        look()
        assertEquals(setOf("nyc-halloween"), here())
        clock = at("2027-11-01T02:00", "America/New_York")
        look()
        assertEquals("somewhere it is still the 31st", setOf("nyc-halloween"), here())
        clock = at("2027-11-02T00:00", "America/New_York")
        online = false
        look()
        assertEquals("without a network too", emptySet<String>(), here())
        online = true
        clock = at("2027-11-11T00:00", "America/New_York")
        look()
        assertEquals(setOf("nyc-thanksgiving"), here())
        assertEquals("each once", listOf("nyc-halloween", "nyc-thanksgiving"), asked().filter { it != "dresses" })
    }

    @Test
    fun onlyForThePackThatIsInUse() {
        hostAll()
        dresses.keep(true)
        look(nyc.copy(sha256 = "00".repeat(32)))
        look(nyc.copy(kind = DressKind.Land))
        look(nyc.copy(place = "boston"))
        assertEquals(emptyList<String>(), asked().filter { it != "dresses" })
        look()
        assertEquals(setOf("nyc-halloween"), here())
        val page = page("2027-10-25T10:00")
        assertNotNull(dresses.of(nyc, page))
        assertNull(dresses.of(nyc.copy(sha256 = "00".repeat(32)), page))
    }

    @Test
    fun theSavedPlacesHaveTheirsToo() {
        hostAll()
        dresses.keep(true)
        clock = at("2027-12-20T12:00", "America/Denver")
        look(nyc, listOf(rockies, rockies))
        assertEquals(setOf("rockies-christmas"), here())
    }

    @Test
    fun aPageIsGivenTheFileAndItsHours() {
        hostAll()
        dresses.keep(true)
        look()
        val saturday = page("2027-10-30T22:00")
        val dress = dresses.of(nyc, saturday)!!
        assertEquals("halloween", dress.day)
        assertEquals(PackKit.sha(halloween), dress.sha256)
        assertArrayEquals(halloween, dress.read())
        assertEquals((2..25).toList(), (0..240).filter { dress.kept(saturday)(it.toDouble()) })
        assertNull("ten days are a page, and it is further off", dresses.of(nyc, page("2027-10-20T12:00")))
        assertNull("it is over", dresses.of(nyc, page("2027-11-01T00:00")))
        // The same hour on a phone elsewhere changes nothing: the zone is that of the place.
        assertEquals(true, PageHours(at("2027-10-31T00:00", "America/New_York"), ZoneId.of("America/New_York")).let { dresses.of(nyc, it)!!.kept(it)(0.0) })
    }

    @Test
    fun ofTwoDaysTheNearerOneIsWorn() {
        val eve = bytes(7)
        host(
            line(nyc, "newyear", """[{"on": "12-31"}, {"on": "01-01", "to": 3}]""", eve) to eve,
            line(nyc, "christmas", """[{"on": "12-24"}, {"on": "12-25"}]""", snow) to snow,
        )
        dresses.keep(true)
        clock = at("2027-12-23T12:00", "America/New_York")
        look()
        assertEquals(setOf("nyc-newyear", "nyc-christmas"), here())
        assertEquals("christmas", dresses.of(nyc, page("2027-12-23T12:00"))!!.day)
        assertEquals("christmas", dresses.of(nyc, page("2027-12-25T23:00"))!!.day)
        assertEquals("newyear", dresses.of(nyc, page("2027-12-26T00:00"))!!.day)
        // If the nearer one is not here, the page is not without one.
        store.of("nyc-christmas").forEach(store::drop)
        assertEquals("newyear", dresses.of(nyc, page("2027-12-23T12:00"))!!.day)
    }

    /** Some feasts have a file for each evening, and with the other days of its year a place has thirteen and more. */
    @Test
    fun aFeastOfManyEveningsChangesItsDressWithEachOfThem() {
        val names = (1..8).map { "hanukkah$it" } + listOf("solstice", "christmaseve", "christmas", "kwanzaa")
        val dates = (13..20).toList() + listOf(21, 24, 25, 26)
        host(*names.indices.map { i -> bytes(20 + i).let { line(nyc, names[i], """[{"dates": ["2027-12-${dates[i]}"], "from": 16}]""", it) to it } }.toTypedArray())
        dresses.keep(true)
        metered = true
        clock = at("2027-12-12T20:00", "America/New_York")
        look()
        assertEquals("all of them, also where it costs money", names.toSet(), here().map { it.removePrefix("nyc-") }.toSet())
        for (i in names.indices) {
            val day = page("2027-12-${dates[i]}T12:00")
            val noon = dresses.of(nyc, day)!!
            assertEquals(names[i], noon.day)
            assertArrayEquals(bytes(20 + i), noon.read())
            assertEquals((4..11).toList(), (0..240).filter { noon.kept(day)(it.toDouble()) })
            assertEquals("over at midnight", names.getOrNull(i + 1), dresses.of(nyc, page("2027-12-${dates[i] + 1}T00:00"))?.day)
        }
    }

    @Test
    fun switchedOffNothingIsFetchedAndNothingWorn() {
        hostAll()
        look()
        assertEquals("nobody has said yet whether they are wanted", 0, server.asked.size)
        dresses.keep(true)
        look()
        val page = page("2027-10-25T10:00")
        val worn = dresses.of(nyc, page)!!
        val before = dresses.arrived.value
        dresses.keep(false)
        assertNull("at once", dresses.of(nyc, page))
        assertTrue(dresses.arrived.value > before)
        quiet()
        assertEquals(emptySet<String>(), folder.list().orEmpty().toSet() - CityStore.ALLOWANCE)
        assertEquals(Refusal.Closed, assertThrows(PackRefused::class.java) { worn.read() }.why)
        val asked = server.asked.size
        look()
        assertEquals(asked, server.asked.size)
        dresses.keep(true)
        look()
        assertNotNull(dresses.of(nyc, page))
    }

    @Test
    fun aSwitchThatWasOffFromTheStartFindsNothingLeftBehind() {
        hostAll()
        dresses.keep(true)
        look()
        val next = door()
        next.keep(false)
        quiet()
        assertEquals(emptySet<String>(), here())
    }

    @Test
    fun aBrokenOneIsNotGivenAgainAndNotAskedForToday() {
        hostAll()
        dresses.keep(true)
        look()
        val page = page("2027-10-25T10:00")
        val dress = dresses.of(nyc, page)!!
        for (mild in listOf(Refusal.Big, Refusal.Closed)) dress.refuse(mild)
        assertNotNull("memory was short, or it was let go", dresses.of(nyc, page))
        dress.refuse(Refusal.Engine)
        assertNull(dresses.of(nyc, page))
        quiet()
        assertEquals(emptySet<String>(), here())
        val asked = server.asked.size
        look()
        look(by = door().also { it.keep(true) })
        assertEquals("nor by the next start", asked, server.asked.size)
    }

    @Test
    fun whatIsSpoiltOnTheWayIsNotTaken() {
        hostAll()
        server.files.keys.filter { it.contains("halloween") }.forEach { server.files[it] = bytes(9) }
        dresses.keep(true)
        look()
        assertEquals(emptySet<String>(), here())
        assertNull(dresses.of(nyc, page("2027-10-25T10:00")))
    }

    @Test
    fun whatIsSpoiltOnTheDiskIsNotGiven() {
        hostAll()
        dresses.keep(true)
        look()
        val page = page("2027-10-25T10:00")
        val dress = dresses.of(nyc, page)!!
        store.of("nyc-halloween").single().file.writeBytes(bytes(9))
        assertThrows(PackRefused::class.java) { dress.read() }
        assertNull(dresses.of(nyc, page))
        look()
        assertArrayEquals("fetched once more", halloween, dresses.of(nyc, page)!!.read())
    }

    @Test
    fun aNetworkThatCostsMoneyHasASmallAllowance() {
        val great = bytes(5, 900_000)
        val small = bytes(6, 200_000)
        host(line(nyc, "halloween", """[{"on": "10-31"}]""", great) to great, line(rockies, "halloween", """[{"on": "10-31"}]""", small) to small)
        metered = true
        dresses.keep(true)
        look(nyc, listOf(rockies))
        assertEquals(setOf("nyc-halloween"), here())
        metered = false
        look(nyc, listOf(rockies))
        assertEquals(setOf("nyc-halloween", "rockies-halloween"), here())
    }

    @Test
    fun aBuiltInOneNeedsNoNetworkAndANewerOneFromTheHostGoesBeforeIt() {
        built["dresses.json"] = list(line(nyc, "halloween", """[{"on": "10-31"}]""", halloween))
        built["nyc-halloween.dress"] = halloween
        online = false
        dresses.keep(true)
        look()
        val page = page("2027-10-25T10:00")
        assertArrayEquals(halloween, dresses.of(nyc, page)!!.read())
        val better = bytes(8)
        host(line(nyc, "halloween", """[{"on": "10-31"}]""", better, 2) to better)
        online = true
        look()
        assertArrayEquals(better, dresses.of(nyc, page)!!.read())
    }

    /** The list that counts counts alone: what was taken out of it is not found again in the other one. */
    @Test
    fun whatIsTakenOutOfTheListIsWornNoLonger() {
        built["dresses.json"] = list(line(nyc, "halloween", """[{"on": "10-31"}]""", halloween), line(nyc, "thanksgiving", """[{"nth": [11, 4, 4]}]""", thanksgiving))
        built["nyc-halloween.dress"] = halloween
        hostAll()
        dresses.keep(true)
        look()
        assertEquals(emptySet<String>(), here())
        val page = PageDress(dresses, page("2027-10-31T10:00"))
        val kept = page.kept(page.hours)
        assertEquals("halloween", page.wear(nyc)!!.day)
        assertTrue(kept(0.0))
        // It is the same day by another name, drawn anew, and never due together with the one before it.
        serial = 2
        val other = bytes(11)
        host(line(nyc, "hallowsnight", """[{"on": "10-31"}]""", other) to other)
        clock += 48 * 3_600_000
        val (arrived, answered) = dresses.arrived.value to dresses.answered.value
        look()
        assertFalse("nor on a page that is open", kept(0.0))
        assertTrue(dresses.arrived.value > arrived && dresses.answered.value > answered)
        assertEquals(setOf("nyc-hallowsnight"), here())
        assertEquals("hallowsnight", dresses.of(nyc, page.hours!!)!!.day)
        // The host gives nothing in its place: its file goes too, without a network as well.
        serial = 3
        host()
        clock += 48 * 3_600_000
        look()
        assertEquals(emptySet<String>(), here())
        assertNull(dresses.of(nyc, page("2027-10-31T10:00")))
    }

    @Test
    fun aHostThatIsBehindTheAppIsNotAsked() {
        serial = 4
        hostAll()
        serial = 5
        built["dresses.json"] = list(line(nyc, "thanksgiving", """[{"nth": [11, 4, 4]}]""", thanksgiving))
        built["nyc-thanksgiving.dress"] = thanksgiving
        dresses.keep(true)
        look()
        assertNull("taken out in the app, and the host has not heard of it yet", dresses.of(nyc, page("2027-10-25T10:00")))
        assertEquals(emptySet<String>(), here())
        assertNotNull(dresses.of(nyc, page("2027-11-20T10:00")))
        // With as high a number it is the same list, and its files are there to be fetched.
        hostAll()
        clock += 48 * 3_600_000
        look()
        assertEquals(setOf("nyc-halloween"), here())
    }

    @Test
    fun theOlderOneIsWornUntilTheNewerOneIsThere() {
        fun old(seed: Int, over: DressBase = nyc) = dress(over, seed)
        val first = old(1)
        host(line(nyc, "halloween", """[{"on": "10-31"}]""", first) to first)
        dresses.keep(true)
        look()
        val page = page("2027-10-30T10:00")
        assertArrayEquals(first, dresses.of(nyc, page)!!.read())
        val second = old(2)
        serial = 2
        host(line(nyc, "halloween", """[{"on": "10-30"}]""", second, 2) to second)
        val file = server.files.keys.single { it.contains(".2.") }
        server.files.remove(file)
        clock += 48 * 3_600_000
        look()
        val worn = dresses.of(nyc, page)!!
        assertArrayEquals("the newer one could not be had", first, worn.read())
        assertEquals("by the days of the list", (0..13).toList(), (0..240).filter { worn.kept(page)(it.toDouble()) })
        look(by = door().also { it.keep(true) })
        assertArrayEquals("nor by the next start", first, dresses.of(nyc, page)!!.read())
        server.files[file] = second
        clock += 48 * 3_600_000
        look()
        assertArrayEquals(second, dresses.of(nyc, page)!!.read())
        look()
        assertEquals("then the older one goes", listOf(2), store.of("nyc-halloween").map { it.version })
    }

    /** The place has a new pack, and the file in the phone was cut for the one before it. */
    @Test
    fun theOlderOneIsNotWornOverAnotherPack() {
        val first = dress(nyc, 1)
        host(line(nyc, "halloween", """[{"on": "10-31"}]""", first) to first)
        dresses.keep(true)
        look()
        val now = nyc.copy(sha256 = "c3".repeat(32))
        val second = dress(now, 2)
        serial = 2
        host(line(now, "halloween", """[{"on": "10-31"}]""", second, 2) to second)
        server.files.keys.removeAll { it.contains(".2.") }
        clock += 24 * 3_600_000
        look(now)
        assertNull(dresses.of(now, page("2027-10-30T10:00")))
        assertEquals(emptySet<String>(), here())
    }

    /** With a head that says over which pack it lies, which is all that this door ever reads of it. */
    private fun dress(over: DressBase, seed: Int): ByteArray {
        val head = JSONObject().put("seed", seed).put("over", JSONObject().put("id", over.place).put("sha256", over.sha256)).toString().toByteArray()
        return "WXSHEETS".toByteArray() + java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(head.size).array() + head
    }

    /** What the settings say, and what a press says, is heard by whoever has printed such an hour. */
    @Test
    fun theAnswerIsSaidToHaveChanged() {
        hostAll()
        dresses.keep(true)
        look()
        val page = PageDress(dresses, page("2027-10-31T10:00"))
        fun raised(what: () -> Unit) = page.answered.value.let { before -> what(); page.answered.value > before }
        val worn = page.wear(nyc)!!
        assertFalse(raised { look() })
        assertTrue("it is not worn for want of memory", raised { worn.refuse(Refusal.Big) })
        assertTrue(raised { dresses.keep(false) })
        assertTrue(raised { dresses.keep(true) })
    }

    /** The clock of a phone in another country says nothing about the day of a place. */
    @Test
    fun withoutTheHoursOfThePlaceNoDayIsKept() {
        hostAll()
        dresses.keep(true)
        look()
        val page = PageDress(dresses, null)
        assertNull(page.wear(nyc))
        assertFalse(page.kept(null)(0.0))
        assertFalse(page.isWorn(0f))
        assertFalse(page.isAnother())
        page.hours = page("2027-10-31T10:00")
        assertTrue("now that they are told, its scene is opened for it", page.isAnother())
        assertNotNull(page.wear(nyc))
        assertTrue(page.isWorn(0f))
    }

    @Test
    fun aListWithoutTheFilesPromisesNothing() {
        built["dresses.json"] = list(line(nyc, "halloween", """[{"on": "10-31"}]""", halloween))
        dresses.keep(true)
        assertNull(dresses.of(nyc, page("2027-10-25T10:00")))
        // Nor does a list that makes no sense, from the app or from the host.
        built["dresses.json"] = "nothing".toByteArray()
        server.files["/dresses/dresses.json"] = "nothing".toByteArray()
        val next = door().also { it.keep(true) }
        look(by = next)
        assertNull(next.of(nyc, page("2027-10-25T10:00")))
    }

    @Test
    fun whenTheClockGoesOnTheSameDressFollowsThePage() {
        hostAll()
        dresses.keep(true)
        look()
        val dress = PageDress(dresses, page("2027-10-30T20:00"))
        // The forecast is there before its scene, and asks all the same.
        val first = dress.kept(dress.hours)
        fun hours(kept: (Double) -> Boolean = dress.kept(dress.hours)) = (0..240).filter { kept(it.toDouble()) }
        assertEquals("nothing is worn yet", emptyList<Int>(), hours(first))
        dress.wear(nyc)!!
        assertEquals((4..27).toList(), hours(first))
        dress.hours = page("2027-10-30T23:00")
        assertEquals((1..24).toList(), hours())
        assertEquals("the forecast before it still counts by its own hours", (4..27).toList(), hours(first))
        assertEquals("a picture of such an hour is not remembered", listOf(false, true, true, false), listOf(0f, 1f, 24.5f, 25f).map(dress::isWorn))
        assertFalse("nothing need be opened again", dress.isAnother())
        dress.hours = page("2027-11-01T00:00")
        assertEquals(emptyList<Int>(), hours())
        assertFalse("nor when the day is over", dress.isAnother())
        dress.hours = page("2027-10-31T00:00")
        dresses.keep(false)
        assertEquals("off is off at once", emptyList<Int>(), hours())
        assertFalse(dress.isAnother())
    }

    @Test
    fun aPageOpensItsSceneAgainOnlyForAnotherDress() {
        hostAll()
        dresses.keep(true)
        val dress = PageDress(dresses, page("2027-10-25T10:00"))
        assertFalse("nobody has opened anything yet", dress.isAnother())
        assertNull(dress.wear(nyc))
        assertFalse(dress.isAnother())
        look()
        assertTrue("one has come", dress.isAnother())
        dress.turn()
        assertEquals(1, dress.turned.value)
        assertFalse("it has been said already", dress.isAnother())
        val worn = dress.wear(nyc)!!
        assertFalse(dress.isAnother())
        // It was gone when the press wanted it, and came once more.
        store.of("nyc-halloween").forEach(store::drop)
        assertThrows(PackRefused::class.java) { worn.read() }
        assertFalse(dress.isAnother())
        look()
        assertTrue(dress.isAnother())
        // A broken one: the press goes on without it, and nothing is opened again for that.
        dress.turn()
        val kept = dress.kept(page("2027-10-31T12:00"))
        val last = dress.wear(nyc)!!
        assertTrue(kept(0.0))
        last.refuse(Refusal.Damaged)
        assertFalse("bare at once", kept(0.0))
        assertFalse(dress.isAnother())
    }

    /** What the two presses are handed: the file with its checksum, and a way to say that it is no good. */
    @Test
    fun eachPressGetsTheFileOfItsOwnPackAndMayRefuseIt() {
        hostAll()
        dresses.keep(true)
        look(nyc, listOf(rockies))
        clock = at("2027-12-20T12:00", "America/Denver")
        look(nyc, listOf(rockies))
        val dress = PageDress(dresses, page("2027-12-24T12:00", "America/Denver"))
        assertNull("of another file of the land", dress.ofLand("rockies", "00".repeat(32)))
        val given = dress.ofLand("rockies", rockies.sha256)!!
        assertEquals(PackKit.sha(snow), given.sha256)
        assertArrayEquals(snow, given.read())
        given.refused(PackRefused(Refusal.Damaged, "a picture"))
        assertNull("it is not given again", dress.ofLand("rockies", rockies.sha256))
        // A city's is opened as it is handed in, and these bytes are no pack.
        clock = at("2027-10-30T12:00", "America/New_York")
        look()
        val city = PageDress(dresses, page("2027-10-31T12:00"))
        val pack = PackKit.pack(PackKit.words("numbers", "a city")) { put("city", "nyc") }.let { zone.disinfo.wx.city.CityPack.open(it, nyc.sha256) }
        val handed = city.wardrobe.dress(pack)!!
        val no = assertThrows(PackRefused::class.java) { handed.read() }
        assertTrue(city.kept(city.hours)(0.0))
        handed.refused(no)
        assertFalse(city.kept(city.hours)(0.0))
        assertNull(city.wardrobe.dress(pack))
    }

    /** A city comes in over the one before it, and that one still reads. What it finds broken is its own dress, not the one that has just been handed to the other. */
    @Test
    fun aLateRefusalFallsOnTheDressThatWasHandedOut() {
        val eve = bytes(7)
        host(
            line(nyc, "newyear", """[{"on": "12-31"}]""", eve) to eve,
            line(nyc, "christmas", """[{"on": "12-24"}, {"on": "12-25"}]""", snow) to snow,
        )
        dresses.keep(true)
        clock = at("2027-12-23T12:00", "America/New_York")
        look()
        val city = PageDress(dresses, page("2027-12-23T12:00"))
        val pack = PackKit.pack(PackKit.words("numbers", "a city")) { put("city", "nyc") }.let { zone.disinfo.wx.city.CityPack.open(it, nyc.sha256) }
        val before = city.wardrobe.dress(pack)!!
        city.hours = page("2027-12-26T00:00")
        assertNotNull(city.wardrobe.dress(pack))
        before.refused(PackRefused(Refusal.Damaged, "a picture"))
        assertTrue("the new one is worn on", city.kept(city.hours)(5 * 24.0))
        assertEquals("newyear", dresses.of(nyc, city.hours!!)!!.day)
        assertEquals("and the old one is not given again", "newyear", dresses.of(nyc, page("2027-12-23T12:00"))!!.day)
    }

    /** A date was wrong, and the list is mended while a page or a wallpaper is open. */
    @Test
    fun aPageThatIsOpenGoesByTheDaysOfTheNewList() {
        clock = at("2027-10-25T10:00", "America/New_York")
        val old = dress(nyc, 1)
        host(line(nyc, "halloween", """[{"on": "10-31"}]""", old) to old)
        dresses.keep(true)
        look()
        val page = PageDress(dresses, page("2027-10-30T12:00"))
        page.wear(nyc)!!
        val kept = page.kept(page.hours)
        fun hours() = (0..240).filter { kept(it.toDouble()) }
        fun mended(list: () -> Unit) {
            val (arrived, answered) = dresses.arrived.value to dresses.answered.value
            serial++
            list()
            clock += 24 * 3_600_000
            look()
            assertTrue("whoever shows it hears of it", dresses.arrived.value > arrived && dresses.answered.value > answered)
        }
        assertEquals((12..35).toList(), hours())
        mended { host(line(nyc, "halloween", """[{"on": "10-31", "from": 18}]""", old) to old) }
        assertEquals((30..35).toList(), hours())
        // The new file is not here yet, so the one before it stands in, on the new day.
        mended { server.files["/dresses/dresses.json"] = list(line(nyc, "halloween", """[{"on": "11-01"}]""", dress(nyc, 2), version = 2)) }
        assertEquals((36..59).toList(), hours())
        assertEquals(PackKit.sha(old), dresses.of(nyc, page.hours!!)!!.sha256)
        assertFalse("nothing need be opened for that", page.isAnother())
        mended { host(line(nyc, "halloween", """[{"on": "12-30"}]""", old) to old) }
        assertEquals("no day of this page", emptyList<Int>(), hours())
        assertFalse(page.isWorn(13f))
        assertFalse(page.isAnother())
    }

    @Test
    fun clearedItIsGoneAndComesAgain() {
        hostAll()
        dresses.keep(true)
        look()
        assertTrue(dresses.diskBytes() > 30_000)
        runBlocking { dresses.clear() }
        assertEquals(0L, dresses.diskBytes())
        look()
        assertEquals(setOf("nyc-halloween"), here())
    }
}
