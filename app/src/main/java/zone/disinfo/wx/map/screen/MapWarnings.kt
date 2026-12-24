package zone.disinfo.wx.map.screen

import org.json.JSONArray
import org.json.JSONObject

/** The warnings that touch the map, drawn as lines of the pen. */
internal class MapWarnings private constructor(private val all: List<Warning>, val geoJson: String) {
    /** [rings]: longitude and latitude in turn; a point within an odd number of them lies in the warning. */
    class Warning(val title: String, val expires: Long, val ink: String, val rings: List<DoubleArray>, val ground: JSONObject) {
        fun holds(now: Long) = expires <= 0 || expires > now
    }

    /** The same without those that have run out by [now]; this very one when none has. */
    fun at(now: Long): MapWarnings = if (all.all { it.holds(now) }) this else of(all.filter { it.holds(now) })

    /** The gravest warning whose ground holds this spot at [now] (seconds). */
    fun at(lon: Double, lat: Double, now: Long): Warning? =
        all.filter { w -> w.holds(now) && w.rings.count { inside(it, lon, lat) } % 2 == 1 }.minByOrNull { ORDER.indexOf(it.ink) }

    companion object {
        val NONE = MapWarnings(emptyList(), """{"type":"FeatureCollection","features":[]}""")

        private const val RED = "#a3122a"
        private const val ORANGE = "#b4560a"
        private const val VIOLET = "#6d2f8c"
        private const val GREEN = "#1f6b3c"
        private const val OCHRE = "#8a6a00"
        private const val GREY = "#4a423a"
        private val ORDER = listOf(RED, ORANGE, VIOLET, GREEN, OCHRE, GREY)

        /** The same choice as the old radar's, in inks that can be read on paper and over wet paint. */
        fun ink(title: String, severity: String): String = when {
            "tornado" in title -> RED
            "severe thunderstorm" in title -> ORANGE
            listOf("winter", "snow", "blizzard", "ice storm").any { it in title } -> VIOLET
            "flood" in title -> GREEN
            severity == "extreme" -> RED
            severity == "severe" -> ORANGE
            severity == "moderate" -> OCHRE
            else -> GREY
        }

        /** Without those that have run out or have no ground. [now] in seconds. */
        fun parse(json: JSONObject, now: Long): MapWarnings {
            val features = json.optJSONArray("features") ?: return NONE
            val all = ArrayList<Warning>()
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val p = f.optJSONObject("properties") ?: continue
                val ground = f.optJSONObject("geometry") ?: continue
                val expires = p.optLong("expires", 0)
                if (expires in 1..now) continue
                val title = p.optString("title").ifEmpty { "Weather alert" }.substringBefore(" issued ")
                val ink = ink(title.lowercase(), p.optString("severity").lowercase())
                val rings = rings(ground)
                if (rings.isEmpty()) continue
                all += Warning(title, expires, ink, rings, ground)
            }
            return of(all)
        }

        private fun of(all: List<Warning>): MapWarnings {
            // The gravest is drawn last and lies on top.
            val lines = all.sortedByDescending { ORDER.indexOf(it.ink) }.map {
                JSONObject().put("type", "Feature").put("properties", JSONObject().put("ink", it.ink)).put("geometry", it.ground)
            }
            return MapWarnings(all, JSONObject().put("type", "FeatureCollection").put("features", JSONArray(lines)).toString())
        }

        private fun rings(ground: JSONObject): List<DoubleArray> {
            val a = ground.optJSONArray("coordinates") ?: return emptyList()
            fun ring(r: JSONArray) =
                DoubleArray(r.length() * 2) { r.getJSONArray(it / 2).getDouble(it % 2) }
            fun polygon(p: JSONArray) = (0 until p.length()).map { ring(p.getJSONArray(it)) }
            return try {
                when (ground.optString("type")) {
                    "Polygon" -> polygon(a)
                    "MultiPolygon" -> (0 until a.length()).flatMap { polygon(a.getJSONArray(it)) }
                    else -> emptyList()
                }
            } catch (_: org.json.JSONException) {
                emptyList()
            }
        }

        private fun inside(ring: DoubleArray, x: Double, y: Double): Boolean {
            var odd = false
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val yi = ring[2 * i + 1]
                val yj = ring[2 * j + 1]
                if (yi > y != yj > y && x < (ring[2 * j] - ring[2 * i]) * (y - yi) / (yj - yi) + ring[2 * i]) odd = !odd
                j = i
            }
            return odd
        }
    }
}
