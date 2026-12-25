package zone.disinfo.wx.city.press

import java.io.File
import java.util.concurrent.Executor
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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

    private val bytes = resource("proving.pack")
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
        assertEquals(2, CityPack.ENGINE)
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

    /** With PRESS_PROOF=<folder> and PRESS_CITY=proving the calls are written there as [PressProofTest] does, so that a browser compiles both editions of the last pass. */
    @Test
    fun theHandPrintsTheCityWithItsWindowsAndWithItsClouds() = shelf.use { planes ->
        val mind = CityMind(numbers, numbers.example(), Company.Story, planes.weights)
        // The mind knows nothing of clouds and fronts yet: one of each, which no dot of the sheet belongs to, takes the longer text of the last pass.
        var isMore = false
        val both = object : PressMind by mind {
            override fun frame(moment: PressMoment, page: PressPage): PressFrame = mind.frame(moment, page).let { if (isMore) more(it) else it }
        }
        val lay = PressLay(824, 1450, 0f, 0f, 2f, .5f)
        val page = PressPage(lay, null, null, null, null)
        PaperChip(System.getenv("PRESS_PROOF")?.let(::File)?.takeIf { System.getenv("PRESS_CITY") == "proving" }).use { paper ->
            val hand = PressHand(both, planes, stock, { _, _ -> page }, Executor { it.run() }) {}
            hand.open()
            // In the browser the second and the third must be the same picture.
            for ((m, with) in listOf("5" to false, "22.5" to false, "22.5" to true)) {
                isMore = with
                val moment = PressMoment(m.toDouble())
                var tries = 0
                while (!hand.print(moment, page) || !hand.isWhole) {
                    hand.work()
                    assertTrue("no picture", ++tries < 1000)
                }
                assertEquals(PressPrograms.frame(more = isMore, panes = true), paper.printed)
                paper.name("h${m.replace('.', '_')}${if (with) "-more" else ""}")
            }
            assertNotNull(paper.said["corner"])
            assertEquals(listOf(1, 0), paper.said["nk"])
            assertEquals(listOf(1, 0), paper.said["nf"])
        }
    }

    /** The same picture with one cloud and one front in row 4 that have no strength. */
    private fun more(p: PressFrame) = PressFrame(
        p.palette.copyOf().also { v ->
            val dots = frontDots(numbers.story.fronts[1], 1, numbers.story.fronts[1].line[0].copyOfRange(1, 5), 0.0)
            dots.copyInto(v, (PaletteDots.ROW * PressFrame.PALETTE_WIDTH + PaletteDots.FRONTS) * 4)
        }, -1, p.figures, p.sky, p.band, p.wx1, p.wx2, p.wx3, p.sunp, p.moonp, p.moonk, p.qb1, p.qb2, p.qb3, p.foot, p.nc, p.cw, p.ci, p.fd, p.nl, p.lp, p.lq, p.lc, p.nz, p.bz, p.paper, p.kBand, p.kCl, p.kCs, p.kSun, p.kMoon, p.kFog, p.kLine,
        p.kSnow, p.kWarm, p.kFlake, p.words, p.top, p.falls, p.moves, skies = 1, fronts = 1,
    )
}
