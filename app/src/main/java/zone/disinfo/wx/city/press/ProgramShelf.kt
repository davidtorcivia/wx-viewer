package zone.disinfo.wx.city.press

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * The programs of the press as the chip has compiled them. To compile them takes a phone a second and more before its first living picture, and what comes out is the same every time; so it is
 * kept in [folder], which may be emptied at any time. Whoever is not taken by the chip is compiled anew.
 *
 * What a chip makes of its own bytes nobody can look into. Should it ever fall over them and take the app with it, that is seen at the next starts: each start that takes something from here is
 * counted until its first picture stands, and after [FALLS] of them in a row nothing is taken any more.
 */
internal class ProgramShelf(private val folder: File, /** The system and the app: another one may compile otherwise. */ private val by: String) {
    class Kept(val format: Int, val bytes: ByteArray)

    private val begun = File(folder, "begun")
    private val before = if (begun.isFile) begun.length() else 0L
    private var isCounted = false

    fun key(chip: String, vertex: String, fragment: String): String =
        MessageDigest.getInstance("SHA-256").digest(listOf(by, chip, vertex, fragment).joinToString("\u0000").toByteArray()).joinToString("") { "%02x".format(it) }.take(40)

    @Synchronized
    fun take(key: String): Kept? {
        if (before >= FALLS) return null
        val file = File(folder, key)
        if (!file.isFile) return null
        return try {
            val all = file.readBytes()
            val from = DataInputStream(ByteArrayInputStream(all))
            val format = from.readInt()
            val crc = from.readInt()
            val bytes = all.copyOfRange(HEAD, all.size)
            if (bytes.isEmpty() || crc(bytes) != crc) throw IOException("damaged")
            if (!isCounted) {
                isCounted = true
                begun.appendBytes(ByteArray(1))
            }
            Kept(format, bytes)
        } catch (_: IOException) {
            file.delete()
            null
        } catch (_: IndexOutOfBoundsException) {
            file.delete()
            null
        }
    }

    /** The chip does not take the one of this [key]. */
    fun drop(key: String) {
        File(folder, key).delete()
    }

    fun keep(key: String, kept: Kept) {
        if (kept.bytes.isEmpty() || kept.bytes.size > MAX) return
        folder.mkdirs()
        val out = ByteArrayOutputStream(HEAD + kept.bytes.size)
        DataOutputStream(out).run {
            writeInt(kept.format)
            writeInt(crc(kept.bytes))
            write(kept.bytes)
        }
        val made = File(folder, "$key.new")
        try {
            made.writeBytes(out.toByteArray())
            if (!zone.disinfo.wx.city.CityStore.replaceFile(made, File(folder, key))) throw IOException("cannot be renamed")
        } catch (_: IOException) {
            made.delete()
        }
        folder.listFiles { f -> f != begun }?.sortedByDescending { it.lastModified() }?.drop(MOST)?.forEach { it.delete() }
    }

    /** A picture stands that was printed with them. */
    @Synchronized
    fun stands() {
        if (isCounted) begun.delete()
    }

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value.toInt()

    private companion object {
        const val HEAD = 8
        const val MAX = 8_000_000
        /** Eight programs a city, and four sorts of city. */
        const val MOST = 32
        const val FALLS = 3L
    }
}
