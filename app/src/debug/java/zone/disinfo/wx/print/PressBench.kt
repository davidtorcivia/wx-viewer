package zone.disinfo.wx.print

import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt

/** Prints one sheet several times both ways and tells how long it took. Blocking; everything on the calling thread. */
internal class PressBench(
    private val read: () -> Sheet,
    private val scale: Float,
    private val times: Int,
    private val pool: ExecutorService,
    private val cutters: () -> Cutter = { CanvasCutter() },
    private val open: () -> Chip = { PressGl.open(cutters, pool) },
    private val say: (String) -> Unit,
) {
    class Pictures(val width: Int, val height: Int, val processor: ByteBuffer, val chip: ByteBuffer?)

    fun run(): Pictures {
        val sheet = timed("read the recorded sheet", read)
        val tiles = timed("make the wood and paper tiles (once per app start)") { cutters().use { Tiles.make(it) } }
        val plates = timed("work out the fields (once per picture)") { Plates(sheet) }
        val w = (sheet.width * scale).roundToInt()
        val h = (sheet.height * scale).roundToInt()
        say("page $w x $h px, ${sheet.blocks.size} blocks, ${sheet.steps.size} steps")

        var picture: ByteBuffer? = null
        try {
            timed("open the graphics chip and build the programs") { open() }.use { chip ->
                say(chip.renderer)
                timed("load the tiles into it") { chip.load(tiles) }
                for (area in intArrayOf(700_000, 1_500_000, w * h)) {
                    several("CHIP, windows of ${area / 1000}k px") { chip.print(plates, scale, 0, 0, w, h, area).also { picture = it } }
                }
                chip.measure = true
                val sum = timed("CHIP, stages apart (slower)") { chip.print(plates, scale, 0, 0, w, h); chip.times.toMap() }
                say(sum.entries.joinToString(", ") { "${it.key} ${it.value.roundToInt()}" })
            }
        } catch (e: ChipRefused) {
            say("CHIP REFUSED: ${e.message}")
        }

        lateinit var argb: IntArray
        several("PROCESSOR, all threads") { argb = PressCpu(tiles, cutters, pool).print(plates, scale, 0, 0, w, h) }
        timed("PROCESSOR, one thread") { PressCpu(tiles, cutters).print(plates, scale, 0, 0, w, h) }
        val processor = Printer.bytes(argb)
        picture?.let {
            val d = Difference.of(it, processor)
            say("difference of the two pictures: mean %.3f, largest %d, %.3f%% above 8 (of 255)".format(d.mean, d.largest, d.far * 100))
        }
        return Pictures(w, h, processor, picture)
    }

    private fun <T> timed(what: String, work: () -> T): T {
        val t = System.nanoTime()
        return work().also { say("$what: ${ms(t)} ms") }
    }

    private fun several(what: String, work: () -> Unit) {
        val all = List(times) { System.nanoTime().let { t -> work(); ms(t) } }
        say("$what: middle ${all.sorted()[all.size / 2]} ms of $all")
    }

    private fun ms(since: Long) = ((System.nanoTime() - since) / 1e6).roundToInt()
}

/** How far two pictures of the same size lie apart, over red, green and blue. [far] is the part that differs by over 8. */
internal class Difference(val mean: Double, val largest: Int, val far: Double) {
    companion object {
        fun of(a: ByteBuffer, b: ByteBuffer): Difference {
            require(a.capacity() == b.capacity()) { "Two sizes: ${a.capacity()} and ${b.capacity()} bytes" }
            var sum = 0L
            var largest = 0
            var far = 0
            for (i in 0 until a.capacity()) if (i and 3 != 3) {
                val d = kotlin.math.abs((a.get(i).toInt() and 255) - (b.get(i).toInt() and 255))
                sum += d
                largest = maxOf(largest, d)
                if (d > 8) far++
            }
            val n = a.capacity() / 4 * 3.0
            return Difference(sum / n, largest, far / n)
        }
    }
}
