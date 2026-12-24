package zone.disinfo.wx.map.paint

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

/**
 * One scan as the server sends it. [wide]: the national picture (q, snow). [local]: a near radar (q, coverage, kind) that
 * lies over it. [flow]: the motion of its rain; [mean]: the steady motion, for the time after the last scan. [cell]:
 * degrees of the server's own cell (X-Crop), in which the motion is counted. [nation]: how far the server has a picture at
 * all; between there and the rim of [wide] lies ground that was only not fetched. [time]: seconds since 1970.
 */
internal class PaintScan(
    val id: String,
    val time: Long,
    val wide: RadarPixels,
    val flow: RadarPixels? = null,
    val mean: RadarPixels? = null,
    val local: RadarPixels? = null,
    val cell: Double = .01,
    val nation: RadarBounds? = null,
) {
    /** For the west, north, east and south rim of [wide]: 1 where more ground lies beyond that was not fetched. */
    val open: FloatArray

    init {
        val at = requireNotNull(wide.bounds)
        open = if (nation == null) FloatArray(4) { 1f } else booleanArrayOf(
            at.west > nation.west + cell, at.north < nation.north - cell, at.east < nation.east - cell, at.south > nation.south + cell,
        ).let { more -> FloatArray(4) { if (more[it]) 1f else 0f } }
    }

    /** Whether the server's picture ends before this spot. */
    fun beyond(lon: Double, lat: Double) = nation != null && (lon < nation.west || lon > nation.east || lat < nation.south || lat > nation.north)
}

/** Between two scans, at one, or after the last: seconds since [a], seconds from [a] to [b], seconds of the nowcast. */
internal class PaintMoment(val a: PaintScan, val b: PaintScan?, val go: Float, val gap: Float, val lead: Float) {
    /** 0 seen by radar, 1 told from it. Turns within six minutes, so that nothing jumps at the last scan. */
    val told: Float get() = PaintTimeline.smooth(0f, 360f, lead)

    /** How much of a forecast it looks: 0 at the last scan, 1 half an hour on. The first minutes pass unseen, for now lies there. */
    val ahead: Float get() = PaintTimeline.smooth(240f, 1800f, lead)
}

/** All scans of a place, by time. [nobody]: there are none because no radar of the server looks here, and not because they are on their way. */
internal class PaintTimeline(scans: List<PaintScan>, val nobody: Boolean = false) {
    val scans = scans.distinctBy { it.time }.sortedBy { it.time }
    val first get() = scans.firstOrNull()?.time
    val last get() = scans.lastOrNull()?.time
    /** Whether the way of the rain in the newest scan is known. Without it nothing can be told of the hour to come. */
    val moves get() = scans.lastOrNull()?.let { it.flow != null || it.mean != null } ?: false

    /** What the map shows at [time]; null where nobody can say: without scans, before the first, and an hour after the last. */
    fun at(time: Double): PaintMoment? {
        val last = scans.lastOrNull() ?: return null
        if (time < scans[0].time || time > last.time + NOWCAST) return null
        if (time >= last.time) return PaintMoment(last, null, 0f, 0f, (time - last.time).toFloat())
        var lo = 0
        var hi = scans.size - 1
        while (hi - lo > 1) {
            val m = (lo + hi) / 2
            if (scans[m].time <= time) lo = m else hi = m
        }
        return PaintMoment(scans[lo], scans[hi], (time - scans[lo].time).toFloat(), (scans[hi].time - scans[lo].time).toFloat(), 0f)
    }

    /** The next [count] scans that a running [time] comes to. */
    fun after(time: Double, count: Int): List<PaintScan> = scans.filter { it.time > time }.take(count)

    /** Whether [other] says the very same of [time]. */
    fun same(other: PaintTimeline, time: Double): Boolean {
        val a = at(time)
        val b = other.at(time)
        return a?.a === b?.a && a?.b === b?.b
    }

    companion object {
        /** Seconds after the last scan for which its motion is worth something. */
        const val NOWCAST = 3600

        fun smooth(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3 - 2 * t)
        }
    }
}

/** Three earlier shores of the heavy rain, drying. Each stands still while it is seen, and is gone before another takes its place. */
internal object PaintTides {
    /** The three take turns in the same [slot]s, so that a shore keeps its place while the next ones come. */
    class Tide(val time: Double, val strength: Float, val slot: Int)

    private val borders = doubleArrayOf(7.9, 10.9, 13.9)
    private val minutes = doubleArrayOf(10.0, 5.0, 1.0, .5)

    fun at(time: Double, zoom: Double): List<Tide> {
        val step = minutes[borders.count { zoom >= it }] * 60
        var there = 1f
        for (b in borders) there *= PaintTimeline.smooth(.02f, .2f, abs(zoom - b).toFloat())
        val newest = floor((time - .6) / step) * step
        return List(3) {
            val t = newest - it * step
            val age = ((time - t) / step * 5).toFloat()
            Tide(t, PaintTimeline.smooth(0f, 1.5f, age) * (1 - PaintTimeline.smooth(8f, 15f, age)) * there, Math.floorMod(Math.round(t / step), 3))
        }
    }
}

/**
 * The mathematics of field.frag for the processor: what words and lines read must be what is painted. Without the brush:
 * between the cells of the radar it goes straight.
 */
internal class PaintReader(private val timeline: PaintTimeline) {
    /** [level] on the scale of rain; of snow and ice use [PaintLevels.own]. [covered] below one half: no radar, which is not dry;
     * and with [known] false too the radar was only not asked for this ground. */
    data class Reading(val level: Float, val snow: Float, val covered: Float, val known: Boolean = true)

    fun at(lon: Double, lat: Double, time: Double): Reading? = timeline.at(time)?.let { read(it, lon, lat) }

    fun read(m: PaintMoment, lon: Double, lat: Double): Reading {
        val a = m.a
        if (m.lead > 0) {
            val steady = a.mean ?: a.flow
            var x = lon
            var y = lat
            val n = m.lead / 4
            for (i in 3 downTo 0) {
                val w = PaintTimeline.smooth(0f, 1200f, (i + .5f) * n)
                val v = way(a.flow, a.cell, x, y)
                val s = way(steady, a.cell, x, y)
                x -= n * (v[0] * (1 - w) + s[0] * w)
                y += n * (v[1] * (1 - w) + s[1] * w)
            }
            return scan(a, x, y)
        }
        val b = m.b ?: return scan(a, lon, lat)
        if (m.gap <= 0f || m.go <= 0f) return scan(a, lon, lat)
        val f = (m.go / m.gap).coerceIn(0f, 1f)
        val w = f * f * (3 - 2 * f)
        val va = way(a.flow, a.cell, lon, lat)
        val vb = way(b.flow, b.cell, lon, lat)
        val gap = gap(m, va, vb)
        var ax = lon
        var ay = lat
        var bx = lon
        var by = lat
        repeat(3) {
            val a0 = way(a.flow, a.cell, ax, ay)
            val a1 = way(b.flow, b.cell, ax, ay)
            val b0 = way(a.flow, a.cell, bx, by)
            val b1 = way(b.flow, b.cell, bx, by)
            ax = lon - gap * (f * a0[0] + .5 * f * f * (a1[0] - a0[0]))
            ay = lat + gap * (f * a0[1] + .5 * f * f * (a1[1] - a0[1]))
            bx = lon + gap * ((1 - f) * b0[0] + .5 * (1 - f * f) * (b1[0] - b0[0]))
            by = lat - gap * ((1 - f) * b0[1] + .5 * (1 - f * f) * (b1[1] - b0[1]))
        }
        val ra = scan(a, ax, ay)
        val rb = scan(b, bx, by)
        val wa = (1 - w) * ra.covered + 1e-5f
        val wb = w * rb.covered + 1e-5f * w
        return Reading((ra.level * wa + rb.level * wb) / (wa + wb), (ra.snow * wa + rb.snow * wb) / (wa + wb), ra.covered * (1 - w) + rb.covered * w, if (w < .5f) ra.known else rb.known)
    }

    /**
     * How fast the painted rain runs over the glass of [camera] at [time]: dp in a second of weather. Of all that falls in sight this is nearly
     * the fastest ([SHARE] of it is slower), the heavier rain counting more: arrows that point different ways, as in a turning storm, must not
     * cancel, and one that runs is not to hide among many that stand. Dry ground only counts where little falls.
     */
    fun drift(camera: PaintCamera, time: Double): Double {
        val m = timeline.at(time) ?: return 0.0
        val a = moving(m.a)
        val b = m.b?.let(::moving)
        val cos = cos(Math.toRadians(camera.bearing)) / camera.scale
        val sin = sin(Math.toRadians(camera.bearing)) / camera.scale
        val fast = ArrayList<Pair<Double, Double>>(ACROSS * DOWN)
        for (i in 0 until ACROSS) for (j in 0 until DOWN) {
            val dx = ((i + .5) / ACROSS - .5) * camera.width
            val dy = ((j + .5) / DOWN - .5) * camera.height
            val lon = (camera.x + dx * cos - dy * sin) * 360 - 180
            val lat = PaintCamera.lat((camera.y + dx * sin + dy * cos).coerceIn(.01, .99))
            val v = speed(m, a, b, lon, lat)
            val length = hypot(v[0], v[1] / cos(Math.toRadians(lat))) * camera.scale / 360
            val level = read(m, lon, lat).level
            if (level >= .25f) fast += length to level.toDouble().coerceIn(1.0, 4.0) else if (length > 0) fast += length to DRY
        }
        fast.sortBy { it.first }
        val all = fast.sumOf { it.second }
        var sum = 0.0
        for ((length, weight) in fast) {
            sum += weight
            if (sum >= SHARE * all) return length
        }
        return 0.0
    }

    /** The scan whose motion counts for [s] when a pace is wanted: the nearest one, where the server has none for this. */
    private fun moving(s: PaintScan): PaintScan =
        if (s.flow != null) s else timeline.scans.filter { it.flow != null }.minByOrNull { abs(it.time - s.time) } ?: s

    /**
     * Degrees a second, east and south, with which the storm goes on at [m]. [read] carries it so too, except where one scan has no motion or
     * two of them quarrel: there the picture only fades from one to the next, but the pace must not leap for these minutes and back again.
     */
    private fun speed(m: PaintMoment, a: PaintScan, b: PaintScan?, lon: Double, lat: Double): DoubleArray {
        val va = way(a.flow ?: a.mean, a.cell, lon, lat)
        if (b == null || m.gap <= 0f) {
            if (m.lead <= 0) return va
            val s = way(m.a.mean ?: a.flow, a.cell, lon, lat)
            val w = PaintTimeline.smooth(0f, 1200f, m.lead)
            return doubleArrayOf(va[0] * (1 - w) + s[0] * w, va[1] * (1 - w) + s[1] * w)
        }
        val vb = way(b.flow, b.cell, lon, lat)
        val f = (m.go / m.gap).coerceIn(0f, 1f)
        // A radar that sent the same old picture twice stands still.
        val k = if (a === m.a && b === m.b) aged(m, va, vb) / m.gap else 1.0
        return doubleArrayOf((va[0] + (vb[0] - va[0]) * f) * k, (va[1] + (vb[1] - va[1]) * f) * k)
    }

    /** Seconds between two scans, by the age of the data in them. */
    private fun aged(m: PaintMoment, va: DoubleArray, vb: DoubleArray) = (m.gap + va[2] - vb[2]).coerceIn(0.0, 2.0 * m.gap)

    /** Seconds for which the rain is carried from one scan to the next: by the age of the data, and none where the two speeds quarrel. */
    private fun gap(m: PaintMoment, va: DoubleArray, vb: DoubleArray): Double {
        val quarrel = hypot(va[0] - vb[0], va[1] - vb[1]) / (hypot(va[0], va[1]) + hypot(vb[0], vb[1]) + m.a.cell / 960 * 4)
        return aged(m, va, vb) * (1 - PaintTimeline.smooth(.55f, .9f, quarrel.toFloat()))
    }

    /** Degrees a second, east and south, and the age of the data in seconds. */
    private fun way(flow: RadarPixels?, cell: Double, lon: Double, lat: Double): DoubleArray {
        val at = flow?.bounds ?: return DoubleArray(3)
        fun byte(c: Int): Double {
            val x = (lon - at.west) / (at.east - at.west) * flow.width - .5
            val y = (at.north - lat) / (at.north - at.south) * flow.height - .5
            val i = floor(x).toInt()
            val j = floor(y).toInt()
            val fx = x - i
            val fy = y - j
            return (flow.value(i, j, c) * (1 - fx) + flow.value(i + 1, j, c) * fx) * (1 - fy) + (flow.value(i, j + 1, c) * (1 - fx) + flow.value(i + 1, j + 1, c) * fx) * fy
        }
        val u = byte(0) - 128
        val v = byte(1) - 128
        // One step of the bytes is an eighth of a cell in two minutes; what cannot be true counts as unknown.
        val k = cell / 960 * (1 - PaintTimeline.smooth(52f, 80f, hypot(u, v).toFloat()))
        return doubleArrayOf(u * k, v * k, if (flow.channels >= 3) byte(2) * 10 else 0.0)
    }

    private companion object {
        /** Degrees over which the near picture fades into the national one. */
        const val RIM = .06f
        /** Spots of the glass at which the speed is read. */
        const val ACROSS = 7
        const val DOWN = 11
        /** So much of what falls in sight goes slower than the speed that sets the pace. */
        const val SHARE = .85
        /** What a dry spot counts beside a wet one. */
        const val DRY = .02
    }

    private fun scan(s: PaintScan, lon: Double, lat: Double): Reading {
        val at = requireNotNull(s.wide.bounds)
        if (lon < at.west || lon > at.east || lat < at.south || lat > at.north) return Reading(0f, 0f, 0f, s.beyond(lon, lat))
        val wide = cells(s.wide, lon, lat, false)
        val local = s.local?.let { cells(it, lon, lat, true) } ?: return Reading(wide[0], wide[2], wide[1])
        if (local[1] <= .5f) return Reading(wide[0], wide[2], wide[1])
        // Towards its own rim the near picture gives way to the national one, as in scan.frag.
        val b = requireNotNull(s.local.bounds)
        val rim = minOf(lon - b.west, b.east - lon, lat - b.south, b.north - lat).toFloat()
        val k = if (wide[1] < .5f) 1f else local[3] * PaintTimeline.smooth(0f, RIM, rim)
        return Reading(wide[0] + (local[0] - wide[0]) * k, wide[2] + (local[2] - wide[2]) * k, wide[1] + (1 - wide[1]) * k)
    }

    /** Level, covered, snow, reach. */
    private fun cells(p: RadarPixels, lon: Double, lat: Double, local: Boolean): FloatArray {
        val at = requireNotNull(p.bounds)
        val out = FloatArray(4)
        val x = (lon - at.west) / (at.east - at.west) * p.width - .5
        val y = (at.north - lat) / (at.north - at.south) * p.height - .5
        if (x < -.5 || y < -.5 || x > p.width - .5 || y > p.height - .5) return out
        val i = floor(x).toInt()
        val j = floor(y).toInt()
        for (dy in 0..1) for (dx in 0..1) {
            val w = ((if (dx == 0) 1 - (x - i) else x - i) * (if (dy == 0) 1 - (y - j) else y - j)).toFloat()
            val q = p.value(i + dx, j + dy)
            if (local) out[3] += w * p.value(i + dx, j + dy, 1) / 255f
            if (q == 255) continue
            out[0] += w * if (q == 0) 0f else PaintLevels.level(q * .5f - 32)
            out[1] += w
            out[2] += w * when {
                local -> floatArrayOf(0f, 1f, .5f)[p.value(i + dx, j + dy, 2).coerceIn(0, 2)]
                p.channels >= 3 && p.value(i + dx, j + dy, 1) > 127 && p.value(i + dx, j + dy, 2) == 0 -> 1f
                else -> 0f
            }
        }
        if (out[1] > 0) {
            out[0] /= out[1]
            out[2] /= out[1]
        }
        return out
    }
}
