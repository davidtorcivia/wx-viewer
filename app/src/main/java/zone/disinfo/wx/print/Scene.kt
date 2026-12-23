package zone.disinfo.wx.print

import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import androidx.core.content.res.ResourcesCompat
import kotlin.math.floor
import zone.disinfo.wx.R

const val PAGE_WIDTH = 412
const val PAGE_HEIGHT = 892

/** One of the coming days. [highF] places its summit; [label] is what its slip says, already in the chosen units. */
class PrintDay(val name: String, val highF: Double, val label: String)

/** The part of a forecast that a picture draws. Heights always come from Fahrenheit, so units never change the land. */
class PrintForecast(
    /** The temperature as printed, without its degree sign. */
    val numeral: String,
    /** Hourly temperature from now; at least 25 values. */
    private val hoursF: DoubleArray,
    /** Tomorrow and the days after it; at least five. */
    val days: List<PrintDay>,
    /** Hourly rain or snow from now, as a share of this spell's own peak. Empty when dry. */
    val precip: DoubleArray = DoubleArray(0),
    /** Lit share of the moon, 0 to 1. */
    val moonLit: Double = .5,
    val seed: Int,
) {
    init {
        require(hoursF.size >= 25 && days.size >= 5)
    }

    /** Smooth temperature [h] hours from now. */
    fun t(h: Double): Double {
        val x = h.coerceIn(0.0, hoursF.size - 1.0001)
        val i = floor(x).toInt()
        val f = x - i
        fun g(k: Int) = hoursF[k.coerceIn(0, hoursF.size - 1)]
        val a = g(i - 1)
        val b = g(i)
        val c = g(i + 1)
        val d = g(i + 2)
        return .5 * (2 * b + (c - a) * f + (2 * a - 5 * b + 4 * c - d) * f * f + (3 * b - a - 3 * c + d) * f * f * f)
    }

    /** Where hour [h] stands on the ruler. */
    fun x(h: Double): Double = 26 + h * 15.9
}

/** A day's paper slip on its pole; ([x], [y]) is the summit. [flip] hangs it to the left. */
class PrintSlip(val x: Float, val y: Float, val day: Int, val flip: Boolean = false, val pole: Ink? = null)

/** What the interface needs to know about a finished page. Boxes are in page dp: left, top, right, bottom. */
class PrintNotes(
    /** Text over the top of the page. */
    val ink: Ink,
    /** Text over the foot of the page. */
    val land: Ink,
    val slip: Ink = Ink.Prussian,
    val slips: List<PrintSlip>,
    /** The printed temperature, with its degree ring. */
    val numeral: FloatArray,
)

/** Cuts every block of one picture. The same forecast must always give the same picture. */
fun interface PrintScene {
    fun cut(press: Press, forecast: PrintForecast, type: PrintType): PrintNotes
}

/** The heavy, narrow figures of the printed temperature. */
class PrintType(context: Context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, R.font.anybody_variable)
        fontVariationSettings = "'wght' 840, 'wdth' 50"
        textSize = 100f
    }

    @Synchronized
    fun width(text: String, size: Float): Float = paint.measureText(text) * size / 100

    @Synchronized
    fun outline(text: String, x: Float, base: Float, size: Float): Path {
        val path = Path()
        paint.textSize = size
        paint.getTextPath(text, 0, text.length, x, base, path)
        paint.textSize = 100f
        return path
    }
}
