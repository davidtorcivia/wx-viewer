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
 *
 * The land of the night is the same style in other inks ([night]). There the printer has to be told more: blue is water, green a rim and whatever by day
 * is bare paper, purple the rim of a number on snow (`printnight.frag`). So no ink of the night may come near these three.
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
    /** What the night's printer reads. */
    const val WATER = "#0000ff"
    const val CLEAR = "#00ff00"
    const val RUB = "#ff00ff"
    private const val CREAM = "#f6edd6"
    private const val BLACK = "#181715"
    private const val GREY = "#b8b09c"
    /** The paper of the night and its water, where the map stands before the paint. */
    private const val LAND_BY_NIGHT = "\"#2d4d6e\""
    private const val WATER_BY_NIGHT = "\"#203a59\""
    private const val OWN_RIM = """["get","rim"]"""

    /** How a number of the weather is lettered: in its own ink or in this one, and its rim. */
    enum class Figures(val ink: String?, val rim: String, val wide: Double, val soft: Double) {
        DAY(null, RIM, 1.3, .4),
        NIGHT(CREAM, CLEAR, 2.0, 1.4),
        /** By night snow that lies is the one light ground. */
        ON_SNOW(BLACK, RUB, 4.0, .8);

        companion object {
            fun of(night: Boolean, snow: Boolean) = if (!night) DAY else if (snow) ON_SNOW else NIGHT
        }
    }
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    @Volatile private var cachedAsset: String? = null

    fun read(context: Context): String =
        cachedAsset ?: context.assets.open(ASSET).use { it.readBytes().decodeToString() }.also { cachedAsset = it }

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

    /** For the map that stands before the paint as a picture of its own: there white would be white, and every word to the printer a colour. */
    fun onPaper(style: String): String =
        style.replace("\"#ffffff\"", PAPER).replace("\"$RIM\"", PAPER).replace("\"$WATER\"", WATER_BY_NIGHT).replace("\"$CLEAR\"", LAND_BY_NIGHT).replace(OWN_RIM, LAND_BY_NIGHT)
            .replace(NIGHT_MARKS, MARKS).replace(NIGHT_MARKS.replace("/", "\\/"), MARKS)

    private const val MARKS = "land/marks"
    private const val NIGHT_MARKS = "land/night"

    /** The inks of the day and what they are by night: the lines a warm black, a little deeper than the paper, and the letters cream. */
    private val inks = mapOf(
        RIM to CLEAR, "#ffffff" to CLEAR, "#14110e" to BLACK, "#1a567e" to BLACK, "#0f3f5b" to BLACK, "#4a423a" to "#201f1c", "#857a6b" to "#292723", "#8a7f73" to "#292723",
        "#5b8199" to "#aca696", "#c8172c" to "#e8583f",
    )
    /** The inks of the warnings ([zone.disinfo.wx.map.screen.MapWarnings.ink]), light enough for the night. */
    private val warnings = mapOf(
        "#a3122a" to "#e8583f", "#b4560a" to "#e08a3c", "#6d2f8c" to "#c49a9f", "#1f6b3c" to "#bdb583", "#8a6a00" to "#cfa545", "#4a423a" to GREY,
    )
    private val quiet = mapOf("name-far" to .86, "name-town" to .8, "name-village" to .8, "name-sea" to .66, "name-bay" to .66)

    /** [style] for the paper of the night: the same land, the same letters in the same places. */
    fun night(style: String): String {
        val all = JSONObject(style)
        all.put("sprite", all.getString("sprite").replace(MARKS, NIGHT_MARKS))
        val layers = all.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val layer = layers.getJSONObject(i)
            val id = layer.getString("id")
            var text = (layer.optJSONObject("paint") ?: continue).toString()
            if (id == "water") text = text.replace("#ffffff", WATER)
            for ((day, night) in inks) text = text.replace(day, night)
            val paint = JSONObject(text)
            layer.put("paint", paint)
            when (id) {
                "creek" -> paint.put("line-color", "rgba(172,166,150,0.72)")
                // Far out the lines along the coast are pale as chalk; close by they are of the ink of the shore itself.
                "shore-2", "shore-3" -> paint.put("line-color", JSONArray("""["step",["zoom"],"rgba(172,166,150,0.34)",7,"rgba(26,25,23,0.5)"]"""))
                "spot" -> paint.put("circle-stroke-color", "#f0e6cd")
                "warning" -> paint.put("line-color", JSONArray("""["match",["get","ink"]]""").also { a -> for ((day, night) in warnings) a.put(day).put(night) }.put(GREY))
            }
            if (layer.optString("source") == NUMBERS) {
                paint.put("text-halo-color", JSONArray(OWN_RIM)).put("text-halo-width", JSONArray("""["get","wide"]""")).put("text-halo-blur", JSONArray("""["get","soft"]"""))
            } else if (paint.has("text-color")) {
                paint.put(
                    "text-color",
                    when {
                        listOf("creek", "lake", "sea", "bay").any { it in id } -> "#d6ceba"
                        listOf("peak", "landmark", "street", "quarter").any { it in id } -> "#ddd5c0"
                        else -> CREAM
                    },
                )
                paint.put("text-halo-width", 1.9).put("text-halo-blur", 1.3)
                // Pale letters on a dark ground come forward: the quiet ones are a little quieter.
                for ((name, much) in quiet) if (id.startsWith(name)) paint.put("text-opacity", much)
            }
        }
        return all.toString()
    }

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
                yields = layer.getString("id") in listOf("name-state", "name-nation"),
                minZoom = layer.optDouble("minzoom", 0.0),
                maxZoom = layer.optDouble("maxzoom", 24.0),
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

    /** The layers of the land's roads and railways and of the borders of its states, on which no number of the weather may stand. */
    fun roads(style: String): List<String> {
        val all = JSONObject(style).getJSONArray("layers")
        return (0 until all.length()).map(all::getJSONObject).filter { it.optString("source-layer") == "transportation" || it.getString("id") in listOf("state", "nation") }.map { it.getString("id") }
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
    fun numbers(marks: List<AirMark>, large: Float, bearing: Double, figures: Figures = Figures.DAY): String = marks.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { m ->
        val says = JSONObject().put("text", m.text).put("size", m.size * large).put("ink", figures.ink ?: "#%06x".format(java.util.Locale.ROOT, m.color and 0xffffff))
            .put("unit", m.unit?.let { " $it" }.orEmpty()).put("below", m.below?.let { "\n$it" }.orEmpty()).put("rim", figures.rim).put("wide", figures.wide).put("soft", figures.soft)
        if (m.turn != 0f) says.put("turn", AirWords.upright(m.turn - bearing.toFloat()) + bearing)
        """{"type":"Feature","properties":$says,"geometry":{"type":"Point","coordinates":[${World.lon(m.x)},${World.lat(m.y)}]}}"""
    }

    /** Rings at the places of the map, longitude and latitude. */
    fun spots(at: List<Pair<Double, Double>>): String =
        at.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { point(it.first, it.second, 1f) }

    private fun point(lon: Double, lat: Double, size: Float) =
        """{"type":"Feature","properties":{"size":$size},"geometry":{"type":"Point","coordinates":[$lon,$lat]}}"""
}
