package zone.disinfo.wx.sheet.press

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.PressChip
import zone.disinfo.wx.city.whole
import zone.disinfo.wx.print.PrintRandom

/**
 * What hangs in the wind, FORMAT.md 8: corners, leaves and the order in which they are printed, with a soft rim for every cut. Everything is checked: no triangle asks for a corner that is not there, no corner for a hanger
 * or an ink, no hanger for a parent.
 */
internal class SheetCuts private constructor(
    val head: Head,
    /** Eight bytes a corner: x and y in 1/32 unit, its hanger, how far out on it, its ink. The outer ring of the rims comes after the first [Head.corners]. */
    val corners: ByteBuffer,
    /** Four bytes a corner: which way is out, how far to the middle of the cut, and whether it is on the inner ring. */
    val rims: ByteBuffer,
    val triangles: IntArray,
    /** Eight numbers a leaf: x, y, angle, size, how far out, nought, hanger, pale. */
    val leaves: FloatArray,
    /** In the order of printing; from and count in [triangles], or in leaves. */
    val draws: List<Draw>,
) {
    val cornerCount: Int get() = corners.capacity() / 8

    /** Bytes that this takes on the chip. */
    val bytes: Int get() = corners.capacity() + rims.capacity() + triangles.size * 4 + leaves.size * 4

    enum class Mode(val word: String, /** As the shader counts. */ val number: Int) { Solid("solid", 0), Over("over", 1), Wet("wet", 2), Ripples("front", 3), Water("water", 4), Edge("edge", 5), Leaf("leaf", 0) }

    /** [flakes]: they fall at this depth. [who]: only while this one of the company is there. */
    class Draw(val mode: Mode, val from: Int, val count: Int, val isTop: Boolean, val isBehind: Boolean, val isMid: Boolean, val flakes: Int?, val who: String?)

    /** One hanger is ten numbers: kind, x, y, length, stiffness, parent, where on the parent, a, b, pose. */
    class Head(
        val corners: Int, val indices: Int, val leaves: Int, val falling: Int, val paper: FloatArray, val inks: List<Pair<FloatArray, FloatArray>>, val low: Float, val leaf: Pair<Int, Int>?, val slopeWash: FloatArray, val footWash: FloatArray,
        val pull: FloatArray, val slope: FloatArray, val foot: FloatArray, val hang: List<FloatArray>, val draws: List<Draw>, val pose: SheetWind.Pose?, val creep: Float, val lid: Float, val gap: Double,
    ) {
        /** For the chip: 256 hangers a row, three dots of four numbers each. */
        val table: FloatArray by lazy {
            FloatArray(rows * ROW * 12).also { out -> hang.forEachIndexed { i, h -> h.copyInto(out, i * 12) } }
        }
        val rows: Int get() = (hang.size + ROW - 1) / ROW
    }

    companion object {
        const val ROW = 256
        /** Corners that hang on nothing. */
        const val STILL = 65535

        fun read(headBytes: ByteArray, bin: ByteArray, what: String): SheetCuts = unpack(head(headBytes, bin.size, what), bin, what)

        private fun wrong(what: String): Nothing = SheetReader.wrong(what)

        private fun head(bytes: ByteArray, size: Int, w: String): Head {
            val text = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: java.nio.charset.CharacterCodingException) {
                SheetReader.refuse(Refusal.Table, "$w is no text")
            }
            val h = PlainJson.read(text) ?: SheetReader.refuse(Refusal.Table, "$w does not read")
            fun count(o: JSONObject, name: String, range: LongRange) = o.whole(name, range)?.toInt() ?: wrong("$w.$name: ${o.opt(name)}")
            fun list(name: String, most: Int): JSONArray = (h.opt(name) as? JSONArray ?: wrong("$w: no $name")).also { if (it.length() > most) wrong("$w: ${it.length()} $name") }
            fun three(name: String) = numbers(h.opt(name), 3, 0.0, 20.0, "$w.$name")
            fun real(o: JSONObject, name: String, least: Double, most: Double, usual: Double) = if (o.isNull(name)) usual else (o.opt(name) as? Number)?.toDouble()?.takeIf { it in least..most } ?: wrong("$w.$name")
            val corners = count(h, "nV", 1L..65534L)
            val indices = count(h, "nI", 0L..400_000L)
            val leaves = count(h, "nL", 0L..8000L)
            val falling = SheetReader.exact(h.opt("nF"), 5, 0.0, 4000.0, "$w.nF").sumOf { if (it % 1 == 0.0) it.toInt() else wrong("$w.nF") }
            if (corners * 8L + indices * 2L + leaves * 10L + falling * 11L != size.toLong()) wrong("$w: its $size bytes do not fit its numbers")
            if (indices % 3 != 0) wrong("$w: $indices are no triangles")
            val inks = list("inks", 40).let { a ->
                List(a.length()) { i ->
                    val k = a.opt(i) as? JSONObject ?: wrong("$w.inks")
                    val load = numbers(k.opt("K"), 3, 0.0, 20.0, "$w.inks") + (k.opt("l") as? Number ?: wrong("$w.inks")).toDouble().also { if (it !in 0.0..4.0) wrong("$w.inks") }.toFloat()
                    load to numbers(k.opt("g"), 4, 0.0, 2.0, "$w.inks")
                }
            }
            if (inks.isEmpty()) wrong("$w: no inks")
            val hang = list("hang", 4096).let { a -> List(a.length()) { numbers(a.opt(it), 10, -1e5, 1e5, "$w.hang $it") } }
            if (hang.isEmpty()) wrong("$w: no hangers")
            hang.forEachIndexed { i, q ->
                if (q[0] !in 0f..14f || q[0] % 1 != 0f || q[3] < 0 || q[5] % 1 != 0f || q[9] % 1 != 0f) wrong("$w.hang $i")
                var p = q[5].toInt()
                var n = 0
                while (p >= 0) {
                    if (p >= hang.size || ++n > 4) wrong("$w.hang $i: its parents")
                    p = hang[p][5].toInt()
                }
            }
            val draws = list("draw", 200).let { a ->
                List(a.length()) { i ->
                    val d = a.opt(i) as? JSONObject ?: wrong("$w.draw $i")
                    fun said(name: String) = d.opt(name).let { it == true || it is Number && it.toDouble() != 0.0 }
                    val mode = Mode.entries.find { it.word == d.opt("m") } ?: wrong("$w: an unknown draw ${d.opt("m")}")
                    val isLeaf = mode == Mode.Leaf
                    val from = count(d, if (isLeaf) "a" else "from", 0L..(if (isLeaf) leaves else indices).toLong())
                    val n = if (isLeaf) count(d, "b", from.toLong()..leaves.toLong()) - from else count(d, "n", 0L..(indices - from).toLong())
                    if (!isLeaf && (from % 3 != 0 || n % 3 != 0)) wrong("$w.draw $i does not begin and end with a triangle")
                    val who = if (d.isNull("who")) null else d.opt("who") as? String ?: wrong("$w.draw $i")
                    Draw(mode, from, n, said("top"), said("behind"), said("mid"), if (d.isNull("fl")) null else count(d, "fl", 0L..9L), who)
                }
            }
            val leaf = if (h.isNull("leaf")) null else SheetReader.exact(h.opt("leaf"), 2, 0.0, inks.size - 1.0, "$w.leaf").let { it[0].toInt() to it[1].toInt() }
            if (leaf == null && draws.any { it.mode == Mode.Leaf && it.count > 0 }) wrong("$w: leaves without inks")
            val pose = (h.opt("pose") as? JSONObject)?.let { p ->
                val at = p.opt("at") as? JSONArray ?: wrong("$w.pose")
                if (at.length() !in 1..16) wrong("$w.pose")
                SheetWind.Pose((p.opt("x") as? Number)?.toDouble()?.takeIf { it in -2000.0..2000.0 } ?: wrong("$w.pose"), SheetReader.exact(at, at.length(), 0.0, 9.0, "$w.pose"))
            }
            return Head(
                corners, indices, leaves, falling, numbers(h.opt("paper"), 3, 0.0, 255.0, "$w.paper"), inks, real(h, "low", 0.0, 4.0, 0.0).toFloat(), leaf, three("Ks"), three("Kf"), three("Kp"), numbers(h.opt("slope"), 40, -2000.0, 2000.0, "$w.slope"),
                if (h.isNull("foot")) floatArrayOf(722f, 752f, 732f, 761f) else numbers(h.opt("foot"), 4, -2000.0, 4000.0, "$w.foot"), hang, draws, pose, real(h, "creep", 0.0, 500.0, 0.0).toFloat(), real(h, "lid", 0.0, 500.0, 0.0).toFloat(),
                real(h, "gap", 1.0, 1e4, 27.0),
            )
        }

        private fun numbers(v: Any?, count: Int, least: Double, most: Double, what: String) = SheetReader.exact(v, count, least, most, what).let { a -> FloatArray(count) { a[it].toFloat() } }

        /** The planes of the bytes lie one behind the other, each number the difference to the one before. */
        private class Planes(private val b: ByteArray) {
            private var o = 0

            fun wide(n: Int): IntArray {
                var p = 0
                return IntArray(n) { i -> p = (p + ((b[o + i].toInt() and 255) or (b[o + n + i].toInt() and 255 shl 8))) and 65535; p }.also { o += n * 2 }
            }

            fun narrow(n: Int): IntArray {
                var p = 0
                return IntArray(n) { i -> p = (p + b[o + i]) and 255; p }.also { o += n }
            }
        }

        private fun unpack(h: Head, bin: ByteArray, w: String): SheetCuts {
            val p = Planes(bin)
            val n = h.corners
            val x = p.wide(n)
            val y = p.wide(n)
            val hanger = p.wide(n)
            val out = p.narrow(n)
            val ink = p.narrow(n)
            val triangles = p.wide(h.indices)
            for (i in 0 until n) if (hanger[i] >= h.hang.size && hanger[i] != STILL || ink[i] >= h.inks.size) wrong("$w: corner $i asks for a hanger or an ink that is not there")
            for (i in triangles) if (i >= n) wrong("$w: a triangle asks for corner $i")
            val lx = p.wide(h.leaves)
            val ly = p.wide(h.leaves)
            val angle = p.narrow(h.leaves)
            val size = p.narrow(h.leaves)
            val on = p.wide(h.leaves)
            val far = p.narrow(h.leaves)
            val pale = p.narrow(h.leaves)
            for (i in on) if (i >= h.hang.size) wrong("$w: a leaf hangs on hanger $i")
            // What falls in the old finished print comes after this. The living press reckons its own.
            val leaves = FloatArray(h.leaves * 8)
            for (i in 0 until h.leaves) floatArrayOf(lx[i].toShort() / 32f, ly[i].toShort() / 32f, (angle[i] / 256.0 * 6.28318).toFloat(), size[i] / 48f, far[i] / 255f, 0f, on[i].toFloat(), pale[i].toFloat()).copyInto(leaves, i * 8)
            return rim(h, x, y, hanger, out, ink, triangles, leaves)
        }

        /**
         * A soft rim for every cut, made from the corners themselves: an edge of the outline is one that belongs to one triangle only. Each corner of the outline gets a twin; between the twins the ink runs out over one
         * dot. Every rim is printed right after its own cut, or the edge of a hidden one would show through.
         */
        private fun rim(h: Head, x: IntArray, y: IntArray, hanger: IntArray, out: IntArray, ink: IntArray, t: IntArray, leaves: FloatArray): SheetCuts {
            val n = h.corners
            val nx = FloatArray(n)
            val ny = FloatArray(n)
            // How far to the middle: only a knife's strip can be thinner than a dot; its two sides lie corner against corner.
            val wide = FloatArray(n) { 1e9f }
            fun px(i: Int) = x[i].toShort() / 32.0
            fun py(i: Int) = y[i].toShort() / 32.0
            val rims = h.draws.map { d ->
                if (d.mode == Mode.Leaf || d.count == 0) return@map NO_RIM
                val edges = Edges(d.count)
                for (i in d.from until d.from + d.count step 3) for (e in 0..2) edges.add(t[i + e], t[i + (e + 1) % 3], t[i + (e + 2) % 3], i)
                val outline = edges.outline()
                for (k in outline.indices step 4) {
                    val a = outline[k]
                    val b = outline[k + 1]
                    val c = outline[k + 2]
                    var u = py(b) - py(a)
                    var v = px(a) - px(b)
                    val l = hypot(u, v)
                    if (l < 1e-4) continue
                    u /= l
                    v /= l
                    if ((px(c) - px(a)) * u + (py(c) - py(a)) * v > 0) {
                        u = -u
                        v = -v
                    }
                    for (i in intArrayOf(a, b)) {
                        nx[i] = (nx[i] + u).toFloat()
                        ny[i] = (ny[i] + v).toFloat()
                    }
                }
                for (i in d.from until d.from + d.count - 5 step 3) {
                    val p = t[i]
                    if (t[i + 1] == p + 1 && t[i + 2] == p + 2 && t[i + 3] == p + 1 && t[i + 4] == p + 3 && t[i + 5] == p + 2) for (a in intArrayOf(p, p + 2)) {
                        val half = (hypot(px(a + 1) - px(a), py(a + 1) - py(a)) / 2).toFloat()
                        wide[a] = half
                        wide[a + 1] = half
                    }
                }
                outline
            }
            val twin = IntArray(n) { -1 }
            var count = n
            val twins = IntArray(n)
            for (l in rims) for (k in l.indices step 4) for (j in 0..1) if (twin[l[k + j]] < 0) {
                twins[count - n] = l[k + j]
                twin[l[k + j]] = count++
            }
            val all = IntArray(h.draws.filter { it.mode != Mode.Leaf }.sumOf { it.count } + rims.sumOf { it.size / 4 * 6 })
            var o = 0
            val draws = h.draws.mapIndexed { q, d ->
                if (d.mode == Mode.Leaf || d.count == 0) return@mapIndexed d
                val from = o
                val l = rims[q]
                var z = 0
                var top = -1
                fun upTo(end: Int) {
                    while (z < l.size && l[z + 3] < end) {
                        val a = l[z]
                        val b = l[z + 1]
                        for (i in intArrayOf(a, b, twin[a], twin[a], b, twin[b])) all[o++] = i
                        z += 4
                    }
                }
                for (i in d.from until d.from + d.count step 3) {
                    if (min(t[i], min(t[i + 1], t[i + 2])) > top) upTo(i)
                    top = maxOf(top, t[i], maxOf(t[i + 1], t[i + 2]))
                    for (e in 0..2) all[o++] = t[i + e]
                }
                upTo(Int.MAX_VALUE)
                Draw(d.mode, from, o - from, d.isTop, d.isBehind, d.isMid, d.flakes, d.who)
            }
            val corners = PressChip.direct(count * 8)
            val ring = PressChip.direct(count * 4)
            for (i in 0 until count) {
                val of = if (i < n) i else twins[i - n]
                corners.putShort(x[of].toShort()).putShort(y[of].toShort()).putShort(hanger[of].toShort()).put(out[of].toByte()).put(ink[of].toByte())
                if (twin[of] < 0) ring.put(0).put(0).put(0).put(127)
                else {
                    val l = sqrt(nx[of] * nx[of].toDouble() + ny[of] * ny[of].toDouble()).let { if (it == 0.0) 1.0 else it }
                    ring.put((nx[of] / l * 127).toInt().toByte()).put((ny[of] / l * 127).toInt().toByte()).put(min(127.0, wide[of] / 8.0 * 127).toInt().toByte()).put(if (i < n) 127 else 0)
                }
            }
            corners.flip()
            ring.flip()
            return SheetCuts(h, corners, ring, all, leaves, draws)
        }

        private val NO_RIM = IntArray(0)
    }

    /** The edges of some triangles, each with how often it was named. Boxes for all of them would keep a phone busy for a tenth of a second. */
    private class Edges(count: Int) {
        /** a, b, the third corner, the place of the triangle; a below 0: named more than once. */
        private val edges = IntArray(count * 4)
        private var n = 0
        private val slots = IntArray(Integer.highestOneBit(count * 2 + 1) * 2) { -1 }
        private val keys = LongArray(count)

        fun add(a: Int, b: Int, c: Int, at: Int) {
            val key = if (a < b) a * 65536L + b else b * 65536L + a
            var s = (key * -0x61c8864680b583ebL ushr 32).toInt() and (slots.size - 1)
            while (slots[s] >= 0) {
                if (keys[slots[s]] == key) {
                    edges[slots[s] * 4] = -1
                    return
                }
                s = (s + 1) and (slots.size - 1)
            }
            slots[s] = n
            keys[n] = key
            edges[n * 4] = a
            edges[n * 4 + 1] = b
            edges[n * 4 + 2] = c
            edges[n * 4 + 3] = at
            n++
        }

        /** Those that belong to one triangle only, in their order. */
        fun outline(): IntArray {
            val kept = (0 until n).filter { edges[it * 4] >= 0 }
            return IntArray(kept.size * 4) { edges[kept[it / 4] * 4 + it % 4] }
        }
    }
}

/** The three grains that cuts are printed with, 512 x 512: flecks, paper teeth, matted fibre. Cached on disk so cold starts load in ~2 ms instead of ~600 ms CPU. */
internal object SheetGrain {
    const val SIDE = 512
    private const val M = SIDE - 1
    private const val TURN = 1
    private const val SIZE = SIDE * SIDE * 3

    @Volatile private var cacheFile: java.io.File? = null
    @Volatile private var cached: List<ByteArray>? = null

    /** Sets the disk cache folder and warms the grain on a background thread if not yet cached in memory. */
    fun prepare(context: android.content.Context) {
        val file = java.io.File(context.applicationContext.cacheDir, "sheet-grain.$TURN")
        cacheFile = file
        if (cached != null) return
        kotlin.concurrent.thread(name = "sheet grain", isDaemon = true) {
            try {
                tiles
            } catch (_: OutOfMemoryError) {
            }
        }
    }

    /** Made once, by the first who asks; 768 kB. For a worker. */
    val tiles: List<ByteArray>
        get() = cached ?: synchronized(this) {
            cached ?: (readDisk() ?: make().also(::writeDisk)).also { cached = it }
        }

    private fun readDisk(): List<ByteArray>? {
        val file = cacheFile?.takeIf { it.isFile } ?: return null
        return try {
            val all = file.readBytes()
            if (all.size != SIZE + 8) return null
            val expected = ByteBuffer.wrap(all, SIZE, 8).long
            val actual = java.util.zip.CRC32().apply { update(all, 0, SIZE) }.value
            if (actual != expected) null
            else List(3) { i -> all.copyOfRange(i * SIDE * SIDE, (i + 1) * SIDE * SIDE) }
        } catch (_: java.io.IOException) {
            null
        }
    }

    private fun writeDisk(list: List<ByteArray>) {
        val file = cacheFile ?: return
        try {
            val buf = ByteBuffer.allocate(SIZE + 8)
            for (tile in list) buf.put(tile)
            val crc = java.util.zip.CRC32().apply { update(buf.array(), 0, SIZE) }.value
            buf.putLong(crc)
            val part = java.io.File(file.path + ".part")
            part.writeBytes(buf.array())
            if (!part.renameTo(file)) part.delete()
        } catch (_: java.io.IOException) {
        }
    }

    private fun make(): List<ByteArray> {
        val r = PrintRandom(90211)
        fun white() = FloatArray(SIDE * SIDE) { (r.next() + r.next() + r.next() - 1.5).toFloat() }
        val flecks = mix(1.0 to soft(white(), 3, 0), .5 to soft(white(), 1, 1), .34 to soft(white(), 9, 1))
        val teeth = mix(1.0 to soft(white(), 1, 1), .32 to soft(white(), 2, 2))
        val fibre = mix(1.0 to soft(soft(white(), 2, 2), 1, 1), .75 to soft(white(), 4, 4), .5 to soft(white(), 10, 8))
        return listOf(flecks, teeth, fibre).map { a -> ByteArray(a.size) { (128 + a[it] * 32.0).coerceIn(0.0, 255.0).toInt().toByte() } }
    }

    private fun box(a: FloatArray, r: Int, across: Boolean): FloatArray {
        if (r == 0) return a
        val o = FloatArray(a.size)
        val k = 1.0 / (2 * r + 1)
        val along = if (across) 1 else SIDE
        val beside = if (across) SIDE else 1
        for (c in 0 until SIDE) {
            val b = c * beside
            var s = 0.0
            for (i in -r..r) s += a[b + (i and M) * along]
            for (i in 0 until SIDE) {
                o[b + i * along] = (s * k).toFloat()
                s += a[b + (i + r + 1 and M) * along].toDouble() - a[b + (i - r and M) * along]
            }
        }
        return o
    }

    private fun soft(a: FloatArray, x: Int, y: Int) = box(box(a, x, true), y, false)

    private fun unit(a: FloatArray): FloatArray {
        val v = sqrt(a.sumOf { it.toDouble() * it } / a.size)
        return FloatArray(a.size) { (a[it] / v).toFloat() }
    }

    private fun mix(vararg of: Pair<Double, FloatArray>): FloatArray {
        val o = FloatArray(SIDE * SIDE)
        for ((k, a) in of) {
            val u = unit(a)
            for (i in o.indices) o[i] = (o[i] + k * u[i]).toFloat()
        }
        return unit(o)
    }
}
