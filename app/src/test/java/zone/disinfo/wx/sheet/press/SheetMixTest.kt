package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
