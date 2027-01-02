package zone.disinfo.wx.map.screen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.SettingsCodec
import zone.disinfo.wx.ui.paintedMapWanted

class MapWarningsTest {
    private fun square(x: Double, y: Double, r: Double) =
        "[[${x - r},${y - r}],[${x + r},${y - r}],[${x + r},${y + r}],[${x - r},${y + r}],[${x - r},${y - r}]]"

    private fun feature(title: String, severity: String, expires: Long, ground: String) =
        """{"type":"Feature","properties":{"title":"$title","severity":"$severity","expires":$expires},"geometry":$ground}"""

    private val json = JSONObject(
        """{"type":"FeatureCollection","features":[
        ${feature("Tornado Warning issued January 9 at 1:00 PM", "Extreme", 2000, """{"type":"Polygon","coordinates":[${square(-84.0, 33.0, .2)}]}""")},
        ${feature("Flood Watch issued January 9", "Severe", 5000, """{"type":"MultiPolygon","coordinates":[[${square(-84.0, 33.0, 1.0)},${square(-84.6, 33.6, .1)}],[${square(-90.0, 33.0, 1.0)}]]}""")},
        ${feature("Wind Advisory", "Moderate", 900, """{"type":"Polygon","coordinates":[${square(-84.0, 33.0, 2.0)}]}""")},
        ${feature("Heat Advisory", "Moderate", 0, "null")}]}""",
    )

    @Test
    fun `a tap finds the gravest warning, not its hole and not an old one`() {
        val w = MapWarnings.parse(json, 1000)
        assertEquals("Tornado Warning", w.at(-84.0, 33.0, 1000)?.title)
        assertEquals("Flood Watch", w.at(-84.5, 33.0, 1000)?.title)
        assertEquals("Flood Watch", w.at(-90.0, 33.9, 1000)?.title)
        assertNull(w.at(-84.6, 33.6, 1000))
        assertNull(w.at(-85.5, 33.0, 1000))
        assertNull(MapWarnings.NONE.at(-84.0, 33.0, 1000))
    }

    private fun lines(vararg features: String, now: Long = 1000) =
        MapWarnings.parse(JSONObject("""{"type":"FeatureCollection","features":[${features.joinToString()}]}"""), now).let { JSONObject(it.geoJson).getJSONArray("features") }

    @Test
    fun `only a box around a storm is drawn, not the coast of whole counties`() {
        val one = """{"type":"Polygon","coordinates":[${square(-73.6, 40.7, .2)}]}"""
        val islands = """{"type":"MultiPolygon","coordinates":[[${square(-73.6, 40.6, .01)}],[${square(-73.5, 40.6, .02)}],[${square(-73.4, 40.7, .3)}]]}"""
        fun drawn(title: String, ground: String) = lines(feature("$title issued December 24", "Severe", 5000, ground)).length() == 1
        for (box in listOf("Tornado Warning", "Severe Thunderstorm Warning", "Flash Flood Warning", "Flood Advisory", "Snow Squall Warning")) {
            assertEquals(box, true, drawn(box, one))
            assertEquals(box, false, drawn(box, islands))
        }
        for (area in listOf("Coastal Flood Advisory", "Coastal Flood Warning", "Lakeshore Flood Warning", "Flood Watch", "Tornado Watch", "Wind Advisory", "Winter Storm Warning"))
            assertEquals(area, false, drawn(area, one))
        // What is not drawn is still told where one touches.
        val w = MapWarnings.parse(JSONObject("""{"type":"FeatureCollection","features":[${feature("Coastal Flood Advisory", "Minor", 5000, islands)}]}"""), 1000)
        assertEquals("Coastal Flood Advisory", w.at(-73.4, 40.7, 1000)?.title)
    }

    @Test
    fun `whole counties under a warning, a watch or an advisory are hatched, and nothing else`() {
        val one = """{"type":"Polygon","coordinates":[${square(-73.6, 40.7, .2)}]}"""
        val many = """{"type":"MultiPolygon","coordinates":[[${square(-73.6, 40.6, .01)}],[${square(-73.4, 40.7, .3)}]]}"""
        fun areas(title: String, ground: String, severity: String = "Moderate") =
            MapWarnings.parse(JSONObject("""{"type":"FeatureCollection","features":[${feature("$title issued December 24", severity, 5000, ground)}]}"""), 1000).areas
        for (title in listOf("Coastal Flood Advisory", "Wind Advisory", "Flood Watch", "Tornado Watch", "Winter Weather Advisory", "Red Flag Warning", "Storm Surge Warning", "Winter Storm Warning", "Tropical Storm Watch"))
            for (ground in listOf(one, many)) {
                val area = areas(title, ground, "Minor").single()
                assertEquals(title, title.endsWith("Warning"), area.grave)
                assertEquals(title, if (ground === one) 1 else 2, area.rings.size)
            }
        for (title in listOf("Evacuation Immediate", "Civil Emergency Message", "Local Area Emergency", "Extreme Fire Danger", "Shelter In Place Warning"))
            assertEquals(title, true, areas(title, many, "Unknown").single().grave)
        for (title in listOf(
            "Special Weather Statement", "Hazardous Weather Outlook", "Air Quality Alert", "Air Quality Warning", "Test Message", "Tornado Warning Test", "Rip Current Statement",
            "Small Craft Advisory", "Gale Warning", "Storm Warning", "Special Marine Warning", "Hazardous Seas Watch", "Weather alert",
        )) for (ground in listOf(one, many)) assertEquals(title, 0, areas(title, ground).size)
        // A forecaster's own box has its line, and only that.
        assertEquals(0, areas("Tornado Warning", one).size)
        assertEquals(true, areas("Flood Warning", many).single().grave)
        assertEquals(0, MapWarnings.NONE.areas.size)
    }

    @Test
    fun `hatched ground goes with its warning's own minute`() {
        val w = MapWarnings.parse(json, 1000)
        assertEquals(1, w.areas.size)
        assertEquals(w.areas, MapWarnings.parse(json, 1000).areas)
        assertEquals(1, w.at(4999).areas.size)
        assertEquals(0, w.at(5000).areas.size)
    }

    @Test
    fun `the gravest is drawn last`() {
        val all = lines(
            feature("Tornado Warning", "Extreme", 2000, """{"type":"Polygon","coordinates":[${square(-84.0, 33.0, .2)}]}"""),
            feature("Flood Warning", "Severe", 5000, """{"type":"Polygon","coordinates":[${square(-84.0, 33.0, 1.0)}]}"""),
        )
        assertEquals(listOf("#1f6b3c", "#a3122a"), (0 until all.length()).map { all.getJSONObject(it).getJSONObject("properties").getString("ink") })
    }

    @Test
    fun `a warning goes with its own minute, not with the next answer`() {
        val w = MapWarnings.parse(json, 1000)
        assertSame(w, w.at(1999))
        assertEquals("Tornado Warning", w.at(-84.0, 33.0, 1999)?.title)
        assertEquals("Flood Watch", w.at(-84.0, 33.0, 2000)?.title)
        val later = w.at(2000)
        assertEquals(1, JSONObject(w.geoJson).getJSONArray("features").length())
        assertEquals(0, JSONObject(later.geoJson).getJSONArray("features").length())
        assertEquals(0, JSONObject(w.at(5000).geoJson).getJSONArray("features").length())
    }

    @Test
    fun `holidays are kept until somebody says otherwise`() {
        assertEquals(true, SettingsCodec.decode("{}").holidays)
        assertEquals(true, SettingsCodec.decode("""{"holidays": "no"}""").holidays)
        for (kept in listOf(true, false)) assertEquals(kept, SettingsCodec.decode(SettingsCodec.encode(AppSettings(holidays = kept))).holidays)
    }

    @Test
    fun `painted pages are always enabled across debug and release builds`() {
        val fresh = SettingsCodec.decode(SettingsCodec.encode(AppSettings()))
        assertNull(fresh.paintedMap)
        assertEquals(true, paintedMapWanted(fresh, debug = true))
        assertEquals(true, paintedMapWanted(fresh, debug = false))
        for (chosen in listOf(true, false)) {
            val back = SettingsCodec.decode(SettingsCodec.encode(AppSettings(paintedMap = chosen)))
            assertEquals(true, paintedMapWanted(back, debug = !chosen))
        }
    }
}
