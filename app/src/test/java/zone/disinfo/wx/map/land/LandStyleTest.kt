package zone.disinfo.wx.map.land

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.geojson.Point
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.JvmMeasure
import zone.disinfo.wx.map.words.Side
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.map.words.nameBox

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
        for (own in listOf(LandStyle.WARNINGS, LandStyle.SPOTS, LandStyle.ROOMS, LandStyle.NUMBERS))
            assertEquals("geojson", sources.getJSONObject(own).getString("type"))
        assertEquals("room", layers.last().getString("id"))
    }

    @Test
    fun `expressions use only words that the native map understands`() {
        val words = setOf(
            "!", "!=", "<", "<=", "==", ">=", "all", "any", "case", "coalesce", "get", "has", "in", "interpolate",
            "linear", "exponential", "literal", "match", "step", "upcase", "zoom", "geometry-type", "distance", "format",
        )
        fun walk(id: String, e: Any?) {
            if (e !is JSONArray) return
            val head = e.get(0) as? String
            assertTrue("$id: $e", head != null && head in words)
            if (head == "literal") return
            // Every piece of a text has its own way of being set beside it, in a list of names.
            if (head == "format") {
                assertEquals("$id: $e", 1, e.length() % 2)
                for (i in 1 until e.length() step 2) {
                    walk(id, e.get(i))
                    assertTrue("$id: $e", e.getJSONObject(i + 1).words().all { it == "font-scale" })
                }
                return
            }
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
        val lists = setOf("text-font", "text-offset", "text-variable-anchor", "line-dasharray", "fill-translate")
        // And these may ask for the zoom but not for the feature.
        val flat = setOf(
            "line-dasharray", "fill-translate", "line-cap", "line-join", "symbol-placement", "symbol-spacing", "text-padding",
            "icon-padding", "text-max-angle", "text-variable-anchor", "icon-optional", "icon-allow-overlap", "icon-ignore-placement", "fill-antialias",
        )
        for (l in layers) {
            val id = l.getString("id")
            walk(id, l.opt("filter"))
            for (part in listOf("layout", "paint")) {
                val o = l.optJSONObject(part) ?: continue
                for (key in o.words()) {
                    val v = o.get(key)
                    if (key !in lists || (v as? JSONArray)?.opt(0) in listOf("interpolate", "step", "case")) walk("$id $key", v)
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
        assertTrue(names.none { it.id in listOf("name-street", "name-creek", "room", "ring-room") })
        val (great, small) = names.filter { it.id == "name-city" }
        assertEquals(19f, great.size(9.4), .01f)
        assertEquals(15f, small.size(9.4), .01f)
        assertTrue(great.capitals && !small.capitals)
        assertEquals(.30f, great.tracking, 1e-4f)
        assertEquals(0..4, great.ranks)
        val town = names.single { it.id == "name-town" }
        assertEquals(13.4f, town.size(9.4), .01f)
        assertEquals(14.2f, town.size(10.2), .01f)
        assertTrue(names.first { it.id == "name-far" }.left)
        // From afar the great places are capitals of their own, and only the small ones are written.
        assertTrue(names.first { it.id == "name-great" }.let { it.left && it.capitals } && names.none { it.id == "name-far" && it.capitals })
        // Only the wide faint names of states and nations make way for a number of the weather.
        assertEquals(setOf("name-state", "name-nation"), names.filter { it.yields }.map { it.id }.toSet())
        assertTrue(names.single { it.id == "name-lake" }.italic)
        assertTrue(names.single { it.id == "name-quarter" }.capitals)
    }

    private val near = LandStyle.names(text).filter { it.id.endsWith("-near") }

    @Test
    fun `the ring of the place stands on no name`() {
        // The ring's own room is taken before any name is set, always just where the ring is, so that a name yields to it.
        val room = layers[layers.size - 2]
        assertEquals("ring-room", room.getString("id"))
        assertEquals(LandStyle.SPOTS, room.getString("source"))
        val sign = room.getJSONObject("layout")
        assertTrue(sign.getBoolean("icon-allow-overlap") && !sign.getBoolean("icon-ignore-placement"))
        val half = (24 * sign.getDouble("icon-size") / 2).toFloat()
        val ring = layers.single { it.getString("id") == "spot" }.getJSONObject("paint")
        assertTrue("$half", half >= ring.getDouble("circle-radius") + ring.getDouble("circle-stroke-width") - .1)
        // And a name has where to go: wherever the ring lies on it, one of its places is clear.
        val zooms = mapOf("name-far-near" to 3.0..7.6, "name-great-near" to 3.0..7.6, "name-lake-near" to 8.0..16.0, "name-village-near" to 9.6..15.0)
        for (layer in near) {
            val words = if (layer.id == "name-lake-near") listOf("West Point Lake", "Lake Lanier") else listOf("New York", "Des Moines", "Atlanta", "Salt Lake City")
            for (name in words) for (zoom in listOf(3.0, 4.7, 7.0, 7.7, 9.4, 11.0, 12.9, 14.0)) {
                if (zoom !in (zooms[layer.id] ?: 7.8..14.5)) continue
                for (dx in -80..80 step 2) for (dy in -40..40 step 2) {
                    val at = Box(dx - half, dy - half, dx + half, dy + half)
                    val boxes = layer.sides.map { nameBox(0.0, 0.0, name, layer, zoom, JvmMeasure, it) }.map { Box(it.left, it.top, it.right, it.bottom) }
                    assertTrue("$name of ${layer.id} at $zoom, ring $dx $dy", boxes.any { it.gap(at) >= 0 })
                }
            }
        }
    }

    @Test
    fun `where the ring stood on a name of the board that name steps aside`() {
        fun names(id: String) = LandStyle.names(text).filter { it.id == id }
        // The rings of the board; the towns as OpenStreetMap has them.
        val rings = listOf(
            Triple("New York", -73.99 to 40.72, -74.0060 to 40.7127), Triple("Des Moines", -93.62 to 41.6, -93.6091 to 41.5911),
        )
        for ((name, place, town) in rings) {
            val z = if (name == "New York") 9.4 else 9.0
            val camera = Camera(World.x(place.first), World.y(place.second), z, 412f, 725f, 20.0)
            fun box(id: String, side: Side) =
                nameBox(town.first, town.second, name, names(id).first(), z, JvmMeasure, side).let {
                    val x = camera.screenX(it.x, it.y)
                    val y = camera.screenY(it.x, it.y)
                    Box(x + it.left, y + it.top, x + it.right, y + it.bottom)
                }
            val ring = Box(206f - 8, 362.5f - 8, 206f + 8, 362.5f + 8)
            assertTrue(name, box("name-city", Side.MIDDLE).gap(ring) < 0)
            assertTrue(name, listOf(Side.BELOW, Side.ABOVE).any { box("name-city-near", it).gap(ring) >= 2 })
        }
    }

    @Test
    fun `each name is asked for once, near the ring or away from it`() {
        val at = "\"coordinates\":[-84.37,33.8]"
        val round = LandStyle.round(text, -84.37, 33.8)
        assertFalse("[0,-90]" in round)
        val filters = LandStyle.filters(round).toMap()
        assertEquals(12, filters.size)
        assertEquals(near.map { it.id }.toSet(), filters.keys.filter { it.endsWith("-near") }.toSet())
        for (id in near.map { it.id }.distinct()) {
            val there = filters.getValue(id)
            assertEquals(there, filters.getValue(id.removeSuffix("-near")).replace("[\">=\",[\"distance\"", "[\"<\",[\"distance\""))
            assertTrue(at in there)
            // As the running map takes a filter: nothing of it is lost on the way.
            assertEquals(plain(JSONArray(there)), plain(Expression.raw(there).toArray()))
            val part = JSONArray(there).let { it.getJSONArray(it.length() - 1) }.getJSONArray(1).toString()
            assertEquals(plain(Expression.distance(Point.fromLngLat(-84.37, 33.8)).toArray()), plain(Expression.raw(part).toArray()))
            // Within reach is every name that could touch the ring: half as long as the longest of the board.
            val metres = JSONArray(there).let { it.getJSONArray(it.length() - 1) }.getJSONArray(2)
            val first = layers.single { it.getString("id") == id }.getDouble("minzoom").toInt()
            for (lat in listOf(25.0, 33.8, 48.0)) for (i in 2 until metres.length() step 2) {
                val zoom = if (i == 2) first else metres.getInt(i - 1)
                val dp = metres.getDouble(i) / (78271.5 * Math.cos(Math.toRadians(lat)) / Math.pow(2.0, zoom.toDouble()))
                assertTrue("$id $zoom: $dp", dp >= if (id == "name-city-near") 95 else 60)
            }
        }
    }

    /** Both ways to hold an expression, made alike. */
    private fun plain(v: Any?): Any? = when (v) {
        is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
        is JSONObject -> v.keys().asSequence().associateWith { plain(v.get(it)) }
        is Array<*> -> v.map(::plain)
        // The map hands GeoJSON over to its engine as one text.
        is Map<*, *> -> if (v.keys == setOf("json")) plain(JSONObject(v["json"].toString())) else v.entries.associate { it.key.toString() to plain(it.value) }
        is Number -> v.toDouble().let { Math.round(it * 1e4) / 1e4 }
        else -> v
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

    /** The tiles have subways only from zoom 14; from farther out they are ours, and hand over without a gap. */
    @Test
    fun `subways are seen from afar`() {
        assertEquals("asset://land/transit.json", style.getJSONObject("sources").getJSONObject("transit").getString("data"))
        val metro = layers.single { it.getString("id") == "metro" }
        assertTrue(metro.getDouble("minzoom") < 9)
        for (l in layers.filter { it.getString("source") == "transit" }) assertEquals(14.0, l.getDouble("maxzoom"), 0.0)
        val file = File(home, "transit.json")
        assertTrue("${file.length()}", file.length() < 400_000)
        val lines = JSONObject(file.readText()).getJSONArray("features").let { a -> (0 until a.length()).map(a::getJSONObject) }
        assertEquals(setOf("metro", "tram"), lines.map { it.getJSONObject("properties").getString("kind") }.toSet())
        // Every city once, with its lines near its middle.
        assertEquals(lines.size, lines.map { it.getJSONObject("properties").toString() }.toSet().size)
        for ((lon, lat) in listOf(-73.99 to 40.75, -71.06 to 42.36, -87.63 to 41.88, -77.03 to 38.9, -84.39 to 33.75, -118.25 to 34.05, -122.41 to 37.78))
            assertTrue("$lon $lat", lines.any { f ->
                val strokes = f.getJSONObject("geometry").getJSONArray("coordinates")
                (0 until strokes.length()).any { i ->
                    val s = strokes.getJSONArray(i)
                    (0 until s.length()).any { Math.abs(s.getJSONArray(it).getDouble(0) - lon) < .02 && Math.abs(s.getJSONArray(it).getDouble(1) - lat) < .02 }
                }
            })
    }

    /**
     * They are letters of the land and move with it, and none of them is taken for a name. Every name that is looked for goes before them; they go before
     * the small places seen from afar and before the wide faint names of states and nations.
     */
    @Test
    fun `numbers of the weather belong to the land`() {
        val ids = layers.map { it.getString("id") }
        val own = layers.filter { it.getString("source") == LandStyle.NUMBERS }.map { it.getString("id") }
        assertEquals(listOf("number-aslant", "number"), own)
        assertEquals(setOf("name-far", "name-far-near", "name-state", "name-nation"), ids.take(ids.indexOf("number-aslant")).filter { it.startsWith("name-") }.toSet())
        assertEquals(ids.indexOf("number-aslant") + 1, ids.indexOf("number"))
        assertTrue(LandStyle.names(text).none { it.id in own })
        val marks = listOf(
            AirMark(World.x(-84.4), World.y(33.8), "42°", 15f, 0xff3a2414.toInt(), 9.0, 80f),
            AirMark(World.x(-84.2), World.y(33.6), "80", 17f, 0xff2a1c14.toInt(), 9.0, below = "µg/m³"),
            AirMark(World.x(-84.0), World.y(33.4), "12", 21f, 0xff2b3238.toInt(), 9.0, unit = "in"),
        )
        val (aslant, plain, snow) = JSONObject(LandStyle.numbers(marks, 2f, 30.0)).getJSONArray("features").let { a -> (0 until a.length()).map(a::getJSONObject) }
        val at = aslant.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(-84.4, at.getDouble(0), 1e-9)
        assertEquals(33.8, at.getDouble(1), 1e-9)
        aslant.getJSONObject("properties").let {
            assertEquals("42°", it.getString("text"))
            assertEquals(30.0, it.getDouble("size"), 1e-6)
            assertEquals("#3a2414", it.getString("ink"))
            assertEquals(80.0, it.getDouble("turn"), 1e-6)
            assertEquals("", it.getString("below") + it.getString("unit"))
        }
        plain.getJSONObject("properties").let {
            assertFalse(it.has("turn"))
            // On a line of its own.
            assertEquals("\nµg/m³", it.getString("below"))
        }
        assertEquals("12 in", snow.getJSONObject("properties").let { it.getString("text") + it.getString("unit") })
        // The day has each layer's own ink; by night all are cream, but on the snow, which is light, black.
        fun inks(of: LandStyle.Figures) = JSONObject(LandStyle.numbers(marks, 1f, 0.0, of)).getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it).getJSONObject("properties") } }
        assertEquals(3, inks(LandStyle.Figures.of(night = false, snow = true)).map { it.getString("ink") }.toSet().size)
        assertEquals(setOf("#f6edd6" to LandStyle.CLEAR), inks(LandStyle.Figures.of(night = true, snow = false)).map { it.getString("ink") to it.getString("rim") }.toSet())
        assertEquals(setOf("#181715" to LandStyle.RUB), inks(LandStyle.Figures.of(night = true, snow = true)).map { it.getString("ink") to it.getString("rim") }.toSet())
        // On a map that is turned far it would stand on its head, and is set the other way round.
        fun turn(bearing: Double) = JSONObject(LandStyle.numbers(marks.take(1), 1f, bearing)).getJSONArray("features").getJSONObject(0).getJSONObject("properties").getDouble("turn")
        for (b in listOf(-170.0, -90.0, 0.0, 100.0, 180.0)) assertTrue("$b", turn(b) - b in -90.0..90.0)
        assertEquals(0, JSONObject(LandStyle.numbers(emptyList(), 1f, 0.0)).getJSONArray("features").length())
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
        // Sixteen kinds of names, and six of them once more round the ring; and two of the numbers of the weather.
        assertEquals(22 + 2, names)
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

    /** The tiles know some bays twice: once with their names in many tongues, once more from a rough outline with a single name. */
    @Test
    fun `a bay is named once`() {
        val sea = layers.single { it.getString("id") == "name-sea" }.getJSONArray("filter")
        fun named(kind: String, vararg tongues: String, says: String = "Bay of Fundy"): Boolean {
            fun holds(e: JSONArray): Boolean = when (e.getString(0)) {
                "any" -> (1 until e.length()).any { holds(e.getJSONArray(it)) }
                "all" -> (1 until e.length()).all { holds(e.getJSONArray(it)) }
                "has" -> e.getString(1) in tongues
                "==" -> kind == e.getString(2)
                // The one name that is asked for by itself.
                "!=" -> says != e.getString(2)
                "match" -> e.getJSONArray(2).let { a -> (0 until a.length()).any { a.getString(it) == kind } }
                else -> error("$e")
            }
            return holds(sea)
        }
        assertTrue(named("bay", "name", "name:en", "name:de", "name:fr"))
        assertFalse(named("bay", "name", "name_en", "name_int"))
        assertTrue(named("sea", "name") && named("ocean", "name"))
        assertFalse(named("lake", "name", "name:de"))
        // The Chesapeake's name runs along the bay in a layer of its own, and stands nowhere else.
        assertFalse(named("bay", "name", "name:en", says = "Chesapeake Bay"))
    }

    /** MapLibre measures a name on a line in the size that it would have at zoom 18, and leaves out one that is longer than its line. */
    @Test
    fun `the name of the bay fits on its line`() {
        val bay = layers.single { it.getString("id") == "name-bay" }
        val line = style.getJSONObject("sources").getJSONObject("bays").getJSONObject("data").getJSONArray("features").getJSONObject(0)
        val name = line.getJSONObject("properties").getString("name")
        val at = line.getJSONObject("geometry").getJSONArray("coordinates").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> World.x(p.getDouble(0)) to World.y(p.getDouble(1)) } } }
        val sheet = bay.getJSONObject("layout")
        val size = sheet.getJSONArray("text-size").let { it.getDouble(it.length() - 1) }.toFloat()
        val wide = JvmMeasure.width(name, zone.disinfo.wx.map.words.Face.SURVEY_ITALIC, size, size * sheet.getDouble("text-letter-spacing").toFloat())
        val long = at.zipWithNext().sumOf { (a, b) -> Math.hypot(b.first - a.first, b.second - a.second) } * 512 * Math.pow(2.0, bay.getDouble("minzoom"))
        assertTrue("$name is $wide wide on $long", wide < long)
        // From the north to the south, always east of where it began to be read: no letter stands on its head.
        assertTrue(at.zipWithNext().all { (a, b) -> b.second > a.second })
    }

    private fun code(colour: String): List<Double> {
        val (r, g, b) = listOf(1, 3, 5).map { colour.substring(it, it + 2).toInt(16) / 255.0 }
        return listOf(b - .870 * r, g - .963 * r, minOf(r, b) - g)
    }

    /** What the printer of the night reads out of the land's picture are three colours that no ink comes near. */
    @Test
    fun `the land of the night is the same land in other inks`() {
        val night = JSONObject(LandStyle.night(text))
        val dark = night.getJSONArray("layers").let { a -> (0 until a.length()).map(a::getJSONObject) }
        fun bare(l: JSONObject) = JSONObject(l.toString()).apply { remove("paint") }.toString()
        assertEquals(layers.map(::bare), dark.map(::bare))
        assertEquals(style.getJSONObject("sources").toString(), night.getJSONObject("sources").toString())
        val codes = setOf(LandStyle.WATER, LandStyle.CLEAR, LandStyle.RUB)
        for (l in dark) {
            val paint = l.optJSONObject("paint") ?: continue
            // What a match looks for is the name of a warning's ink by day; only what it gives is printed.
            fun printed(v: Any) = if (v is JSONArray && v.optString(0) == "match") (3 until v.length() step 2).joinToString { v.getString(it) } + v.getString(v.length() - 1) else v.toString()
            for (k in paint.keys()) if ("color" in k) for (c in Regex("#[0-9a-f]{6}").findAll(printed(paint.get(k))).map { it.value }) {
                if (c == LandStyle.WATER) assertEquals("water", l.getString("id"))
                if (c !in codes) assertTrue("${l.getString("id")} $k $c: ${code(c)}", code(c).all { it < .04 })
            }
        }
        for ((c, i) in listOf(LandStyle.WATER to 0, LandStyle.CLEAR to 1)) assertEquals(listOf(i), code(c).indices.filter { code(c)[it] > .9 })
        // Purple is water too, but for what the printer takes off again.
        assertTrue(code(LandStyle.RUB).let { it[2] > .9 && it[0] - .13 * it[2] < 1e-9 })
        for (f in LandStyle.Figures.entries.filter { it.ink != null }) assertTrue(code(checkNotNull(f.ink)).all { it < .04 })
        // Its signs have the same places on the same sheet.
        assertEquals("asset://land/night", night.getString("sprite"))
        for (at in listOf("", "@2x")) {
            assertEquals(File(home, "marks$at.json").readText(), File(home, "night$at.json").readText())
            assertTrue(File(home, "night$at.png").length() in 1000..20_000)
        }
        // Before the paint is there no colour that is only a word to the printer.
        val alone = LandStyle.onPaper(LandStyle.night(text))
        assertTrue(codes.none { it in alone } && "\"rim\"" !in alone && "land/marks" in alone.replace("\\/", "/"))
        // Every ink of a warning has one for the night.
        val said = dark.single { it.getString("id") == "warning" }.getJSONObject("paint").get("line-color").toString()
        for (c in Regex("#[0-9a-f]{6}").findAll(File("src/main/java/zone/disinfo/wx/map/screen/MapWarnings.kt").readText())) assertTrue(c.value, c.value in said)
    }

    /** Over a state a drowned valley is all shore: its second and third lines would run together into a dark patch. */
    @Test
    fun `where shores crowd only one thin line is drawn`() {
        fun strong(id: String, zoom: Double): Double {
            val a = layers.single { it.getString("id") == id }.getJSONObject("paint").getJSONArray("line-opacity")
            val at = (3 until a.length() step 2).map { a.getDouble(it) to a.getDouble(it + 1) }
            val i = at.indexOfLast { it.first <= zoom }.coerceIn(0, at.size - 2)
            val (z0, v0) = at[i]
            val (z1, v1) = at[i + 1]
            return v0 + (v1 - v0) * ((zoom - z0) / (z1 - z0)).coerceIn(0.0, 1.0)
        }
        for (z in listOf(5.7, 6.5, 7.3)) {
            assertTrue(strong("shore", z) in .7..<.8)
            assertTrue(strong("shore-2", z) < .15)
            assertEquals(0.0, strong("shore-3", z), 0.0)
        }
        for (z in listOf(3.5, 9.2)) assertTrue(strong("shore-2", z) > .4 && strong("shore-3", z) > .3)
    }
}
