package zone.disinfo.wx.map.paint

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class PaintShadersTest {
    private val files = File("src/main/assets/paint")
    /** As the chip gets them, with what they share. */
    private val shaders = files.listFiles()!!.filter { it.extension != "glsl" }.associate { f -> f.name to PaintPress.whole(f.name) { File(files, it).readText() } }
    /** How often [name] is asked in a text, where [asks] is what one call of a shared piece costs. */
    private fun reads(text: String, vararg asks: Pair<String, Int>) =
        Regex("""\btexture\(""").findAll(text).count() + asks.sumOf { (call, n) -> n * Regex("\\b$call\\(").findAll(text).count() }
    private val press = File("src/main/java/zone/disinfo/wx/map/paint/PaintPress.kt").readText()

    private fun uniforms(text: String) = Regex("""uniform (?:(?:highp|mediump) )?\w+ ([^;]+);""").findAll(text)
        .flatMap { it.groupValues[1].split(",") }.map { it.trim().substringBefore("[") }.toList()

    @Test
    fun everythingTheShadersAskForIsGivenByThePress() {
        val asked = shaders.values.flatMap(::uniforms).toSet()
        val named = Regex(""""(u_\w+)"""").findAll(press).map { it.groupValues[1] }.toMutableSet()
        named += listOf("u_was0", "u_was1", "u_was2")
        named += listOf("u_a", "u_b", "u_fa", "u_fb", "u_kinds", "u_here", "u_next", "u_way").map { it + "At" }
        assertEquals("asked but never given", emptySet<String>(), asked - named)
        assertEquals("given but never asked for", emptySet<String>(), named - asked)
    }

    @Test
    fun theyBeginWithTheirVersionAndStayWithinWhatEveryPhoneHas() {
        assertEquals(21, shaders.size)
        assertTrue("a line that asks for another file is left over", shaders.values.none { "//+" in it })
        for ((name, text) in shaders) {
            assertTrue(name, text.startsWith(if (name.startsWith("print")) "#version 100\n" else "#version 300 es\n"))
            assertEquals(name, text.count { it == '{' }, text.count { it == '}' })
            // The last unit is for uploads.
            assertTrue(name, PaintPress.samplers(text).size <= 15)
            assertEquals(name, uniforms(text).distinct(), uniforms(text))
        }
    }

    /** The bill of docs/painted-map.md: how often one dot reads a texture. */
    @Test
    fun aDotReadsFewTextures() {
        val brush = shaders.getValue("paint.frag").substringAfter("void main()")
        assertEquals(8, reads(brush, "tooth" to 2))
        assertEquals(2, reads(File(files, "tooth.glsl").readText()))
        assertEquals(2, Regex("""\btexture\(""").findAll(brush.substringAfter("if (u_gaps > 0)")).count())
    }

    /** A layer of the air is no dearer than the rain: a dot reads the net twice and the paper twice, and its hairs once. */
    @Test
    fun theAirIsCheaperThanTheRain() {
        val brush = shaders.getValue("air.frag").substringAfter("void main()")
        assertEquals(5, reads(brush, "tooth" to 2))
        val hairs = brush.lines().indexOfFirst { "texture(u_hairs" in it }
        assertTrue("u_thread.x > 0." in brush.lines()[hairs - 2])
        for (free in listOf("hair.frag", "hair.vert")) assertEquals(0, Regex("""\btexture\w*\(""").findAll(shaders.getValue(free)).count())
        // Everything broad is done on the net, and there the long way along the air only for a layer that is drawn along it.
        assertTrue("u_brush.x > 0. ? brushed(" in shaders.getValue("airlay.frag"))
    }

    /** Clouds are finer than any net, so theirs is read once more; and lightning asks for no texture at all but its own picture. */
    @Test
    fun cloudsAndLightningAreNoDearerThanTheRain() {
        assertEquals(5, reads(shaders.getValue("cloud.frag").substringAfter("void main()"), "tooth" to 2))
        // A dot of their fine net: four in each of two pictures, and the way between them.
        val sky = shaders.getValue("sky.frag")
        assertEquals(4, reads(sky.substringAfter("vec4 cloud(").substringBefore("void main()")))
        assertEquals(9, reads(sky.substringAfter("void main()"), "cloud" to 4))
        for (free in listOf("strike.frag", "strike.vert")) assertEquals(0, Regex("""\btexture\w*\(""").findAll(shaders.getValue(free)).count())
    }

    /** The paper, its waves and its grain are the same under every layer: one text for all. */
    @Test
    fun theAirLiesOnThePaperOfTheRain() {
        for ((piece, users) in mapOf(
            "tooth.glsl" to listOf("paint.frag", "air.frag", "cloud.frag"), "paper.glsl" to listOf("lay.frag", "airlay.frag"), "ends.glsl" to listOf("air.frag", "cloud.frag"),
            "ruling.glsl" to listOf("paint.frag", "air.frag", "cloud.frag"), "degrees.glsl" to listOf("field.frag", "sky.frag"),
        )) {
            val text = File(files, piece).readText().trim()
            for (u in users) {
                assertTrue("$u without $piece", text in shaders.getValue(u))
                assertTrue("$u does not ask for it", "//+ $piece" in File(files, u).readText())
            }
        }
        assertTrue("uniform float u_at[${AirInks.STEPS}];" in shaders.getValue("airlay.frag"))
        assertTrue("uniform vec3 u_coats[${AirInks.STEPS}];" in shaders.getValue("airlay.frag"))
        assertTrue("uniform vec4 u_shore[${AirInks.COATS}];" in shaders.getValue("air.frag"))
    }

    /** The print of the night reads the paint, its two small blurs, the land and the paper; no more, whatever the layer, for that is all that a dot of it costs. */
    @Test
    fun theNightIsPrintedFromTheSamePaint() {
        val night = shaders.getValue("printnight.frag")
        val main = night.substringAfter("void main()")
        fun reads(t: String) = Regex("""\btexture2D\(""").findAll(t).count()
        assertEquals(10, reads(main))
        assertEquals(0, reads(night.substringAfter("vec2 mixed(").substringBefore("void main()")))
        // The blurs are made from six by six readings, each by the chip of four, and only after a new painting.
        val hush = shaders.getValue("hush.frag")
        assertEquals(2, Regex("""< 6;""").findAll(hush).count())
        assertTrue("if (isHushed && hushed.isNotEmpty()) return hushed" in press)
        assertEquals((0..6).map { it.toFloat() }, (listOf(null) + PaintAir.Kind.entries).map(PaintPress::night).sorted())
    }

    /** By night the warmth is painted as a cipher: from the paint alone, however thick it lies, the printer must find the same place on the ladder. */
    @Test
    fun theWarmthOfTheNightIsReadBackFromItsPaint() {
        val inks = checkNotNull(AirInks.Warmth.night)
        assertArrayEquals(AirInks.Warmth.at, inks.at, 0f)
        var last = -1f
        for (t in -15..98) for (much in listOf(.5f, 1f, 1.6f)) {
            val c = inks.coat(t.toFloat()).map { it * much }
            // As eight bits keep it.
            val seen = c.map { Math.round(Math.exp(-it.toDouble()) * 255) / 255.0 }
            val x = Math.log(seen[0]) / Math.log(seen[1])
            assertEquals("$t $much", c[0] / c[1], x.toFloat(), .02f)
            if (much == 1f) {
                assertTrue("$t", c[0] / c[1] >= last)
                last = c[0] / c[1]
            }
        }
        // Between any two steps there is a colour of its own, and none of them is that of the bare paper.
        val run = Regex("""vec3\(([.\d, ]+)\)""").findAll(shaders.getValue("printnight.frag").substringAfter("vec3 warmth(").substringBefore("vec3 pigments(")).map { m -> m.groupValues[1].split(",").map { it.trim().toDouble() } }.toList()
        assertEquals(AirInks.STEPS, run.size)
        fun apart(a: List<Double>, b: List<Double>) = Math.sqrt(a.zip(b).sumOf { (x, y) -> (x - y) * (x - y) })
        for ((a, b) in run.zipWithNext()) assertTrue("$a $b", apart(a, b) > .09)
        for (c in run) assertTrue("$c", apart(c, listOf(.18, .30, .43)) > .15)
    }

    /** Only where there is hatching does the print read its ground, once, and twice while it goes over into another. */
    @Test
    fun hatchingIsLinesOfInkBetweenThePaintAndTheLand() {
        val print = shaders.getValue("print.frag")
        val main = print.substringAfter("void main()")
        assertEquals(2, Regex("""\btexture2D\(""").findAll(main).count())
        assertEquals(2, Regex("""\btexture2D\(""").findAll(print.substringBefore("void main()")).count())
        // Depths go to 160 and more; without a word a sampler need not hold more than 2.
        assertTrue("uniform highp sampler2D u_hatch, u_hatchOld;" in print)
        assertEquals(setOf("u_paint", "u_hatch", "u_hatchOld", "u_land"), PaintPress.samplers(print).toSet())
        // Beyond the end of a picture nothing is known, and nothing is drawn.
        assertTrue("within(v_hatch)" in print && "within(v_hatchOld)" in print && "return known *" in print)
        val line = main.lines().single { "hatching()" in it }
        assertTrue(line, "if (u_hatched.x > 0.)" in line)
        // The land cuts it: water, roads and rims are white that covers, and there [bare] is nothing.
        assertTrue(line, "* bare" in line && "bare = 1. - i.a;" in main)
        assertTrue("under the land and over the paint", main.indexOf("u_paper, rim") < main.indexOf(line) && main.indexOf(line) < main.indexOf("vec3 through"))
        // Of the map's own waters: opaque and white at every zoom.
        val water = org.json.JSONObject(File("src/main/assets/land/style.json").readText()).getJSONArray("layers")
            .let { a -> (0 until a.length()).map(a::getJSONObject) }.single { it.getString("id") == "water" }
        assertEquals("#ffffff", water.getJSONObject("paint").getString("fill-color"))
        assertTrue(!water.getJSONObject("paint").has("fill-opacity") && !water.has("minzoom") && !water.has("maxzoom"))
    }

    /** smoothstep with its edges the wrong way round is undefined, and some chips make nothing of it. */
    @Test
    fun noStepIsWrittenBackwards() {
        val steps = Regex("""smoothstep\((-?[\d.]+), (-?[\d.]+),""")
        var seen = 0
        for ((name, text) in shaders) for (m in steps.findAll(text)) {
            seen++
            assertTrue("$name: ${m.value}", m.groupValues[1].toFloat() < m.groupValues[2].toFloat())
        }
        assertTrue(seen > 20)
    }

    @Test
    fun aPhoneIsRefusedForWhatItLacks() {
        val image = "GL_OES_EGL_image_external"
        assertNull(PaintPress.lacking("$image GL_EXT_color_buffer_half_float", 4096))
        assertNull(PaintPress.lacking("GL_EXT_color_buffer_float $image", 8192))
        assertNotNull(PaintPress.lacking("GL_EXT_color_buffer_float", 8192))
        assertNotNull(PaintPress.lacking(image, 8192))
        assertNotNull(PaintPress.lacking("$image GL_EXT_color_buffer_float", 2048))
    }

    @Test
    fun levelsAreTheStepsOfTheApprovedPicture() {
        assertEquals(0f, PaintLevels.level(1f), 0f)
        assertEquals(1f, PaintLevels.level(13.5f), 1e-6f)
        assertEquals(4f, PaintLevels.level(45.5f), 1e-6f)
        assertEquals(5f, PaintLevels.level(70f), 0f)
        for (k in 1..4) {
            assertEquals(k.toFloat(), PaintLevels.own(PaintLevels.level(PaintLevels.snow[k]), PaintLevels.snowAt), 1e-4f)
            assertEquals(k.toFloat(), PaintLevels.own(PaintLevels.level(PaintLevels.ice[k]), PaintLevels.iceAt), 1e-4f)
        }
        // The same numbers as in the page that proves the shaders.
        listOf(0f, .5417f, 1.0313f, 1.4688f, 1.8438f, 3.1176f).forEachIndexed { i, x -> assertEquals(x, PaintLevels.snowAt[i], 1e-4f) }
        assertTrue(PaintLevels.snowAt.toList().zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun aSheetIsAsFineAsItsFinestRadarWithinLimits() {
        val at = RadarBounds(-90.0, 30.0, -86.0, 34.0)
        fun picture(w: Int, h: Int, b: RadarBounds) = RadarPixels(w, h, 1, ByteArray(0), b)
        assertEquals(400 to 400, PaintPress.size(PaintScan("a", 0, picture(400, 400, at))))
        assertEquals(1024 to 1024, PaintPress.size(PaintScan("a", 0, picture(400, 400, at), local = picture(1600, 1600, at))))
        val (w, h) = PaintPress.size(PaintScan("a", 0, picture(3500, 2000, at)))
        assertTrue(w * h <= 1024 * 1361)
        val near = RadarBounds(-89.0, 31.0, -87.0, 33.0)
        val f = PaintPress.within(at, near)
        assertEquals(0f, f[0] + .25f * f[2], 1e-6f)
        assertEquals(1f, f[1] + .75f * f[3], 1e-6f)
    }
}
