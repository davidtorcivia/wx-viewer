package zone.disinfo.wx.map.land

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.style.layers.PropertyFactory
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.World

/** The land's one style, held against the very classes of MapLibre Native that will draw it. */
class LandStyleTest {
    private val home = File("src/main/assets/land")
    private val text = File(home, "style.json").readText()
    private val style = JSONObject(text)
    private val layers = style.getJSONArray("layers").let { a -> (0 until a.length()).map(a::getJSONObject) }

    private fun JSONObject.words(): Set<String> = keys().asSequence().toSet()

    private fun camel(name: String) = name.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }

    @Test
    fun `every property of every layer is one that MapLibre 11_8 knows for that kind of layer`() {
        val made = PropertyFactory::class.java.methods.map { it.name }.toSet()
        for (l in layers) {
            val id = l.getString("id")
            val kind = Class.forName("org.maplibre.android.style.layers.${camel(l.getString("type"))}Layer")
            val known = kind.methods.map { it.name }.toSet()
            for (part in listOf("layout", "paint")) for (key in l.optJSONObject(part)?.words().orEmpty()) {
                assertTrue("$id: $key", "get${camel(key)}" in known)
                assertTrue("$id: $key", camel(key).replaceFirstChar(Char::lowercase) in made)
            }
            val keys = setOf("id", "type", "source", "source-layer", "minzoom", "maxzoom", "filter", "layout", "paint")
            assertTrue("$id: ${l.words() - keys}", keys.containsAll(l.words()))
            if (l.has("minzoom") && l.has("maxzoom")) assertTrue(id, l.getDouble("minzoom") < l.getDouble("maxzoom"))
        }
    }

    @Test
    fun `layers have their own ids, known sources and no ground of their own`() {
        assertEquals(layers.size, layers.map { it.getString("id") }.toSet().size)
        assertEquals(8, style.getInt("version"))
        val sources = style.getJSONObject("sources")
        // What OpenFreeMap's tiles hold, by its TileJSON.
        val held = setOf(
            "aerodrome_label", "aeroway", "boundary", "building", "housenumber", "landcover", "landuse", "mountain_peak",
            "park", "place", "poi", "transportation", "transportation_name", "water", "water_name", "waterway",
        )
        for (l in layers) {
            // A background would hide the paint; paper is not the land's affair.
            assertFalse(l.getString("type") == "background")
            val source = sources.getJSONObject(l.getString("source"))
            if (source.getString("type") == "vector") assertTrue(l.getString("source-layer") in held)
            else assertFalse(l.has("source-layer"))
        }
        assertEquals("https://tiles.openfreemap.org/planet", sources.getJSONObject("land").getString("url"))
        for (own in listOf(LandStyle.WARNINGS, LandStyle.SPOTS, LandStyle.ROOMS))
            assertEquals("geojson", sources.getJSONObject(own).getString("type"))
        assertEquals("room", layers.last().getString("id"))
    }

    @Test
    fun `expressions use only words that the native map understands`() {
        val words = setOf(
            "!", "!=", "<", "<=", "==", ">=", "all", "any", "case", "coalesce", "get", "has", "in", "interpolate",
            "linear", "exponential", "literal", "match", "step", "upcase", "zoom", "geometry-type",
        )
        fun walk(id: String, e: Any?) {
            if (e !is JSONArray) return
            val head = e.get(0) as? String
            assertTrue("$id: $e", head != null && head in words)
            if (head == "literal") return
            for (i in 1 until e.length()) {
                // The branches of a match name values, not expressions.
                if (head == "match" && i >= 2 && i < e.length() - 1 && i % 2 == 0) continue
                walk(id, e.get(i))
            }
            if (head == "interpolate") {
                val stops = (3 until e.length() step 2).map(e::getDouble)
                assertEquals("$id: $e", stops.sorted().distinct(), stops)
                assertEquals("$id: $e", 1, e.length() % 2)
            }
        }
        // These hold plain lists.
        val lists = setOf("text-font", "text-offset", "line-dasharray", "fill-translate")
        // And these may ask for the zoom but not for the feature.
        val flat = setOf(
            "line-dasharray", "fill-translate", "line-cap", "line-join", "symbol-placement", "symbol-spacing", "text-padding",
            "icon-padding", "text-max-angle", "icon-allow-overlap", "icon-ignore-placement", "fill-antialias",
        )
        for (l in layers) {
            val id = l.getString("id")
            walk(id, l.opt("filter"))
            for (part in listOf("layout", "paint")) {
                val o = l.optJSONObject(part) ?: continue
                for (key in o.words()) {
                    val v = o.get(key)
                    if (key !in lists || (v as? JSONArray)?.opt(0) in listOf("interpolate", "step")) walk("$id $key", v)
                    if (key in flat) assertFalse("$id $key", "\"get\"" in v.toString())
                }
            }
        }
    }

    @Test
    fun `letters and marks are packed`() {
        assertEquals("asset://land/glyphs/{fontstack}/{range}.pbf", style.getString("glyphs"))
        assertEquals("asset://land/marks", style.getString("sprite"))
        val marks = JSONObject(File(home, "marks.json").readText()).words()
        assertEquals(marks, JSONObject(File(home, "marks@2x.json").readText()).words())
        for (l in layers) {
            for (key in listOf("fill-pattern", "icon-image")) {
                val v = l.optJSONObject("paint")?.opt(key) ?: l.optJSONObject("layout")?.opt(key) ?: continue
                val named = if (v is String) listOf(v) else (v as JSONArray).let { listOf(it.getString(2), it.getString(3)) }
                assertTrue("${l.getString("id")}: $named", marks.containsAll(named))
            }
            val font = l.optJSONObject("layout")?.optJSONArray("text-font") ?: continue
            assertEquals(1, font.length())
            for (range in listOf("0-255", "256-511", "8192-8447"))
                assertTrue(File(home, "glyphs/${font.getString(0)}/$range.pbf").length() > 1000)
        }
        assertTrue(File(home.parentFile, "licenses/OldStandard-OFL.txt").exists())
    }

    @Test
    fun `boxes of names are taken from the style`() {
        val names = LandStyle.names(text)
        // Streets and creeks follow their lines and have no box.
        assertTrue(names.none { it.id in listOf("name-street", "name-creek", "room") })
        val (great, small) = names.filter { it.id == "name-city" }
        assertEquals(21f, great.size(9.4), .01f)
        assertEquals(16f, small.size(9.4), .01f)
        assertTrue(great.capitals && !small.capitals)
        assertEquals(.24f, great.tracking, 1e-4f)
        assertEquals(0..4, great.ranks)
        val town = names.single { it.id == "name-town" }
        assertEquals(13.4f, town.size(9.4), .01f)
        assertEquals(14.2f, town.size(10.2), .01f)
        assertTrue(names.first { it.id == "name-far" }.left)
        assertTrue(names.single { it.id == "name-lake" }.italic)
        assertTrue(names.single { it.id == "name-quarter" }.capitals)
    }

    @Test
    fun `no name can come to stand under the words`() {
        val camera = Camera(World.x(-84.37), World.y(33.8), 9.4, 412f, 892f, 20.0)
        val box = Box(10f, 40f, 310f, 150f)
        val rooms = JSONObject(LandStyle.rooms(listOf(box), camera)).getJSONArray("features")
        val signs = (0 until rooms.length()).map {
            val f = rooms.getJSONObject(it)
            val at = f.getJSONObject("geometry").getJSONArray("coordinates")
            val x = World.x(at.getDouble(0))
            val y = World.y(at.getDouble(1))
            Triple(camera.screenX(x, y), camera.screenY(x, y), f.getJSONObject("properties").getDouble("size") * 24 / 2 + .01)
        }
        assertTrue(signs.size < 20)
        for (x in 10..310 step 5) for (y in 40..150 step 5)
            assertTrue("$x $y", signs.any { (sx, sy, half) -> Math.abs(sx - x) <= half && Math.abs(sy - y) <= half })
        for ((x, y, half) in signs) assertTrue(x - half > 9.9 && x + half < 310.1 && y - half > 39.9 && y + half < 150.1)
        assertEquals(0, JSONObject(LandStyle.EMPTY).getJSONArray("features").length())
    }

    @Test
    fun `apart from the paint white becomes paper`() {
        assertTrue("#ffffff" in text)
        assertFalse("#ffffff" in LandStyle.onPaper(text))
        assertFalse(LandStyle.RIM in LandStyle.onPaper(text))
    }

    @Test
    fun `every name has the rim that lifts the paint and nothing else looks like it`() {
        val layers = JSONObject(text).getJSONArray("layers")
        var names = 0
        for (i in 0 until layers.length()) {
            val paint = layers.getJSONObject(i).optJSONObject("paint") ?: continue
            for (k in paint.keys()) if ("color" in k) {
                val v = paint.get(k).toString()
                if (k == "text-halo-color") {
                    assertEquals(LandStyle.RIM, v)
                    names++
                } else for (c in Regex("#[0-9a-f]{6}").findAll(v)) {
                    assertEquals("$k $v", 0, rim(c.value))
                }
            }
        }
        assertEquals(13, names)
        // Nor does a warning, whose colour comes with it.
        for (c in Regex("#[0-9a-f]{6}").findAll(File("src/main/java/zone/disinfo/wx/map/screen/MapWarnings.kt").readText()))
            assertEquals(c.value, 0, rim(c.value))
        assertEquals(255, rim(LandStyle.RIM))
    }

    /** As the printer tells the rim from every ink. */
    private fun rim(colour: String): Int {
        val (r, g, b) = listOf(1, 3, 5).map { colour.substring(it, it + 2).toInt(16) }
        return maxOf(0, minOf(r, g) - b - 4 * maxOf(0, r - g))
    }
}
