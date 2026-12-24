package zone.disinfo.wx.print

import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app prints an hour with the numbers the web page prints it with. The golden file is what the page's own press
 * hands to the chip at 130 hours; both files are written by scripts/river/bake.js.
 */
class LiveRiverTest {
    private val river = RiverFile.read(File("src/debug/assets/river/river.bin").inputStream())
    private val golden = RiverFile.read(checkNotNull(javaClass.getResourceAsStream("/river-golden.bin")))
    private val script = LightScript(river)
    private val woods = mapOf(true to LiveWood(river, true), false to LiveWood(river, false))

    private class Case(val i: Int, val hour: Float, val step: Int, val storm: Boolean, val second: Boolean)

    private val cases = golden.row("cases").toList().chunked(4).mapIndexed { i, (h, step, storm, strip) -> Case(i, h, step.toInt(), storm == 1f, strip == 1f) }

    private fun near(what: String, expected: FloatArray, found: FloatArray, count: Int = expected.size) {
        for (k in 0 until count) assertEquals("$what[$k]", expected[k], found[k], max(2e-3f, abs(expected[k]) * 1e-5f).coerceAtMost(.02f))
    }

    @Test
    fun theFilesAreMadeFromTheScriptsThatLieInTheRepository() {
        val sha = MessageDigest.getInstance("SHA-256")
        for (name in listOf("lights.js", "press.js", "scene.json", "bake.js")) sha.update(File("../scripts/river/$name").readBytes())
        val now = sha.digest().joinToString("") { "%02x".format(it) }
        assertEquals("Run scripts/river/bake.js", listOf(now), river.words("source"))
        assertEquals("Run scripts/river/bake.js", listOf(now), golden.words("source"))
    }

    @Test
    fun everyHourGivesTheChipTheNumbersOfTheWebPage() {
        assertTrue(cases.size >= 130)
        val light = script.light()
        val forme = Forme(script)
        for (c in cases) {
            fun row(name: String) = golden.row("${c.i}.$name")
            script.at(c.hour, light)
            assertEquals("cutting at ${c.hour}", c.storm, light.storm)
            forme.fill(light, woods.getValue(light.storm), c.step)
            fun same(name: String, found: FloatArray, count: Int = row(name).size) = near("$name at ${c.hour}", row(name), found, count)
            assertEquals("strip at ${c.hour}", c.second, forme.second)
            same("paper", forme.paper)
            same("sunp", forme.sun)
            same("moonp", forme.moon)
            same("sky2", forme.sky)
            same("glt", forme.glint)
            same("wnd", forme.wind)
            same("smk", forme.smoke)
            same("misc", forme.misc)
            same("misc2", forme.misc2)
            same("mst", forme.mist)
            same("hill", forme.hill)
            same("foot", forme.foot)
            same("nearw", forme.near)
            assertEquals(row("nb").single().toInt(), forme.bars)
            same("bars", forme.bar, forme.bars * 4)
            same("bars2", forme.bar2, forme.bars * 4)
            assertEquals("clouds at ${c.hour}", row("nc").single().toInt(), forme.clouds)
            same("cw", forme.cloudAt, forme.clouds * 4)
            same("cv", forme.cloudCut, forme.clouds * 4)
            val rain = row("rain")
            assertEquals("lean of the rain at ${c.hour}", kotlin.math.tan(rain[0] * Math.PI.toFloat() / 180), light.slant, 1e-3f)
            assertEquals("rain at ${c.hour}", rain[1], light.rain, 1e-3f)
        }
    }

    @Test
    fun everyInkIsTheInkOfTheWebPage() {
        val light = script.light()
        val forme = Forme(script)
        for (c in cases) {
            script.at(c.hour, light)
            forme.fill(light, woods.getValue(light.storm), c.step)
            val left = forme.palette.copyOf()
            for (cell in golden.row("${c.i}.palette").toList().chunked(5)) {
                val x = cell[0].toInt() % 128
                val y = (cell[0].toInt() / 128).let { if (it >= 40) it - 40 + Forme.WIPES else it }
                val at = (y * Forme.WIDTH + x) * 4
                assertTrue("cell $x, $y", x < Forme.WIDTH && y < Forme.HEIGHT)
                for (k in 0..3) {
                    assertEquals("ink $x, $y, $k at ${c.hour}", cell[1 + k], forme.palette[at + k], max(1e-3f, abs(cell[1 + k]) * 2e-5f))
                    left[at + k] = 0f
                }
            }
            // And nothing that the page does not print.
            for (k in left.indices) assertEquals("extra ink ${k / 4 % Forme.WIDTH}, ${k / 4 / Forme.WIDTH} at ${c.hour}", 0f, left[k], 1e-3f)
        }
    }

    @Test
    fun peopleStandWhereTheyStandOnTheWebPage() {
        val light = script.light()
        val people = People(script)
        for (c in cases) {
            script.at(c.hour, light)
            people.fill(light, woods.getValue(light.storm), c.step)
            val found = List(people.count) { i -> people.stand.slice(i * 4 until i * 4 + 4) }
            val expected = golden.row("${c.i}.people").toList().chunked(5).map { p -> listOf(p[0].toInt(), p[1].toInt(), p[2].toInt(), p[3].toInt() + 2 * p[4].toInt()) }
            assertEquals("people at ${c.hour}", expected, found)
        }
    }

    @Test
    fun wordsAndNumeralsHaveTheirColours() {
        for (c in cases) {
            val t = golden.row("${c.i}.text").map { it.toInt() }
            fun argb(at: Int) = (255 shl 24) or (t[at] shl 16) or (t[at + 1] shl 8) or t[at + 2]
            assertEquals("words at ${c.hour}", argb(0), script.words(c.hour))
            assertEquals("numeral at ${c.hour}", argb(3), script.numeral(c.hour))
        }
    }

    @Test
    fun hoursOutsideTheTwoDaysAreTheFirstAndTheLast() {
        val a = script.light()
        val b = script.light()
        for ((out, edge) in listOf(-3f to 0f, 60f to LightScript.HOURS)) {
            script.at(out, a)
            script.at(edge, b)
            assertEquals(b.hour, a.hour, 0f)
            assertTrue(a.v.contentEquals(b.v))
        }
    }

    @Test
    fun aPictureNeedsNoGarbage() {
        val light = script.light()
        val forme = Forme(script)
        val people = People(script)
        val wood = woods.getValue(false)
        fun frames(n: Int) = repeat(n) {
            script.at(11 + it % 370 / 10f, light)
            forme.fill(light, wood, it)
            people.fill(light, wood, it)
        }
        // The JVM counts what a thread allocates; Android's class library does not know that counter, so it is asked by name.
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val counter = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        fun allocated() = counter.invoke(bean, Thread.currentThread().id) as Long
        frames(2000)
        val before = allocated()
        frames(2000)
        val bytes = allocated() - before
        assertTrue("$bytes bytes for 2000 frames", bytes < 2000 * 16)
    }

    @Test
    fun onlyTheKnownPicturesAreMissingFromTheAssets() {
        val sheets = listOf("a", "b", "c", "d", "m", "third", "third_id", "W_load", "W_id", "R_load", "R_id", "v_a", "v_b", "v_c", "v_d", "v_W_load", "v_W_id", "v_third", "v_third_id")
        val wanted = listOf("calm", "storm").flatMap { set -> sheets.map { "${set}_$it" } } + listOf("cloud", "clouds", "smoke", "fig_load", "fig_id", "fig_shape")
        val there = File("src/debug/assets/river").list().orEmpty().filter { it.endsWith(".webp") }.map { it.removeSuffix(".webp") }.toSet()
        val stills = List(river.stills.size) { "still_%02d".format(it) }.toSet()
        assertEquals("finished pictures", stills, there.filter { it.startsWith("still_") }.toSet())
        assertEquals("no longer used", emptySet<String>(), there - wanted.toSet() - stills)
        assertEquals(setOf("calm_third", "calm_third_id", "calm_v_third", "calm_v_third_id", "storm_v_b", "storm_v_c"), wanted.toSet() - there)
    }

    @Test
    fun theFrameUsesNoMoreTexturesThanEveryChipHas() {
        assertEquals(16, LivePress.samplers(LiveShaders.FRAME).size)
        for (text in listOf(LiveShaders.GRAIN, LiveShaders.TONE, LiveShaders.PAPER, LiveShaders.COVER, LiveShaders.NUMBERS, LiveShaders.FIGURES, LiveShaders.MAPS))
            assertTrue(LivePress.samplers(text).size <= 16)
        // The figures are bound by hand.
        assertEquals(listOf("a", "b", "fl", "fi", "fs"), LivePress.samplers(LiveShaders.FIGURES))
        assertEquals("c0 c1 c2 bW iW bR iR gr pa cd sm rn pal tS fg ca".split(' '), LivePress.samplers(LiveShaders.FRAME))
        assertTrue("WIPES = ${Forme.WIPES};" in LiveShaders.FRAME)
    }
}
