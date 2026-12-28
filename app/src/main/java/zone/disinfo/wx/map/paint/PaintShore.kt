package zone.disinfo.wx.map.paint

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import zone.disinfo.wx.ui.RadarGrid

/** One hour of a layer whose coats have shores, such as snow and smoke: where each cell stands on its ladder, and which way its bands run. */
internal object PaintShore {
    /** dp over which small unrest is smoothed. */
    private const val SOFT = 4.5
    /** Cells of the ground over which the way of the bands is one. */
    private const val BANDS = 6.0

    /** [grid] as the server sends it for the whole country, [near] finer for a part of it. */
    fun of(ground: AirGround, grid: RadarGrid, inks: AirInks, near: RadarGrid? = null): AirHour {
        val shores = checkNotNull(inks.shores)
        val net = AirNet.of(ground, grid, near, SOFT) ?: return AirHour.nothing(ground)
        val scale = grid.meta.scale.toFloat()
        val l = FloatArray(net.deep.size) { shores.number(net.layers[0][it] / scale) }
        val data = FloatArray(l.size * AirHour.EACH)
        for (o in l.indices) {
            data[o * AirHour.EACH] = l[o]
            data[o * AirHour.EACH + 1] = net.deep[o]
        }
        if (inks.brush[0] > 0) bands(l, ground.columns, ground.rows, data)
        return AirHour(ground, data)
    }

    /**
     * Along a band the numbers change least. A band has no head, so what is kept is twice its angle: between two cells and two hours that can be mixed.
     * East and down, as all on the paper.
     */
    private fun bands(l: FloatArray, columns: Int, rows: Int, data: FloatArray) {
        val along = FloatArray(l.size)
        val aslant = FloatArray(l.size)
        for (j in 0 until rows) for (i in 0 until columns) {
            val o = j * columns + i
            val x = l[j * columns + min(i + 1, columns - 1)] - l[j * columns + max(i - 1, 0)]
            val y = l[min(j + 1, rows - 1) * columns + i] - l[max(j - 1, 0) * columns + i]
            // Steep shores may not rule all.
            val k = 1 / sqrt(max(hypot(x, y), 1e-4f))
            along[o] = (y * y - x * x) * k
            aslant[o] = -2 * x * y * k
        }
        PaintCloud.blur(along, columns, rows, BANDS)
        PaintCloud.blur(aslant, columns, rows, BANDS)
        for (o in l.indices) {
            val much = max(hypot(along[o], aslant[o]), 1e-9f)
            data[o * AirHour.EACH + 2] = along[o] / much
            data[o * AirHour.EACH + 3] = aslant[o] / much
        }
    }
}
