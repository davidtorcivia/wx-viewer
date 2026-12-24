package zone.disinfo.wx.ui.city

import android.content.Context
import androidx.compose.ui.graphics.Path
import org.json.JSONObject

/** The drawn figures of the big number, as the web page has them. Everything is told in shares of their height. */
internal class Numeral(text: String) {
    private class Figure(val width: Float, val outlines: List<FloatArray>)

    private val figures: Map<Char, Figure>
    private val gaps: Map<String, Float>

    init {
        val all = JSONObject(text)
        val g = all.getJSONObject("g")
        figures = g.keys().asSequence().associate { name ->
            val a = g.getJSONArray(name)
            name[0] to Figure(a.getDouble(0).toFloat() / HIGH, List(a.length() - 1) { i -> a.getString(i + 1).split(' ', ',').map { it.toFloat() / 10 / HIGH }.toFloatArray() })
        }
        val k = all.getJSONObject("k")
        gaps = k.keys().asSequence().associateWith { k.getDouble(it).toFloat() / HIGH }
    }

    /** Calls [put] for every figure of [value] and the degree sign, with its left edge; gives the width of all. */
    private fun lay(value: Int, put: (Figure, Float) -> Unit = { _, _ -> }): Float {
        val text = value.toString()
        var x = 0f
        text.forEachIndexed { i, c ->
            if (i > 0) x += gaps[text.substring(i - 1, i + 1)] ?: 0f
            val f = figures.getValue(c)
            put(f, x)
            x += f.width
        }
        x += (DEGREE[text.last()] ?: 6f) / HIGH
        val degree = figures.getValue('°')
        put(degree, x)
        return x + degree.width
    }

    fun width(value: Int): Float = lay(value)

    /** [value] with its upper left corner at 0, 0 and figures so [high], in pixels. */
    fun path(value: Int, high: Float): Path = Path().also { path ->
        lay(value) { f, x ->
            for (o in f.outlines) {
                path.moveTo((x + o[0]) * high, o[1] * high)
                for (i in 2 until o.size step 2) path.lineTo((x + o[i]) * high, o[i + 1] * high)
                path.close()
            }
        }
    }

    companion object {
        private const val HIGH = 100f
        /** The room before the degree sign, by the figure it follows. */
        private val DEGREE = mapOf('0' to 4f, '1' to 7f, '2' to 6f, '3' to 6f, '4' to 6f, '5' to 7f, '6' to 9f, '7' to 6.5f, '8' to 5.5f, '9' to 4.5f)

        fun of(context: Context) = Numeral(context.assets.open("page/digits.json").use { String(it.readBytes()) })
    }
}
