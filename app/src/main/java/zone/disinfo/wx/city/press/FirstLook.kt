package zone.disinfo.wx.city.press

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import zone.disinfo.wx.city.CityPack

/*
 * What stands on the glass before the press has printed: the last living print of this city, or a small finished picture out of the pack. Pixels are ARGB whole numbers, as an Android Bitmap gives and takes them.
 */

/**
 * The finished pictures of a city: small, of the whole sheet, with nobody in them, a few hours of each weather. For any other light the two that
 * come nearest together are mixed. How near a picture is, its light says by the same rules by which the press prints.
 */
internal class FinishedLooks private constructor(private val lights: List<Light>, /** The picture of this number, unpacked; null if it cannot be. */ private val kept: Int = KEPT, /** The slide at which they are printed. */ val slide: Double = 1.0, private val read: (Int) -> Pixels?) {
    constructor(pictures: List<Pixels>, lights: List<Light>) : this(lights, read = pictures::get) {
        require(pictures.size == lights.size && pictures.isNotEmpty()) { "${pictures.size} pictures, ${lights.size} lights" }
        require(pictures.all { it.width == pictures[0].width && it.height == pictures[0].height }) { "pictures of several sizes" }
    }

    /** A page needs two of them, a wall of days a few more: only those are unpacked, and the last ones stay. */
    private val lately = object : LinkedHashMap<Int, Pixels>(8, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Int, Pixels>) = size > kept
    }

    private fun picture(i: Int): Pixels? = synchronized(lately) { lately[i] ?: read(i)?.also { lately[i] = it } }

    /** Forgets what is unpacked. */
    fun rest() = synchronized(lately) { lately.clear() }

    /** How many there are that can be unpacked. All of them are, one after the other. */
    fun readable(): Int = lights.indices.count { read(it) != null }

    private val signs = lights.map(::signs)

    /** Numbers of two pictures and the share of the second. */
    fun nearest(light: Light): Triple<Int, Int, Double> {
        val want = signs(light)
        var best = Triple(0, 0, 0.0)
        var least = Double.MAX_VALUE
        for (i in signs.indices) for (j in i until signs.size) {
            val a = signs[i]
            val b = signs[j]
            var along = 0.0
            var long = 0.0
            for (k in want.indices) {
                along += (want[k] - a[k]) * (b[k] - a[k])
                long += (b[k] - a[k]) * (b[k] - a[k])
            }
            val t = if (long < 1e-9) 0.0 else clamp(along / long)
            var far = 0.0
            for (k in want.indices) (a[k] + (b[k] - a[k]) * t - want[k]).let { far += it * it }
            // Two weathers in one picture are two kinds of clouds: only if it helps.
            if (lights[i].wish?.weather != lights[j].wish?.weather) far += MIXED * t * (1 - t)
            if (far < least) {
                least = far
                best = Triple(i, j, t)
            }
        }
        return best
    }

    /** Null if none of the two can be read. */
    fun at(light: Light): Pixels? {
        val (i, j, t) = nearest(light)
        if (t < .004) return picture(i)
        if (t > .996) return picture(j)
        val a = picture(i) ?: return picture(j)
        val b = picture(j)?.takeIf { it.width == a.width && it.height == a.height } ?: return a
        val part = (t * 256).toInt()
        return Pixels(a.width, a.height, IntArray(a.dots.size) { k ->
            var c = 255 shl 24
            for (shift in 0..16 step 8) {
                val x = a.dots[k] shr shift and 255
                c = c or (x + (((b.dots[k] shr shift and 255) - x) * part + 128 shr 8) shl shift)
            }
            c
        })
    }

    companion object {
        private const val PART = "looks"
        /** The amount of weather with which they are printed. */
        private const val AMOUNT = .7
        private const val MIXED = .004
        private const val KEPT = 6

        private const val LOW = "~0"
        /** Of the sharp ones only the two of the page stay: five megabytes each. */
        private const val PAIR = 2

        /** `clear@12`: a weather and a clock. `~0` behind it: printed at slide 0, for tall pages of a city whose land goes with the page. */
        private fun wish(name: String): Wish? {
            val weather = Weather.entries.find { it.name.equals(name.substringBefore('@'), ignoreCase = true) } ?: return null
            return Wish(weather, name.substringAfter('@', "").toDoubleOrNull()?.takeIf { it in 0.0..24.0 } ?: return null, AMOUNT)
        }

        /** Those that lie beside a built-in pack, as fine as the glass needs them. Nothing falls in them, and neither sun nor moon hangs there. Null if there are none. */
        fun sharp(pack: CityPack, numbers: CityNumbers, case: PictureCase, /** That of the page. */ slide: Double = 1.0): FinishedLooks? {
            val file = pack.looks ?: return null
            val low = file.looks.filter { it.endsWith(LOW) }
            val isLow = slide < .5 && low.isNotEmpty()
            val all = (if (isLow) low else file.looks - low.toSet()).mapNotNull { name -> wish(name.removeSuffix(LOW))?.let { name to it } }
            if (all.isEmpty()) return null
            val by = CityLight(numbers)
            val hours = numbers.example()
            return FinishedLooks(all.map { (_, wish) -> by.at(hours, 0.0, wish) }, PAIR, if (isLow) 0.0 else 1.0) { i -> file.look(all[i].first)?.let(case::read) }
        }

        /** The small ones in the pack itself. Null if it has none. */
        fun of(pack: CityPack, numbers: CityNumbers, case: PictureCase): FinishedLooks? {
            if (pack.parts.none { it.id == PART }) return null
            val by = CityLight(numbers)
            val hours = numbers.example()
            val files = ArrayList<ByteArray>()
            var size: Pair<Int, Int>? = null
            val lights = ArrayList<Light>()
            pack.pictures(PART) { about, file ->
                val wish = wish(about.name)
                val mine = about.width to about.height
                if (wish != null && mine == (size ?: mine)) {
                    size = mine
                    files += file
                    lights += by.at(hours, 0.0, wish)
                }
            }
            val (w, h) = size ?: return null
            return FinishedLooks(lights) { i -> case.read(files[i])?.takeIf { it.width == w && it.height == h } }
        }

        /** What tells one light from another on the glass, each as strong as it changes a picture. */
        private fun signs(a: Light): DoubleArray {
            val out = ArrayList<Double>(100)
            for (row in 0 until Tone.ROWS) a.tone.sky(row).forEach { out += it * .15 }
            for ((part, much) in PARTS) if (part.colour) a.tone.colour(part).forEach { out += it * much } else out += a.tone[part] * much
            val w = a.air
            out += w.fog * .35
            out += w.lid * .15
            out += w.lie * .35
            out += maxOf(w.rain, w.drizzle * .7) * .06
            out += w.ice * .08
            out += a.house * .12
            out += a.lamp * .08
            out += (a.sun?.let { (it.left - it.right) * (1 - w.lid) } ?: 0.0) * .06
            return out.toDoubleArray()
        }

        private val PARTS = listOf(Tone.Part.lo to .35, Tone.Part.hi to .45, Tone.Part.sat to .12, Tone.Part.ta to 1.0, Tone.Part.tb to 1.0, Tone.Part.cl to .2, Tone.Part.shade to .1)

        /** Where they lie in a window, in dp: left, top, right, bottom. */
        fun place(numbers: CityNumbers, look: PageCamera.Look, /** At which they are printed. */ slide: Double = 1.0): FloatArray {
            // Where the land goes with the page they go with the land: with its nearest flats, of which most is seen.
            val down = if (numbers.city.moves) (numbers.flats.maxByOrNull { abs(it.slide[1]) }?.slide?.get(1) ?: 0.0) * (look.slide - slide) else 0.0
            return FloatArray(4) { ((numbers.city.master[it] - if (it % 2 == 0) look.x0 else look.y0 - down) * look.scale).toFloat() }
        }
    }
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
