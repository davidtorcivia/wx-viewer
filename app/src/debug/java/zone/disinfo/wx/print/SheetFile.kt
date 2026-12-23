package zone.disinfo.wx.print

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Reads a sheet recorded from the drawing prototype: the blocks exactly as its scene resolved them. This stands in for
 * scenes written in Kotlin while the art is still changing, so that both presses can be measured with a real load.
 */
internal object SheetFile {
    private const val GRID = 256f
    private const val LOADS = 2048f

    fun read(stream: InputStream): Sheet = DataInputStream(GZIPInputStream(stream).buffered()).use { Reader(it).sheet() }

    private class Reader(private val d: DataInputStream) {
        private fun count(): Int {
            var v = 0
            var shift = 0
            while (true) {
                val b = d.readUnsignedByte()
                v = v or (b and 127 shl shift)
                if (b < 128) return v
                shift += 7
            }
        }

        private fun signed(): Int = count().let { if (it and 1 == 1) -(it ushr 1) - 1 else it ushr 1 }
        private fun text() = String(CharArray(count()) { d.readUnsignedByte().toChar() })
        private fun <T> list(item: () -> T): List<T> = List(count()) { item() }
        private fun real() = d.readFloat()

        fun sheet(): Sheet {
            check(d.readInt() == 0x57585053 && d.readUnsignedByte() == 1) { "Not a recorded sheet" }
            val width = count()
            val height = count()
            val seed = count()
            val thirst = real()
            val planks = list {
                val name = text()
                val (s, p, h, k, a) = List(5) { real() }
                val (q, f, m, g, br) = List(5) { real() }
                val (o, b, size) = List(3) { real() }
                Plank(name, s, p, h, k, a, q, f, m, g, br, o, b, size)
            }
            val blocks = list {
                val name = text()
                val key = d.readUnsignedByte() == 1
                val ink = FloatArray(3) { real() }
                val plank = planks[count()]
                val v = FloatArray(8) { real() }
                Block(name, ink, plank.takeIf { !key }, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], IntArray(4) { count() }, real(), real())
            }
            val shapes = list {
                Shape(list {
                    val n = count()
                    var x = 0
                    var y = 0
                    val p = FloatArray(n / 2 * 2)
                    for (i in p.indices step 2) {
                        x += signed()
                        y += signed()
                        p[i] = x / GRID
                        p[i + 1] = y / GRID
                    }
                    Shape.Line(p, n % 2 == 1)
                })
            }
            val masks = list {
                list {
                    val flags = d.readUnsignedByte()
                    val alpha = if (flags and 4 != 0) real() else 1f
                    val stroke = if (flags and 1 != 0) real() else 0f
                    Cut(shapes[count()], stroke, flags and 2 != 0, alpha)
                }
            }
            val steps = list {
                val kind = d.readUnsignedByte()
                val cuts = masks[count()]
                if (kind < 2) Step.Reserve(cuts, kind == 1) else {
                    val block = count()
                    val rough = real()
                    val load = real()
                    Step.Print(block, cuts, rough, load, if (d.readUnsignedByte() == 1) wash() else null)
                }
            }
            check(d.read() == -1) { "Bytes left over" }
            return Sheet(width, height, seed, thirst, blocks, steps)
        }

        private fun wash(): Wash {
            val left = signed()
            val top = signed()
            val w = count()
            val h = count()
            val drag = real()
            val streaks = real()
            val flats = count()
            val hair = real()
            val path = FloatArray(w) { real() }
            val v = IntArray(w * h)
            for (j in 0 until h) for (i in 0 until w) {
                val k = j * w + i
                v[k] = signed() + (if (i > 0) v[k - 1] else 0) + (if (j > 0) v[k - w] else 0) - if (i > 0 && j > 0) v[k - w - 1] else 0
            }
            val on = BooleanArray(w * h)
            var k = 0
            var wood = false
            while (k < on.size) {
                val n = count()
                if (wood) on.fill(true, k, k + n)
                k += n
                wood = !wood
            }
            return Wash(left, top, w, h, path, FloatArray(v.size) { v[it] / LOADS }, on, drag, streaks, flats, hair)
        }
    }
}
