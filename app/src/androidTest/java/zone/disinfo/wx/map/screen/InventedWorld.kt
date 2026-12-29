package zone.disinfo.wx.map.screen

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * A storm that goes east at an even pace over [lon], [lat], as the radar server would send it: heavy rain in the west, a front, and dry
 * ground in the east. The front stands [AHEAD] degrees east of the place at the second [born]. Nothing here needs a phone.
 */
internal class InventedStorm(private val lon: Double, private val lat: Double, private val born: Long) {
    /** Where the rain ends at [time], degrees east. */
    fun front(time: Double) = lon + AHEAD + (time - born) * SPEED

    /** The second at which the front goes over the place. */
    val over get() = born - AHEAD / SPEED

    /** The scans the server has at [now]: the last two hours and a little more, newest at least a minute old. */
    fun scans(now: Long): List<Long> {
        val last = (now - 60) / STEP * STEP
        return (21 downTo 0).map { last - it * STEP }
    }

    fun frames(now: Long): String =
        scans(now).joinToString(",", """{"radar":{"source":"mrms","snow":false,"past":[""", "]}}") { """{"time":$it,"nx":1}""" }

    /** The server's byte for the strength of the echo: twice the dBZ, from 32 below zero on. 0 is dry. */
    private fun echo(time: Long, x: Double, y: Double): Int {
        val behind = front(time.toDouble()) - x
        if (behind <= 0 || behind > LONG) return 0
        val rise = (behind / .03).coerceAtMost(1.0)
        val dbz = 20 + 22 * rise * rise * (3 - 2 * rise) + 9 * sin(behind * 37) * sin((y - lat) * 41 + 1)
        return ((dbz + 32) * 2).roundToInt()
    }

    /**
     * What the server answers to [path] (what follows /api/radar) with the crop [query] in it: a PNG and its rims.
     * Null: it has nothing of the kind.
     */
    fun picture(path: String, query: Map<String, String>): Pair<ByteArray, String>? {
        val parts = path.trim('/').split('/')
        if (parts.size != 3) return null
        val time = parts[1].toLongOrNull() ?: return null
        val (w, s, e, n) = listOf("w", "s", "e", "n").map { query[it]?.toDoubleOrNull() ?: return null }
        val near = parts[0] == "nexrad"
        val cell = (if (near) .0025 else .01) * (query["step"]?.toIntOrNull() ?: return null)
        val flow = parts[2] == "flow.png"
        if (!flow && parts[2] != "crop.png") return null
        // The motion needs no more than a cell in five.
        val width = ceil((e - w) / cell / (if (flow) 5 else 1) - 1e-6).toInt().coerceAtLeast(2)
        val height = ceil((n - s) / cell / (if (flow) 5 else 1) - 1e-6).toInt().coerceAtLeast(2)
        val rows = png(width, height) { i, j ->
            if (flow) FLOW
            else {
                val q = echo(time, w + (i + .5) / width * (e - w), n - (j + .5) / height * (n - s))
                // Near radars say with the second byte how well they see, and with the third that it is rain.
                if (near) q shl 16 or (255 shl 8) else q shl 16
            }
        }
        return rows to "$w,$s,$e,$n"
    }

    companion object {
        /** It went over the place five minutes ago: nearer to now than two and a half the scale takes hold of the clock instead. */
        const val AHEAD = .05
        /** Degrees a second: about 55 km/h. */
        const val SPEED = 16 * .01 / 960
        private const val LONG = 6.0
        private const val STEP = 360L
        /** Sixteen steps to the east, none to the south, no age. */
        private const val FLOW = (128 + 16 shl 16) or (128 shl 8)

        /** Eight bits for each of red, green and blue, without a filter. */
        fun png(width: Int, height: Int, colour: (Int, Int) -> Int): ByteArray {
            val raw = ByteArray((width * 3 + 1) * height)
            var o = 0
            for (j in 0 until height) {
                raw[o++] = 0
                for (i in 0 until width) {
                    val c = colour(i, j)
                    raw[o++] = (c shr 16).toByte()
                    raw[o++] = (c shr 8).toByte()
                    raw[o++] = c.toByte()
                }
            }
            val packed = ByteArrayOutputStream()
            DeflaterOutputStream(packed, Deflater(Deflater.BEST_SPEED)).use { it.write(raw) }
            val head = ByteArrayOutputStream()
            DataOutputStream(head).run {
                writeInt(width)
                writeInt(height)
                write(byteArrayOf(8, 2, 0, 0, 0))
            }
            val out = ByteArrayOutputStream()
            DataOutputStream(out).run {
                write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
                for ((name, bytes) in listOf("IHDR" to head.toByteArray(), "IDAT" to packed.toByteArray(), "IEND" to ByteArray(0))) {
                    val what = name.toByteArray(Charsets.US_ASCII)
                    writeInt(bytes.size)
                    write(what)
                    write(bytes)
                    writeInt(CRC32().apply { update(what); update(bytes) }.value.toInt())
                }
            }
            return out.toByteArray()
        }
    }
}

/**
 * Wind over the whole land, as the server's list and its sheets tell it: from the west, 22 miles an hour, gusts of 34, and 54 degrees. Measured
 * until half an hour ago, told for every hour after that. The smoke, 80 millionths of a gram a cubic metre, is only told.
 */
internal object InventedAir {
    private const val ACROSS = 1007
    private const val DOWN = 351
    /** Half metres a second. */
    private val east = mapOf("wind" to 20, "gust" to 30)
    /** Degrees Fahrenheit, under the server's own name for them. */
    private val warm = mapOf("tmp" to 54)
    /** Two millionths of a gram a cubic metre in each step. */
    private val smoke = mapOf("smoke" to 40)

    fun list(field: String, mode: String, now: Long): String? {
        if (field !in east && field !in warm && (field !in smoke || mode == "now")) return null
        val times = if (mode == "now") (0..8).map { now / 900 * 900 - 1800 - it * 900 }.sorted() else (-1..6).map { now / 3600 * 3600 + it * 3600 }
        val source = if (mode == "now") "rtma" else "rrfs"
        return """{"tile":512,"maxzoom":9,"grid":{"west":-161.6,"north":53,"step":0.1,"nx":$ACROSS,"ny":$DOWN,"fields":{"$field":{"scale":${if (field in smoke) .5 else 1},"suffix":"${if (field in warm) "°" else " mph"}","peak":false,"uv":${field in east}}}},"frames":[""" +
            times.joinToString(",") { """{"time":$it,"src":"$source","date":"${it / 86_400}","cycle":"${it % 86_400 / 60}","fh":0}""" } + "]}"
    }

    /** The answer to a path below /api/radar, null when it asks for something else. */
    fun answer(path: String, query: Map<String, String>): ByteArray? {
        if (path == "/field") return list(query["field"].orEmpty(), query["mode"].orEmpty(), System.currentTimeMillis() / 1000)?.toByteArray()
        val parts = path.split('/')
        if (parts.size < 4 || parts[1] != "field" || parts.last() != "grid.bin") return null
        val speed = east[parts[2]] ?: warm[parts[2]] ?: smoke[parts[2]] ?: return null
        val all = ByteArray((if (parts[2] in east) 2 else 1) * ACROSS * DOWN)
        // Successive differences: the first says the number, and where the second part begins it falls to nothing.
        all[0] = speed.toByte()
        if (parts[2] in east) all[ACROSS * DOWN] = (-speed).toByte()
        return ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(all) } }.toByteArray()
    }
}

/**
 * Land for the map without the server of the tiles: roads and streams along the lines of longitude and latitude, a lake and two towns around
 * [lon], [lat]. Vector tiles as the land's style wants them (OpenMapTiles).
 */
internal class InventedLand(private val lon: Double, private val lat: Double) {
    fun about(tiles: String) = """{"tilejson":"3.0.0","tiles":["$tiles"],"minzoom":0,"maxzoom":14,"bounds":[-180,-85,180,85]}"""

    fun tile(z: Int, x: Int, y: Int): ByteArray {
        val at = Ground(z, x, y)
        val water = Layer("water")
        val streams = Layer("waterway")
        val roads = Layer("transportation")
        val places = Layer("place")
        at.box(lon + .10, lat + .05, lon + .17, lat + .10)?.let { water.area(it, "class" to "lake") }
        at.grid(.05, lon + .012, lat + .012) { streams.line(it, "class" to "river") }
        at.grid(.5, lon + .06, lat - .03) { roads.line(it, "class" to "motorway") }
        if (z >= 8) at.grid(.1, lon - .03, lat + .04) { roads.line(it, "class" to "primary") }
        if (z >= 11) {
            at.grid(.01, lon + .004, lat + .004) { streams.line(it, "class" to "stream") }
            at.grid(.02, lon + .008, lat + .008) { roads.line(it, "class" to "tertiary") }
        }
        if (z >= 12) at.grid(.005, lon + .001, lat + .001) { roads.line(it, "class" to "minor") }
        at.spot(lon + .02, lat + .01)?.let { places.spot(it, "class" to "city", "name" to "Midmap", "rank" to 5) }
        at.spot(lon - .12, lat - .14)?.let { places.spot(it, "class" to "city", "name" to "Westend", "rank" to 6) }
        val out = Bytes()
        for (l in listOf(water, streams, roads, places)) if (!l.empty) out.field(3, l.bytes())
        return out.toByteArray()
    }

    /** One tile and where things lie on it: 4096 to a side, y to the south. */
    private class Ground(z: Int, private val tx: Int, private val ty: Int) {
        private val n = (1 shl z).toDouble()

        private fun x(lon: Double) = (((lon + 180) / 360 * n - tx) * SIDE)
        private fun y(lat: Double) = (((1 - asinh(tan(lat * PI / 180)) / PI) / 2 * n - ty) * SIDE)
        private fun Double.held() = coerceIn(-RIM, SIDE + RIM).roundToInt()

        fun box(west: Double, south: Double, east: Double, north: Double): IntArray? {
            val b = doubleArrayOf(x(west), y(north), x(east), y(south))
            if (b[2] < -RIM || b[0] > SIDE + RIM || b[3] < -RIM || b[1] > SIDE + RIM) return null
            return IntArray(4) { b[it].held() }
        }

        fun spot(lon: Double, lat: Double): IntArray? {
            val at = doubleArrayOf(x(lon), y(lat))
            return if (at.all { it >= 0 && it < SIDE }) IntArray(2) { at[it].roundToInt() } else null
        }

        /** All lines on this tile that lie a whole number of [step]s from the two given ones, from rim to rim. */
        fun grid(step: Double, lon: Double, lat: Double, each: (IntArray) -> Unit) {
            val west = tx / n * 360 - 180
            val east = (tx + 1) / n * 360 - 180
            for (k in ceil((west - lon) / step).toInt()..floor((east - lon) / step).toInt()) {
                val at = x(lon + k * step).held()
                each(intArrayOf(at, -RIM.toInt(), at, (SIDE + RIM).toInt()))
            }
            // The rows are looked for from line to line, for they do not lie evenly.
            for (k in -400..400) {
                val at = y(lat + k * step)
                if (at < 0 || at > SIDE) continue
                each(intArrayOf(-RIM.toInt(), at.held(), (SIDE + RIM).toInt(), at.held()))
            }
        }
    }

    private class Layer(private val name: String) {
        private val keys = ArrayList<String>()
        private val values = ArrayList<Any>()
        private val features = ArrayList<ByteArray>()
        val empty get() = features.isEmpty()

        fun area(b: IntArray, vararg says: Pair<String, Any>) =
            add(3, intArrayOf(9, zig(b[0]), zig(b[1]), 26, zig(b[2] - b[0]), 0, 0, zig(b[3] - b[1]), zig(b[0] - b[2]), 0, 15), says)

        fun line(b: IntArray, vararg says: Pair<String, Any>) =
            add(2, intArrayOf(9, zig(b[0]), zig(b[1]), 10, zig(b[2] - b[0]), zig(b[3] - b[1])), says)

        fun spot(b: IntArray, vararg says: Pair<String, Any>) = add(1, intArrayOf(9, zig(b[0]), zig(b[1])), says)

        private fun zig(n: Int) = n shl 1 xor (n shr 31)

        private fun <T> ArrayList<T>.number(what: T): Int {
            if (what !in this) add(what)
            return indexOf(what)
        }

        private fun add(kind: Int, shape: IntArray, says: Array<out Pair<String, Any>>) {
            features += Bytes().run {
                field(1, features.size + 1)
                field(2, Bytes().apply { for ((k, v) in says) { number(keys.number(k)); number(values.number(v)) } }.toByteArray())
                field(3, kind)
                field(4, Bytes().apply { shape.forEach { number(it) } }.toByteArray())
                toByteArray()
            }
        }

        fun bytes(): ByteArray = Bytes().run {
            field(15, 2)
            field(1, name.toByteArray())
            features.forEach { field(2, it) }
            keys.forEach { field(3, it.toByteArray()) }
            values.forEach { v ->
                field(4, Bytes().apply { if (v is Int) field(4, v) else field(1, v.toString().toByteArray()) }.toByteArray())
            }
            field(5, SIDE.toInt())
            toByteArray()
        }
    }

    /** As protocol buffers write it. */
    private class Bytes : ByteArrayOutputStream() {
        fun number(n: Int) {
            var left = n
            while (left and 127.inv() != 0) {
                write(left and 127 or 128)
                left = left ushr 7
            }
            write(left)
        }

        fun field(id: Int, n: Int) {
            number(id shl 3)
            number(n)
        }

        fun field(id: Int, bytes: ByteArray) {
            number(id shl 3 or 2)
            number(bytes.size)
            write(bytes, 0, bytes.size)
        }
    }

    private companion object {
        const val SIDE = 4096.0
        const val RIM = 256.0
    }
}
