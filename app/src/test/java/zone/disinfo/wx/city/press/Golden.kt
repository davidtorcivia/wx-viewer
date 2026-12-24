package zone.disinfo.wx.city.press

import java.io.DataInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** The check values that the web press wrote for one city, made into a test resource by scripts/cities/press_golden.js. */
internal class Golden private constructor(name: String) {
    val text: String
    val values: JSONObject
    private val inks: ShortArray
    val numbers: CityNumbers
    val each: Int

    init {
        DataInputStream(GZIPInputStream(checkNotNull(javaClass.getResourceAsStream("/press-$name.bin.gz")))).use { file ->
            val (a, b, c) = IntArray(3) { file.readInt() }
            text = String(ByteArray(a).also(file::readFully))
            values = JSONObject(String(ByteArray(b).also(file::readFully)))
            val steps = ByteArray(c).also(file::readFully)
            val many = c / 2
            val moments = values.getJSONArray("moments").length()
            each = many / moments
            inks = ShortArray(many)
            for (i in 0 until each) {
                var last = 0
                for (m in 0 until moments) {
                    val at = i * moments + m
                    last += (steps[at].toInt() and 255) or (steps[many + at].toInt() shl 8)
                    inks[m * each + i] = last.toShort()
                }
            }
        }
        numbers = CityNumbers.read(text)
    }

    val moments = values.getJSONArray("moments").all()
    val sizes = values.getJSONArray("sizes").all()

    /** Number [i] of the inks of moment [m]. */
    fun ink(m: Int, i: Int): Double = inks[m * each + i] / 2048.0

    fun ask(ask: Any, step: Double = 0.0, moving: Boolean = false): PressMoment = when (ask) {
        is Number -> PressMoment(ask.toDouble(), step, moving)
        is JSONObject -> PressMoment(0.0, step, moving, Wish(Weather.entries.first { it.name.lowercase() == ask.getString("weather") }, ask.getDouble("clock"), ask.getDouble("amount")))
        else -> error("$ask")
    }

    val hours = numbers.example()
    fun mind(company: Company = Company.Story) = CityMind(numbers, hours, company)
    val scene = CameraScene.of(numbers, hours, Company.Story)

    /** The page of one of the five sizes. What the web page measures in letters is taken from the values. */
    fun page(size: JSONObject): Placed {
        val into = size.getJSONObject("camera").getJSONObject("in")
        val out = size.getJSONObject("camera").getJSONObject("out")
        val num = into.getJSONObject("head").optJSONArray("num")
        val dots = size.getJSONArray("dots")
        // The browser measures in 64ths; the values are rounded, so that is where to look for what it measured.
        val names = Math.round((size.getJSONObject("cam").getJSONArray("band").getDouble(0) + 12 - out.getDouble("y0")) * out.getDouble("s") * 64) / 64.0
        val high = num?.getDouble(1) ?: 0.0
        return PageLayout.place(
            PressWindow(
                into.getDouble("W"), into.getDouble("H"), dots.getInt(0) / into.getDouble("W"), into.getJSONObject("head").getDouble("words"), names,
                into.getDouble("foot"), if (num == null) 0.0 else num.getDouble(0) / high, high,
            ), scene,
        )
    }

    companion object {
        val door by lazy { Golden("door") }
        val sample by lazy { Golden("sample") }
        val both get() = listOf(door, sample)

        fun JSONArray.all(): List<JSONObject> = List(length(), ::getJSONObject)
        fun JSONArray.numbers(): DoubleArray = DoubleArray(length(), ::getDouble)
    }
}

/** The largest difference of each kind. */
internal class Worst {
    private val of = sortedMapOf<String, Pair<Double, String>>()

    fun see(kind: String, want: Double, got: Double, where: String) {
        val d = if (got.isNaN()) Double.POSITIVE_INFINITY else abs(want - got)
        if (d > (of[kind]?.first ?: -1.0)) of[kind] = d to "$where: $want, here $got"
    }

    fun see(kind: String, want: DoubleArray, got: FloatArray, where: String) {
        if (want.size != got.size) of[kind] = Double.POSITIVE_INFINITY to "$where: ${want.size} numbers, here ${got.size}"
        else want.forEachIndexed { i, v -> see(kind, v, got[i].toDouble(), "$where [$i]") }
    }

    fun over(limit: (String) -> Double) = of.filter { (kind, it) -> it.first > limit(kind) }.map { (kind, it) -> "$kind off by ${it.first} at ${it.second}" }

    override fun toString() = of.entries.joinToString("\n") { (kind, it) -> "  %-10s %.7f  %s".format(kind, it.first, it.second) }
}
