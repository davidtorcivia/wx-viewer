package zone.disinfo.wx.map.screen

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.World

/** Where people count snow in centimeters they count miles in kilometers. */
internal val DisplayUnits.metric get() = precipitationUnit == PrecipitationUnit.MM

/** The sky in words: what is under one word here is under one word in every forecast. */
internal object SkyWords {
    const val INK = 0xff2a1c14.toInt()
    const val SIZE = 19f
    private val steps = listOf(88.0 to "Overcast", 60.0 to "Mostly cloudy", 30.0 to "Partly cloudy", 8.0 to "Mostly clear")
    private const val MOST = 6
    /** dp from one spot that is looked at to the next. */
    private const val PACE = 16
    /** dp all round a word within which the sky is the same. */
    private const val AROUND = 24f
    /** One spot in so many may say something else there. */
    private const val HOLES = 8
    /** dp from a word to the end of what is known. */
    private const val SHORE = 40f
    /** dp from one word to the next, to the same one again, and to the same again in one and the same field of cloud. */
    private const val APART = 190f
    private const val ALIKE = 300f
    private const val AGAIN = 420f
    private const val ASKS = 40

    /** [share]: percent of the sky that is cloud. */
    fun word(share: Double) = steps.firstOrNull { share >= it.first }?.second ?: "Clear"

    /**
     * Words on the map, few and far apart, each only where the sky all round it is the same, the middle of the widest fields first.
     * [share]: null where it is not known. [roads]: how many run through a box.
     */
    fun place(camera: Camera, words: AirWords, large: Float, signs: List<Box>, names: List<Box>, share: (Float, Float) -> Double?, roads: (Box) -> Int, ground: (Float, Float) -> Int): List<AirMark> {
        val rim = (SHORE / PACE).toInt() + 1
        val across = (camera.width / PACE).toInt() + 2 * rim
        val down = (camera.height / PACE).toInt() + 2 * rim
        fun at(i: Int) = (i - rim + .5f) * PACE
        val said = Array(down) { j -> Array(across) { i -> share(at(i), at(j))?.let(::word) } }
        val field = fields(said, across, down)
        val glass = Box(0f, 0f, camera.width, camera.height)
        val high = SIZE * large * .5f
        val halves = HashMap<String, Float>()

        class Spot(val i: Int, val j: Int, val text: String, val box: Box, val deep: Int)
        fun same(b: Box, text: String): Boolean {
            var all = 0
            var others = 0
            for (j in cell(b.top - AROUND, rim, down)..cell(b.bottom + AROUND, rim, down))
                for (i in cell(b.left - AROUND, rim, across)..cell(b.right + AROUND, rim, across)) {
                    all++
                    if (said[j][i] != text) others++
                }
            // A small hole in a closed sky does not make it another sky.
            if (others * HOLES > all) return false
            for (j in cell(b.top - SHORE, rim, down)..cell(b.bottom + SHORE, rim, down))
                for (i in cell(b.left - SHORE, rim, across)..cell(b.right + SHORE, rim, across)) if (said[j][i] == null) return false
            return true
        }
        val free = ArrayList<Spot>()
        for (j in rim until down - rim) for (i in rim until across - rim) {
            val text = said[j][i] ?: continue
            val b = Box.around(at(i), at(j), halves.getOrPut(text) { words.width(text, SIZE * large) / 2 + 2 }, high, high)
            if (b.inside(glass) < 8 || signs.any { it.gap(b) < 10 } || names.any { it.gap(b) < AirSpots.CLEAR } || !same(b, text)) continue
            var deep = 0
            while (deep < 8 && same(Box(b.left - deep * PACE, b.top - deep * PACE, b.right + deep * PACE, b.bottom + deep * PACE), text)) deep++
            free += Spot(i, j, text, b, deep)
        }
        free.sortByDescending { it.deep }
        val set = ArrayList<Spot>()
        var asks = 0
        while (set.size < MOST && asks < ASKS) {
            val s = free.removeFirstOrNull() ?: break
            asks++
            if (roads(s.box) > 1) continue
            set += s
            free.removeAll {
                val far = hypot(at(it.i) - at(s.i), at(it.j) - at(s.j))
                far < APART || it.text == s.text && far < if (field[it.j * across + it.i] == field[s.j * across + s.i]) AGAIN else ALIKE
            }
        }
        return set.map { AirMark(camera.worldX(at(it.i), at(it.j)), camera.worldY(at(it.i), at(it.j)), it.text, SIZE, INK, camera.zoom, ground = ground(at(it.i), at(it.j))) }
    }

    private fun cell(v: Float, rim: Int, size: Int) = (Math.floor(v / PACE.toDouble()).toInt() + rim).coerceIn(0, size - 1)

    /** Neighbours that say the same are one field: a number for each. */
    private fun fields(said: Array<Array<String?>>, across: Int, down: Int): IntArray {
        val out = IntArray(across * down) { -1 }
        val todo = ArrayDeque<Int>()
        for (first in out.indices) if (out[first] < 0) {
            out[first] = first
            todo += first
            while (todo.isNotEmpty()) {
                val o = todo.removeLast()
                val i = o % across
                val j = o / across
                for ((a, b) in listOf(i - 1 to j, i + 1 to j, i to j - 1, i to j + 1)) {
                    if (a !in 0 until across || b !in 0 until down || out[b * across + a] >= 0 || said[b][a] != said[j][i]) continue
                    out[b * across + a] = first
                    todo += b * across + a
                }
            }
        }
        return out
    }
}

/** Numbers of a layer that stand on the land like soundings: snow and smoke. */
internal object Soundings {
    const val SIZE = 19f

    /** [under]: dp of what may stand beneath a number. */
    fun box(words: AirWords, large: Float, widest: String, unit: String? = null, under: Float = 0f): (Float, Float) -> Box {
        val half = words.width(widest, unit, SIZE * large) / 2 + 2
        return { x, y -> Box.around(x, y, half, SIZE * large * .5f, SIZE * large * .5f + under * large) }
    }

    /** [says]: the number, and what stands small beneath the strongest. */
    fun marks(spots: List<Pair<Double, Double>>, air: MapAir, time: Double, zoom: Double, inks: AirInks, ink: Int, below: String?, unit: String?, says: (Double) -> String): List<AirMark> {
        val all = spots.mapNotNull { (x, y) -> air.much(World.lon(x), World.lat(y), time)?.let { Triple(x, y, it) } }
        val most = all.maxByOrNull { it.third }
        val shores = checkNotNull(inks.shores)
        return all.map { AirMark(it.first, it.second, says(it.third), SIZE, ink, zoom, ground = AirGrounds.at(inks, shores.number(it.third.toFloat()), zoom = zoom), below = below.takeIf { _ -> it === most }, unit = unit) }
    }
}

/** Snow that lies on the ground. The server counts in inches. */
internal object SnowWords {
    const val INK = 0xff2b3238.toInt()
    /** Less than that is not worth a number. */
    const val LEAST = 1f
    /** Snow lies unevenly in the hills, and smoke has steep rims: see [AirSpots.soundings]. */
    const val AGREES = .2f

    fun unit(units: DisplayUnits) = if (units.metric) "cm" else "in"

    fun number(inches: Double, units: DisplayUnits) = "${(if (units.metric) inches * 2.54 else inches).roundToInt()}"

    fun text(inches: Double, units: DisplayUnits) = "${number(inches, units)} ${unit(units)}"

    fun words(inches: Double, units: DisplayUnits): Pair<String, String?> = when {
        inches < .1 -> "No snow" to null
        (if (units.metric) inches * 2.54 else inches) < 1 -> (if (units.metric) "Under 1 cm" else "Under 1 in") to null
        else -> text(inches, units) to null
    }

    /** It is all the snow that lies there at one moment, new and old, and not what falls in some hours: so that is said, to the hour. Epoch milliseconds. */
    fun lies(ms: Long, now: Long, at: PlaceClock): String {
        if (abs(ms - now) < 30 * PlaceClock.MINUTE) return "on the ground now"
        val hour = at.floor(ms + 30 * PlaceClock.MINUTE, 60)
        return "on the ground at ${MapSayings.clock(hour, now, at).replace(":00 ", " ")}"
    }
}

/** Smoke near the ground, fine dust in millionths of a gram a cubic metre of air. */
internal object SmokeWords {
    const val INK = 0xff2a1c14.toInt()
    const val UNIT = "µg/m³"
    /** Less than that is not worth a number. */
    const val LEAST = 10f
    const val AGREES = .3f
    /** The server's sheet has one byte for a number and ends there: whatever is more stands in it as this. */
    private const val FULL = 253.0

    /**
     * Below which number each word holds: the steps of the American index of the air for fine dust as they stand since May 2024 (the EPA's table of
     * breakpoints, aqs.epa.gov, "aqi_breakpoints": 9.0, 35.4, 55.4, 125.4, 225.4), read there in the words of a search and not on the page itself. They
     * are made for the mean of a day: for a single hour they are only a rough word. Whoever changes them changes them here and nowhere else.
     */
    val steps = listOf(9.05 to "Good", 35.45 to "Moderate", 55.45 to "Unhealthy for some", 125.45 to "Unhealthy", 225.45 to "Very unhealthy")
    const val WORST = "Hazardous"

    fun word(much: Double) = steps.firstOrNull { much < it.first }?.second ?: WORST

    fun number(much: Double) = if (much >= FULL) "250+" else "${much.roundToInt()}"

    fun words(much: Double): Pair<String, String?> = word(much) to "${number(much)} $UNIT"
}

/** What lightning says: how near it was, and how long ago the storm was where its old strokes lie. */
internal object StrikeWords {
    const val INK = 0xff2a1a16.toInt()
    const val SIZE = 16.8f
    /** Minutes of age, and the word for them. */
    private val ages = listOf(25.0..35.0 to "30 min ago", 55.0..65.0 to "1 hr ago", 100.0..115.0 to "2 hr ago")
    /** dp within which more than [FEW] strokes of one age make a trail that is worth a word. */
    private const val NEAR = 24f
    private const val FEW = 2
    private const val APART = 56f
    /** And from one word to the same again. */
    private const val ALIKE = 150f
    /** dp from the top: the name of the layer and the signs are there. */
    private const val TOP = 95f
    private const val EACH = 2
    private val steps = floatArrayOf(20f, 24f, 34f)

    fun words(near: Strikes.Near, units: DisplayUnits): Pair<String, String?> {
        val per = if (units.metric) 1.609344 else 1.0
        val unit = if (units.metric) "km" else "mi"
        val miles = near.miles ?: return "No strike within ${if (units.metric) "80 km" else "50 mi"}" to "in the last 10 min"
        val far = (miles * per).roundToInt()
        return (if (far < 1) "Strike under 1 $unit" else "Strike $far $unit") to if (near.minutes <= Strikes.YOUNG) "in the last 10 min" else "${near.minutes} min ago"
    }

    /** Beside the old strokes, not on them, and on no name. */
    fun place(strikes: Strikes, time: Double, camera: Camera, words: AirWords, large: Float, signs: List<Box>, names: List<Box>, ground: (Float, Float) -> Int): List<AirMark> {
        val glass = Box(0f, 0f, camera.width, camera.height)
        val out = ArrayList<AirMark>()
        val boxes = ArrayList<Box>()
        val all = ArrayList<FloatArray>()
        strikes.each(time, 0.0, 120.0) { x, y -> all += floatArrayOf(camera.screenX(x, y), camera.screenY(x, y)) }
        for ((ages, text) in ages) {
            val at = ArrayList<FloatArray>()
            strikes.each(time, ages.start, ages.endInclusive) { x, y ->
                val sx = camera.screenX(x, y)
                val sy = camera.screenY(x, y)
                if (glass.holds(sx, sy)) at += floatArrayOf(sx, sy)
            }
            val half = words.width(text, SIZE * large) / 2 + 2
            val high = SIZE * large * .5f
            // One stroke of every small square stands for all in it: what lies about that is its trail.
            val squares = at.groupBy { (it[0] / NEAR).toInt() to (it[1] / NEAR).toInt() }
            val trails = squares.map { (at, all) ->
                val s = all.first()
                (-1..1).flatMap { j -> (-1..1).flatMap { i -> squares[at.first + i to at.second + j].orEmpty() } }.filter { hypot(it[0] - s[0], it[1] - s[1]) <= NEAR }
            }.filter { it.size > FEW }.sortedByDescending { it.size }
            var told = 0
            val same = ArrayList<Box>()
            for (trail in trails) {
                if (told == EACH) break
                val x = trail.map { it[0] }.average().toFloat()
                val y = trail.map { it[1] }.average().toFloat()
                val b = steps.asSequence().flatMap { sequenceOf(-it, it) }.map { Box.around(x, y + it * large, half, high, high) }.filter { b ->
                    b.inside(glass) >= 8 && b.top >= TOP && signs.none { it.gap(b) < 10 } && names.none { it.gap(b) < 4 } && boxes.none { it.gap(b) < APART } && same.none { it.gap(b) < ALIKE }
                }.minByOrNull { b -> all.count { b.holds(it[0], it[1]) } } ?: continue
                boxes += b
                same += b
                told++
                val cx = (b.left + b.right) / 2
                val cy = (b.top + b.bottom) / 2
                out += AirMark(camera.worldX(cx, cy), camera.worldY(cx, cy), text, SIZE, INK, camera.zoom, ground = ground(cx, cy))
            }
        }
        return out
    }
}
