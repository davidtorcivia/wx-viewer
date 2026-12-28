package zone.disinfo.wx.map.paint

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class PaintShadersTest {
    private val shaders = File("src/main/assets/paint").listFiles()!!.associate { it.name to it.readText() }
    private val press = File("src/main/java/zone/disinfo/wx/map/paint/PaintPress.kt").readText()

    private fun uniforms(text: String) = Regex("""uniform (?:(?:highp|mediump) )?\w+ ([^;]+);""").findAll(text)
        .flatMap { it.groupValues[1].split(",") }.map { it.trim().substringBefore("[") }.toList()

    @Test
    fun everythingTheShadersAskForIsGivenByThePress() {
        val asked = shaders.values.flatMap(::uniforms).toSet()
        val named = Regex(""""(u_\w+)"""").findAll(press).map { it.groupValues[1] }.toMutableSet()
        named += listOf("u_was0", "u_was1", "u_was2")
        named += listOf("u_a", "u_b", "u_fa", "u_fb", "u_kinds").map { it + "At" }
        assertEquals("asked but never given", emptySet<String>(), asked - named)
        assertEquals("given but never asked for", emptySet<String>(), named - asked)
    }

    @Test
    fun theyBeginWithTheirVersionAndStayWithinWhatEveryPhoneHas() {
        assertEquals(15, shaders.size)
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
        assertEquals(8, Regex("""\btexture\(""").findAll(brush).count())
        assertEquals(2, Regex("""\btexture\(""").findAll(brush.substringAfter("if (u_gaps > 0)")).count())
    }

    /** The wind: bare paper reads its grain twice, and a dot of a stroke once more. */
    @Test
    fun theWindIsCheap() {
        assertEquals(2, Regex("""\btexture\(""").findAll(shaders.getValue("air.frag")).count())
        assertEquals(1, Regex("""\btexture\(""").findAll(shaders.getValue("wind.frag")).count())
        assertEquals(0, Regex("""\btexture\(""").findAll(shaders.getValue("wind.vert")).count())
        // Over a city its ink steps back behind streets and names.
        assertEquals(.90f, PaintPalette.windStrength(6.0), 1e-4f)
        assertEquals(.56f, PaintPalette.windStrength(10.5), 1e-4f)
    }

    /** The warmth: four cells an hour, and only while it goes over into another a second one. */
    @Test
    fun theWarmthReadsFourCells() {
        val wash = shaders.getValue("warmth.frag")
        assertEquals(4, Regex("""\btexelFetch\(""").findAll(wash).count())
        assertEquals(6, Regex("""\btexture\(""").findAll(wash).count())
        assertEquals(1, Regex("""\bcell\(u_here""").findAll(wash).count())
        assertTrue(wash.lines().single { "cell(u_next" in it }.trim().startsWith("if (u_cells.w > 0.)"))
        assertTrue("uniform vec3 u_tints[${Ladder.WASHES}];" in wash)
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
