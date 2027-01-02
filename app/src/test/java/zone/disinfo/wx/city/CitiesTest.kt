package zone.disinfo.wx.city

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.normalizeServerUrl

/** Which city a place gets, and from where. */
class CitiesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val folder by lazy { File(temporary.root, "cities") }
    private val store by lazy { CityStore(folder, free = { 1_000_000_000L }) }
    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val built = HashMap<String, ByteArray>()
    private val opened = mutableListOf<String>()

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun place(name: String, lat: Double, lon: Double) = Place(name, name, lat, lon)

    private fun toy(city: String, version: Int = 1, text: String = "hello") = PackKit.pack(PackKit.words("numbers", text), city = city, version = version)

    private fun line(b: ByteArray, city: String, version: Int, around: String) =
        """{"city":"$city","version":$version,"format":1,"engine":1,"bytes":${b.size},"sha256":"${PackKit.sha(b)}"$around}"""

    private val west = ""","lat":34,"lon":-118,"km":80"""
    private val east = ""","lat":40.7,"lon":-74,"km":60"""

    private fun catalogue(vararg lines: String) = """{"format":1,"cities":[${lines.joinToString(",")}]}""".toByteArray()

    private fun open(name: String): InputStream {
        opened += name
        return ByteArrayInputStream(built[name] ?: throw FileNotFoundException(name))
    }

    private fun cities(hosted: Boolean) = Cities(
        ::open, store,
        if (hosted) CityFetcher("https://packs.test", store, object : CityNetwork {
            override fun isOnline() = true
            override fun isMetered() = false
        }, server.client(), pause = {}) else null,
        scope,
    )

    private fun hosts(vararg packs: Pair<String, ByteArray>) {
        for ((name, b) in packs) server.files["/" + name.replace("#", PackKit.sha(b).take(12))] = b
    }

    private fun settle() = runBlocking { scope.coroutineContext.job.children.toList().joinAll() }

    private fun CityPack?.says() = this?.use { "${it.city} ${it.version} ${it.text("numbers")}" }

    private val inTheWest = place("West", 34.1, -118.3)
    private val inTheEast = place("East", 40.7, -74.1)

    /* The app as it is built */

    @Test
    fun thisVersionHostsCitiesOnCloudflare() {
        assertEquals("https://packs.disinfo.zone/cities", CityHost.ADDRESS)
    }

    @Test
    fun anAddressThatIsSetIsOneThatCanBeUsed() {
        if (CityHost.ADDRESS.isNotEmpty()) assertEquals(CityHost.ADDRESS, normalizeServerUrl(CityHost.ADDRESS))
    }

    @Test
    fun everyBuiltInPackIsTheOneInItsCatalogueAndWithinItsLimit() {
        val catalogue = PackKit.catalogue
        assertEquals(PackKit.assets.list()!!.toSet(), (catalogue.entries.map { "${it.city}.pack" } + catalogue.entries.filter { it.kind == CityNumbers.KIND }.flatMap { listOf(it.city + QuickPack.ENDING, it.city + QuickPack.LOOKS) }).toSet() + "catalogue.json")
        val licences = File("src/main/assets/licenses/Cities.txt").readText()
        for (e in catalogue.entries) {
            val b = PackKit.file(e.city)
            assertEquals(e.city, e.bytes, b.size)
            assertEquals("Run scripts/places/add", e.sha256, PackKit.sha(b))
            assertTrue("${e.city} is ${b.size} bytes", b.size <= 1_000_000)
            CityPack.open(b).use { p ->
                assertEquals(listOf(e.city, e.name, e.version, e.kind), listOf(p.city, p.name, p.version, p.kind))
                for (l in p.licences) assertTrue("$l", l.what in licences && l.licence in licences)
            }
        }
        assertTrue(catalogue.entries.sumOf { it.bytes } <= 16_000_000)
    }

    @Test
    fun placesGetTheirCityAndOthersTheRiver() {
        val catalogue = PackKit.catalogue
        fun at(lat: Double, lon: Double) = catalogue.near(lat, lon)?.city
        assertEquals("la", at(33.77, -118.19)) // Long Beach
        assertEquals("atl", at(33.95, -84.55)) // Marietta
        assertEquals("augusta", at(33.47, -82.01))
        assertEquals("ny", at(40.65, -73.95)) // Brooklyn
        assertEquals("door", at(42.37, -71.11)) // Cambridge
        assertEquals("chicago", at(41.77, -88.15)) // Naperville
        assertNull(at(43.04, -87.91)) // Milwaukee
        assertEquals("sf", at(37.442, -122.143)) // Palo Alto (43 km from SF)
        assertEquals("seattle", at(47.381, -122.235)) // Kent
        assertNull(at(47.253, -122.444)) // Tacoma, 41 km from Seattle, is a town of its own
        assertEquals("dc", at(39.083, -77.153)) // Rockville
        assertNull(at(39.290, -76.612)) // Baltimore, 56 km from Washington
        assertEquals("nola", at(30.275, -89.781)) // Slidell
        assertNull(at(30.451, -91.187)) // Baton Rouge
        assertEquals("miami", at(26.12, -80.14)) // Fort Lauderdale
        assertNull(at(26.36, -80.08)) // Boca Raton
        assertEquals("denver", at(40.015, -105.271)) // Boulder
        assertNull(at(39.742, -105.515)) // Idaho Springs, in the mountains
        assertEquals("dallas", at(32.755, -97.331)) // Fort Worth
        assertNull(at(31.549, -97.147)) // Waco
        assertEquals("philly", at(39.746, -75.547)) // Wilmington
        assertEquals("philly", at(40.217, -74.743)) // Trenton
        assertNull(at(40.336, -75.927)) // Reading
        assertNull(at(39.364, -74.423)) // Atlantic City keeps the sea
        assertEquals("houston", at(30.166, -95.461)) // The Woodlands
        assertEquals("houston", at(29.564, -95.286)) // Pearland
        assertNull(at(29.301, -94.797)) // Galveston keeps the sea
        assertNull(at(30.724, -95.551)) // Huntsville
        assertEquals("phoenix", at(33.415, -111.831)) // Mesa
        assertEquals("phoenix", at(33.639, -112.368)) // Surprise
        assertNull(at(32.879, -111.757)) // Casa Grande keeps the saguaros of its land
        assertEquals("detroit", at(42.317, -83.033)) // Windsor
        assertEquals("detroit", at(42.639, -83.291)) // Pontiac
        assertNull(at(42.281, -83.743)) // Ann Arbor
        assertNull(at(41.653, -83.536)) // Toledo
        assertEquals("sandiego", at(32.847, -117.274)) // La Jolla
        assertEquals("sandiego", at(32.514, -117.038)) // Tijuana
        assertNull(at(33.196, -117.380)) // Oceanside
        assertNull(at(33.079, -116.602)) // Julian, in the hills
        assertEquals("minneapolis", at(44.944, -93.093)) // Saint Paul
        assertEquals("minneapolis", at(44.569, -93.158)) // Northfield
        assertNull(at(45.557, -94.163)) // St. Cloud
        assertNull(at(44.022, -92.470)) // Rochester
        for ((lat, lon) in listOf(40.44 to -79.996, 37.338 to -121.886, 51.5 to -.12, 33.6 to -83.2, 0.0 to 0.0, 90.0 to 0.0)) assertNull("$lat, $lon", at(lat, lon))
    }

    /** A new city needs no line above to be held here: in the middle of its circle it is the nearest, and it opens. */
    @Test
    fun everyCityIsFoundAndSoundInTheMiddleOfItsCircle() = runBlocking {
        val cities = Cities({ File(PackKit.assets, it).inputStream() }, store, null, scope)
        for (e in PackKit.catalogue.entries) {
            val middle = e.around?.let { place(e.name, it.lat, it.lon) } ?: continue
            assertEquals(e.city, e.kind, cities.kind(middle))
            assertEquals("what a dress must lie over", e.city to e.sha256, cities.standing(middle))
            val pack = checkNotNull(cities.open(middle)) { "${e.city} does not open" }
            pack.use { assertEquals(e.city to e.version, it.city to it.version) }
        }
        assertEquals("the river alone serves no place, for it stands in everywhere", listOf("river"), PackKit.catalogue.entries.filter { it.around == null }.map { it.city })
    }

    /** Boston comes through the same door as every city, out of the files of the app itself: every build has these and no others. */
    @Test
    fun bostonIsFoundAndSoundInTheAppItself() = runBlocking {
        val cities = Cities({ File(PackKit.assets, it).inputStream() }, store, null, scope)
        val pack = cities.open(place("Boston", 42.355, -71.07))
        assertNotNull(pack)
        assertEquals("Boston" to "kit", pack!!.name to pack.kind)
        pack.close()
        assertEquals("kit", cities.kind(place("Boston", 42.355, -71.07)))
        assertEquals("four metres on it is still Boston", "kit", cities.kind(place("Here", 42.35504, -71.07)))
        // The device tests ask Boston for the page of a city and Bozeman for that of a land: see WeatherPages.kt there, and SheetsTest. New York, with which the app begins, has its city.
        assertEquals("kit", cities.kind(place("Boston", 42.3601, -71.0589)))
        assertEquals("kit", cities.kind(place("New York", 40.7128, -74.006)))
        assertEquals("kit", cities.kind(place("Los Angeles", 34.0522, -118.2437)))
        assertNull(cities.kind(place("Bozeman", 45.6770, -111.0429)))
        assertNull(cities.kind(place("Pueblo", 38.2544, -104.6091)))
        // Worcester is 63 km away.
        assertNull(cities.open(place("Worcester", 42.263, -71.802)))
        assertNull(cities.kind(place("Worcester", 42.263, -71.802)))
        assertEquals("no build has cities of its own", listOf("main"), File("src").list()!!.filter { File("src/$it/assets/cities").exists() })
    }

    /* Which city */

    private fun entry(city: String, lat: Double, lon: Double, km: Double) = CityEntry(city, city, 1, 1, 1, 1, "0".repeat(64), CityEntry.Circle(lat, lon, km))

    @Test
    fun theNearestCityCountsWhereCirclesOverlapAndTheEarthIsRound() {
        val c = CityCatalogue(listOf(entry("wide", 50.0, 10.0, 200.0), entry("small", 50.0, 11.0, 50.0), entry("fiji", -17.0, 179.9, 100.0), entry("pole", 89.5, 0.0, 200.0)))
        assertEquals("small", c.near(50.0, 11.2)?.city)
        assertEquals("wide", c.near(50.0, 12.2)?.city)
        assertEquals("over the date line", "fiji", c.near(-17.0, -179.9)?.city)
        assertEquals("over the pole", "pole", c.near(89.5, 180.0)?.city)
        assertNull(c.near(-50.0, 10.0))
        assertNull("no place at all", c.near(Double.NaN, 10.0))
        assertEquals(111.2, CityCatalogue.kilometres(0.0, 0.0, 1.0, 0.0), .1)
    }

    @Test
    fun aCatalogueIsTakenWholeOrNotAtAll() {
        val good = line(toy("a"), "a", 1, west)
        fun read(s: String) = CityCatalogue.read(s)
        fun list(s: String) = read(String(catalogue(s)))
        assertEquals(CityEntry.Circle(34.0, -118.0, 80.0), list(good)!!["a"]!!.around)
        assertNotNull("unknown things are passed over", list(good.dropLast(1) + ",\"mood\":[1]}"))
        assertNull(list(line(toy("a"), "a", 1, ""))!!["a"]!!.around)
        for (bad in listOf(
            "$good,$good", "$good,7", good.replace("\"a\"", "\"../a\""), good.replace("\"a\"", "\"a.b\""), good.replace("\"version\":1", "\"version\":0"),
            good.replace("\"version\":1", "\"version\":\"1\""), good.replace("\"version\":1", "\"version\":1.5"), good.replace("\"lat\":34", "\"lat\":134"),
            good.replace(",\"lon\":-118", ""), good.replace("\"km\":80", "\"km\":8000"), good.replace(Regex("\"bytes\":\\d+"), "\"bytes\":99999999"),
            good.replace(Regex("\"bytes\":\\d+"), "\"bytes\":-1"), good.replace(Regex("[0-9a-f]{64}"), "0123"), good.replace("\"engine\":1,", ""),
        )) assertNull(bad, list(bad))
        for (bad in listOf("", "[]", "null", "{}", "{\"format\":1}", "{\"format\":2,\"cities\":[]}", "{\"a\":".repeat(100_000), "[".repeat(100_000))) assertNull(bad.take(40), read(bad))
    }

    @Test
    fun theHigherVersionCountsAndACityTheHostForgetsStays() {
        fun e(city: String, version: Int, engine: Int = 1, km: Double? = 10.0) = CityEntry(city, city, version, 1, engine, 1, "$version".repeat(64), km?.let { CityEntry.Circle(1.0, 1.0, it) })
        val both = CityCatalogue(listOf(e("a", 1), e("b", 5), e("c", 1), e("d", 1))).with(CityCatalogue(listOf(e("a", 2, km = 20.0), e("b", 4), e("d", 9, engine = 99), e("n", 1))))
        assertEquals(listOf("a 2", "b 5", "c 1", "d 1", "n 1"), both.entries.map { "${it.city} ${it.version}" })
        assertEquals(20.0, both["a"]!!.around!!.km, 0.0)
    }

    /* Built in */

    @Test
    fun aBuiltInCityOpensWithoutAnyHost() = runBlocking {
        built["catalogue.json"] = catalogue(line(toy("west"), "west", 1, west), line(toy("river"), "river", 1, ""))
        built["west.pack"] = toy("west")
        val cities = cities(hosted = false)
        cities.look(inTheWest, listOf(inTheEast))
        assertEquals("nothing is looked at before somebody wants to see it", emptyList<String>(), opened)
        assertEquals("west 1 hello", cities.open(inTheWest).says())
        assertNull(cities.open(inTheEast))
        assertEquals("nothing is written either", false, folder.exists())
        assertTrue(server.asked.isEmpty())
    }

    @Test
    fun aBuiltInPackIsCheckedAsAnyOther() = runBlocking {
        val good = toy("west")
        val cases = mapOf(
            "changed" to good.copyOf().also { it[good.size - 1]++ }, "cut" to good.copyOf(good.size - 1), "longer" to good + 0, "empty" to ByteArray(0), "gone" to null,
        )
        for ((what, b) in cases) {
            built["catalogue.json"] = catalogue(line(good, "west", 1, west))
            if (b == null) built.remove("west.pack") else built["west.pack"] = b
            assertNull(what, cities(hosted = false).open(inTheWest))
        }
        // Right checksums, but another city, another version, no pack at all, or one for a later app.
        for (b in listOf(toy("east"), toy("west", 2), "<html>".toByteArray(), PackKit.pack(PackKit.words("numbers", "x"), city = "west") { put("engine", CityPack.ENGINE + 1) })) {
            built["catalogue.json"] = catalogue(line(b, "west", 1, west))
            built["west.pack"] = b
            assertNull(cities(hosted = false).open(inTheWest))
        }
        built["catalogue.json"] = "nonsense".toByteArray()
        assertNull(cities(hosted = false).open(inTheWest))
        built.clear()
        assertNull("an app without any city", cities(hosted = false).open(inTheWest))
    }

    /* From a host */

    /** A dress is cut for one pack, so it must be known which one is in use, without opening it. */
    @Test
    fun whatStandsIsWhatWouldBeOpened() = runBlocking {
        val first = toy("west")
        val second = toy("west", 2)
        built["catalogue.json"] = catalogue(line(first, "west", 1, west))
        built["west.pack"] = first
        hosts("catalogue.json" to catalogue(line(second, "west", 2, west)), "west.2.#.pack" to second)
        val cities = cities(hosted = true)
        suspend fun held(what: String, sha256: String?) {
            assertEquals(what, sha256?.let { "west" to it }, cities.standing(inTheWest))
            assertEquals(what, sha256, cities.open(inTheWest)?.use { it.sha256 })
        }
        held("built in", PackKit.sha(first))
        cities.look(inTheWest, emptyList())
        settle()
        held("the newer one from the host", PackKit.sha(second))
        cities.open(inTheWest)!!.use { assertTrue(cities.refuse(it, Refusal.Damaged)) }
        held("the newer one is broken", PackKit.sha(first))
        cities.open(inTheWest)!!.use { assertTrue(cities.refuse(it, Refusal.Damaged)) }
        held("and the other one too", null)
        assertNull("no city", cities.standing(inTheEast))
    }

    @Test
    fun leavingThePackOutAndSettingTheAddressIsAllItTakes() = runBlocking {
        val b = toy("west")
        built["catalogue.json"] = catalogue(line(b, "west", 1, west))
        hosts("catalogue.json" to built.getValue("catalogue.json"), "west.1.#.pack" to b)
        val cities = cities(hosted = true)
        assertNull("the river at first", cities.open(inTheWest))
        cities.look(inTheWest, emptyList())
        settle()
        assertEquals(1, cities.arrived.value)
        assertEquals("west 1 hello", cities.open(inTheWest).says())
        // The next start needs no network.
        server.close()
        assertEquals("west 1 hello", cities(hosted = true).open(inTheWest).says())
    }

    @Test
    fun aHigherVersionFromTheHostWinsAndTheBuiltInOneStaysTheFallback() = runBlocking {
        val old = toy("west", 1, "old")
        val new = toy("west", 2, "new")
        built["catalogue.json"] = catalogue(line(old, "west", 1, west))
        built["west.pack"] = old
        hosts("catalogue.json" to catalogue(line(new, "west", 2, west)), "west.2.#.pack" to new)
        val cities = cities(hosted = true)
        assertEquals("west 1 old", cities.open(inTheWest).says())
        cities.look(inTheWest, emptyList())
        settle()
        assertEquals("west 2 new", cities.open(inTheWest).says())
        store.of("west").single().file.writeText("spoilt")
        assertEquals("west 1 old", cities.open(inTheWest).says())
        assertTrue(store.of("west").isEmpty())
    }

    @Test
    fun aFetchedPackThatDoesNotOpenIsNotFetchedAgainToday() = runBlocking {
        val old = toy("west", 1, "old")
        val bad = toy("east", 2, "for the wrong city")
        built["catalogue.json"] = catalogue(line(old, "west", 1, west))
        built["west.pack"] = old
        hosts("catalogue.json" to catalogue(line(bad, "west", 2, west)), "west.2.#.pack" to bad)
        val cities = cities(hosted = true)
        cities.look(inTheWest, emptyList())
        settle()
        assertEquals("west 1 old", cities.open(inTheWest).says())
        assertTrue(store.of("west").isEmpty())
        val asked = server.asked.size
        cities.look(inTheWest, emptyList())
        settle()
        assertEquals(asked, server.asked.size)
    }

    @Test
    fun theSameOrAnOlderVersionIsNotFetched() {
        val b = toy("west", 3)
        built["catalogue.json"] = catalogue(line(b, "west", 3, west))
        built["west.pack"] = b
        hosts("catalogue.json" to catalogue(line(toy("west", 2), "west", 2, west)))
        cities(hosted = true).look(inTheWest, emptyList())
        settle()
        assertEquals(listOf("/catalogue.json"), server.asked.map { it.path })
    }

    @Test
    fun whatIsShownComesFirstAndOnlySavedPlacesFollow() {
        val packs = listOf("west" to west, "east" to east, "far" to ""","lat":-40,"lon":100,"km":50""")
        hosts("catalogue.json" to catalogue(*packs.map { (c, at) -> line(toy(c), c, 1, at) }.toTypedArray()), *packs.map { (c, _) -> "$c.1.#.pack" to toy(c) }.toTypedArray())
        cities(hosted = true).look(inTheEast, listOf(inTheWest, inTheEast, place("nowhere", 0.0, 0.0)))
        settle()
        assertEquals(listOf("catalogue", "east", "west"), server.asked.map { it.path.substringAfter('/').substringBefore('.') })
    }

    /** He is at home and takes a city for a journey, and there is not room for everything. */
    @Test
    fun whatIsTakenFromTheShelfDoesNotPushOutWhatIsShown() = runBlocking {
        val packs = listOf("west" to west, "east" to east, "far" to ""","lat":-40,"lon":100,"km":50""")
        val list = catalogue(*packs.map { (c, at) -> line(toy(c), c, 1, at) }.toTypedArray())
        hosts("catalogue.json" to list, *packs.map { (c, _) -> "$c.1.#.pack" to toy(c) }.toTypedArray())
        val small = CityStore(folder, limit = packs.sumOf { toy(it.first).size } + list.size + 50L - toy("east").size, free = { 1_000_000_000L })
        val cities = Cities(::open, small, CityFetcher("https://packs.test", small, object : CityNetwork {
            override fun isOnline() = true
            override fun isMetered() = false
        }, server.client(), pause = {}), scope)
        cities.look(inTheWest, listOf(inTheEast))
        settle()
        assertEquals(listOf(1, 1, 0), packs.map { small.of(it.first).size })
        assertEquals(Fetched.Here, cities.download("far"))
        assertEquals("the one on the screen has been here longest, and stays", listOf(1, 0, 1), packs.map { small.of(it.first).size })
    }

    @Test
    fun manyLooksAtOnceFetchEverythingOnce() {
        hosts("catalogue.json" to catalogue(line(toy("west"), "west", 1, west), line(toy("east"), "east", 1, east)), "west.1.#.pack" to toy("west"), "east.1.#.pack" to toy("east"))
        val cities = cities(hosted = true)
        repeat(50) { cities.look(if (it % 2 == 0) inTheWest else inTheEast, listOf(inTheWest, inTheEast)) }
        settle()
        assertEquals(3, server.asked.size)
        assertEquals(1, server.mostAtOnce.get())
        assertEquals(listOf(1, 1), listOf("west", "east").map { store.of(it).size })
    }

    @Test
    fun clearingTakesTheFetchedOnesOnly() = runBlocking {
        val old = toy("west", 1, "old")
        val new = toy("west", 2, "new")
        built["catalogue.json"] = catalogue(line(old, "west", 1, west))
        built["west.pack"] = old
        hosts("catalogue.json" to catalogue(line(new, "west", 2, west)), "west.2.#.pack" to new)
        val cities = cities(hosted = true)
        cities.look(inTheWest, emptyList())
        settle()
        cities.clear()
        assertEquals("west 1 old", cities.open(inTheWest).says())
    }

    @Test
    fun clearingWhileAPackComesBreaksItOffAndBlamesNobody() = runBlocking {
        val b = toy("west", text = String(CharArray(60_000) { 'a' + (it * it / 7) % 26 }))
        val east = toy("east")
        hosts("catalogue.json" to catalogue(line(b, "west", 1, west), line(east, "east", 1, this@CitiesTest.east)), "west.1.#.pack" to b, "east.1.#.pack" to east)
        val cities = cities(hosted = true)
        val coming = CountDownLatch(1)
        val on = CountDownLatch(1)
        server.meanwhile = {
            if (server.asked.last().path.startsWith("/west")) {
                while (folder.list().orEmpty().none { it.endsWith(".part") }) Thread.sleep(1)
                coming.countDown()
                on.await()
            }
        }
        cities.look(inTheWest, listOf(inTheEast))
        coming.await()
        // As above: the server must go on, for Java's own client lets nobody close what it is reading from.
        thread { Thread.sleep(100); on.countDown() }
        cities.clear()
        settle()
        Thread.sleep(200)
        assertEquals("nothing stays, no beginning and no mark", emptyList<String>(), folder.list().orEmpty().toList())
        assertEquals("and nothing more is asked for", listOf("/catalogue.json", "/west"), server.asked.map { it.path.substringBefore(".1.") })
        assertEquals(0, cities.arrived.value)
        server.meanwhile = {}
        cities.look(inTheWest, emptyList())
        settle()
        assertTrue("the same app gets it when somebody looks again", cities.open(inTheWest).says()!!.startsWith("west 1 "))
    }

    @Test
    fun looksAndClearingsInAnyOrderLeaveNoHalfPacks() = runBlocking {
        hosts("catalogue.json" to catalogue(line(toy("west"), "west", 1, west)), "west.1.#.pack" to toy("west"))
        val cities = cities(hosted = true)
        List(40) { launch(Dispatchers.Default) { if (it % 4 == 3) cities.clear() else cities.look(inTheWest, emptyList()) } }.joinAll()
        settle()
        assertTrue("${folder.list()?.toList()}", folder.list().orEmpty().none { it.endsWith(".part") || it.endsWith(".bad") })
        cities.look(inTheWest, emptyList())
        settle()
        assertEquals("west 1 hello", cities.open(inTheWest).says())
    }

    /* Packs that open and break later */

    @Test
    fun aFetchedPackThatBreaksWhileItIsReadGivesWayToTheBuiltInOne() = runBlocking {
        val old = toy("west", 1, "old")
        val new = toy("west", 2, "new")
        built["catalogue.json"] = catalogue(line(old, "west", 1, west))
        built["west.pack"] = old
        hosts("catalogue.json" to catalogue(line(new, "west", 2, west)), "west.2.#.pack" to new)
        val cities = cities(hosted = true)
        cities.look(inTheWest, emptyList())
        settle()
        val pack = cities.open(inTheWest)!!
        assertFalse("memory was short", cities.refuse(pack, Refusal.Big))
        assertFalse("it was let go", cities.refuse(pack, Refusal.Closed))
        assertEquals("neither says anything about the pack", 1, cities.arrived.value)
        assertEquals("west 2 new", cities.open(inTheWest).says())
        assertTrue(cities.refuse(pack, Refusal.Damaged))
        assertTrue(cities.refuse(pack, Refusal.Damaged))
        assertEquals("said once", 2, cities.arrived.value)
        assertEquals("at once, before the disk is asked", "west 1 old", cities.open(inTheWest).says())
        settle()
        assertTrue(store.of("west").isEmpty())
        val asked = server.asked.size
        cities.look(inTheWest, emptyList())
        settle()
        // Nor after a new start, today.
        cities(hosted = true).look(inTheWest, emptyList())
        settle()
        assertEquals(asked, server.asked.size)
    }

    @Test
    fun aBuiltInPackThatBreaksIsNotOpenedAgainAndAskedOfNobody() = runBlocking {
        built["catalogue.json"] = catalogue(line(toy("west"), "west", 1, west))
        built["west.pack"] = toy("west")
        val cities = cities(hosted = false)
        assertTrue(cities.refuse(cities.open(inTheWest)!!, Refusal.Missing))
        assertNull(cities.open(inTheWest))
        assertFalse(folder.exists())
    }
}
