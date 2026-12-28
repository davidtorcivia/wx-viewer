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
import zone.disinfo.wx.map.paint.PaintAir
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintStrokes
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
 * Makes of the numbers of [air] what lies on the paper: strokes worked out beside the main thread, one hour and one piece of ground after the
 * other, and the few numbers that stand among them.
 */
internal class AirSheet(private val scope: CoroutineScope, private val air: MapAir, private val changed: () -> Unit) {
    private data class Key(val sheet: String, val ground: AirGround)

    private val made = LinkedHashMap<Key, PaintStrokes>(8, .75f, true)
    private var job: Job? = null
    /** The piece of ground that is shown, and the one that is being worked out. */
    private var ground: AirGround? = null
    private var working: AirGround? = null
    private val tide = AirTide<PaintStrokes>()
    private var last: PaintAir? = null

    /** What is to be painted for this minute. [moving]: afterwards, whether another picture is wanted at once. */
    fun draw(camera: PaintCamera, time: Double, seconds: Double, still: Boolean, blows: Boolean): PaintAir {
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
        val a = of(m?.a, on)
        val b = of(m?.b, on)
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

    private fun work(keys: List<Pair<Key, RadarFrame>>) {
        if (job?.isActive == true) return
        val (key, frame) = keys.firstOrNull { (k, f) -> k !in made && air.sheet(f) != null } ?: return
        val grid = air.sheet(frame) ?: return
        working = key.ground
        job = scope.launch {
            val strokes = withContext(Dispatchers.Default) { PaintStrokes.of(key.ground, grid) }
            // Where the sheet does not reach there are no strokes, and that is known too.
            made[key] = strokes ?: PaintStrokes(key.ground, FloatArray(0), 0, 0, emptyList())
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
