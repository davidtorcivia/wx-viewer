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
        val lines = JSONObject(w.geoJson).getJSONArray("features")
        assertEquals(2, lines.length())
        // The gravest is drawn last.
        assertEquals("#a3122a", lines.getJSONObject(1).getJSONObject("properties").getString("ink"))
        assertEquals("#1f6b3c", lines.getJSONObject(0).getJSONObject("properties").getString("ink"))
    }

    @Test
    fun `a warning goes with its own minute, not with the next answer`() {
        val w = MapWarnings.parse(json, 1000)
        assertSame(w, w.at(1999))
        assertEquals("Tornado Warning", w.at(-84.0, 33.0, 1999)?.title)
        assertEquals("Flood Watch", w.at(-84.0, 33.0, 2000)?.title)
        val later = w.at(2000)
        assertEquals(1, JSONObject(later.geoJson).getJSONArray("features").length())
        assertEquals(0, JSONObject(w.at(5000).geoJson).getJSONArray("features").length())
    }

    @Test
    fun `the painted map is on in debug, off in release, and stays as it was chosen`() {
        val fresh = SettingsCodec.decode(SettingsCodec.encode(AppSettings()))
        assertNull(fresh.paintedMap)
        assertEquals(true, paintedMapWanted(fresh, debug = true))
        assertEquals(false, paintedMapWanted(fresh, debug = false))
        for (chosen in listOf(true, false)) {
            val back = SettingsCodec.decode(SettingsCodec.encode(AppSettings(paintedMap = chosen)))
            assertEquals(chosen, paintedMapWanted(back, debug = !chosen))
        }
    }
}
