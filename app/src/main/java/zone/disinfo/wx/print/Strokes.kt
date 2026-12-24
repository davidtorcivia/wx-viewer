package zone.disinfo.wx.print

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.floor

/**
 * The thin strokes that fall over a finished picture until the press prints, and where it cannot. Places are in units of the drawing: [air] is the
 * box of the open air, left, top, right, bottom, and a point x, y is seen at (x - [x0]) * [scale] dp. [amount] 0..1; [slant] units to the left for each unit down.
 */
internal class Strokes(val amount: Double, val slant: Double, val air: DoubleArray, val x0: Double, val y0: Double, val scale: Double, val colour: Int) {
    class Line(val x: Double, val y: Double, val toX: Double, val toY: Double, val width: Double, val alpha: Float)

    val count: Int get() = (46 * amount + 14).toInt().let { if (it < 46 * amount + 14) it + 1 else it }

    /** Stroke [i] after [seconds]. It comes back at the top, elsewhere. */
    fun line(i: Int, seconds: Double): Line {
        val near = i % 3
        val wide = air[2] - air[0] + 160
        val high = air[3] - air[1] + 120
        val way = i * .6180 + seconds * SPEED[near] / high
        val y = air[1] - 60 + part(way) * high
        val x = air[0] - 20 + part(i * .7549 + floor(way) * .379) * wide
        return Line(x, y, x - LENGTH[near] * slant, y + LENGTH[near], WIDTH[near], ALPHA[near])
    }

    private fun part(v: Double) = v - floor(v)

    companion object {
        private val SPEED = doubleArrayOf(190.0, 260.0, 340.0)
        private val LENGTH = doubleArrayOf(22.0, 34.0, 52.0)
        private val WIDTH = doubleArrayOf(.55, .7, .9)
        private val ALPHA = floatArrayOf(.26f, .34f, .44f)
        const val BY_DAY = 0xff33424c.toInt()
        const val BY_NIGHT = 0xffc4cfd6.toInt()
    }
}

/** What falls over the finished pictures of [source] now. Nothing runs while nothing falls. */
@Composable
internal fun FallingStrokes(source: SceneSource, hour: () -> Float, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(hour)
    val falls by remember(source) { derivedStateOf { source.strokes(now()) != null } }
    if (!falls) return
    val seconds = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos {
            seconds.doubleValue += minOf(.3, (it - last) / 1e9)
            last = it
        }
    }
    Canvas(modifier.fillMaxSize()) {
        val s = source.strokes(now()) ?: return@Canvas
        fun x(u: Double) = ((u - s.x0) * s.scale * density).toFloat()
        fun y(u: Double) = ((u - s.y0) * s.scale * density).toFloat()
        clipRect(x(s.air[0]), y(s.air[1]), x(s.air[2]), y(s.air[3])) {
            for (i in 0 until s.count) s.line(i, seconds.doubleValue).let {
                drawLine(Color(s.colour), Offset(x(it.x), y(it.y)), Offset(x(it.toX), y(it.toY)), (it.width * s.scale * density).toFloat(), StrokeCap.Round, alpha = it.alpha)
            }
        }
    }
}
