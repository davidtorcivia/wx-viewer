package zone.disinfo.wx.map.screen

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.map.paint.AirGround
import zone.disinfo.wx.map.paint.AirHour
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.paint.AirMinute
import zone.disinfo.wx.map.paint.Ladder
import zone.disinfo.wx.map.paint.PaintAir
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.PaintCloud
import zone.disinfo.wx.map.paint.PaintShore
import zone.disinfo.wx.map.paint.PaintStrokes
import zone.disinfo.wx.map.paint.PaintWarmth
import zone.disinfo.wx.map.paint.PaintWind
import zone.disinfo.wx.map.paint.WarmLines
import zone.disinfo.wx.map.words.AirMark
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.World
import zone.disinfo.wx.ui.RadarFrame

/**
 * Which minute of a layer is on the paper. From hour to hour the numbers themselves go over into each other, so its shores wander; another piece of
 * ground, or a minute far from the one before, is laid upon what stands there.
 */
internal class AirTide {
    private var now: AirMinute? = null
    private var was: AirMinute? = null
    private var here = 1f

    /** True while something still moves. */
    fun step(to: AirMinute?, seconds: Float, still: Boolean): Boolean {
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

    val shown: List<Pair<AirMinute, Float>> get() = listOfNotNull(was?.let { it to 1f }, now?.let { it to here * here * (3 - 2 * here) })

    fun clear() {
        now = null
        was = null
        here = 1f
    }

    private companion object {
        const val LASTS = .6f
        /** Shores wander no farther than that in one picture. */
        const val NEAR = .25f
    }
}

/**
 * Makes of the numbers of [air] what lies on the paper, worked out beside the main thread, one hour and one piece of ground after the
 * other, and the few numbers that stand among them.
 */
internal class AirSheet(private val scope: CoroutineScope, private val air: MapAir, private val changed: () -> Unit) {
    private data class Key(val sheet: String, val ground: AirGround, val celsius: Boolean)

    /** What was made of a [piece]; when a finer one of the same hour comes it is made anew, and until then this one stands. */
    private class Made(val piece: AirPiece, val hour: AirHour)

    private val made = LinkedHashMap<Key, Made>(8, .75f, true)
    private var job: Job? = null
    /** The piece of ground that is shown, and the one that is being worked out. */
    private var ground: AirGround? = null
    private var working: AirGround? = null
    private val tide = AirTide()
    private var last: PaintAir? = null

    /** What is to be painted for this minute. [moving]: afterwards, whether another picture is wanted at once. */
    fun draw(camera: PaintCamera, time: Double, seconds: Double, still: Boolean, blows: Boolean, celsius: Boolean = false): PaintAir {
        val m = air.at(time)
        fun of(f: RadarFrame?, on: AirGround) = f?.let { made[Key(it.key, on, celsius)]?.hour }
        // The piece that is shown stays as long as it serves; else the best that is there takes its place, though the finger may be beyond it already.
        val old = ground
        if (old == null || !old.serves(camera)) {
            val sheets = listOfNotNull(m?.a?.key, m?.b?.key)
            made.keys.filter { it.sheet in sheets && it.celsius == celsius }.map { it.ground }.maxByOrNull { it.fits(camera) }
                ?.takeIf { old == null || it.fits(camera) > old.fits(camera) }?.let { ground = it }
        }
        val wanted = ground?.takeIf { it.serves(camera) } ?: working?.takeIf { it.serves(camera) } ?: AirGround.around(camera)
        if (m != null) work(listOfNotNull(m.a, m.b).sortedBy { abs(it.time - time) }.map { Key(it.key, wanted, celsius) to it })
        val on = ground ?: wanted
        val a = of(m?.a, on)
        val b = of(m?.b, on)
        // Until the other hour is worked out this one stands for both; and until any is, what stands there stays.
        val to = if (m == null || a == null) b?.let { AirMinute(it, null, 0f) } else AirMinute(a, b, if (b == null) 0f else m.over)
        moving = tide.step(to, seconds.toFloat(), still)
        val shown = tide.shown
        val kind = air.layer.kind ?: PaintAir.Kind.WIND
        // The same picture is the same thing: only another one is painted.
        last?.let { if (it.kind == kind && it.blows == blows && it.celsius == celsius && it.minutes == shown) return it }
        return PaintAir(kind, shown, blows, celsius).also { last = it }
    }

    /** Lightning over the storm: that is the radar's, and only the strokes are laid upon it. */
    fun storm(strokes: PaintStrokes?): PaintAir {
        moving = false
        last?.let { if (it.kind == PaintAir.Kind.STORM && it.strokes === strokes) return it }
        return PaintAir(PaintAir.Kind.STORM, strokes = strokes).also { last = it }
    }

    var moving = false
        private set

    /** The minute that is on the paper. */
    val minute: AirMinute? get() = tide.shown.lastOrNull()?.first

    private fun work(keys: List<Pair<Key, RadarFrame>>) {
        if (job?.isActive == true) return
        val new = keys.mapNotNull { (k, f) -> air.piece(f)?.takeIf { made[k]?.piece !== it }?.let { k to it } }
        if (new.isEmpty()) return
        working = new[0].first.ground
        val layer = air.layer
        job = scope.launch {
            // Both hours of the minute at once; whichever is ready first is shown.
            coroutineScope {
                for ((key, piece) in new) launch {
                    val hour = withContext(Dispatchers.Default) { hour(layer, key.ground, piece, key.celsius).also { it.packed } }
                    made[key] = Made(piece, hour)
                    while (made.size > ROOM) made.remove(made.keys.first())
                    changed()
                }
            }
            job = null
            working = null
            changed()
        }
    }

    private fun hour(layer: MapLayer, ground: AirGround, piece: AirPiece, celsius: Boolean): AirHour {
        // Where no satellite looks there is no picture, and that is known.
        if (layer == MapLayer.CLOUD) return piece.clouds?.let { PaintCloud.of(ground, it) } ?: AirHour.nothing(ground)
        val grid = checkNotNull(piece.grid)
        return when (layer) {
            MapLayer.TEMPERATURE -> PaintWarmth.of(ground, grid, celsius)
            MapLayer.SNOW -> PaintShore.of(ground, grid, AirInks.Snow, piece.near)
            MapLayer.SMOKE -> PaintShore.of(ground, grid, AirInks.Smoke, piece.near)
            else -> PaintWind.of(ground, grid)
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

/** Where the numbers of a layer stand. They are set when the map rests, and then lie on the land like soundings on a chart. */
internal object AirSpots {
    /** The first stands on the most there is, and so many there are at most. */
    const val MOST = 5
    /** dp from one to the next; and from one to another that says all but the same. */
    private const val APART = 104f
    private const val FAR = 230f
    /** dp from one spot that is looked at to the next. */
    private const val PACE = 12
    /** Paces from a number to the end of what is known. */
    private const val SHORE = 3
    /** How far, in parts of it and at least, a number may be from the middle of those a pace around it. Else it is that of a single peak, and the strokes under it tell another story. */
    private const val AGREES = .12f
    private const val LEAST = 1.5f
    /** How often the land may be asked at one time whether a road runs somewhere, and how far, dp, a spot lies from one that was refused. */
    private const val ASKS = 48
    private const val AWAY = 26f
    /** Where the map would stay empty more numbers follow, so many in all, none nearer to another than so many dp. */
    const val FULL = 20
    const val WIDE = 84f
    /** dp from a number to a name. The map itself lets no letters stand closer than 4, and measures their room a little larger. */
    const val CLEAR = 7f
    /** Over a city nearly every spot has a road: then the next try is a good way off. */
    private const val PAST = 40f
    private const val TRIES = 64

    /** A spot on the glass and what it is there. */
    class Sounding(val x: Float, val y: Float, val value: Float)

    /**
     * What there is on the glass, the most first. [value]: null where nothing is known; it is asked a little beyond the glass too. [agrees]: more than
     * that share a number may not differ from those about it.
     */
    fun soundings(width: Float, height: Float, value: (Float, Float) -> Float?): List<Sounding> = soundings(width, height, AGREES, value)

    fun soundings(width: Float, height: Float, agrees: Float, value: (Float, Float) -> Float?): List<Sounding> {
        val across = (width / PACE).toInt() + 2 * SHORE
        val down = (height / PACE).toInt() + 2 * SHORE
        fun at(i: Int) = (i - SHORE + .5f) * PACE
        val all = Array(down) { j -> Array(across) { i -> value(at(i), at(j)) } }
        val out = ArrayList<Sounding>()
        for (j in SHORE until down - SHORE) for (i in SHORE until across - SHORE) {
            val v = all[j][i] ?: continue
            if (all[j - SHORE][i] == null || all[j + SHORE][i] == null || all[j][i - SHORE] == null || all[j][i + SHORE] == null) continue
            var sum = -v
            for (b in -1..1) for (a in -1..1) sum += all[j + b][i + a] ?: Float.NaN
            if (abs(sum / 8 - v) <= max(LEAST, abs(v) * agrees)) out += Sounding(at(i), at(j), v)
        }
        return out.sortedByDescending { it.value }
    }

    /**
     * [all]: from [soundings]. [box]: the room of a numeral; [signs], [names]: what stands there already; [roads]: how many roads run through a box,
     * for a number on a crossing would be read as that of the road. The strong ones come first, each some way from the others, so that nothing on the
     * glass is stronger than a number and has none near it; where names lie thick the number moves aside as little as it can. Only the first may lie on
     * a single road. None says again what another says, nor nearly so close by. [least]: less is not worth a number.
     */
    fun place(all: List<Sounding>, camera: Camera, box: (Float, Float) -> Box, signs: List<Box>, names: List<Box>, least: Float = 0f, roads: (Box) -> Int): List<Pair<Double, Double>> {
        val glass = Box(0f, 0f, camera.width, camera.height)
        val free = all.filterTo(ArrayList()) { s ->
            val b = box(s.x, s.y)
            s.value >= least && b.inside(glass) >= 8 && signs.none { it.gap(b) < 10 } && names.none { it.gap(b) < CLEAR }
        }
        val set = ArrayList<Sounding>()
        var asks = 0
        while (set.size < MOST && asks < ASKS) {
            val s = free.firstOrNull() ?: break
            asks++
            if (roads(box(s.x, s.y)) > if (set.isEmpty()) 1 else 0) {
                free.removeAll { hypot(it.x - s.x, it.y - s.y) < AWAY }
                continue
            }
            set += s
            free.removeAll {
                val far = hypot(it.x - s.x, it.y - s.y)
                far < APART || it.value.roundToInt() == s.value.roundToInt() || far < FAR && abs(it.value - s.value) < max(LEAST, s.value * AGREES)
            }
        }
        return set.map { camera.worldX(it.x, it.y) to camera.worldY(it.x, it.y) }
    }

    /** [fill] twice: first only where no more than [crossed] roads run; what is empty after that has its number on a road, for over a city all else would stay without. */
    fun spread(all: List<Sounding>, taken: List<Pair<Float, Float>>, most: Int, box: (Float, Float) -> Box, free: (Box) -> Boolean, crossed: Int = 0, roads: (Box) -> Int): List<Sounding> {
        val first = fill(all, taken, most, box, free, crossed, roads)
        return first + fill(all, taken + first.map { it.x to it.y }, most, box, free) { 0 }
    }

    /**
     * More of [all] for the empty parts of the glass: each stands where it is farthest from every other number, until [most] are there or none is [WIDE]
     * from the rest. [taken]: middles of those that stand already. A number here may say what another says: it is told that it is so here too.
     * [free]: a box that lies on nothing. [crossed]: so many roads may run under one.
     */
    fun fill(all: List<Sounding>, taken: List<Pair<Float, Float>>, most: Int, box: (Float, Float) -> Box, free: (Box) -> Boolean, crossed: Int = 0, roads: (Box) -> Int): List<Sounding> {
        val some = all.filterTo(ArrayList()) { free(box(it.x, it.y)) }
        val far = some.associateWithTo(HashMap()) { s -> taken.minOfOrNull { (x, y) -> hypot(x - s.x, y - s.y) } ?: Float.MAX_VALUE }
        val out = ArrayList<Sounding>()
        var asks = 0
        while (taken.size + out.size < most && asks < TRIES) {
            some.removeAll { far.getValue(it) < WIDE }
            val s = some.maxByOrNull { far.getValue(it) } ?: break
            asks++
            if (roads(box(s.x, s.y)) > crossed) {
                some.removeAll { hypot(it.x - s.x, it.y - s.y) < PAST }
                continue
            }
            out += s
            for (o in some) far[o] = min(far.getValue(o), hypot(o.x - s.x, o.y - s.y))
        }
        return out
    }
}

/** The colour round what is written on a layer: the paint beneath it, most of the way back to paper, so that a word is read and yet lies in the paint. */
internal object AirGrounds {
    /** dp over which a wash ends. */
    private const val EDGE = 30f

    fun at(inks: AirInks, number: Float, lifted: Float = inks.lifted, zoom: Double? = null): Int = inks.ground(number, lifted, zoom).fold(0xff) { c, v -> c shl 8 or (v * 255).roundToInt() }

    /** That of the word of the layer in its room [b]: a wash where one lies under all of it, and else paper. */
    fun under(inks: AirInks, b: Box, zoom: Double? = null, number: (Float, Float) -> Double?): Int {
        val x = b.left + 60
        val known = listOf(b.top - EDGE, b.bottom + EDGE).all { number(x, it) != null }
        return number(x, (b.top + b.bottom) / 2)?.takeIf { known }?.let { at(inks, it.toFloat(), zoom = zoom) } ?: Halo.PAPER
    }
}

/** The numbers on the lines of the warmth. */
internal object WarmWords {
    const val INK = 0xff3a2414.toInt()
    const val SIZE = 16.8f
    private const val MOST = 14
    private const val LEAST = 3
    /** With those between the lines. */
    private const val FULL = 20
    /** dp from one number to the next. */
    private const val APART = 26f
    /** dp between two lines of the same degrees that both have their number. */
    private const val ALIKE = 150f
    /** And between the two numbers of one line. */
    private const val AGAIN = 300f
    /** The number of the warmest spot is the largest. */
    const val TOP = 21f
    /** How often the land may be asked for one line, for the warmest spot, and for all. */
    private const val ASKS_LINE = 12
    private const val ASKS_TOP = 60
    private const val ASKS = 48

    /** The rim of a number at so many degrees. */
    fun ground(degrees: Float) = AirGrounds.at(AirInks.Warmth, degrees)

    fun text(level: Float, units: DisplayUnits) = if (level == Ladder.ICE) "Freezing" else WarmthAt.said(units, level.toDouble())

    /**
     * [lines]: for each line the spots where its number can stand, the best first. A number lies on its line and nowhere beside it, so where a sign, a
     * name or a road is, there is none. [roads] counts them in a box. Only where a map would stay without numbers may one lie on a single road,
     * and never where two meet. Each line has one number, a long one a second far from the first, and another line of the same degrees its own where
     * that is not near. [most]: the warmest spots of the glass; one of them says how warm it gets, where no line beside it says the same.
     */
    fun place(
        lines: List<List<WarmLines.Spot>>, camera: Camera, words: AirWords, large: Float, units: DisplayUnits, signs: List<Box>, names: List<Box>,
        most: List<AirSpots.Sounding> = emptyList(), roads: (Box) -> Int,
    ): List<AirMark> {
        val glass = Box(0f, 0f, camera.width, camera.height)
        val out = ArrayList<AirMark>()
        val boxes = ArrayList<Box>()
        val size = SIZE * large
        var asks = 0
        val halves = HashMap<String, Float>()
        val spare = ArrayList<Pair<Box, AirMark>>()
        fun free(b: Box) = boxes.none { it.gap(b) < APART }
        val told = HashSet<Int>()
        val asked = HashSet<WarmLines.Spot>()
        // Freezing, then the longest line of every number of degrees, the one with the fewest places first; other lines of the same degrees last.
        val longest = lines.withIndex().distinctBy { it.value.first().level }.map { it.index }.toSet()
        val turns = lines.withIndex().take(MOST).sortedWith(compareBy({ abs(it.value.first().level - 32) > .01f }, { it.index !in longest }, { it.value.size }))
        // First one for every line; then those that found no room may come closer to a name, and long lines have their second.
        for (again in listOf(false, true)) for ((line, all) in turns) {
            val second = line in told
            val spots = all.toMutableList()
            spots.removeAll { it in asked }
            var tries = 0
            while (spots.isNotEmpty() && tries < ASKS_LINE && asks < ASKS && out.size < MOST) {
                val s = spots.removeAt(0)
                val text = text(s.level, units)
                val half = halves.getOrPut(text) { words.width(text, size) / 2 + 2 }
                val b = AirWords.slanted(camera.screenX(s.x, s.y), camera.screenY(s.x, s.y), half, size * .42f, AirWords.upright(s.turn - camera.bearing.toFloat()))
                if (b.inside(glass) < 8 || signs.any { it.gap(b) < 10 } || names.any { it.gap(b) < if (again && !second) 4f else AirSpots.CLEAR }) continue
                if (!free(b)) continue
                if (out.any { it.text == text && hypot(camera.screenX(it.x, it.y) - (b.left + b.right) / 2, camera.screenY(it.x, it.y) - (b.top + b.bottom) / 2) < if (second) AGAIN else ALIKE }) continue
                tries++
                asks++
                asked += s
                val mark = AirMark(s.x, s.y, text, SIZE, INK, camera.zoom, s.turn, ground(s.level))
                val crossed = roads(b)
                // Freezing is the line that is looked for: on a single road it may lie at once.
                val free = crossed == 0 || crossed == 1 && abs(s.level - 32) < .01f
                if (crossed == 1 && !free) spare += b to mark
                if (!free) {
                    spots.removeAll { hypot(camera.screenX(it.x, it.y) - camera.screenX(s.x, s.y), camera.screenY(it.x, it.y) - camera.screenY(s.x, s.y)) < size * 1.5f }
                    continue
                }
                boxes += b
                out += mark
                told += line
                break
            }
        }
        for ((b, mark) in spare) if (out.size < LEAST && free(b)) {
            boxes += b
            out += mark
        }
        top(most, camera, words, large, units, glass, signs, names, out, ::free, roads)
        // And between the lines how warm it is there, upright, as the lines' own numbers never are.
        val half = words.width("00°", size) / 2 + 2
        val between = AirSpots.spread(
            most, out.map { camera.screenX(it.x, it.y) to camera.screenY(it.x, it.y) }, FULL, { x, y -> Box.around(x, y, half, size * .5f, size * .5f) },
            { b -> b.inside(glass) >= 8 && signs.none { it.gap(b) < 10 } && names.none { it.gap(b) < AirSpots.CLEAR } },
            // The sign of the degrees says that it is none of the road.
            crossed = 1, roads,
        )
        for (s in between) out += AirMark(camera.worldX(s.x, s.y), camera.worldY(s.x, s.y), WarmthAt.said(units, s.value.toDouble()), SIZE, INK, camera.zoom, 0f, ground(s.value))
        return out
    }

    private fun top(
        most: List<AirSpots.Sounding>, camera: Camera, words: AirWords, large: Float, units: DisplayUnits, glass: Box, signs: List<Box>, names: List<Box>,
        out: MutableList<AirMark>, free: (Box) -> Boolean, roads: (Box) -> Int,
    ) {
        val warmest = most.firstOrNull()?.value ?: return
        val text = WarmthAt.said(units, warmest.toDouble())
        val half = words.width(text, TOP * large) / 2 + 2
        for (s in most.asSequence().takeWhile { WarmthAt.said(units, it.value.toDouble()) == text }.take(ASKS_TOP)) {
            val b = Box.around(s.x, s.y, half, TOP * large * .5f, TOP * large * .5f)
            if (b.inside(glass) < 8 || signs.any { it.gap(b) < 10 } || names.any { it.gap(b) < AirSpots.CLEAR } || !free(b)) continue
            if (out.any { it.text == text }) break
            if (roads(b) > 0) continue
            out += AirMark(camera.worldX(s.x, s.y), camera.worldY(s.x, s.y), text, TOP, INK, camera.zoom, 0f, ground(s.value))
            break
        }
    }
}

/** The words of the wind on the map: a few numerals, and what a touched spot says. */
internal object WindWords {
    /** The indigo of its ink, darker, so that figures read well. */
    const val INK = 0xff12303f.toInt()
    const val SIZE = 21f
    /** All but the strongest are a little smaller. */
    private const val OTHERS = 17.4f
    /** Miles an hour. Below that no stroke is drawn to which a number could belong. */
    private const val LEAST = 3f
    /** But where all is calm that is worth being told too, among those that fill the glass. */
    private const val AIR = 1f

    /** First the strong winds, each with its number, then the parts of the glass that have none. */
    fun place(all: List<AirSpots.Sounding>, camera: Camera, box: (Float, Float) -> Box, signs: List<Box>, names: List<Box>, plain: (Float, Float) -> Box = box, roads: (Box) -> Int): List<Pair<Double, Double>> {
        val first = AirSpots.place(all, camera, box, signs, names, LEAST, roads)
        val glass = Box(0f, 0f, camera.width, camera.height)
        // The first has the unit and needs its room.
        val more = AirSpots.spread(
            all.filter { it.value >= AIR }, first.map { (x, y) -> camera.screenX(x, y) to camera.screenY(x, y) }, AirSpots.FULL, if (first.isEmpty()) box else plain,
            { b -> b.inside(glass) >= 8 && signs.none { it.gap(b) < 10 } && names.none { it.gap(b) < AirSpots.CLEAR } }, roads = roads,
        )
        return first + more.map { camera.worldX(it.x, it.y) to camera.worldY(it.x, it.y) }
    }

    fun marks(spots: List<Pair<Double, Double>>, air: MapAir, time: Double, units: DisplayUnits, zoom: Double): List<AirMark> {
        val all = spots.mapNotNull { (x, y) -> air.wind(World.lon(x), World.lat(y), time)?.let { Triple(x, y, it.mph) } }
        // The first, which was the strongest when they were placed, says in what is counted.
        val most = all.firstOrNull()
        return all.map {
            val says = units.toWind(it.third).roundToInt()
            AirMark(it.first, it.second, "$says", if (it === most) SIZE else OTHERS, INK, zoom, ground = AirGrounds.at(AirInks.Wind, it.third.toFloat()), unit = units.windLabel.takeIf { _ -> it === most })
        }
    }

    /** [unit]: with it. */
    fun box(words: AirWords, large: Float, units: DisplayUnits, unit: Boolean = true): (Float, Float) -> Box {
        val size = (if (unit) SIZE else OTHERS) * large
        val half = words.width("00", units.windLabel.takeIf { unit }, size) / 2 + 2
        return { x, y -> Box.around(x, y, half, size * .5f, size * .5f) }
    }
}
