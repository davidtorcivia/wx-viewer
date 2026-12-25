package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.sheet.MoonAt

/** Which lights an hour has, who is there, and where the edge of a storm stands. The same against the web press, number for number: SheetProofTest. */
class SheetMixTest {
    private val pack = SheetKit.open(SheetKit.sample())
    private val land = pack.table

    private fun mix(h: SheetHour) = SheetMix(land, h, SheetKit.PLACE)
    private fun shares(h: SheetHour) = mix(h).weights.associate { it.light.id to it.share }

    @Test
    fun theSunMovesTheLightWithoutAStep() {
        assertEquals(mapOf("noon" to 1.0), shares(hour(sun = 60.0)))
        val half = shares(hour(sun = 21.5))
        assertEquals(.5, half.getValue("noon"), 1e-9)
        assertEquals(.5, half.getValue("low"), 1e-9)
        var last = shares(hour(sun = 60.0))
        for (i in 0..1400) {
            val now = shares(hour(sun = 60 - i / 10.0))
            assertEquals(1.0, now.values.sum(), 1e-9)
            for (id in now.keys + last.keys) assertTrue("$id at ${60 - i / 10.0}", abs((now[id] ?: 0.0) - (last[id] ?: 0.0)) < .012)
            last = now
        }
        assertEquals(mapOf("night" to 1.0), last)
    }

    @Test
    fun cloudIsMixedAndAStormComesFromTheWindsSide() {
        assertEquals(.5, shares(hour(cloud = .5)).getValue("grey"), 1e-9)
        assertNull(mix(hour(cloud = 1.0)).front)
        var edge = -1e9f
        val stages = ArrayList<Int>()
        for (i in 1..100) {
            val m = mix(hour(storm = i / 100.0, rain = .8, cloud = 1.0))
            assertEquals("storm", checkNotNull(m.front).light.id)
            assertTrue(m.fr[0] > edge && m.fr[2] == 1f)
            edge = m.fr[0]
            stages += m.stage
        }
        // Still, the first gust, the storm: each a clean cut, and never back.
        assertEquals(listOf(0, 1, 2), stages.distinct())
        assertEquals(stages.sorted(), stages)
        val goes = (99 downTo 1).map { mix(hour(storm = it / 100.0, stormGoes = true)).stage }
        assertEquals(listOf(2, 1, 0), goes.distinct())
        // One that goes moves on in the same direction.
        assertTrue(mix(hour(storm = .3, stormGoes = true)).fr[0] > mix(hour(storm = .8, stormGoes = true)).fr[0])
    }

    @Test
    fun aFrontOfSnowTurnsItsTreeInOneBeat() {
        // Without a word about it the nearest wait until the edge has passed; with `back` they turn as in a storm.
        fun stages(file: ByteArray, goes: Boolean = false) = SheetKit.open(file).let { p -> (1..99).map { p.mix(hour(white = it / 100.0).copy(whiteGoes = goes), SheetKit.PLACE) } }
        fun turns(m: List<SheetMix>) = m.zipWithNext().withIndex().filter { (_, v) -> v.first.stage != v.second.stage }.map { (i, v) -> (i + 2) / 100.0 to v.second.stage }
        assertEquals(listOf(.56 to 2), turns(stages(SheetKit.sample())))
        val three = stages(SheetKit.sample { put("back", .8) })
        assertEquals(listOf(.26 to 1, .80 to 2), turns(three))
        assertTrue(three.all { it.open == 6 && it.pair == null })
        // Two lands with a tree each: one beat, no first gust, and both lands without their trees are there.
        val pair = stages(SheetKit.twoTrees())
        assertEquals(listOf(.46 to 2), turns(pair))
        for (m in pair) {
            assertEquals(13 to 14, m.pair)
            assertTrue(m.plates().containsAll(listOf(0, 5, 13, 14)) && m.weights.size <= 3 && m.og == 0.0)
            assertEquals(15, m.steps)
        }
        // A storm has cuts and needs no second land; in another month stands another tree.
        val p = SheetKit.open(SheetKit.twoTrees())
        assertNull(p.mix(hour(storm = .5), SheetKit.PLACE).pair)
        assertEquals(7, p.mix(hour().copy(month = 8), SheetKit.PLACE).steps)
    }

    @Test
    fun theMoonStandsClearOrNotAtAll() {
        fun moon(h: SheetHour, file: ByteArray = SheetKit.sample()) = checkNotNull(SheetKit.open(file).mix(h, SheetKit.PLACE).moon).strength
        val night = hour(sun = -30.0, clock = 23.0, moon = MoonAt(1f, 1f))
        assertEquals(1.0, moon(night), 0.0)
        // Never half: over half the cloud it is gone, and it goes by the snow that falls, not by what lies.
        assertEquals(1.0, moon(night.copy(cloud = .5)), 0.0)
        assertEquals(0.0, moon(night.copy(cloud = .6)), 0.0)
        assertEquals(1.0, moon(night.copy(white = 1.0)), 0.0)
        assertEquals(0.0, moon(night.copy(snow = .2)), 0.0)
        // Not behind leaves.
        assertEquals(0.0, moon(night, SheetKit.twoTrees()), 0.0)
        assertEquals(1.0, moon(night.copy(month = 8), SheetKit.twoTrees()), 0.0)
    }

    @Test
    fun theEdgeIsWhereItsNoiseSaysAndInsideTheCloud() {
        val m = mix(hour(storm = .5, rain = .8))
        assertTrue(m.isLeft)
        val x = m.edgeAt(200.0, 0.0, 412.0)
        assertTrue("$x", x > 0 && x < 412)
        assertTrue(m.off(x - 2, 200.0) > 2)
        assertTrue(m.off(x + 1, 200.0) <= 2)
        assertNotNull(pack.front(hour(storm = .5), SheetKit.PLACE, null))
        assertNull(pack.front(hour(), SheetKit.PLACE, null))
        // Before it comes and when all of it is there, it does not cross the number.
        val box = SheetKit.PLACE.words[1]
        assertEquals(box.left - 4, checkNotNull(pack.front(hour(storm = .01), SheetKit.PLACE, null)).edge(200f), .01f)
        assertEquals(box.right + 4, checkNotNull(pack.front(hour(storm = 1.0), SheetKit.PLACE, null)).edge(200f), .01f)
    }

    @Test
    fun companyComesByItsConditions() {
        fun who(h: SheetHour) = mix(h).wants().values.map { it.id }
        assertEquals(listOf("woman"), who(hour(clock = 12.0)))
        assertEquals(emptyList<String>(), who(hour(clock = 20.0)))
        assertEquals(emptyList<String>(), who(hour(clock = 12.0, rain = .5)))
        // At the first gust nobody is there but whom the gust itself brings.
        assertEquals(listOf("dog"), who(hour(storm = .4, rain = .2)))
        assertTrue("snowbank" in who(hour(white = .5)))
    }

    /** Snow leaves at night: until its edge has passed them people stand in its light, and nobody turns black at once. */
    @Test
    fun whoeverStandsUnderAFrontHasItsLight() {
        val bank = checkNotNull(land.of("snowbank"))
        val night = hour(sun = -14.0, clock = 1.0)
        fun lit(h: SheetHour) = mix(h).lit(bank).let { it.tint.toList() + it.nk.toList() + it.night.toFloat() }
        fun far(a: List<Float>, b: List<Float>) = a.zip(b).maxOf { (x, y) -> abs(x - y) }
        val snow = lit(night.copy(white = 1.0))
        val bare = lit(night)
        assertTrue(far(snow, bare) > .05)
        for (goes in listOf(false, true)) {
            var last = if (goes) snow else bare
            for (i in 1..499) {
                val now = lit(night.copy(white = (if (goes) 500 - i else i) / 500.0, whiteGoes = goes))
                assertTrue("$i $goes", far(now, last) < .03)
                last = now
            }
            assertTrue(far(last, if (goes) bare else snow) < 1e-4)
        }
        // What falls is everywhere, so it goes with the whole way.
        assertEquals(mix(night.copy(white = 1.0)).falling.night, mix(night.copy(white = .998, whiteGoes = true)).falling.night, .01)
        // A front of snow has the sky of the hour; a storm hides it.
        assertEquals(listOf(false, true), listOf(night.copy(white = .5), night.copy(storm = .5)).map { mix(it).hidesHeaven })
    }

    /** The shadow of the morning goes and that of the evening comes within an hour and a half round noon; if they are the same it does not even tremble. */
    @Test
    fun shadowsPassNoonWithoutAStep() {
        fun two(part: Int) = SheetKit.open(SheetKit.sample { val s = getJSONArray("shadows"); s.getJSONObject(0).put("half", "am").remove("of"); s.put(JSONObject(s.getJSONObject(0).toString()).put("half", "pm").put("part", part)) })
        fun at(p: SheetFile, noon: Double) = p.mix(hour(sun = 60.0).copy(noon = noon, isMorning = noon < 0), SheetKit.PLACE).shadows { true }
        val other = two(3)
        var last = at(other, -1.0).associate { it.first.sheet.part to it.second }
        assertEquals(mapOf(9 to 1.0), last)
        for (i in -99..100) {
            val now = at(other, i / 100.0).associate { it.first.sheet.part to it.second }
            for (part in listOf(3, 9)) assertTrue("$i", abs((now[part] ?: 0.0) - (last[part] ?: 0.0)) < .02)
            last = now
        }
        assertEquals(mapOf(3 to 1.0), last)
        for (i in -100..100) assertEquals(1.0, at(two(9), i / 100.0).single().second, 1e-9)
        // Nobody knows of noon: then it is the one or the other.
        assertEquals(listOf(9), other.mix(hour(sun = 60.0).copy(noon = null, isMorning = true), SheetKit.PLACE).shadows { true }.map { it.first.sheet.part })
    }

    @Test
    fun weatherWithoutALightOfItsOwnIsStillSeen() {
        // The sample has no light for fog: the sky closes, softly, and casts no shadow.
        val fog = mix(hour(cloud = .6, sun = 60.0).copy(fog = .8))
        assertEquals(listOf("grey"), fog.weights.map { it.light.id })
        assertEquals(0.0, fog.clear, 0.0)
        assertTrue(mix(hour(cloud = .1).copy(fog = .1)).weights.size > 1)
        // Snow in October has the light of the month next to it that has one; what is printed for October itself comes first.
        fun lights(month: Int, vararg months: List<Int>) = SheetKit.open(SheetKit.sample {
            val l = getJSONArray("lights")
            val snow = l.getJSONObject(5)
            months.forEachIndexed { i, m -> JSONObject(snow.toString()).put("id", "snow$i").put("months", JSONArray(m)).let { if (i == 0) l.put(5, it) else l.put(it) } }
        }).table.lights(month).getValue(Kind.Snow).map { it.id }
        assertEquals(listOf("snow0"), lights(10, listOf(12, 1), listOf(2, 3)))
        assertEquals(listOf("snow1"), lights(5, listOf(12, 1), listOf(2, 3)))
        assertEquals(listOf("snow0"), lights(12, listOf(12, 1), listOf(2, 3)))
        // A storm with cuts hangs full of leaves and stays in its months.
        val storm = SheetKit.open(SheetKit.sample { getJSONArray("lights").getJSONObject(4).put("months", JSONArray(listOf(6, 7))) })
        assertNull(storm.mix(hour(storm = .5).copy(month = 1), SheetKit.PLACE).front)
    }

    @Test
    fun theSkyAboveTheDrawingStaysNearItsUpperEdge() {
        assertEquals(12f, SheetMix.fold(12f), 0f)
        for (i in 0..1000) {
            val y = SheetMix.fold(-i / 2f)
            assertTrue(y in 0f..SheetMix.FOLD)
            assertEquals(y, SheetMix.fold(-(i + 1) / 2f), .5001f)
        }
        assertEquals(30f, SheetMix.fold(-30f), 0f)
    }

    /** The page asks while it is drawn: nothing is read then, nothing thrown, and there is an ink whatever has happened to the pack. */
    @Test
    fun thePageHasInksBeforeAndAfterThePack() {
        var reads = 0
        var isBroken = false
        val p = SheetReader.open(SheetKit.sample(), "sha", object : SheetPictures {
            override fun read(file: ByteArray, part: Int, shrink: Int): Dots? {
                reads++
                if (isBroken) throw OutOfMemoryError()
                return SheetKit.pictures.read(file, part, shrink)
            }
        })
        val storm = SheetKit.NOON.copy(storm = .5f, cloud = 1f)
        val night = SheetKit.NOON.copy(sun = -30f, clock = 23f)
        assertEquals("without colours for the strip the sun says it", 0xfffaf3de.toInt(), p.inks(night, SheetKit.PLACE).number)
        assertNotNull(p.front(storm, SheetKit.PLACE))
        assertEquals(0, reads)
        isBroken = true
        assertEquals(Refusal.Big, assertThrows(PackRefused::class.java) { p.ready(storm, SheetKit.PLACE) }.why)
        assertNotNull(p.inks(storm, SheetKit.PLACE))
        isBroken = false
        p.ready(storm, SheetKit.PLACE)
        val now = reads
        assertEquals(pack.inks(SheetHour.of(storm), SheetKit.PLACE, null), p.inks(storm, SheetKit.PLACE))
        assertEquals("what is ready is not read again", now, reads)
        var more = 0
        p.warm { more++ }
        assertTrue(more > 0)
        val all = reads
        p.close()
        assertEquals(pack.inks(SheetHour.of(night), SheetKit.PLACE, null), p.inks(night, SheetKit.PLACE))
        assertNotNull(p.front(storm, SheetKit.PLACE))
        assertEquals(all, reads)
    }

    @Test
    fun lettersTakeTheInkThatStandsOffAndDoNotFlicker() {
        val noon = pack.inks(hour(), SheetKit.PLACE, null)
        assertEquals(0xff3a342b.toInt(), noon.number)
        assertEquals(0xfffaf3de.toInt(), noon.foot)
        val storm = pack.inks(hour(sun = -30.0, clock = 23.0), SheetKit.PLACE, null)
        assertEquals(0xfffaf3de.toInt(), storm.number)
        // Going down and up again the ink changes once each way, and not at the same place.
        fun turn(range: Iterable<Int>): List<Int> {
            var before: zone.disinfo.wx.sheet.SheetInks? = null
            var last = 0
            return range.filter { d ->
                val now = pack.inks(hour(sun = d / 10.0), SheetKit.PLACE, before)
                before = now
                (last != 0 && last != now.number).also { last = now.number }
            }
        }
        val down = turn(400 downTo -200)
        val up = turn(-200..400)
        assertEquals(1, down.size)
        assertEquals(1, up.size)
        assertTrue("$down $up", up[0] > down[0] + 5)
        // Behind the edge they are those of the storm.
        assertEquals(0xfffaf3de.toInt(), checkNotNull(pack.front(hour(storm = .5), SheetKit.PLACE, null)).behind.number)
    }

    @Test
    fun theStripIsMixedAsTheLightsAre() {
        val s = checkNotNull(pack.strip(SheetKit.NOON))
        assertEquals("ff0000", SheetKit.colour(s.ground))
        assertEquals(listOf("101010", "303030"), s.sky.map(SheetKit::colour))
        val grey = checkNotNull(pack.strip(SheetKit.NOON.copy(cloud = .5f)))
        assertTrue(SheetKit.colour(grey.ground), SheetKit.near(0x800080, grey.ground))
        // A land that says nothing for its night has no strip then.
        assertNull(pack.strip(SheetKit.NOON.copy(sun = -40f)))
    }
}
