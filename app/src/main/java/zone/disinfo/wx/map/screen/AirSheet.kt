package zone.disinfo.wx.map.screen

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.map.paint.AirGround
import zone.disinfo.wx.map.paint.AirPicture
import zone.disinfo.wx.map.paint.Ladder
import zone.disinfo.wx.map.paint.PaintAir
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintStrokes
import zone.disinfo.wx.map.paint.PaintWarmth
import zone.disinfo.wx.map.paint.Warm
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarFrame

/**
 * How much of each picture of an hour is there. One hour goes over into the next and one piece of ground into another by the same rule: what is
 * wanted comes, what is not goes, and neither faster than the eye follows.
 */
internal class AirTide<T : Any> {
    private class Share<T>(val of: T, var here: Float)

    private val all = ArrayList<Share<T>>()

    /** [wanted] with how much of each there shall be. True while something still moves. */
    fun step(wanted: List<Pair<T, Float>>, seconds: Float, still: Boolean): Boolean {
        for ((of, _) in wanted) if (all.none { it.of === of }) all += Share(of, 0f)
        val most = if (still) 1f else seconds.coerceIn(0f, .1f) / LASTS
        var moves = false
        for (s in all) {
            val to = wanted.firstOrNull { it.first === s.of }?.second ?: 0f
            s.here += (to - s.here).coerceIn(-most, most)
            if (s.here != to) moves = true
        }
        all.removeAll { s -> s.here <= 0f && wanted.none { it.first === s.of } }
        return moves
    }

    val shown: List<Pair<T, Float>> get() = all.filter { it.here > 0f }.map { it.of to it.here }

    fun clear() = all.clear()

    private companion object {
        /** Seconds until one is wholly gone and the other wholly there. */
        const val LASTS = .6f
    }
}

/**
 * Which minute of the warmth is on the paper. From hour to hour the numbers themselves go over into each other, so its lines wander; another piece of
 * ground, or a minute far from the one before, is laid upon what stands there.
 */
internal class WarmTide {
    private var now: Warm? = null
    private var was: Warm? = null
    private var here = 1f

    /** True while something still moves. */
    fun step(to: Warm?, seconds: Float, still: Boolean): Boolean {
        val old = now
        if (to != null) when {
            old != null && old.apart(to) <= NEAR -> now = to
            // One change after the other.
            old == null || here >= 1f || still -> {
                was = old
                now = to
                here = 0f
            }
        }
        if (now == null) return false
        here = if (still) 1f else (here + seconds.coerceIn(0f, .1f) / LASTS).coerceAtMost(1f)
        if (here >= 1f) was = null
        return here < 1f || to != null && now != to
    }

    val shown: List<Pair<Warm, Float>> get() = listOfNotNull(was?.let { it to 1f }, now?.let { it to here * here * (3 - 2 * here) })

    fun clear() {
        now = null
        was = null
        here = 1f
    }

    private companion object {
        const val LASTS = .6f
        /** Lines wander no farther than that in one picture. */
        const val NEAR = .25f
    }
}

/**
 * Makes of the numbers of [air] what lies on the paper: strokes or washes worked out beside the main thread, one hour and one piece of ground after the
 * other, and the few numbers that stand among them.
 */
internal class AirSheet(private val scope: CoroutineScope, private val air: MapAir, private val changed: () -> Unit) {
    private data class Key(val sheet: String, val ground: AirGround)

    private val made = LinkedHashMap<Key, AirPicture>(8, .75f, true)
    private var job: Job? = null
    /** The piece of ground that is shown, and the one that is being worked out. */
    private var ground: AirGround? = null
    private var working: AirGround? = null
    private val tide = AirTide<PaintStrokes>()
    private val warm = WarmTide()
    private var last: PaintAir? = null

    /** What is to be painted for this minute. [moving]: afterwards, whether another picture is wanted at once. */
    fun draw(camera: PaintCamera, time: Double, seconds: Double, still: Boolean, blows: Boolean, celsius: Boolean = false): PaintAir {
        val m = air.at(time)
        fun of(f: RadarFrame?, on: AirGround) = f?.let { made[Key(it.key, on)] }
        // The piece that is shown stays as long as it serves; else the best that is there takes its place, though the finger may be beyond it already.
        val old = ground
        if (old == null || !old.serves(camera)) {
            val sheets = listOfNotNull(m?.a?.key, m?.b?.key)
            made.keys.filter { it.sheet in sheets }.map { it.ground }.maxByOrNull { it.fits(camera) }
                ?.takeIf { old == null || it.fits(camera) > old.fits(camera) }?.let { ground = it }
        }
        val wanted = ground?.takeIf { it.serves(camera) } ?: working?.takeIf { it.serves(camera) } ?: AirGround.around(camera)
        if (m != null) work(listOfNotNull(m.a, m.b).sortedBy { abs(it.time - time) }.map { Key(it.key, wanted) to it })
        val on = ground ?: wanted
        if (air.layer == MapLayer.TEMPERATURE) {
            val a = of(m?.a, on) as? PaintWarmth
            val b = of(m?.b, on) as? PaintWarmth
            moving = warm.step(if (m == null || a == null) b?.let { Warm(it, null, 0f) } else Warm(a, b, if (b == null) 0f else m.over), seconds.toFloat(), still)
            val shown = warm.shown
            last?.let { if (it.celsius == celsius && it.warm == shown) return it }
            return PaintAir(PaintAir.Kind.WARMTH, warm = shown, celsius = celsius).also { last = it }
        }
        val a = of(m?.a, on) as? PaintStrokes
        val b = of(m?.b, on) as? PaintStrokes
        val shares = when {
            m == null -> emptyList()
            a != null && b != null -> listOf(a to 1 - m.over, b to m.over)
            // Until the other hour is worked out this one stands for both; and until any is, what stands there stays.
            else -> listOfNotNull(a ?: b).map { it to 1f }.ifEmpty { tide.shown.map { it.first to 1f }.takeLast(1) }
        }
        moving = tide.step(shares, seconds.toFloat(), still)
        val shown = tide.shown
        // The same picture is the same thing: only another one is painted.
        last?.let { if (it.blows == blows && it.strokes == shown) return it }
        return PaintAir(PaintAir.Kind.WIND, shown, blows).also { last = it }
    }

    var moving = false
        private set

    /** Where the wind is strongest round about, of the hour that is most on the glass. */
    val peaks: List<PaintStrokes.Peak> get() = tide.shown.maxByOrNull { it.second }?.first?.gusty.orEmpty()

    /** The minute of the warmth that is on the paper. */
    val warmth: Warm? get() = warm.shown.lastOrNull()?.first

    private fun work(keys: List<Pair<Key, RadarFrame>>) {
        if (job?.isActive == true) return
        val (key, frame) = keys.firstOrNull { (k, f) -> k !in made && air.sheet(f) != null } ?: return
        val grid = air.sheet(frame) ?: return
        working = key.ground
        val warmth = air.layer == MapLayer.TEMPERATURE
        job = scope.launch {
            made[key] = withContext(Dispatchers.Default) {
                if (warmth) PaintWarmth.of(key.ground, grid)
                // Where the sheet does not reach there are no strokes, and that is known too.
                else PaintStrokes.of(key.ground, grid) ?: PaintStrokes(key.ground, FloatArray(0), 0, 0, emptyList())
            }
            while (made.size > ROOM) made.remove(made.keys.first())
            job = null
            working = null
            changed()
        }
    }

    fun clear() {
        job?.cancel()
        job = null
        made.clear()
        tide.clear()
        warm.clear()
        ground = null
        working = null
        last = null
    }

    private companion object {
        /** Pictures that are kept: two hours on two pieces of ground, and those before. */
        const val ROOM = 6
    }
}

/** Where the numbers of the wind stand. They are set when the map rests, and then lie on the land like a sounding on a chart. */
internal object AirSpots {
    private const val APART = 72f
    private const val MOST = 12
    private const val LEAST = 2
    /** How often the land may be asked at one time whether a road runs somewhere. */
    private const val ASKS = 48

    /** Round about a spot, dp: the numeral may stand beside it, for the wind there is the same. */
    private val round = listOf(0f to 0f, 0f to -16f, 0f to 16f, 26f to 0f, -26f to 0f, 24f to 22f, -24f to 22f, 24f to -22f, -24f to -22f, 0f to 34f, 0f to -34f)

    /**
     * [peaks]: spots worth a number, the first the most. [box]: the room of a numeral there; [taken]: signs and names; [road]: whether a road runs
     * through a box, for a number on a crossing would be read as that of the road.
     */
    fun place(peaks: List<Pair<Double, Double>>, camera: Camera, box: (Float, Float) -> Box, signs: List<Box>, names: List<Box>, road: (Box) -> Boolean): List<Pair<Double, Double>> {
        val glass = Box(0f, 0f, camera.width, camera.height)
        val out = ArrayList<Pair<Double, Double>>()
        val boxes = ArrayList<Box>()
        var asks = 0
        fun set(x: Float, y: Float, apart: Float): Boolean {
            for ((dx, dy) in round) {
                val b = box(x + dx, y + dy)
                if (b.inside(glass) < 10 || signs.any { it.gap(b) < 10 } || names.any { it.gap(b) < 5 } || boxes.any { it.gap(b) < apart }) continue
                if (asks >= ASKS) return false
                asks++
                if (road(b)) continue
                boxes += b
                out += camera.worldX(x + dx, y + dy) to camera.worldY(x + dx, y + dy)
                return true
            }
            return false
        }
        for ((x, y) in peaks) if (out.size < MOST) set(camera.screenX(x, y), camera.screenY(x, y), APART - 40)
        // Over a city the wind has no summit of its own: then a few numbers stand where there is room.
        if (out.size < LEAST) for ((u, v) in listOf(.3f to .36f, .72f to .58f, .34f to .68f, .7f to .28f, .5f to .48f))
            if (out.size < LEAST + 1) set(camera.width * u, camera.height * v, APART)
        return out
    }
}

/** The numbers on the lines of the warmth. */
internal object WarmWords {
    const val INK = 0xff33200f.toInt()
    const val SIZE = 14f
    private const val MOST = 14
    private const val LEAST = 3
    /** Numbers of one line, and of two, dp from each other. */
    private const val ALIKE = 170f
    private const val APART = 26f
    /** How often the land may be asked for one line, and for all. */
    private const val ASKS_LINE = 8
    private const val ASKS = 48

    fun text(level: Float, units: DisplayUnits) = if (level == Ladder.ICE) "Freezing" else WarmthAt.said(units, level.toDouble())

    /**
     * [lines]: for each line the spots where its number can stand, the best first. A number lies on its line and nowhere beside it, so where a sign, a
     * name or a road is, there is none. [roads] counts them in a box. Only where a map would stay without numbers may one lie on a single road,
     * and never where two meet.
     */
    fun place(
        lines: List<List<Warm.Spot>>, camera: Camera, words: AirWords, large: Float, units: DisplayUnits, signs: List<Box>, names: List<Box>,
        roads: (Box) -> Int,
    ): List<AirMark> {
        val glass = Box(0f, 0f, camera.width, camera.height)
        val out = ArrayList<AirMark>()
        val boxes = ArrayList<Pair<Box, Float>>()
        val size = SIZE * large
        var asks = 0
        val halves = HashMap<String, Float>()
        val left = lines.map { it.toMutableList() }
        val spare = ArrayList<Triple<Box, Float, AirMark>>()
        fun free(b: Box, level: Float) = boxes.none { (o, other) -> o.gap(b) < if (other == level) ALIKE else APART }
        // Each line has one number before any has two.
        repeat(2) {
            for (spots in left) {
                var tries = 0
                while (spots.isNotEmpty() && tries < ASKS_LINE && asks < ASKS && out.size < MOST) {
                    val s = spots.removeAt(0)
                    val text = text(s.level, units)
                    val half = halves.getOrPut(text) { words.width(text, size) / 2 + 2 }
                    val b = AirWords.slanted(camera.screenX(s.x, s.y), camera.screenY(s.x, s.y), half, size * .42f, AirWords.upright(s.turn - camera.bearing.toFloat()))
                    if (b.inside(glass) < 8 || signs.any { it.gap(b) < 10 } || names.any { it.gap(b) < 5 }) continue
                    if (!free(b, s.level)) continue
                    tries++
                    asks++
                    val mark = AirMark(s.x, s.y, text, SIZE, INK, camera.zoom, s.turn)
                    val crossed = roads(b)
                    if (crossed == 1) spare += Triple(b, s.level, mark)
                    if (crossed > 0) continue
                    boxes += b to s.level
                    out += mark
                    break
                }
            }
        }
        for ((b, level, mark) in spare) if (out.size < LEAST && free(b, level)) {
            boxes += b to level
            out += mark
        }
        return out
    }
}

/** The words of the wind on the map: a few numerals, and what a touched spot says. */
internal object WindWords {
    /** The brown of its ink, darker, so that figures read well. */
    const val INK = 0xff4a2c12.toInt()
    const val SIZE = 17f

    fun marks(spots: List<Pair<Double, Double>>, air: MapAir, time: Double, units: DisplayUnits, zoom: Double): List<AirMark> {
        val all = spots.mapNotNull { (x, y) -> air.wind(World.lon(x), World.lat(y), time)?.let { Triple(x, y, units.toWind(it.mph).roundToInt()) } }
        // One of them says in what is counted.
        val most = all.maxByOrNull { it.third }
        return all.map { AirMark(it.first, it.second, if (it === most) "${it.third} ${units.windLabel}" else "${it.third}", SIZE, INK, zoom) }
    }

    fun box(words: AirWords, large: Float, units: DisplayUnits): (Float, Float) -> Box {
        val half = words.width("00 ${units.windLabel}", SIZE * large) / 2 + 2
        return { x, y -> Box.around(x, y, half, SIZE * large * .5f, SIZE * large * .5f) }
    }
}
