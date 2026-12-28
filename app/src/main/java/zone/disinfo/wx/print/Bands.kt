package zone.disinfo.wx.print

import java.util.stream.IntStream

/** Does the [rows] of a picture in bands, as many at once as there are cores, and comes back when all are done. [work] gets its first row and the one after its last. */
internal fun inBands(rows: Int, work: (from: Int, to: Int) -> Unit) {
    val many = (Runtime.getRuntime().availableProcessors() * 2).coerceIn(1, maxOf(1, rows))
    if (many == 1) return work(0, rows)
    IntStream.range(0, many).parallel().forEach { work(rows * it / many, rows * (it + 1) / many) }
}
