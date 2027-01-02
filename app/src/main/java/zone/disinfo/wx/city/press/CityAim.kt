package zone.disinfo.wx.city.press

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import zone.disinfo.wx.city.CityPack

/**
 * Where the camera stands over one page. It looks for its place once, with the first forecast, and stays there as long as the page has the same glass: a new answer brings other words, another number
 * and other people every few minutes, and a city that is laid anew for each of them jumps under the eyes of somebody who does nothing. So a newcomer may come to stand under a letter.
 *
 * In [folder] it keeps where it stood the last time. The next opening begins with the remembered picture of that time, so the camera goes there again unless a better place is worth a jump.
 */
internal class CityAim(private val folder: File? = null) {
    private class Stand(val file: String, val window: PressWindow, val scene: CameraScene, val placed: Placed)

    private var stand: Stand? = null

    /** Of [city], whose pack is [sha256]. The [scene], which takes long to ask for, only if the camera must look at it. Not for the main thread. */
    @Synchronized
    fun place(city: String, sha256: String, window: PressWindow, scene: () -> CameraScene): Placed {
        val before = stand?.takeIf { it.file == sha256 }
        if (before != null && before.window.says(window)) return before.placed
        if (before != null && before.window.isSameGlass(window)) {
            // The words have grown over their room: the number gives way, not the picture.
            return PageLayout.place(window, before.scene, before.placed.look.run { PageCamera.Look(scale, x0, y0, slide, null, lost, cost) }).also {
                stand = Stand(sha256, window, before.scene, it)
                // The next opening may know from the start what made this one grow, and is to lie here too.
                keep(city, Kept(sha256, window, it.look))
            }
        }
        val seen = scene()
        var placed = PageLayout.place(window, seen)
        val last = lately(city).find { it.sha256 == sha256 && it.window.says(window) }?.look
        if (last != null && !last.isAt(placed.look)) PageLayout.place(window, seen, last).let { if (it.look.cost <= placed.look.cost + WORTH) placed = it }
        stand = Stand(sha256, window, seen, placed)
        if (last == null || !last.isAt(placed.look)) keep(city, Kept(sha256, window, placed.look))
        return placed
    }

    private fun PressWindow.says(o: PressWindow) = isSameGlass(o) && words == o.words && numberWidth == o.numberWidth && numberHeight == o.numberHeight

    private fun PressWindow.isSameGlass(o: PressWindow) = width == o.width && height == o.height && dots == o.dots && foot == o.foot && names == o.names && (words > 0) == (o.words > 0)

    private fun PageCamera.Look.isAt(o: PageCamera.Look) = numbers().contentEquals(o.numbers())

    /** Where picture and number are; a number of no size is none. */
    private fun PageCamera.Look.numbers() = doubleArrayOf(scale, x0, y0, slide, number?.left ?: 0.0, number?.top ?: 0.0, number?.size ?: 0.0)

    /* ---------------------------------------------------------------- the last time */

    private class Kept(val sha256: String, val window: PressWindow, val look: PageCamera.Look)

    private fun file(city: String) = folder?.takeIf { CityPack.isCityName(city) }?.let { File(it, "$city.aim") }

    /** The newest first; none if they cannot be read, and then nothing is lost but a place. */
    private fun lately(city: String): List<Kept> = try {
        file(city)?.takeIf { it.length() in 1..MAX }?.let { file ->
            val bytes = file.readBytes()
            DataInputStream(bytes.inputStream()).use {
                if (it.readInt() != MARK || it.readLong() != crc(bytes)) throw IOException("not a place")
                List(it.readInt().coerceIn(0, MOST)) { _ ->
                    val sha256 = it.readUTF()
                    val n = DoubleArray(15) { _ -> it.readDouble() }
                    if (n.any { v -> v.isNaN() || v.isInfinite() } || n[8] <= 0) throw IOException("no place")
                    Kept(sha256, PressWindow(n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7]), PageCamera.Look(n[8], n[9], n[10], n[11], if (n[14] > 0) PageCamera.NumberAt(n[12], n[13], n[14]) else null, emptyList(), 0.0))
                }
            }
        }
    } catch (_: IOException) {
        null
    }.orEmpty()

    private fun keep(city: String, newest: Kept) {
        val file = file(city) ?: return
        val bytes = ByteArrayOutputStream()
        val all = (listOf(newest) + lately(city).filter { it.sha256 == newest.sha256 && !it.window.says(newest.window) }).take(MOST)
        DataOutputStream(bytes).run {
            writeInt(MARK)
            writeLong(0)
            writeInt(all.size)
            for (k in all) {
                writeUTF(k.sha256)
                for (v in k.window.run { doubleArrayOf(width, height, dots, words, names, foot, numberWidth, numberHeight) } + k.look.numbers()) writeDouble(v)
            }
        }
        try {
            file.parentFile?.mkdirs()
            file.replace(bytes.toByteArray().also { ByteBuffer.wrap(it).putLong(Int.SIZE_BYTES, crc(it)) })
        } catch (_: IOException) {
            // The next opening looks for its place by itself.
        }
    }

    /** Of all that stands behind it. */
    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes, HEAD, bytes.size - HEAD) }.value

    private companion object {
        const val HEAD = Int.SIZE_BYTES + Long.SIZE_BYTES
        const val MARK = 0x41494D31
        const val MAX = 4096L
        /** Glasses of one city that are remembered: upright, on its side, and a few shares of a glass. */
        const val MOST = 6
        /** By so much a place must be better before the picture goes there over the remembered one: a few dp of framing are not, a person's head under the words is. */
        const val WORTH = 4.0
    }
}
