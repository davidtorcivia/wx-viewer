package zone.disinfo.wx.ui.city

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import zone.disinfo.wx.map.words.Halo

/**
 * The signs of the pages, cut as a block is cut: black shapes with the light left between them. The sun over the water for the weather, a folding screen for
 * ten days, an umbrella seen from above for the radar, strokes of a brush for the plumes, and the bell of a temple for alerts. Each fills a square of [SIDE].
 */
internal object FootSigns {
    const val SIDE = 28f
    /** The red of the seal under the page that is open; its sign is left in the colour of paper. */
    val SEAL = Color(0xffb5382a)

    private val cut = mapOf(
        PageLie.WEATHER to sign("M5.2 16.6a8.8 8.8 0 0 1 17.6 0z M14 1.6l1.1 4.4h-2.2zM5.1 5.2l3.7 2.7-1.6 1.5zM22.9 5.2l-2.1 4.2-1.6-1.5zM.9 13.2l4.0.6-.6 1.9zM27.1 13.2l-3.4 2.5-.6-1.9z M2 19c3-1.5 5.200 1.300 8 .5s4.600-1.700 8-.4 5 .7 8-.6v2c-3 1.300-5 1.600-8 .5s-5-.4-8 .5-5-1.500-8-.5zM5 23.400c3-1.100 5 .9 9 .2s5-1 9-.2v1.900c-4-.9-5-.4-9 .2s-6-1.100-9-.2z"),
        PageLie.TEN_DAYS to sign("M2 5.500l7.400 2v17.400L2 22.500zM10.600 7.500l6.800-2v17l-6.800 2.400zM18.600 5.500l7.400 2v17.400l-7.400-2.400zM4 9.600v2l3.400.9v-2zM4 14v2l3.400 1v-2zM12.400 10.700v2l3.200-.9v-2zM12.400 15.100v2l3.200-1v-2zM20.600 9.600v2l3.400.9v-2zM20.600 14v2l3.400 1v-2z"),
        "Radar" to umbrella(),
        "Plumes" to sign("M1.600 17.200C8 16.700 12 9.500 26.400 3.200 17.500 9 13.500 17 1.600 17.200z M1.600 18.300C10 18.900 15 12.600 26.600 11.300 17.500 14.500 12 20.700 1.600 18.300z M2 19.800C10 22 16 17.600 26.400 18.600 18 19.800 12 24 2 19.800z M3 21.800C10 25 17 22.400 25.400 24.800 17 24.800 10 27.200 3 21.800z"),
        "Alerts" to sign("M11.600 4.600a2.400 2.400 0 0 1 4.800 0l-1.500.4a1 1 0 0 0-1.800 0z M8.200 9.600C8.500 7 11 5.600 14 5.600s5.500 1.400 5.800 4zM8 10.900h12l.6 6H7.400zM7.200 18.200h13.600l.6 4.300H6.600zM6.200 23.700h15.600v2.300H6.200zM14 11.900a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"),
    )

    fun of(page: String): Path = cut.getValue(if (page == PageLie.NOW) PageLie.WEATHER else page)

    private fun sign(way: String) = PathParser().parsePathString(way).toPath().apply { fillType = PathFillType.EvenOdd }

    /** Twelve ribs, two rings of paper between them, and the knob. */
    private fun umbrella() = Path().apply {
        val turn = 2 * PI.toFloat() / 12
        fun at(r: Float, a: Float) = Offset(SIDE / 2 + r * sin(a), SIDE / 2 - r * cos(a))
        for (i in 0 until 12) for ((near, far) in listOf(3.6f to 6.4f, 9.2f to 12.6f)) {
            val from = i * turn + .45f / far
            val to = (i + 1) * turn - .45f / far
            val steps = 4
            moveTo(at(near, from).x, at(near, from).y)
            for (s in 0..steps) at(far, from + (to - from) * s / steps).let { lineTo(it.x, it.y) }
            for (s in steps downTo 1) at(near, from + (to - from) * s / steps).let { lineTo(it.x, it.y) }
            close()
        }
        addOval(Rect(Offset(SIDE / 2, SIDE / 2), 2f))
    }
}

/** The sign of [page] in the middle of the square it is given; [own]: on its seal. [rim]: with a thin rim of paper, for a place where a map lies under it. */
internal fun DrawScope.footSign(page: String, own: Boolean, ink: Color, rim: Boolean = false) {
    val seal = if (own) Path().apply {
        val r = size.width * .13f
        // Cut by hand: no two corners are alike.
        addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(r), CornerRadius(r * .8f), CornerRadius(r * 1.15f), CornerRadius(r * .7f)))
    } else null
    val part = size.width * (if (own) .72f else .82f) / FootSigns.SIDE
    val sign = FootSigns.of(page)
    fun rims(path: Path, unit: Float) {
        if (rim) for ((wide, thick) in Halo.rims) drawPath(path, PAPER, thick, Stroke(wide.dp.toPx() / unit, join = StrokeJoin.Round))
    }
    if (seal != null) {
        rims(seal, 1f)
        drawPath(seal, FootSigns.SEAL)
    }
    val edge = (size.width - part * FootSigns.SIDE) / 2
    translate(edge, edge) {
        scale(part, part, Offset.Zero) {
            if (seal == null) rims(sign, part)
            drawPath(sign, if (seal != null) PAPER else ink)
        }
    }
}

/** A sign and its [word] under it, as they stand in the foot of a page of paper or with a picture. [side] of the seal, dp. */
@Composable
internal fun SignedWord(page: String, own: Boolean, ink: Color, side: Float, word: @Composable ColumnScope.() -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Canvas(Modifier.size(side.dp)) { footSign(page, own, ink) }
        word()
    }
