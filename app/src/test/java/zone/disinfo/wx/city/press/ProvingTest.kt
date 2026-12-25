package zone.disinfo.wx.city.press

import java.io.File
import java.util.concurrent.Executor
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/**
 * The proving city: small, and no city to show. Its pack asks for engine 2 and has every new thing once: clouds of its own, fronts, windows one by one, snow
 * on one flat, somebody at home. `proving-values.json` holds what the kit makes of it at 18 moments, on a page of 412 x 725 from 0, 0 with slide .5.
 */
class ProvingTest {
    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name")) { name }.readBytes()

    /** The device test prints it too, so it lies with the prints of that. */
    private val bytes = File("src/androidTest/assets/press/proving.pack").readBytes()
    private val pack = CityPack.open(bytes, CityStore.sha256(bytes))
    private val numbers = CityNumbers.of(pack)
    private val values = JSONObject(String(resource("proving-values.json")))

    private fun changed(change: JSONObject.() -> Unit) = JSONObject(pack.text(CityNumbers.PART)).apply(change).toString()

    private fun refused(what: String, why: Refusal = Refusal.Table, change: JSONObject.() -> Unit) {
        try {
            CityNumbers.read(changed(change))
        } catch (e: PackRefused) {
            assertEquals("$what, ${e.message}", why, e.why)
            return
        }
        fail("$what was taken")
    }

    private fun assertLab(ink: String, colour: DoubleArray?) = assertArrayEquals(Colour.lab(ink), colour, 1e-12)

    @Test
    fun thePackAsksForTheSecondEngine() {
        assertEquals(2, pack.engine)
        assertEquals(4, CityPack.ENGINE)
    }

    @Test
    fun everythingNewInTheCityIsRead() {
        val c = numbers.city
        assertTrue(c.fogIsLow)
        assertEquals(listOf("far"), c.snowOn)
        assertEquals(1.0, c.twinkle, 0.0)
        assertNull(c.sunriseKeys)
        assertEquals(listOf("squall", "storm", "fall", "heads", "bank1", "bank0"), numbers.skies.map { it.name })
        assertEquals(840 to 770, numbers.skyWidth to numbers.skyHeight)
        assertEquals(listOf(13, 13, 0, 0, 14, 14), numbers.skies.map { it.run })
        assertEquals(listOf(false, false, false, true, false, false), numbers.skies.map { it.cut })
        val told = values.getJSONArray("panes")
        assertEquals(List(told.length()) { told.getJSONObject(it).getString("id") }, numbers.panes.map { it.id })
        assertEquals(List(told.length()) { told.getJSONObject(it).getInt("flat") }, numbers.panes.map { it.flat })
        assertEquals(listOf("glass", "glass"), numbers.inks.filter { it.panes }.map { it.key })
        assertEquals(listOf("mid", null), numbers.inks.filter { it.panes }.map { it.flat })
        assertEquals(listOf("range", "rangeshade"), numbers.inks.filter { it.snows }.map { it.key })
        assertEquals(listOf(1, 2), numbers.inks[0].fronts)
        assertEquals(10, numbers.inks.count { it.fronts.isNotEmpty() })
    }

    @Test
    fun everythingNewInTheStoryIsRead() {
        val s = numbers.story
        val (squall, fall, heads, storm, bank) = s.clouds
        assertEquals(6, s.clouds.size)
        assertEquals("squall", numbers.skies[squall.sky].name)
        assertEquals(listOf(20.5, 0.0, -330.0, 1.0), squall.at!![0].toList())
        assertLab("#4a5f80", squall.inks!![1].colours[0])
        assertNull(squall.inks[0].colours[2])
        assertLab("#dfe2dc", squall.edge!!.colour)
        assertEquals(-7.0 to .8, squall.edgeWidth to squall.edgeStrength)
        assertTrue(fall.prints)
        assertEquals(.8, fall.strength, 0.0)
        assertEquals(listOf(.4), wayAt(heads.tear!!, 5.0, true)!!.toList())
        assertEquals(0.0, heads.edgeStrength, 0.0)
        assertEquals(listOf(Weather.Thunder, Weather.Rain), storm.cue.weathers)
        assertEquals(false, storm.cue.story)
        assertEquals("mid", bank.over)
        assertEquals(false to 95.0, bank.bank!!.fromRight to bank.bank.rise)

        val (weather, shade, gold) = s.fronts
        assertEquals(36.0, weather.at!!, 0.0)
        assertEquals(4.0, weather.rim!!.width, 0.0)
        assertLab("#3f5470", shade.shade!!.first)
        assertEquals(.5, shade.shade.second, 0.0)
        assertEquals("gold" to .9, gold.light to gold.strength)
        assertEquals(listOf("far"), s.lies!!.on)
        assertEquals(13, s.windows.size)
        val big = s.windows.getValue("big")
        assertEquals(Oil.B to "parlor", big.oil to big.room)
        assertEquals(listOf(Lit.Plain, Lit.Blind, Lit.Plain), big.spans.map { it.how })
        assertEquals(listOf(Lit.Television), s.windows.getValue("186_2").spans.map { it.how })
        val (anna, ben) = s.people
        assertEquals("big" to .36, anna.window to anna.size)
        assertEquals(listOf(1.5, 1.2, .9), ben.sizes!!.toList())
    }

    @Test
    fun theFormsThatThisCityHasNotGotAreReadToo() {
        val n = CityNumbers.read(changed {
            getJSONObject("city").put("keys", JSONObject("""{"sunrise":[[-1.7,"night"],[-0.5,"h7"]],"sunset":[[1,"night"]]}""")).getJSONObject("moon").put("path", JSONArray("[[16,378,0],[18,368,0.1],[45,268,1]]")).put("low", JSONArray("[350,\"#ecd9a6\"]"))
            put("light", JSONObject("""{"h7":{"like":"gold","haze":0.4,"far.key":"#102030","words":"pale/dark"},"gold":{"line":"#201010"},"words":{"21":"dark/pale","rain@8":"pale"}}"""))
            getJSONObject("story").put("lights", JSONArray("[[6,6,\"h7\"],[8,9,\"night\"]]")).put("rooms", JSONObject("""{"attic":[[5,6],[20,22]]}""")).getJSONObject("windows").put("203", JSONArray("[\"D\",[1,2]]"))
            getJSONObject("story").getJSONArray("people").getJSONObject(0).put("win", 203)
            getJSONObject("story").getJSONArray("fronts").getJSONObject(1).put("is", JSONObject("""{"far.range":"#ff0000"}"""))
            getJSONObject("story").getJSONArray("clouds").getJSONObject(0).put("by", "sunset").put("ink", JSONObject("""{"body":"cs","edge":"lamp"}"""))
            getJSONArray("flats").getJSONObject(0).put("key", "#345")
            getJSONObject("city").put("sun", JSONObject("""{"r":0}"""))
            getJSONArray("inks").getJSONObject(2).put("pane", "186_0")
        })
        assertEquals(listOf(-1.7, -.5), n.city.sunriseKeys!!.map { it.from })
        assertEquals("h7", n.city.sunriseKeys[1].light)
        assertEquals(3, n.city.moon.path.size)
        assertEquals(350.0, n.city.moon.low!!.y, 0.0)
        assertEquals(setOf("h7"), n.ownLights.keys)
        val own = n.ownLights.getValue("h7")
        assertEquals(LightName.Gold, own.like)
        assertNull("like is no ink", own.own.ink("like"))
        assertLab("#102030", own.own.ink("far.key"))
        assertEquals(WordInk.Pale to WordInk.Dark, own.own.words!!.head to own.own.words.number)
        assertEquals(setOf(LightName.Gold), n.lights.keys)
        assertEquals(WordInk.Dark to WordInk.Pale, n.wordInks.getValue("21").run { head to number })
        assertEquals(WordInk.Pale to WordInk.Pale, n.wordInks.getValue("rain@8").run { head to number })
        assertEquals(listOf("h7", "night"), n.story.lights.map { it.light })
        assertEquals(2, n.story.rooms.getValue("attic").size)
        assertEquals("parlor", n.story.windows.getValue("203").room)
        assertEquals("203", n.story.people[0].window)
        assertLab("#ff0000", n.story.fronts[1].own.getValue("far.range"))
        assertEquals(Clockwork.Sunset, n.story.clouds[0].cue.by)
        assertEquals(Paint.Part.Cs to Paint.Part.Lamp, n.story.clouds[0].body!!.part to n.story.clouds[0].edge!!.part)
        assertLab("#334455", n.flats[0].key)
        assertEquals("186_0", n.inks[2].pane)
        assertEquals("a sun that is never seen", 0.0, n.city.sun.radius, 0.0)
    }

    @Test
    fun whatMakesNoSenseIsRefused() {
        fun JSONObject.story(list: String, i: Int = 0) = getJSONObject("story").getJSONArray(list).getJSONObject(i)
        refused("a cloud nobody has cut") { story("clouds").put("block", "castle") }
        refused("a cloud beside its sheet") { getJSONArray("skies").getJSONObject(0).put("u", 1) }
        refused("a sheet no chip takes") { put("skz", JSONArray("[4097,770]")) }
        refused("no size of the sheet", Refusal.Missing) { remove("skz") }
        refused("two clouds of one name") { getJSONArray("skies").getJSONObject(0).put("name", "storm") }
        refused("256 windows") { getJSONArray("panes").let { p -> while (p.length() < 256) p.put(p.getJSONObject(0)) } }
        refused("a window in no flat") { getJSONArray("panes").getJSONObject(0).put("flat", 6) }
        refused("a front that is not there") { getJSONArray("inks").getJSONObject(0).put("fr", JSONArray("[3]")) }
        refused("a line of three numbers") { story("fronts").put("line", JSONArray("[[34,1,2,3]]")) }
        refused("no line", Refusal.Missing) { story("fronts").remove("line") }
        refused("a way that goes back") { story("clouds").put("at", JSONArray("[[2,0,0],[1,0,0]]")) }
        refused("a side nobody knows") { story("fronts").put("side", "inside") }
        refused("a light that goes out before it is lit") { getJSONObject("story").getJSONObject("windows").put("big", JSONArray("[\"B\",\"hall\",[4,3]]")) }
        refused("sizes for another way") { story("people", 1).put("sizes", JSONArray("[1,2]")) }
        refused("glass without hours", Refusal.Missing) { getJSONArray("inks").getJSONObject(7).remove("panes") }
        refused("somebody without hours who is not at home", Refusal.Missing) { story("people").remove("win") }
        refused("a moon that goes back") { getJSONObject("city").getJSONObject("moon").put("path", JSONArray("[[1,2,0],[3,4,0.6],[5,6,0.5]]")) }
        refused("three points without their time") { getJSONObject("city").getJSONObject("moon").put("path", JSONArray("[[1,2],[3,4],[5,6]]")) }
        refused("half a colour") { getJSONArray("inks").getJSONObject(0).put("c", "#12345") }
        refused("a colour of three letters") { getJSONArray("inks").getJSONObject(0).put("c", "#xyz") }
        refused("words in three inks") { put("light", JSONObject("""{"words":{"21":"pale/dark/pale"}}""")) }
        fun master(side: Int) = JSONArray(listOf(-120, -60, side - 120, side - 60))
        refused("a sheet too wide for the picture of its windows") { getJSONObject("city").put("master", master(2049)) }
        CityNumbers.read(changed { getJSONObject("city").put("master", master(2048)) })
        CityNumbers.read(changed { remove("panes"); getJSONObject("city").put("master", master(4096)) })
        refused("more windows than wall") { getJSONArray("panes").let { p -> for (i in 0..1) p.getJSONObject(i).put("box", JSONArray("[-120,-60,560,461]")) } }
    }

    /** What the kit has learned since is refused, and not printed as if nobody had said it. */
    @Test
    fun whatOnlyALaterPressPrintsIsRefusedByName() {
        fun later(where: String, path: String, value: Any, besides: JSONObject.() -> Unit = {}) {
            val keys = path.split('.')
            try {
                CityNumbers.read(changed {
                    besides()
                    var at: Any = this
                    for (k in keys.dropLast(1)) at = (at as? JSONObject)?.let { it.opt(k) ?: JSONObject().also { n -> it.put(k, n) } } ?: (at as JSONArray).get(k.toInt())
                    (at as JSONObject).put(keys.last(), value)
                })
            } catch (e: PackRefused) {
                assertEquals("$path, ${e.message}", Refusal.Newer, e.why)
                assertTrue("${e.message} says $where", where in e.message!!)
                return
            }
            fail("$path was taken")
        }
        later("city.snow.light", "city.snow.light", 1)
        later("lamps[0].strong", "lamps.0.strong", 1)
        // The same words where they say what this press does anyway.
        CityNumbers.read(changed {
            getJSONObject("city").put("slides", JSONArray("[1]"))
            getJSONArray("flats").getJSONObject(0).put("plain", 0)
            getJSONArray("inks").getJSONObject(10).put("own", .9)
            put("light", JSONObject("""{"noon":{"band":"#223344"}}"""))
        })
    }

    /** The words of the third engine: a room lit from inside, a figure for each warmth and width, the names of places on a beam. */
    @Test
    fun theWordsOfTheThirdEngineAreRead() {
        val n = CityNumbers.read(changed {
            getJSONObject("city").put("hold", 14).put("topInk", "mid.line")
            getJSONObject("story").getJSONArray("people").getJSONObject(0).put("temp", JSONArray("[-9,2]")).put("wide", 500).put("throws", JSONArray("[1,0.2]")).put("inside", .4)
            getJSONObject("story").getJSONArray("fronts").put(JSONObject("""{"on":["foot"],"light":"lamp","cast":"glow","hours":[[1,0],[2,1]],"a":0.5}"""))
            getJSONArray("inks").getJSONObject(4).put("as", "cast").put("key", "foot.glow")
            getJSONArray("inks").getJSONObject(7).put("lit", "#ffffff").put("veil", 1)
        })
        assertEquals(14.0, n.city.hold)
        assertEquals("mid.line", n.city.topOn)
        val p = n.story.people[0]
        assertEquals(listOf(-9.0, 2.0, 500.0, 1.0, .2, .4), listOf(p.temp!!.start, p.temp.endInclusive, p.wide, p.throwsX, p.throwsY, p.inside))
        assertEquals("glow", n.story.fronts.last().cast)
        assertEquals(Manner.Cast, n.inks[4].manner)
        assertNotNull(n.inks[7].lit)
    }

    /** What a city may say to a press of the fourth engine: each word goes where the last pass looks for it, and says nothing where the city is silent. */
    @Test
    fun theWordsOfTheFourthEngineAreRead() {
        val n = CityNumbers.read(changed {
            getJSONObject("city").put("strokes", JSONArray("[0,0.45,1.1,1.7]")).put("slant", .24).put("wipe", 1).put("snowflat", 1).put("fogline", 1).put("seam", 1).put("rimless", 1).put("slides", JSONArray("[0,0.5,1]"))
                .getJSONObject("moon").put("fog", 2.6)
            put("light", JSONObject("""{"noon":{"rain":"#223344","band":0}}"""))
            put("words", JSONObject("""{"0":{},"days":{},"ten":{},"wx":{}}"""))
            getJSONObject("story").put("low", JSONObject("""{"at":[[5,100,0],[7,140,1]],"lean":0.3}""")).put("shafts", JSONObject("""{"at":[[1,10,20,30,40,0.5],[3,50,60,70,80]],"rest":0.2,"wx":[1,2,3,4]}"""))
                .put("steam", JSONObject("""{"at":[7,8],"on":"mid","hours":[[1,2]],"wx":["clear"]}""")).put("stars", JSONArray("[[1,2,3],[4,5,6,0.5]]")).put("lights", JSONArray("[[1,2,\"noon\",0.2]]"))
            getJSONObject("story").getJSONArray("clouds").getJSONObject(1).put("plain", 2).put("tall", JSONArray("[0,9]"))
            getJSONObject("story").getJSONArray("people").getJSONObject(0).put("tall", JSONArray("[0,9]"))
            getJSONArray("flats").getJSONObject(1).put("plain", 2).put("unlit", 1)
            getJSONArray("inks").getJSONObject(4).put("ground", 1)
            getJSONArray("inks").getJSONObject(5).put("matt", 1)
            getJSONArray("inks").getJSONObject(10).put("own", 1)
        })
        val c = n.city
        assertArrayEquals(doubleArrayOf(0.0, .45, 1.1, 1.7, 0.0), c.strokes, 0.0)
        assertEquals(listOf(.24, 2.6), listOf(c.slant, c.moon.fog))
        assertTrue(c.wipesItself && c.snowIsCut && c.fogTakesLines && c.hasSeams && c.isRimless && c.moves)
        assertEquals(listOf(0.0, .5, 1.0), c.slides)
        assertEquals(1.0, n.inks[10].own, 0.0)
        assertEquals(listOf(true, true), listOf(n.inks[4].isGround, n.inks[5].isMatt))
        assertEquals(2 to true, n.flats[1].plain to n.flats[1].isUnlit)
        assertEquals(2, n.story.clouds[1].plain)
        assertEquals(9.0, n.story.people[0].tall!![1], 0.0)
        assertEquals(.2, n.story.lights.single().soft, 0.0)
        assertEquals(listOf(1.0, .5), n.story.stars.map { it[3] })
        assertEquals(listOf(10.0, 20.0, 30.0, 40.0, .5), n.story.shafts!!.at[0].drop(1))
        assertEquals(0.0, n.story.shafts!!.at[1][5], 0.0)
        // And silent it is as it was.
        assertNull(numbers.city.strokes)
        assertEquals(listOf(.55, .7), listOf(numbers.city.slant, numbers.city.moon.fog))
        assertFalse(numbers.city.run { wipesItself || snowIsCut || fogTakesLines || hasSeams || isRimless || moves })

        val p = CityMind(n, n.example(), Company.Story).frame(PressMoment(6.0), page)
        fun dot(x: Int) = row(p, PaletteDots.ROW, x, 1).toList()
        assertEquals(listOf(0f, .45f, 1.1f, 1.7f), dot(PaletteDots.STROKES))
        assertEquals(listOf(120f, .5f, .3f, 0f), dot(PaletteDots.LOW_SUN))
        assertEquals(listOf(3f, 1f, 0f, 0f), dot(PaletteDots.HAND))
        assertEquals(listOf(4f, 5f, 6f, .5f), dot(PaletteDots.STARS + 1))
        assertEquals(listOf(1f, 1f, 0f, 0f), dot(PaletteDots.SEAMS))
        assertEquals(-3.2f, p.fd[1 * 4 + 7], 1e-6f)
    }

    @Test
    fun aMoonThatIsNeverSeenIsNoFault() {
        val n = CityNumbers.read(changed { getJSONObject("city").getJSONObject("moon").put("r", 0) })
        val mind = CityMind(n, n.example(), Company.Story)
        for (hour in listOf(8.0, 12.0)) assertEquals(0f, mind.frame(PressMoment(hour), page).moonp[2], 0f)
    }

    /** The three fronts of the city, one at a time, against the kit. */
    @Test
    fun aFrontLiesWhereTheKitLaysIt() {
        var seen = 0
        val moments = values.getJSONArray("moments")
        for (i in 0 until moments.length()) {
            val m = moments.getJSONObject(i)
            val fronts = m.getJSONArray("fronts")
            for (k in 0 until fronts.length()) {
                val f = fronts.getJSONObject(k)
                val place = f.getInt("i")
                val facts = numbers.story.fronts[place]
                val want = f.getJSONArray("v").let { v -> List(12) { v.getJSONArray(it / 4).getDouble(it % 4) } }
                val got = frontDots(facts, place, wayAt(facts.line, m.getDouble("m"), true)!!, facts.strength)
                want.zip(got.toList()).forEachIndexed { at, (a, b) -> assertTrue("$place at ${m.get("m")}, $at: $a, here $b", abs(a - b) <= 1e-4 * maxOf(1.0, abs(a) / 10)) }
                seen++
            }
        }
        assertEquals(3, seen)
    }

    @Test
    fun aWayBeginsAndEndsWhereItSays() {
        val way = listOf(doubleArrayOf(1.0, 10.0, 0.0), doubleArrayOf(2.0, 20.0, 1.0), doubleArrayOf(2.0, 0.0, 1.0), doubleArrayOf(4.0, 4.0, 0.0))
        assertNull(wayAt(way, .9, false))
        assertNull(wayAt(way, 4.1, false))
        assertEquals(listOf(10.0, 0.0), wayAt(way, .9, true)!!.toList())
        assertEquals(listOf(4.0, 0.0), wayAt(way, 9.0, true)!!.toList())
        assertEquals(listOf(10.0, 0.0), wayAt(way, 1.0, false)!!.toList())
        assertEquals(listOf(15.0, .5), wayAt(way, 1.5, false)!!.toList())
        assertEquals("a leap", listOf(0.0, 1.0), wayAt(way, 2.0, false)!!.toList())
        assertEquals(listOf(4.0), wayAt(listOf(doubleArrayOf(3.0, 4.0)), 7.0, true)!!.toList())
    }

    private val shelf get() = PlaneShelf(CityPack.open(bytes, CityStore.sha256(bytes)), numbers, null)

    @Test
    fun theCloudsLieOnTheirSheet() = shelf.use { planes ->
        val city = CityMind(numbers, numbers.example(), Company.Story).city
        val sheet = cloudSheet(city, planes)
        assertEquals(840 * 770 * 4, sheet.capacity())
        for ((i, c) in city.clouds.withIndex()) {
            val a0 = planes.cloud(i)!![PlaneName.A0]!!
            val x = a0.width / 2
            val y = a0.height / 2
            assertEquals(c.name, a0.bytes[y * a0.width + x], sheet.get(((c.v + a0.y + y) * 840 + c.u + a0.x + x) * 4))
            // The middle of the box lies in the cloud or near it; far from all there is nothing.
            assertTrue(c.name, a0.bytes.any { it.toInt() and 255 > 128 })
        }
        assertEquals(0, sheet.get((769 * 840 + 839) * 4).toInt())
        val wrong = CityNumbers.read(changed { getJSONArray("skies").getJSONObject(2).put("h", 176) })
        try {
            PlaneShelf(CityPack.open(bytes), wrong, null)
            fail("a cloud of another size was taken")
        } catch (e: PackRefused) {
            assertEquals(Refusal.Table, e.why)
        }
    }

    @Test
    fun everyDotKnowsItsWindow() {
        val city = CityMind(numbers, numbers.example(), Company.Story).city
        for (slide in listOf(0f, 1f)) {
            val map = paneMap(city, slide)
            assertEquals(1360 to 2080, map.width to map.height)
            fun at(x: Double, y: Double) = map.bytes[((y + 60) * 2).toInt() * 1360 + ((x + 120) * 2).toInt()].toInt() and 255
            city.panes.forEachIndexed { i, p ->
                val flat = city.flats[p.flat - 1]
                assertEquals("window ${i + 1}", i + 1, at((p.box[0] + p.box[2]) / 2.0 + flat.slideX * slide, (p.box[1] + p.box[3]) / 2.0 + flat.slideY * slide))
            }
            assertEquals("nobody lives in the sky", 0, at(200.0, 100.0))
        }
    }

    private val stock = object : PressStock {
        private val proof = System.getenv("PRESS_PROOF")?.let(::File)?.takeIf { System.getenv("PRESS_CITY") == "proving" }
        private fun picture(name: String, w: Int, h: Int) = Grey(w, h, proof?.let { File(it, "stock/$name.grey").readBytes() } ?: ByteArray(w * h))
        override fun grain() = PressStock.reckoned() + mapOf("tB" to picture("arcs", 512, 512), "tD" to picture("breaks", 1024, 1024), "tG" to picture("pricks", 512, 512))
        override fun clouds() = mapOf("cu" to picture("clouds", 1236, 1680), "dk" to picture("cover", 1236, 1680))
        override fun hairs(seed: Int) = picture("hairs", 824, 1784)
    }

    /** Every fourth number a dot, row for row. */
    private fun row(p: PressFrame, y: Int, from: Int, dots: Int) = p.palette.copyOfRange((y * PressFrame.PALETTE_WIDTH + from) * 4, (y * PressFrame.PALETTE_WIDTH + from + dots) * 4)

    /** Within 1e-4. The kit's list has six figures of a number, so of 320.1234 the last ones are not in it. */
    private fun assertNear(what: String, told: Double, here: Double) {
        val far = far ?: return assertEquals(what, told, here, max(1e-4, abs(told) * 5.1e-6))
        if (!(abs(told - here) <= max(1e-4, abs(told) * 5.1e-6))) far += "$what: $told, here $here"
    }

    /** Where many numbers are asked at once, all that are wrong are told together. */
    private var far: ArrayList<String>? = null

    private fun assertRow(what: String, told: JSONArray, here: FloatArray) {
        assertEquals(what, told.length(), here.size)
        for (i in here.indices) assertNear("$what, dot ${i / 4}, number ${i % 4}", told.getDouble(i), here[i].toDouble())
    }

    private fun assertDots(what: String, told: JSONArray, here: FloatArray) {
        assertEquals(what, told.length() * 4, here.size)
        for (i in here.indices) assertNear("$what, dot ${i / 4}, number ${i % 4}", told.getJSONArray(i / 4).optDouble(i % 4, 0.0), here[i].toDouble())
    }

    private class Asked(val name: String, val moment: PressMoment, val told: JSONObject)

    /** The moments of the kit's list, by the names that the prints have. */
    private val asked: List<Asked> = values.getJSONArray("moments").let { all -> List(all.length()) { all.getJSONObject(it) } }.map { o ->
        when (val m = o.get("m")) {
            is Number -> Asked("h${if (m.toDouble() < 10) "0" else ""}${if (m.toDouble() % 1 == 0.0) "${m.toInt()}" else "${m.toDouble()}".replace('.', '_')}", PressMoment(m.toDouble()), o)
            is JSONObject -> {
                val w = Weather.entries.first { it.name.lowercase() == m.getString("weather") }
                Asked("${m.getString("weather")}-${m.getInt("clock")}", PressMoment(0.0, wish = Wish(w, m.getDouble("clock"), m.getDouble("amount"))), o)
            }
            else -> error("$m")
        }
    }

    private val lay = PressLay(824, 1450, 0f, 0f, 2f, .5f)
    private val page = PressPage(lay, null, null, null, null)

    @Test
    fun everyMomentHasAllNumbersOfTheWebPress() {
        assertEquals(18, asked.size)
        val mind = CityMind(numbers, numbers.example(), Company.Story)
        val windows = CityWindows(numbers)
        val skies = CitySkies(numbers, windows)
        val inks = numbers.inks.size
        // Forwards and backwards: what a picture leaves in the palette is never seen in the next one.
        for (q in asked + asked.asReversed()) {
            val o = q.told
            val a = mind.light(q.moment)
            val w = a.air
            val air = listOf(w.few, w.lid, w.fog, w.rain, w.drizzle, w.bolt, w.fall, w.lie, w.ice, w.smoke, w.heat, w.wind, w.wet)
            o.getJSONArray("air").let { l -> air.forEachIndexed { i, v -> assertNear("${q.name} air $i", l.getDouble(i), v) } }
            assertNear("${q.name} up", o.getDouble("up"), w.up)
            val has = o.getJSONObject("has")
            assertEquals("${q.name} has", has.keys().asSequence().toSet(), w.has.keys.map { it.name.lowercase() }.toSet())
            for ((name, much) in w.has) assertNear("${q.name} has $name", has.getDouble(name.name.lowercase()), much)
            assertEquals(q.name, o.getString("name"), a.name.name.lowercase())
            val pen = mind.pen(a)
            o.getJSONObject("pen").let {
                assertEquals("${q.name} ink", it.getString("ink"), pen.ink.name.lowercase())
                assertEquals("${q.name} ink of the number", it.getString("num"), pen.number.name.lowercase())
                assertNear("${q.name} sure", it.getDouble("sure"), pen.sure)
                assertNear("${q.name} sure of the number", it.getDouble("nsure"), pen.numberSure)
            }

            val clouds = skies.clouds(a, 0.0)
            val c = o.getJSONArray("clouds")
            assertEquals("${q.name} clouds", List(c.length()) { c.getJSONObject(it).run { getString("name") to getInt("over") } }, clouds.map { numbers.skies[numbers.story.clouds[it.place].sky].name to it.over })
            clouds.forEachIndexed { i, k -> assertDots("${q.name} cloud $i", c.getJSONObject(i).getJSONArray("v"), k.dots) }
            val fronts = skies.fronts(a)
            val f = o.getJSONArray("fronts")
            assertEquals("${q.name} fronts", List(f.length()) { f.getJSONObject(it).run { getInt("i") to flagged("light") } }, fronts.map { it.place to (it.facts.at == null) })
            fronts.forEachIndexed { i, k -> assertDots("${q.name} front $i", f.getJSONObject(i).getJSONArray("v"), k.dots) }

            val lit = o.getJSONObject("windows")
            val burning = numbers.panes.associate { p -> p.id to windows.at(p.id, a.hour, a.clock, a.story != null) { w.lid } }.filterValues { (it?.on ?: 0.0) > 0 }
            assertEquals("${q.name} windows", lit.keys().asSequence().toSet(), burning.keys)
            for ((id, p) in burning) lit.getJSONObject(id).let {
                assertNear("${q.name} window $id", it.getDouble("on"), p!!.on)
                assertEquals("${q.name} window $id", it.optString("how"), when (p.how) { Lit.Plain -> ""; Lit.Blind -> "s"; Lit.Television -> "t"; Lit.Shut -> "x" })
                assertLab(it.getString("c"), p.colour)
            }

            val frame = mind.frame(q.moment, page)
            val people = o.getJSONArray("people")
            val here = frame.figures.filter { numbers.figures[it.figure].plant == null }
            assertEquals("${q.name} people", List(people.length()) { people.getJSONArray(it).run { getString(0) to getInt(3) } }, here.map { numbers.figures[it.figure].name to it.pose })
            here.forEachIndexed { i, p ->
                val t = people.getJSONArray(i)
                assertNear("${q.name} person $i x", t.getDouble(1), p.x.toDouble())
                assertNear("${q.name} person $i y", t.getDouble(2), p.y.toDouble())
                assertNear("${q.name} person $i size", t.getDouble(4), p.size.toDouble())
            }

            val rows = o.getJSONObject("rows")
            for (y in listOf(0, 1, 5, 6)) row(frame, y, 1, inks).let { mine ->
                val told = rows.optJSONArray("$y")
                if (told == null) assertTrue("${q.name} row $y is empty", mine.all { it == 0f }) else assertRow("${q.name} row $y", told, mine)
            }
            rows.getJSONArray("4 clouds").let { assertRow("${q.name} clouds in the palette", it, row(frame, 4, 0, it.length() / 4)) }
            rows.getJSONArray("4 front 96 to 119").let { assertRow("${q.name} what is behind", it, row(frame, 4, 96, 24)) }
            rows.getJSONArray("24 windows").let { assertRow("${q.name} windows in the palette", it, row(frame, 24, 1, numbers.panes.size)) }
            assertEquals(q.name, listOf(clouds.size, fronts.size), listOf(frame.skies, frame.fronts))
            assertEquals(q.name, clouds.any { it.over > 0 }, frame.skiesOverLand)
            assertEquals(q.name, a.sides.isNotEmpty(), frame.frontOfWeather)
        }
    }

    /** Lays [value] at the end of [path] into the numbers of a city, or takes away what is there. */
    private fun JSONObject.lay(path: JSONArray, value: Any?) {
        var at: Any = this
        for (i in 0 until path.length() - 1) at = path.get(i).let { k -> (at as? JSONObject)?.get(k as String) ?: (at as JSONArray).get(k as Int) }
        val last = path.get(path.length() - 1)
        when (val o = at) {
            is JSONObject -> if (value == null || value == JSONObject.NULL) o.remove(last as String) else o.put(last as String, value)
            is JSONArray -> o.put(last as Int, value)
        }
    }

    /**
     * `proving-more.json` has what the 18 moments do not ask: lights of the city's own by the clock and by the story, two inks of words, a moon with its own way, windows in a forecast, clouds by
     * the sun, by the clock and by the weather, three kinds of fronts of light, all weathers of a city without low fog and high snow, and pictures that move; inks with names of two words, and such
     * as are called like a word of the light; how each ink is cut, and which window is the nearest where they stand close. The web press made it with the same changes of the same pack.
     */
    @Test
    fun whateverACitySaysTheNumbersAreThoseOfTheWebPress() {
        val more = JSONObject(GZIPInputStream(resource("proving-more.json.gz").inputStream()).reader().readText())
        val said = more.getJSONObject("page")
        fun floats(name: String) = said.getJSONArray(name).let { l -> FloatArray(l.length()) { l.getDouble(it).toFloat() } }
        val page = PressPage(PressLay(206, 363, 0f, 0f, .5f, .5f), floats("words"), floats("number"), null, floats("band"))
        val variants = more.getJSONArray("variants")
        val wrong = ArrayList<String>().also { far = it }
        val poured = ArrayList<String>()
        for (n in 0 until variants.length()) {
            val variant = variants.getJSONObject(n)
            val changes = variant.getJSONArray("changes")
            val city = CityNumbers.read(changed { for (i in 0 until changes.length()) changes.getJSONArray(i).let { lay(it.getJSONArray(0), it.opt(1)) } })
            val mind = CityMind(city, city.example(), Company.Story)
            variant.getJSONArray("grain").let { told -> for (k in 0 until told.length()) assertNear("${variant.getString("name")} grain of ink ${k / 16}, number ${k % 16}", told.getDouble(k), mind.city.grain[k].toDouble()) }
            variant.optJSONObject("panes")?.let { told ->
                for (slide in told.keys()) {
                    val map = paneMap(mind.city, slide.toFloat())
                    assertEquals("windows with slide $slide", told.getLong(slide), map.bytes.fold(-2128831035) { h, v -> (h xor (v.toInt() and 255)) * 16777619 }.toUInt().toLong())
                }
            }
            val moments = variant.getJSONArray("moments")
            for (i in 0 until moments.length()) {
                val o = moments.getJSONObject(i)
                val step = o.optDouble("step", 0.0)
                val moment = when (val m = o.get("m")) {
                    is JSONObject -> PressMoment(0.0, step, o.has("step"), Wish(Weather.entries.first { it.name.lowercase() == m.getString("weather") }, m.getDouble("clock"), m.getDouble("amount")))
                    else -> PressMoment((m as Number).toDouble(), step, o.has("step"))
                }
                val at = "${variant.getString("name")} ${o.get("m")}${if (o.has("step")) " step ${o.get("step")}" else ""}"
                val a = mind.light(moment)
                assertEquals(at, o.getString("name"), a.name.name.lowercase())
                o.getJSONArray("tone").let { l -> for (k in a.tone.v.indices) assertNear("$at tone $k", l.getDouble(k), a.tone.v[k]) }
                val pen = mind.pen(a)
                assertEquals("$at pen", o.getJSONArray("pen").let { it.getString(0) to it.getString(2) }, pen.ink.name.lowercase() to pen.number.name.lowercase())
                assertNear("$at sure", o.getJSONArray("pen").getDouble(1), pen.sure)
                assertNear("$at sure of the number", o.getJSONArray("pen").getDouble(3), pen.numberSure)

                val p = mind.frame(moment, page)
                val told = o.getJSONObject("frame")
                val here = mapOf(
                    "band" to p.band, "Kband" to p.kBand, "wx1_" to p.wx1, "wx2_" to p.wx2, "wx3_" to p.wx3, "sunp" to p.sunp, "moonp" to p.moonp, "moonk_" to floatArrayOf(p.moonk), "Kmoon" to p.kMoon, "Ksun" to p.kSun,
                    "Kcl_" to p.kCl, "Kcs_" to p.kCs, "Kfog_" to p.kFog, "Kline_" to p.kLine, "Ksnow_" to p.kSnow, "Kflake_" to p.kFlake, "qb1" to p.qb1, "qb3" to p.qb3, "lp" to p.lp, "lq" to p.lq, "lc" to p.lc, "bz" to p.bz,
                    "nk" to floatArrayOf(p.skies.toFloat(), if (p.skiesOverLand) 1f else 0f), "nf" to floatArrayOf(p.fronts.toFloat(), if (p.frontOfWeather) 1f else 0f), "nc" to floatArrayOf(p.nc.toFloat()), "nz" to floatArrayOf(p.nz.toFloat()),
                )
                // Where the web press rains hardest, this app has a downpour besides: that much more, and nothing else is another.
                told.optJSONArray("wx1_")?.let { l ->
                    val pour = CityMind.POUR * soft(.88, .98, l.getDouble(2))
                    if (pour > 0) l.put(2, l.getDouble(2) + pour).also { poured += at }
                }
                for (name in told.keys()) assertRow("$at $name", told.getJSONArray(name), here.getValue(name))
                assertEquals("$at takes the longer text", told.has("nk"), p.hasMore)

                val people = o.getJSONArray("people")
                val who = p.figures.filter { city.figures[it.figure].plant == null }
                assertEquals("$at people", List(people.length()) { people.getJSONArray(it).run { Triple(getString(0), getInt(3), getInt(5) == 1) } }, who.map { Triple(city.figures[it.figure].name, it.pose, it.flip) })
                who.forEachIndexed { k, w -> people.getJSONArray(k).let { t -> for ((j, v) in listOf(1 to w.x, 2 to w.y, 4 to w.size)) assertNear("$at person $k, number $j", t.getDouble(j), v.toDouble()) } }

                val rows = o.getJSONObject("rows")
                fun hold(name: String, mine: FloatArray) {
                    val t = rows.optJSONArray(name)
                    for (k in mine.indices) assertNear("$at row $name, dot ${k / 4}, number ${k % 4}", t?.optDouble(k, 0.0) ?: 0.0, mine[k].toDouble())
                }
                for (y in listOf(0, 1, 5, 6)) hold("$y", row(p, y, 1, city.inks.size))
                for (y in listOf(3, 7)) hold("$y", row(p, y, 100, 3))
                hold("4", row(p, 4, 0, 150))
                hold("lines", row(p, 4, 200, city.flats.size + 1))
                hold("bares", row(p, 4, 230, city.flats.size + 1))
                hold("24", row(p, 24, 1, city.panes.size))
            }
        }
        assertTrue("${wrong.size} are wrong: ${wrong.take(40).joinToString("\n")}", wrong.isEmpty())
        assertEquals("downpours: $poured", 4, poured.size)
    }

    @Test
    fun whoeverIsInAPictureIsAmongThoseItNeedsAlsoAtTheirWindows() {
        val anna = numbers.figures.indexOfFirst { it.name == "anna" }
        for (company in Company.entries) {
            val mind = CityMind(numbers, numbers.example(), company)
            var atHome = 0
            for (i in 0..470) {
                val moment = PressMoment(i / 10.0, i.toDouble(), true)
                val now = mind.needs(moment).now
                val there = mind.frame(moment, page).figures.map { it.figure }
                assertTrue("$company at ${i / 10.0}: $there, but $now", now.containsAll(there))
                if (anna in there) atHome++
            }
            // In a forecast her window is one of those that nobody lights.
            if (company == Company.Story) assertTrue("$atHome", atHome > 20) else assertEquals(0, atHome)
            // Her sheet is asked for before her light goes on.
            if (company == Company.Story) assertTrue(anna in mind.needs(PressMoment(2.0)).run { next - now.toSet() })
            for (w in Weather.entries) for (c in 0..47) {
                val moment = PressMoment(0.0, wish = Wish(w, c / 2.0))
                assertTrue("$w at ${c / 2.0}", mind.needs(moment).now.containsAll(mind.frame(moment, page).figures.map { it.figure }))
            }
        }
    }

    /** By the half hour they come and go, but with a front of weather as soon as it is there; and at home nobody asks how warm it is outside. */
    @Test
    fun peopleHaveTheWeatherOfTheirFrontAndAtHomeNoWarmth() {
        val front = numbers.story.fronts.first { it.at != null }
        val hours = numbers.example()
        val before = hours.spells.last { it.from < front.at!! }.weather
        val after = hours.spells.first { it.from == front.at }.weather
        assertTrue(before != after)
        assertEquals(listOf(before, after, after), listOf(front.begins - .01, front.begins, front.at!!).map { CityCast.weatherAt(hours, it) })
        assertEquals("the same change without its front", listOf(before, after), listOf(front.at - .51, front.at - .5).map { CityCast.weatherAt(hours.spells, it) })

        // Anna is told to be out in the heat alone. She sits at her window as before.
        val warm = CityNumbers.read(changed { getJSONObject("story").getJSONArray("people").getJSONObject(0).put("warm", JSONArray("[90,120]")) })
        assertEquals(90.0, warm.story.people[0].warm!!.start, 0.0)
        for (company in Company.entries) for (i in 0..94) assertEquals("$company at ${i / 2.0}", CityCast(numbers).at(hours, i / 2.0, company).size, CityCast(warm).at(warm.example(), i / 2.0, company).size)
    }

    /** The city with leaves: before a front and behind it, whether of weather or of light, they are those of the same day. */
    @Test
    fun theSeasonHoldsOnBothSidesOfAFront() {
        val own = CityNumbers.read(changed {
            getJSONObject("city").put("leaves", JSONArray("[121,286,319]"))
            getJSONArray("inks").let { l -> for (i in 0 until l.length()) l.getJSONObject(i).put("summer", "#00ff00") }
        })
        fun on(day: Int?): CityMind = own.example().let { CityMind(own, Hours(it.start, it.spells, it.days, it.nights, it.temperatures, day = day, story = it.story), Company.Story) }
        val asDrawn = CityMind(numbers, numbers.example(), Company.Story)
        val inks = own.inks.size
        var fronts = 0
        for (q in asked) {
            val drawn = asDrawn.frame(q.moment, page)
            fun rows(p: PressFrame) = listOf(0, 1, 5, 6).map { row(p, it, 1, inks).toList() }
            assertEquals("${q.name}, no day is told", rows(drawn), rows(on(null).frame(q.moment, page)))
            assertEquals("${q.name}, the leaves have turned", rows(drawn).take(1), rows(on(300).frame(q.moment, page)).take(1))
            if (drawn.fronts == 0) continue
            fronts++
            val summer = on(190).frame(q.moment, page)
            val behind = row(drawn, 5, 1, inks).toList().chunked(4)
            val green = row(summer, 5, 1, inks).toList().chunked(4)
            assertTrue("${q.name}, green behind the front too", behind.indices.any { behind[it] != green[it] })
        }
        assertEquals(3, fronts)
    }

    /**
     * What the season does besides colour: leaves that lie nowhere are printed as the ground under them, loose ones are as many as have fallen, bare paper is winter's. And a downpour has more
     * strokes than a steady rain. With the same weather on both sides of a front all of it is the same before it and behind it.
     */
    @Test
    fun whatLiesFallsAndPoursIsTheSameOnBothSidesOfAFront() {
        val (loose, leaves, ground) = listOf("hill", "wallb", "sand").map { key -> numbers.inks.indexOfFirst { it.key == key && it.flat == "mid" } }
        val own = CityNumbers.read(changed {
            getJSONObject("city").put("leaves", JSONArray("[121,286,319]"))
            getJSONArray("inks").run {
                getJSONObject(loose).put("loose", 1)
                getJSONObject(leaves).put("lies", "sand").put("summer", "#00ff00")
            }
            getJSONArray("flats").let { l -> for (i in 0 until l.length()) l.getJSONObject(i).put("winter", "#406080") }
        })
        val front = own.story.fronts.first { it.at != null }.at!!
        val inks = own.inks.size
        fun on(day: Int, spells: List<Spell>) = own.example().let { CityMind(own, Hours(it.start, spells, it.days, it.nights, it.temperatures, day = day, story = it.story), Company.Story) }

        // A front of weather, with a downpour before it and behind it.
        val pours = listOf(Spell(0.0, Weather.Rain, 1.0), Spell(front, Weather.Rain, 1.0))
        val seen = listOf(190, 300, 330, 20).associateWith { day ->
            val p = on(day, pours).frame(PressMoment(front - 1), page)
            assertTrue("no front of weather", p.frontOfWeather)
            fun bares(from: Int) = row(p, PaletteDots.ROW, from, own.flats.size + 1).toList()
            fun manners(y: Int) = row(p, y, 1, inks).toList().chunked(4).map { it.take(3) }
            assertEquals("day $day, inks", row(p, 0, 1, inks).toList(), row(p, PaletteDots.INKS_BEHIND, 1, inks).toList())
            assertEquals("day $day, their manners", manners(1), manners(PaletteDots.MANNERS_BEHIND))
            assertEquals("day $day, bare paper", bares(PaletteDots.BARES), bares(PaletteDots.BARES_BEHIND))
            assertEquals("day $day, what falls", p.wx1.toList(), row(p, PaletteDots.ROW, PaletteDots.BEHIND, 1).toList())
            assertEquals("day $day, a downpour", 1 + CityMind.POUR, p.wx1[2].toDouble(), 1e-6)
            fun ink(i: Int) = row(p, 0, i + 1, 1).toList()
            Triple(ink(leaves) == ink(ground), ink(loose)[3], bares(PaletteDots.BARES))
        }
        assertEquals("where leaves lie", listOf(true, false, false, true), seen.values.map { it.first })
        assertEquals("loose ones", listOf(0f, 1f), listOf(190, 300).map { seen.getValue(it).second })
        assertTrue("some still lie in December", seen.getValue(330).second in .01f.. .99f)
        assertTrue("winter's paper", seen.getValue(20).third != seen.getValue(190).third)

        // Fronts of light.
        var fronts = 0
        for (q in asked) {
            if (q.moment.wish != null) continue
            val summer = on(190, own.example().spells).frame(q.moment, page)
            if (summer.fronts == 0 || summer.frontOfWeather) continue
            fronts++
            fun behind(p: PressFrame, i: Int) = listOf(PaletteDots.INKS_BEHIND, PaletteDots.MANNERS_BEHIND).map { row(p, it, i + 1, 1).toList() }
            assertEquals("${q.name}, summer", behind(summer, ground), behind(summer, leaves))
            assertTrue("${q.name}, October", on(300, own.example().spells).frame(q.moment, page).let { behind(it, ground) != behind(it, leaves) })
        }
        assertEquals(2, fronts)
    }

    /** Only what is another is laid again: the palette goes to the chip as a whole. */
    @Test
    fun thePaletteIsNewOnlyWhereSomethingChanges() {
        fun turns(mind: CityMind, hour: Double) = (1..5).map { mind.frame(PressMoment(hour, it.toDouble(), true), page).paletteTurn }.distinct().size
        val plain = CityMind(numbers, numbers.example(), Company.Story)
        for (hour in listOf(5.0, 17.0, 22.5, 41.0)) assertEquals("nothing drifts at $hour", 1, turns(plain, hour))
        // Behind a change of weather the step of the rain stands in the palette.
        assertEquals(5, turns(plain, 35.0))
        val drifts = CityNumbers.read(changed { getJSONObject("story").getJSONArray("clouds").getJSONObject(2).put("drift", .2) })
        val mind = CityMind(drifts, drifts.example(), Company.Story)
        assertEquals("a cloud that drifts", 5, turns(mind, 3.0))
        assertTrue(mind.frame(PressMoment(3.0, 1.0, true), page).moves)
        assertEquals("a television", 5, turns(plain, 7.0))
    }

    /** Lights that a city names itself stand closer together on a short day, but none is left out and nothing jumps. */
    @Test
    fun ownLightsFindRoomOnAShortDay() {
        val own = CityNumbers.read(changed {
            getJSONObject("city").put("keys", JSONObject("""{"sunrise":[[-4,"night"],[-1,"ember"],[5,"morning"]],"sunset":[[-5,"late"],[0.5,"ember"],[5,"night"]]}"""))
            put("light", JSONObject("""{"ember":{"like":"gold","haze":0.6}}"""))
        })
        val by = CityLight(own)
        for (day in listOf(DayLight(7.2, 17.7), DayLight(11.0, 13.0), DayLight(2.0, 23.5), DayLight.ALWAYS, DayLight.NEVER)) {
            val hours = Hours(0.0, listOf(Spell(0.0, Weather.Clear)), listOf(day), listOf(MoonNight(.5, 12.1, 12.2)))
            val names = HashSet<LightName>()
            var last: Light? = null
            for (i in 0..4800) {
                val a = by.at(hours, i / 200.0)
                names += a.name
                last?.let { l -> for (k in a.tone.v.indices) assertEquals("${day.sunrise}..${day.sunset} at ${i / 200.0}, number $k", l.tone.v[k], a.tone.v[k], .09) }
                last = a
            }
            if (day.seen && day !== DayLight.ALWAYS) assertTrue("${day.sunrise}: $names", names.containsAll(listOf(LightName.Night, LightName.Gold, LightName.Morning, LightName.Noon, LightName.Late)))
        }
    }

    /** Yes or no, or the kit's 1 and 0. */
    private fun JSONObject.flagged(name: String) = when (val v = opt(name)) { null, JSONObject.NULL -> false; is Boolean -> v; else -> (v as Number).toInt() != 0 }

    /**
     * Without clouds and fronts the shorter text of the last pass, with them the longer one. With PRESS_PROOF=<folder> and PRESS_CITY=proving every moment is printed, and the calls are
     * written there as [PressProofTest] does, so that a browser holds them against the web press.
     */
    @Test
    fun theHandPrintsTheCityWithItsWindowsAndWithItsClouds() = shelf.use { planes ->
        val mind = CityMind(numbers, numbers.example(), Company.Story, planes.weights)
        val proof = System.getenv("PRESS_PROOF")?.let(::File)?.takeIf { System.getenv("PRESS_CITY") == "proving" }
        PaperChip(proof).use { paper ->
            val hand = PressHand(mind, planes, stock, { _, _ -> page }, Executor { it.run() }) {}
            hand.open()
            for (q in if (proof != null) asked else asked.filter { it.name in setOf("h08_5", "h22_5", "h35", "h36") }) {
                var tries = 0
                while (!hand.print(q.moment, page) || !hand.isWhole) {
                    hand.work()
                    assertTrue("no picture", ++tries < 1000)
                }
                val clouds = q.told.getJSONArray("clouds")
                val fronts = q.told.getJSONArray("fronts")
                val more = clouds.length() + fronts.length() > 0
                assertEquals(q.name, PressPrograms.frame(more, panes = true), paper.printed)
                if (more) {
                    assertEquals(q.name, listOf(clouds.length(), if ((0 until clouds.length()).any { clouds.getJSONObject(it).getInt("over") > 0 }) 1 else 0), paper.said["nk"])
                    assertEquals(q.name, listOf(fronts.length(), if ((0 until fronts.length()).any { !fronts.getJSONObject(it).flagged("light") }) 1 else 0), paper.said["nf"])
                }
                paper.name(q.name)
            }
            assertNotNull(paper.said["corner"])
        }
    }
}
