package zone.disinfo.wx.map.land

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.NameLayer
import zone.disinfo.wx.map.words.Side
import zone.disinfo.wx.map.words.World

/**
 * The land under the rain: `assets/land/style.json` and nothing else. White in it is bare paper,
 * for the ink is laid over the paint as a glaze. Pure yellow is the rim round a name: there the printer lifts the
 * paint towards paper (`print.frag`), so that the name can be read in the darkest rain.
 */
internal object LandStyle {
    const val ASSET = "land/style.json"
    /** Sources of the app's own marks, empty in the style. */
    const val WARNINGS = "warnings"
    const val SPOTS = "spots"
    const val ROOMS = "rooms"
    /** The numbers of a layer of the air. They are letters of the land, so that nothing can part them from it. */
    const val NUMBERS = "numbers"
    /** The rim round every name, a colour that nothing else on the map comes near. */
    const val RIM = "#ffff00"
    private const val PAPER = "\"#f4eddc\""
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    fun read(context: Context): String =
        context.assets.open(ASSET).use { it.readBytes().decodeToString() }

    /** Where the style looks for the ring of the place until it is told. */
    private const val NOWHERE = "\"coordinates\":[0,-90]"

    /**
     * The land with the ring at [lon], [lat]. The layers called `-near` hold the names within a name's length of the ring;
     * there, and only there, a name on which the ring would stand is set above, below or beside its point.
     */
    fun round(style: String, lon: Double, lat: Double): String = style.replace(NOWHERE, "\"coordinates\":[$lon,$lat]")

    /** The filters in which the ring stands, by layer. */
    fun filters(style: String): List<Pair<String, String>> {
        val layers = JSONObject(style).getJSONArray("layers")
        return (0 until layers.length()).map(layers::getJSONObject).filter { "[\"distance\"," in it.optString("filter") }
            .map { it.getString("id") to it.getJSONArray("filter").toString() }
    }

    /** For the map that stands before the paint as a picture of its own: there white would be white. */
    fun onPaper(style: String): String = style.replace("\"#ffffff\"", PAPER).replace("\"$RIM\"", PAPER)

    /**
     * How the names that stand at a point are lettered, taken from the style itself, so that the
     * boxes kept free for them cannot differ from what is drawn.
     */
    fun names(style: String): List<NameLayer> {
        val layers = JSONObject(style).getJSONArray("layers")
        return (0 until layers.length()).map(layers::getJSONObject).flatMap(::names)
    }

    private fun names(layer: JSONObject): List<NameLayer> {
        val o = layer.optJSONObject("layout") ?: return emptyList()
        if (layer.getString("type") != "symbol" || !o.has("text-field") || layer.optString("source") != "land") return emptyList()
        if (o.optString("symbol-placement") == "line") return emptyList()
        val shift = o.optJSONArray("text-offset")
        val anchor = o.optString("text-anchor", "center")
        val choice = o.optJSONArray("text-variable-anchor")?.let { a -> (0 until a.length()).map { SIDES.getValue(a.getString(it)) } }
        fun of(great: Boolean, ranks: IntRange?) =
            NameLayer(
                id = layer.getString("id"),
                size = stops(o.get("text-size"), great),
                tracking = pick(o.opt("text-letter-spacing") ?: 0, great).number(),
                widest = o.optDouble("text-max-width", 10.0).toFloat(),
                capitals = (pick(o.get("text-field"), great) as? JSONArray)?.optString(0) == "upcase",
                italic = "Italic" in o.getJSONArray("text-font").getString(0),
                dx = shift?.optDouble(0)?.toFloat() ?: 0f,
                // From the first line's head to the middle of the one line most of them have.
                dy = (shift?.optDouble(1)?.toFloat() ?: 0f) + if (anchor == "top") .6f else 0f,
                left = anchor == "left",
                ranks = ranks,
                sides = choice ?: listOf(if (anchor == "left") Side.RIGHT else Side.MIDDLE),
                reach = stops(o.opt("text-radial-offset") ?: 0, great),
            )
        // The one question the style asks of a town: is its rank among the first four?
        return if ("[\"case\",$GREAT" in o.toString()) listOf(of(true, 0..4), of(false, 5..Int.MAX_VALUE))
        else listOf(of(true, null))
    }

    private fun pick(v: Any, great: Boolean): Any =
        if (v is JSONArray && v.optString(0) == "case" && v.get(1).toString() == GREAT)
            v.get(if (great) 2 else 3)
        else v

    private fun stops(value: Any, great: Boolean): (Double) -> Float {
        val v = pick(value, great)
        if (v is Number) return { v.toFloat() }
        val a = v as JSONArray
        val steps =
            (3 until a.length() step 2).map { a.getDouble(it) to pick(a.get(it + 1), great).number() }
        return { zoom ->
            val i = steps.indexOfLast { it.first <= zoom }
            when (i) {
                -1 -> steps.first().second
                steps.lastIndex -> steps.last().second
                else -> {
                    val (z0, s0) = steps[i]
                    val (z1, s1) = steps[i + 1]
                    s0 + (s1 - s0) * ((zoom - z0) / (z1 - z0)).toFloat()
                }
            }
        }
    }

    private fun Any.number() = (this as Number).toFloat()

    /** The end of the words that is held at the point, and so where they stand. */
    private val SIDES = mapOf("center" to Side.MIDDLE, "top" to Side.BELOW, "bottom" to Side.ABOVE, "left" to Side.RIGHT, "right" to Side.LEFT)
    private const val GREAT = "[\"<=\",[\"get\",\"rank\"],4]"
    /** The sign `room` is so large, dp. */
    private const val ROOM = 24f

    /** The layers of the land's roads and railways, on which no number of the weather may stand. */
    fun roads(style: String): List<String> {
        val all = JSONObject(style).getJSONArray("layers")
        return (0 until all.length()).map(all::getJSONObject).filter { it.optString("source-layer") == "transportation" }.map { it.getString("id") }
    }

    /** Ground kept free of names under [boxes]: unseen signs, placed before all names. */
    fun rooms(boxes: List<Box>, camera: Camera): String {
        val out = StringBuilder("""{"type":"FeatureCollection","features":[""")
        var first = true
        for (b in boxes) {
            val w = b.right - b.left
            val h = b.bottom - b.top
            if (w <= 0 || h <= 0) continue
            val side = minOf(w, h).coerceIn(ROOM, 96f)
            val across = kotlin.math.ceil(w / side).toInt()
            val down = kotlin.math.ceil(h / side).toInt()
            for (j in 0 until down) for (i in 0 until across) {
                // The outer signs end where the box ends.
                val x = if (across == 1) b.left + w / 2 else b.left + side / 2 + (w - side) * i / (across - 1)
                val y = if (down == 1) b.top + h / 2 else b.top + side / 2 + (h - side) * j / (down - 1)
                if (!first) out.append(',')
                first = false
                out.append(point(World.lon(camera.worldX(x, y)), World.lat(camera.worldY(x, y)), side / ROOM))
            }
        }
        return out.append("]}").toString()
    }

    /** [marks] as letters of the land, [large] times their size, for a map turned by [bearing] on which none may stand on its head. */
    fun numbers(marks: List<AirMark>, large: Float, bearing: Double): String = marks.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { m ->
        val says = JSONObject().put("text", m.text).put("size", m.size * large).put("ink", "#%06x".format(java.util.Locale.ROOT, m.color and 0xffffff))
        if (m.turn != 0f) says.put("turn", AirWords.upright(m.turn - bearing.toFloat()) + bearing)
        if (m.below != null) says.put("below", m.below).put("small", AirWords.BELOW * large)
        """{"type":"Feature","properties":$says,"geometry":{"type":"Point","coordinates":[${World.lon(m.x)},${World.lat(m.y)}]}}"""
    }

    /** Rings at the places of the map, longitude and latitude. */
    fun spots(at: List<Pair<Double, Double>>): String =
        at.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { point(it.first, it.second, 1f) }

    private fun point(lon: Double, lat: Double, size: Float) =
        """{"type":"Feature","properties":{"size":$size},"geometry":{"type":"Point","coordinates":[$lon,$lat]}}"""
}
