package zone.disinfo.wx.map.screen

import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.map.paint.PaintArea

/**
 * The warnings that touch the map. A forecaster's own box around a storm is drawn as a line of the pen. What holds for whole counties is
 * hatched ([areas]) and gets no line: that would be the counties' own, with every island, and comes so coarse that each island is a
 * triangle. A touched spot tells of both, and of all the rest.
 */
internal class MapWarnings private constructor(private val all: List<Warning>, val geoJson: String) {
    /** [rings]: longitude and latitude in turn; a point within an odd number of them lies in the warning. */
    class Warning(val title: String, val expires: Long, val ink: String, val rings: List<DoubleArray>, val ground: JSONObject) {
        val drawn = pieces(ground) == 1 && title.lowercase().let { t -> BOXES.any { it in t } && NOT_BOXES.none { it in t } }

        /** For whole counties, and a warning, a watch, an advisory or an order: nothing less covers the map. What holds at sea would only spill over the coast. */
        val hatched = !drawn && title.lowercase().let { t -> DEGREES.containsMatchIn(t) && NOT_HATCHED.none { it.containsMatchIn(t) } }
        val grave = GRAVE.containsMatchIn(title.lowercase())

        fun holds(now: Long) = expires <= 0 || expires > now
    }

    /** The ground to be hatched. */
    val areas: List<PaintArea> = all.filter { it.hatched }.map { PaintArea(it.rings, it.grave) }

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

        /** What the National Weather Service warns of with a box of a few corners, and what sounds like it but goes by counties. */
        private val BOXES = listOf(
            "tornado warning", "severe thunderstorm warning", "extreme wind warning", "flash flood warning", "flood warning", "flood advisory",
            "snow squall warning", "dust storm warning", "special marine warning",
        )
        private val NOT_BOXES = listOf("coastal", "lakeshore")

        /** The gravest of all, whose names say none of the three words. */
        private const val ORDERS = "evacuation immediate|shelter in place|civil emergency message|local area emergency|extreme fire danger"
        private val DEGREES = Regex("""\b(warning|watch|advisory|$ORDERS)\b""")
        private val GRAVE = Regex("""\b(warning|$ORDERS)\b""")
        private val NOT_HATCHED = listOf(
            "statement", "outlook", "air quality", "test",
            "marine", "small craft", "gale", "hazardous seas", "freezing spray", "hurricane force wind", "brisk wind", "low water",
        ).map { Regex("\\b$it\\b") } + Regex("^storm (warning|watch)")

        private fun pieces(ground: JSONObject): Int = when (ground.optString("type")) {
            "Polygon" -> 1
            "MultiPolygon" -> ground.optJSONArray("coordinates")?.length() ?: 0
            else -> 0
        }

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
            val lines = all.filter { it.drawn }.sortedByDescending { ORDER.indexOf(it.ink) }.map {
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
