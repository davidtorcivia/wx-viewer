package zone.disinfo.wx.map.words

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import zone.disinfo.wx.data.PrecipKind

internal val ATLANTA: ZoneId = ZoneId.of("America/New_York")

/** January 9, 2024, [minute] minutes after midnight UTC, as the scans count them. */
internal fun storm(minute: Double): Long =
    Instant.parse("2024-01-09T00:00:00Z").toEpochMilli() + (minute * 60_000).toLong()

/** The same by the clock of Atlanta. */
internal fun storm(clock: String): Long =
    clock.split(':').let { storm(it[0].toInt() * 60.0 + it[1].toInt() + 300) }

/** Atlanta, marked by the ring; it stands 446 dp below the top, as in the approved picture. */
internal val PLACE_X = World.x(-84.374)
internal val PLACE_Y = World.y(33.785)
internal val CITY = Camera(PLACE_X, PLACE_Y - 83.5 / World.dp(9.4), 9.4, 412f, 725f)
/** Where the headline and the time scale lie in the approved picture. */
internal val HEAD = Box(22f, 20f, 262f, 122f)
internal val FOOT = Box(0f, 660f, 412f, 725f)

/** The names of the approved picture at zoom 9.4 (middle, half width and height in dp there). */
internal val NAMES: List<LandBox> =
    listOf(
            listOf(306, 68, 21), listOf(283, 112, 43), listOf(219, 172, 32), listOf(387, 179, 42),
            listOf(352, 234, 58), listOf(37, 254, 33), listOf(244, 262, 33), listOf(201, 287, 57),
            listOf(279, 324, 31), listOf(71, 334, 31), listOf(239, 363, 38), listOf(354, 369, 23),
            listOf(191, 484, 70), listOf(304, 538, 42), listOf(143, 570, 35), listOf(133, 600, 41),
            listOf(211, 636, 38), listOf(401, 482, 15), listOf(13, 409, 22), listOf(168, 105, 47),
        )
        .map { (x, y, half) ->
            val high = if (half == 70) 11f else 8.5f
            LandBox(
                CITY.worldX(x.toFloat(), y.toFloat()), CITY.worldY(x.toFloat(), y.toFloat()),
                -half.toFloat(), -high, half.toFloat(), high,
            )
        } + LandBox(PLACE_X, PLACE_Y, -9f, -9f, 9f, 9f)

/**
 * NOAA's radar of the storm over Georgia: a scan every six minutes at one kilometre, and the
 * motion between them. In between the rain travels: the earlier scan forward, the later one back.
 * Past [lastScan] the last scan goes on by its own motion, as the map's forecast does.
 */
internal class StormRain
private constructor(
    private val west: Double,
    private val north: Double,
    private val w: Int,
    private val h: Int,
    private val times: IntArray,
    private val mw: Int,
    private val mh: Int,
    private val motion: ShortArray,
    private val rates: ByteArray,
    private val scans: Int,
    forecast: Int,
) : RainOverTime {
    val firstMinute = times.first()
    val lastMinute = times[scans - 1]
    override val from = storm(firstMinute.toDouble())
    override val lastScan = storm(lastMinute.toDouble())
    override val until = lastScan + forecast * 60_000L
    override val revision = scans.toLong()

    /** The same storm as it was known when only scans up to [minute] had come in. */
    fun knownAt(minute: Double, forecast: Int = 60) =
        StormRain(
            west, north, w, h, times, mw, mh, motion, rates,
            times.count { it <= minute }.coerceAtLeast(1), forecast,
        )

    override fun strength(x: Double, y: Double, at: Long): Float {
        val c = (World.lon(x) - west) * 100 - .5
        val r = (north - World.lat(y)) * 100 - .5
        val t = (at - storm(0.0)) / 60_000.0
        var i = 0
        while (i < scans - 1 && times[i + 1] <= t) i++
        if (i == scans - 1) return level(back(i, i, c, r, t - times[i]))
        val d = (times[i + 1] - times[i]).toDouble()
        val f = (t - times[i]) / d
        val a = back(i, i + 1, c, r, d * f)
        if (f == 0.0) return level(a)
        val b = back(i + 1, i, c, r, -d * (1 - f))
        return ((1 - f) * level(a) + f * level(b)).toFloat()
    }

    /** Rate (byte scale) of scan [i] where the rain over c, r was [minutes] before. */
    private fun back(i: Int, j: Int, c: Double, r: Double, minutes: Double): Double {
        var x = c
        var y = r
        val n = floor(kotlin.math.abs(minutes) / 6).toInt() + 1
        repeat(n) {
            val u = (motion(0, i, x, y) + motion(0, j, x, y)) / 2
            val v = (motion(1, i, x, y) + motion(1, j, x, y)) / 2
            x -= u * minutes / n
            y -= v * minutes / n
        }
        val a = floor(x).toInt()
        val b = floor(y).toInt()
        if (a < 0 || b < 0 || a >= w - 1 || b >= h - 1) return Double.NaN
        val o = i * w * h + b * w + a
        val fx = x - a
        val fy = y - b
        fun q(k: Int) = (rates[k].toInt() and 255).toDouble()
        return (q(o) * (1 - fx) + q(o + 1) * fx) * (1 - fy) +
            (q(o + w) * (1 - fx) + q(o + w + 1) * fx) * fy
    }

    private fun motion(k: Int, i: Int, c: Double, r: Double): Double {
        val x = (c / 20).coerceIn(0.0, mw - 1.001)
        val y = (r / 20).coerceIn(0.0, mh - 1.001)
        val a = x.toInt()
        val b = y.toInt()
        val o = ((k * times.size + i) * mh + b) * mw + a
        val fx = x - a
        val fy = y - b
        return ((motion[o] * (1 - fx) + motion[o + 1] * fx) * (1 - fy) +
            (motion[o + mw] * (1 - fx) + motion[o + mw + 1] * fx) * fy) / 1000
    }

    private fun level(q: Double): Float =
        if (q.isNaN()) Float.NaN
        else RainSteps.strength(.004 * (exp(q / 255 * ln(1001.0)) - 1) * 25.4)

    companion object {
        fun small() =
            StormRain::class.java.getResourceAsStream("/storm-2024-01-09.bin.gz")!!.use(::read)

        fun file(path: String) = File(path).inputStream().use(::read)

        private fun read(input: InputStream): StormRain {
            val d = DataInputStream(GZIPInputStream(input).buffered())
            check(ByteArray(4).also(d::readFully).decodeToString() == "RAIN")
            val west = d.readDouble()
            val north = d.readDouble()
            val w = d.readInt()
            val h = d.readInt()
            val n = d.readInt()
            val mw = d.readInt()
            val mh = d.readInt()
            val times = IntArray(n) { d.readInt() }
            val motion = ShortArray(2 * n * mw * mh) { d.readShort() }
            val rates = ByteArray(n * w * h).also(d::readFully)
            return StormRain(west, north, w, h, times, mw, mh, motion, rates, n, 0)
        }
    }
}

/** Rain by a formula: strength from kilometres east and south of Atlanta and minutes. */
internal class InventedRain(
    minutes: Int = 60,
    override val lastScan: Long = storm("8:00"),
    override val revision: Long = 1,
    private val kind: PrecipKind = PrecipKind.RAIN,
    private val rule: (Double, Double, Double) -> Double,
) : RainOverTime {
    override val from = lastScan - 60 * 60_000L
    override val until = lastScan + minutes * 60_000L

    override fun strength(x: Double, y: Double, at: Long): Float {
        val km = World.km(PLACE_Y)
        return rule((x - PLACE_X) * km, (y - PLACE_Y) * km, (at - lastScan) / 60_000.0).toFloat()
    }

    override fun kind(x: Double, y: Double, at: Long) = kind
}

/** Fronts from other quarters than the west, and what else fronts do. Kilometres, minutes. */
internal object Invented {
    private fun band(d: Double, wide: Double, high: Double) =
        (high * exp(-(d / wide) * (d / wide))).coerceIn(0.0, 5.0)

    private fun waves(a: Double) = 1.8 * sin(a / 9) + .9 * sin(a / 3.7 + 2)

    /** A band of very heavy rain that comes down from the north, 60 km an hour. */
    fun fromNorth(lastScan: Long = storm("8:00")) =
        InventedRain(lastScan = lastScan) { x, y, t ->
            band(y - (t - 8) + 12 + waves(x) + x * .12, 9.0, 4.9) + .35
        }

    /** A squall line that wheels about a point in the southwest, like a door. */
    fun turning(lastScan: Long = storm("8:00")) =
        InventedRain(lastScan = lastScan) { x, y, t ->
            val px = x + 26
            val py = y - 34
            val turn = Math.toRadians(-14 + 2.1 * t)
            // The door stands along this direction; its far end is the fastest.
            val out = px * sin(turn) - py * cos(turn)
            val side = px * cos(turn) + py * sin(turn)
            val end = 1 / (1 + exp((out - 74) / 4)) / (1 + exp(-(out - 9) / 3))
            (band(side + waves(out) * .5, 5.5, 4.9) * end + .3)
        }

    /** One front that tears in two; its halves part, and the southern one dies. */
    fun splitting(lastScan: Long = storm("8:00")) =
        InventedRain(lastScan = lastScan) { x, y, t ->
            val part = ((t - 4) / 14).coerceIn(0.0, 1.0) * 16
            val north = y + 14 + part * .7
            val south = y - 14 - part
            val fade = 1 - ((t - 14) / 9).coerceIn(0.0, 1.0)
            fun cell(d: Double, half: Double) =
                1 / (1 + exp((kotlin.math.abs(d) - half) / 1.6))
            val across = x + 8 - .82 * t + y * y / 260 + waves(y) * .4
            val a = band(across, 6.5, 4.9) * cell(north, 15.0)
            val b = band(across + 1, 6.5, 4.9) * cell(south, 14.0) * fade
            maxOf(a, b) + .3
        }
}

/** The app's own font files; their widths are read straight from the tables, without a toolkit. */
internal object JvmMeasure : Measure {
    private class Widths(file: File) {
        private val b = ByteBuffer.wrap(file.readBytes())
        private val tables =
            (0 until u16(4)).associate { i ->
                val o = 12 + 16 * i
                String(b.array(), o, 4, Charsets.US_ASCII) to b.getInt(o + 8)
            }
        val em = u16(tables.getValue("head") + 18)
        private val long = u16(tables.getValue("hhea") + 34)

        private fun u16(at: Int) = b.getShort(at).toInt() and 0xffff

        /** Format 4 of cmap; 0 where the font lacks the letter. */
        fun glyph(c: Char): Int {
            val cmap = tables.getValue("cmap")
            val t =
                (0 until u16(cmap + 2))
                    .map { cmap + b.getInt(cmap + 4 + 8 * it + 4) }
                    .first { u16(it) == 4 }
            val n = u16(t + 6) / 2
            val k = (0 until n).first { u16(t + 14 + 2 * it) >= c.code }
            val start = u16(t + 16 + 2 * (n + k))
            if (c.code < start) return 0
            val delta = u16(t + 16 + 2 * (2 * n + k))
            val at = t + 16 + 2 * (3 * n + k)
            val range = u16(at)
            if (range == 0) return (c.code + delta) and 0xffff
            val g = u16(at + range + 2 * (c.code - start))
            return if (g == 0) 0 else (g + delta) and 0xffff
        }

        fun of(c: Char) = u16(tables.getValue("hmtx") + 4 * min(glyph(c), long - 1))
    }

    private val fonts =
        mapOf(Face.SURVEY to "old_standard.ttf", Face.SURVEY_ITALIC to "old_standard_italic.ttf")
            .mapValues { Widths(find(it.value)) }

    private fun find(name: String): File =
        listOf("src/main/res/font", "app/src/main/res/font", System.getProperty("fonts").orEmpty())
            .map { File(it, name) }
            .first { it.isFile }

    /** Of the letters in which the page is set. */
    fun page(text: String, size: Float): Float = texturina.let { f -> text.sumOf { f.of(it) } * size / f.em }

    private val texturina by lazy { Widths(find("texturina.ttf")) }

    fun has(face: Face, c: Char) = fonts.getValue(face).glyph(c) != 0

    override fun width(text: String, face: Face, size: Float, tracking: Float): Float {
        val f = fonts.getValue(face)
        return text.sumOf { f.of(it) } * size / f.em + tracking * (text.length - 1)
    }
}

/** Counts everything that must never happen in one frame. */
internal object Judge {
    fun faults(f: WordsFrame, c: Camera, around: Surroundings): List<String> {
        val out = ArrayList<String>()
        val glass = Box(0f, 0f, c.width, c.height)
        val names = around.names.map { it.on(c) }
        f.times.forEachIndexed { i, b ->
            for (o in f.times.drop(i + 1)) if (b.gap(o) < 0) out += "two times on each other"
            if (b.inside(glass) < 0) out += "a time off the glass"
            if (around.furniture.any { it.gap(b) < 0 }) out += "a time under the furniture"
            if (names.any { it.gap(b) < 0 }) out += "a time on a name"
        }
        // Every cut, against every word and against the cuts of the other lines.
        f.cuts.forEachIndexed { i, a ->
            for (k in 0 until a.outline.size / 2) {
                val x = a.outline[2 * k]
                val y = a.outline[2 * k + 1]
                if (f.times.any { it.holds(x, y) }) out += "a line through a time"
                if (names.any { it.holds(x, y) }) out += "a line through a name"
                if (around.furniture.any { it.holds(x, y) }) out += "a line under the furniture"
            }
            for (b in f.cuts.drop(i + 1)) if (nearest(a, b) < 30f - 2.2f) out += "two lines too near"
        }
        return out.distinct()
    }

    /** Rim to rim; a cut is up to 1.1 dp thick on either side of its line. */
    fun nearest(a: Cuts, b: Cuts): Float {
        var d = Float.MAX_VALUE
        var i = 0
        while (i < a.outline.size) {
            var j = 0
            while (j < b.outline.size) {
                d = min(d, hypot(a.outline[i] - b.outline[j], a.outline[i + 1] - b.outline[j + 1]))
                j += 2
            }
            i += 2
        }
        return d
    }
}
