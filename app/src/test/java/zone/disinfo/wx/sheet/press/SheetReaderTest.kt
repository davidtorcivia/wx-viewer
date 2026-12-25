package zone.disinfo.wx.sheet.press

import java.util.Random
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** The reader takes a good pack as it is, and refuses every other by name, without a crash and without asking for room that nobody has measured. */
class SheetReaderTest {
    private fun refused(what: String, vararg why: Refusal, work: () -> Unit) {
        try {
            work()
        } catch (e: PackRefused) {
            assertTrue("$what: ${e.why} ${e.message}", e.why in why)
            return
        }
        fail("$what was taken")
    }

    private fun refused(what: String, file: ByteArray, vararg why: Refusal) = refused(what, *why) { SheetKit.open(file) }

    @Test
    fun aGoodPackSaysWhatWasPutIn() {
        val p = SheetKit.open(SheetKit.sample())
        assertEquals("sample", p.land)
        assertEquals("sha", p.sha256)
        assertEquals(420f, p.width, 0f)
        assertEquals(.8f, p.short.z, 0f)
        assertEquals(-20f, p.short.x, 0f)
        assertEquals(-.47f, p.slant, 1e-6f)
        val t = p.table
        assertEquals(listOf("noon", "low", "night", "grey", "storm", "snow"), t.lights.map { it.id })
        assertEquals(1.2f, t.lights[2].night.k, 0f)
        assertEquals(1.15f, t.lights[0].night.k, 0f)
        assertTrue(t.lights[4].isFront && t.cutLight === t.lights[4])
        assertEquals("woman", t.company[1].who)
        assertTrue(t.company[1].ownInk)
        // Nothing said of rain: as much as nobody minds; and in clear weather less.
        assertTrue(1.0 in t.company[1].whens[0].rain)
        val c = p.cuts(checkNotNull(t.cutLight?.cuts))
        assertEquals(8, c.head.corners)
        assertEquals(SheetKit.LEAVES.size * 8, c.leaves.size)
        // Every one of the two boards has four sides, each with two triangles of rim.
        assertEquals(8 + 8, c.cornerCount)
        assertEquals(listOf(6 + 24, 6 + 24, 2), c.draws.map { it.count })
        assertEquals(60, c.triangles.size)
        assertEquals(c.cornerCount - 1, c.triangles.max())
    }

    @Test
    fun filesThatAreCutForeignOrOfAnotherVersionAreRefused() {
        val b = SheetKit.sample()
        refused("nothing", ByteArray(0), Refusal.Short)
        refused("a web page", "<!doctype html><title>404</title>".toByteArray(), Refusal.Magic)
        refused("a newer pack", SheetKit.sample(version = 3), Refusal.Newer)
        refused("a pack of the last century", SheetKit.sample(version = -1), Refusal.Newer)
        refused("an older pack", SheetKit.sample(version = 1), Refusal.Version)
        refused("too much", b.copyOf(4_000_001), Refusal.Big)
        for (n in listOf(16, 17, 100, b.size / 2, b.size * 9 / 10, b.size - 9)) refused("cut at $n", b.copyOf(n), Refusal.Length, Refusal.Table)
        for (length in listOf(-1, Int.MAX_VALUE, 262_145, b.size)) refused("a table of $length", b.copyOf().also { java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(12, length) }, Refusal.Length)
        refused("no text", b.copyOf().also { it[40] = -1 }, Refusal.Table)
    }

    @Test
    fun whatThisAppDoesNotKnowIsNewer() {
        refused("a need", SheetKit.sample { put("need", JSONArray(listOf("cuts", "music"))) }, Refusal.Newer)
        // Lightning is drafted in the library and not built here: a pack that cannot do without it says so.
        refused("lightning", SheetKit.sample { put("need", JSONArray(listOf("flash"))) }, Refusal.Newer)
        assertNotNull(SheetKit.open(SheetKit.sample { put("later", JSONObject().put("x", 1)) }))
    }

    private fun JSONObject.at(path: String): Pair<Any, String> {
        val way = path.split('.')
        var o: Any = this
        for (w in way.dropLast(1)) o = if (o is JSONArray) o.get(w.toInt()) else (o as JSONObject).get(w)
        return o to way.last()
    }

    private fun JSONObject.set(path: String, v: Any?) {
        val (o, last) = at(path)
        if (o is JSONArray) o.put(last.toInt(), v) else (o as JSONObject).put(last, v)
    }

    @Test
    fun everyNumberInTheTableHasItsBounds() {
        val long = JSONArray(List(65) { JSONObject().put("id", "x$it").put("part", 8).put("at", JSONArray(listOf(0, 0, 1, 1))) })
        for ((path, v) in listOf(
            "size" to JSONArray(listOf(420)), "size.0" to 2000, "size.0" to "420", "size.1" to -1, "frame.tall.0" to 0, "frame.short" to JSONArray(), "frame" to 3, "land" to "", "land" to 7,
            "steps" to 99, "steps" to -1, "steps" to 1.5, "steps" to 11, "steps" to "7", "tone" to 12, "stages" to 4, "back" to .1, "seasons" to JSONArray(listOf(JSONObject().put("steps", 7))), "seasons" to JSONArray(listOf(JSONObject().put("months", JSONArray(listOf(1))))),
            "seasons" to JSONArray(listOf(JSONObject().put("months", JSONArray(listOf(0))).put("steps", 7))), "lights.0.open" to 11, "lights.0.open_tall" to 99, "lights.0.wash" to JSONArray(listOf(1, 1, 1)), "lights.0.wash" to JSONArray(listOf(1, 1, 1, 2)), "wetink" to JSONArray(listOf(1, 1)), "wet" to JSONObject().put("part", 3),
            "lights" to JSONArray(), "lights" to 4, "lights" to JSONArray(List(17) { JSONObject() }), "lights.0" to 5, "lights.0.kind" to "sunny", "lights.0.sun" to 91, "lights.0.sun" to JSONObject.NULL, "lights.0.plate" to 40,
            "lights.0.plate" to 11, "lights.0.half" to "noon", "lights.0.comes" to "over", "lights.0.months" to JSONArray(listOf(13)), "lights.0.tint" to JSONArray(listOf(1, 1, 9)), "lights.2.night.k" to 9, "lights.2.night.ink" to 3,
            "lights.0.strip.sky" to JSONArray(), "lights.0.strip.ground" to "red", "lights.4.cuts.bin" to 0, "lights.4.cuts.head" to 77, "lights.4.takes.at" to JSONArray(listOf(0, 0, 0, 10)), "lights.4.takes.part" to 11,
            "lights.0.cuts" to JSONObject().put("bin", 11).put("head", 12), "lights.0.pieces" to JSONArray(listOf(JSONObject().put("part", 8).put("at", JSONArray(listOf(0, 0, 9, 9))))),
            "company" to long, "company.1.id" to "woman", "company.0.part" to 11, "company.0.part" to JSONObject.NULL, "company.0.at.2" to -4, "company.0.step" to 4, "company.0.step" to 1.5, "company.0.grows" to "old", "company.0.frame" to "wide",
            "company.0.when.0.hours" to JSONArray(listOf(9, 25)), "company.0.when.0.hours" to 9, "company.0.when.0.rain" to 10, "company.0.when.0.storm" to "much", "company.0.when.0.deg" to JSONArray(listOf(0, 1, 2)),
            "company.0.when.0.of" to 5, "company.0.when.0.of" to JSONArray(listOf(5)), "company.0.when.0.kinds" to JSONArray(listOf(1)), "company.0.when.0.stage" to 3, "company.0.when" to JSONArray(List(9) { JSONObject() }),
            "shadows.0.of" to "nobody", "shadows.0.sun" to JSONObject.NULL, "shadows.0.ink" to JSONArray(listOf(1, 1, 2)), "shadows.0.turn" to JSONArray(listOf(1)), "heaven.sun.way" to JSONArray(), "heaven.moon.r" to 0, "heaven.stars.n" to 401,
            "heaven.stars.ink.0" to -1, "heaven.path.x" to JSONObject.NULL, "heaven.path.part" to 12, "fall.rain.pace" to 0, "fall.rain.slant" to 3, "fall.rain.ticks.0" to JSONArray(listOf(1)), "fall.rain.veil.a" to 2, "fall.snow.where" to 12,
            "fall.rain.land" to JSONArray(listOf(1, 2, 3)), "gust.dir" to 0, "gust.first" to JSONArray(), "gust.first.0.3" to 1, "parts.0.at" to 4, "parts.0.at" to -8, "parts.0.len" to 0, "parts.0.w" to 5000, "parts.0.w" to 1.5,
            "parts.0.as" to "gif", "parts.11.raw" to 0, "parts.11.raw" to 5_000_000, "parts" to JSONArray(List(161) { JSONObject() }), "parts" to JSONObject.NULL,
        )) refused("$path = $v", SheetKit.sample { set(path, v) }, Refusal.Table)
        refused("a part that reaches out", SheetKit.sample { set("parts.12.len", 100_000) }, Refusal.Length)
        // A land of 420 x 756 units needs no plate of 4000 dots, and none may ask for the room.
        refused("a giant plate", SheetKit.sample { set("parts.0.w", 4000) }, Refusal.Big)
    }

    @Test
    fun aPictureThatLiesAboutItselfIsNeverUnpacked() {
        var asked = 0
        val p = SheetReader.open(SheetKit.sample(pictures = { picture(4096, 4096, 0, says = 20 to 20); flat(ByteArray(100_000), says = 10); flat(ByteArray(10), says = 100_000) }), "", object : SheetPictures {
            override fun read(file: ByteArray, part: Int, shrink: Int): Dots? {
                asked++
                return SheetKit.pictures.read(file, part, shrink)
            }
        })
        refused("a bomb", Refusal.Damaged) { p.dots(13) }
        assertEquals(0, asked)
        refused("flat bytes as a picture", Refusal.Damaged) { p.dots(11) }
        refused("more bytes than it says", Refusal.Damaged) { p.cuts(CutsAt(14, 12)) }
        refused("fewer bytes than it says", Refusal.Damaged) { p.cuts(CutsAt(15, 12)) }
        assertEquals(140, p.dots(0).width)
        p.close()
        refused("closed", Refusal.Closed) { p.dots(0) }
    }

    @Test
    fun noTriangleAsksForWhatIsNotThere() {
        fun cuts(bin: ByteArray = SheetKit.bin(SheetKit.CORNERS, SheetKit.TRIANGLES, SheetKit.LEAVES), change: JSONObject.() -> Unit = {}) {
            SheetKit.open(SheetKit.sample(bin = bin, head = SheetKit.head(change))).let { it.cuts(checkNotNull(it.table.cutLight?.cuts)) }
        }
        cuts()
        val c = SheetKit.CORNERS
        val t = SheetKit.TRIANGLES
        val l = SheetKit.LEAVES
        refused("a corner that is not there", Refusal.Table) { cuts(SheetKit.bin(c, t.dropLast(1) + 8, l)) }
        refused("a hanger that is not there", Refusal.Table) { cuts(SheetKit.bin(c.dropLast(1) + intArrayOf(0, 0, 2, 0, 0), t, l)) }
        refused("an ink that is not there", Refusal.Table) { cuts(SheetKit.bin(c.dropLast(1) + intArrayOf(0, 0, 1, 0, 2), t, l)) }
        refused("a leaf on nothing", Refusal.Table) { cuts(SheetKit.bin(c, t, l.dropLast(1) + intArrayOf(0, 0, 0, 1, 2, 0, 0))) }
        for ((path, v) in listOf(
            "nV" to 9, "nV" to 0, "nV" to 70_000, "nI" to 13, "nL" to 3, "nF" to JSONArray(listOf(0, 0, 0, 0, 1)), "nF" to 0, "paper" to JSONArray(listOf(300, 0, 0)), "inks" to JSONArray(), "inks.0.K" to JSONArray(listOf(1)), "inks.0.g.0" to 3,
            "leaf" to JSONArray(listOf(0, 2)), "leaf" to JSONObject.NULL, "slope" to JSONArray(listOf(1)), "hang" to JSONArray(), "hang.0" to JSONArray(listOf(1)), "hang.1.0" to 15, "hang.1.5" to 5, "hang.1.5" to 1, "hang.1.3" to -1,
            "draw.0.m" to "gold", "draw.0.from" to 12, "draw.0.from" to 5, "draw.0.n" to 7, "draw.0.n" to -3, "draw.2.b" to 3, "draw.2.a" to -1, "pose.at" to JSONArray(), "pose.x" to JSONObject.NULL, "Kf" to JSONObject.NULL, "gap" to 0,
        )) refused("$path = $v", Refusal.Table) { cuts { set(path, v) } }
        refused("no table", Refusal.Table) { SheetCuts.read("[1]".toByteArray(), ByteArray(0), "cuts") }
        refused("deep parents", Refusal.Table) { cuts { put("hang", JSONArray(List(8) { i -> JSONArray(listOf(1, 0, 0, 1, 0, i - 1, 0, 0, 0, 0)) })) } }
    }

    /** Whatever is changed in a file, it is taken or refused; it never crashes, hangs, or asks for more than there is. */
    @Test
    fun noBrokenFileDoesAnythingElseThanBeRefused() {
        val good = SheetKit.sample()
        val r = Random(7)
        var taken = 0
        repeat(6000) { n ->
            val b = good.copyOf(if (n % 5 == 0) r.nextInt(good.size) else good.size)
            repeat(1 + r.nextInt(4)) { if (b.isNotEmpty()) b[r.nextInt(if (n % 2 == 0) b.size else minOf(b.size, 6000))] = if (r.nextBoolean()) r.nextInt(256).toByte() else "0123456789-.e[]{},\"".random(kotlin.random.Random(n)).code.toByte() }
            try {
                val p = SheetKit.open(b)
                for (l in p.table.lights) {
                    p.size(l.plate)
                    l.cuts?.let { CutsAtRest(p.cuts(it), SheetWind(p.table), .5f) }
                }
                p.ready(SheetKit.NOON, SheetKit.PLACE)
                p.inks(SheetKit.NOON, SheetKit.PLACE)
                taken++
            } catch (_: PackRefused) {
            }
        }
        // Some bytes matter to nobody, or change a number within its bounds.
        assertTrue("$taken", taken in 100..5000)
    }

    @Test
    fun sizesComeFromTheFirstBytes() {
        assertNull(SheetReader.size(ByteArray(40)))
        assertNull(SheetReader.size(ByteArray(3)))
    }
}
