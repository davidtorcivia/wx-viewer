package zone.disinfo.wx.city.press

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import zone.disinfo.wx.city.CityPack

/*
 * What stands on the glass before the press has printed: the last living print of this city, or the small noon picture of the pack in the colours
 * of the hour. Pixels are ARGB whole numbers, as an Android Bitmap gives and takes them.
 */

/**
 * The colours of an hour over the picture of noon. Of 25 moments the pack holds 12 x 26 blots of colour. Each dot is the blot of the
 * wanted moment, lighter or darker by as much as the dot of noon is lighter or darker than its own blot.
 */
internal object Moods {
    /** Weathers without blots of their own, and which they borrow. */
    private val SAME = mapOf("few" to "clear", "wind" to "clear", "heat" to "clear", "drizzle" to "rain", "ice" to "snowy", "frost" to "snowy", "smoke" to "fog", "pollen" to "clear")

    /** The two moments of [list] round [clock], by place, and how far it is from the first to the second. */
    fun between(list: List<CityPack.Mood>, weather: Weather, clock: Double): Triple<Int, Int, Double> {
        val name = weather.name.lowercase()
        fun of(name: String) = list.indices.filter { list[it].weather == name }
        val some = of(name).ifEmpty { of(SAME[name] ?: "overcast") }.ifEmpty { list.indices.toList() }
        fun far(from: Double, to: Double) = ((to - from) % 24 + 24) % 24
        val a = some.minBy { far(list[it].clock, clock) }
        val b = some.minBy { far(clock, list[it].clock) }
        val s = far(list[a].clock, clock) + far(clock, list[b].clock)
        return Triple(a, b, if (s != 0.0) far(list[a].clock, clock) / s else 0.0)
    }

    /** The picture [noon] of [w] x [h], with [blots] of all moments side by side in one row. */
    fun colour(noon: IntArray, w: Int, h: Int, list: List<CityPack.Mood>, blots: IntArray, weather: Weather, clock: Double): IntArray {
        require(noon.size == w * h && list.isNotEmpty())
        val mw = list[0].width
        val mh = list[0].height
        val row = mw * list.size
        // A picture without the right blots stays as it is.
        if (blots.size != row * mh || w < mw || h < mh) return noon.copyOf()
        val (a, b, t) = between(list, weather, clock)
        val want = FloatArray(mw * mh * 3)
        val mean = FloatArray(mw * mh * 3)
        val count = IntArray(mw * mh)
        for (y in 0 until h) for (x in 0 until w) {
            val k = y * mh / h * mw + x * mw / w
            count[k]++
            for (j in 0..2) mean[k * 3 + j] += noon[y * w + x].channel(j)
        }
        for (y in 0 until mh) for (x in 0 until mw) for (j in 0..2) {
            val k = (y * mw + x) * 3 + j
            mean[k] = mean[k] / count[k / 3]
            want[k] = mix(blots[y * row + a * mw + x].channel(j).toDouble(), blots[y * row + b * mw + x].channel(j).toDouble(), t).toFloat()
        }
        val out = IntArray(noon.size)
        for (y in 0 until h) {
            val fy = max(0.0, min(mh - 1.0, (y + .5) * mh / h - .5))
            val y0 = floor(fy).toInt()
            val y1 = min(mh - 1, y0 + 1)
            for (x in 0 until w) {
                val fx = max(0.0, min(mw - 1.0, (x + .5) * mw / w - .5))
                val x0 = floor(fx).toInt()
                val x1 = min(mw - 1, x0 + 1)
                fun soft(v: FloatArray, j: Int): Double = mix(
                    mix(v[(y0 * mw + x0) * 3 + j].toDouble(), v[(y0 * mw + x1) * 3 + j].toDouble(), fx - x0),
                    mix(v[(y1 * mw + x0) * 3 + j].toDouble(), v[(y1 * mw + x1) * 3 + j].toDouble(), fx - x0), fy - y0,
                )
                var c = 255 shl 24
                for (j in 0..2) {
                    val v = soft(want, j) * max(.35, min(2.2, noon[y * w + x].channel(j) / max(8.0, soft(mean, j))))
                    c = c or (Math.rint(clamp(v, 0.0, 255.0)).toInt() shl (16 - 8 * j))
                }
                out[y * w + x] = c
            }
        }
        return out
    }

    private fun Int.channel(j: Int) = this shr (16 - 8 * j) and 255

    /** Where the small picture lies in a window, in dp: left, top, right, bottom. It is the old page of the city, so on a wide window it does not reach the edges. */
    fun place(facts: CityFacts, look: PageCamera.Look): FloatArray = FloatArray(4) { ((facts.page[it] - if (it % 2 == 0) look.x0 else look.y0) * look.scale).toFloat() }
}

/**
 * The last living print of each city, beside the unpacked planes. It is shown while the same view is made again, so it counts only for the
 * same pack, the same place on the glass and the same weather, and for less than an hour. Whoever keeps one gives the
 * picture of the present hour, not one the finger has gone to. Not for the main thread.
 */
internal class LastPrint(private val folder: File, private val now: () -> Long = System::currentTimeMillis) {
    /** [sha256] of the pack. */
    class Of(val city: String, val sha256: String, val lay: PressLay, val weather: Weather)

    private fun file(city: String): File? = if (CityPack.isCityName(city)) File(folder, "$city.last") else null

    /** [picture] in whatever form the caller packs it, at most [MAX]. False if it was not taken. */
    fun keep(of: Of, picture: ByteArray): Boolean {
        val file = file(of.city) ?: return false
        if (picture.isEmpty() || picture.size > MAX) return false
        val about = about(of) ?: return false
        folder.mkdirs()
        val bytes = ByteArrayOutputStream(HEAD + picture.size)
        DataOutputStream(bytes).run {
            write(about)
            writeLong(now())
            writeInt(picture.size)
            write(picture)
            writeInt(crc(bytes.toByteArray()))
        }
        return file.replace(bytes.toByteArray())
    }

    /** Null if there is none that would be right now. One that is broken or belongs to another pack is thrown away. */
    fun take(of: Of): ByteArray? {
        val file = file(of.city) ?: return null
        val bytes = try {
            if (file.length() in HEAD + 5L..HEAD + MAX + 4L) file.readBytes() else null
        } catch (_: IOException) {
            null
        }
        val about = about(of) ?: return null
        val b = bytes?.let(ByteBuffer::wrap)
        if (b == null || b.getInt(ABOUT + 8) != bytes.size - HEAD - 4 || b.getInt(bytes.size - 4) != crc(bytes.copyOf(bytes.size - 4)) || (0 until FOR_GOOD).any { bytes[it] != about[it] }) {
            file.delete()
            return null
        }
        if ((FOR_GOOD until ABOUT).any { bytes[it] != about[it] }) return null
        return if (now() - b.getLong(ABOUT) in 0 until HOUR) bytes.copyOfRange(HEAD, bytes.size - 4) else null
    }

    fun drop(city: String) {
        file(city)?.delete()
    }

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value.toInt()

    /** First what never comes right again if it is wrong: mark and pack. Then what may be the same another time. */
    private fun about(of: Of): ByteArray? {
        if (of.sha256.length != 64 || of.sha256.any { it.digitToIntOrNull(16) == null }) return null
        return ByteBuffer.allocate(ABOUT).putInt(MARK).put(PlaneBytes.raw(of.sha256))
            .putInt(of.lay.width).putInt(of.lay.height).putFloat(of.lay.x0).putFloat(of.lay.y0).putFloat(of.lay.dots).putFloat(of.lay.slide).putInt(of.weather.ordinal).array()
    }

    companion object {
        const val HOUR = 3_600_000L
        const val MAX = 4_000_000
        private const val MARK = 0x4C415354
        private const val FOR_GOOD = 36
        private const val ABOUT = FOR_GOOD + 28
        private const val HEAD = ABOUT + 12
    }
}
