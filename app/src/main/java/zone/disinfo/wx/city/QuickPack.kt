package zone.disinfo.wx.city

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import zone.disinfo.wx.city.press.PlaneBytes

/**
 * What is in a built-in pack, laid open beside it: `<city>.quick`. A pack is made as small as it can be, and to unpack it takes a phone seconds before the first picture. Here the same words and
 * planes are only deflated, which every phone undoes many times quicker than it can show them.
 *
 * It belongs to one pack, by its checksum, and is never more than a short cut: whatever is missing or wrong here is read from the pack. Each piece is read by itself, from any thread, and
 * [open] gives the file from its beginning.
 */
internal class QuickPack private constructor(private val open: () -> InputStream, private val body: Int, private val pieces: Map<String, Piece>) {
    private class Piece(val at: Int, val size: Int, val length: Int, val crc: Int)

    /** The first lines of the pack, as they are read out of it. */
    fun table(): String? = words(TABLE)

    fun text(id: String): String? = words(TEXT + id)

    /** The block [name] as [PlaneBytes] writes it; it has a checksum of its own. */
    fun block(name: String): ByteArray? = pieces[BLOCK + name]?.let(::bytes)

    fun hasBlock(name: String) = BLOCK + name in pieces

    /** The names of the finished pictures, `clear@12`: a weather and a clock. */
    val looks: List<String> get() = pieces.keys.filter { it.startsWith(LOOK) }.map { it.removePrefix(LOOK) }.sorted()

    /** One of them, as WebP. */
    fun look(name: String): ByteArray? = pieces[LOOK + name]?.let { piece -> bytes(piece)?.takeIf { crc(it) == piece.crc } }

    private fun words(name: String): String? {
        val piece = pieces[name] ?: return null
        val packed = bytes(piece) ?: return null
        if (crc(packed) != piece.crc) return null
        val inflater = Inflater(true)
        return try {
            val out = ByteArray(piece.length)
            inflater.setInput(packed)
            var at = 0
            while (at < out.size) at += inflater.inflate(out, at, out.size - at).also { if (it == 0) return null }
            String(out, Charsets.UTF_8)
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun bytes(piece: Piece): ByteArray? = try {
        open().use { file ->
            file.leave(body + piece.at)
            ByteArray(piece.size).also { DataInputStream(file).readFully(it) }
        }
    } catch (_: IOException) {
        null
    }

    companion object {
        const val ENDING = ".quick"
        /** Of the file beside it that holds the finished pictures, in the same form. `scripts/places/looks.js` prints them. */
        const val LOOKS = ".looks"
        private val MARK = "CITYQUIK".toByteArray()
        private const val EDITION = 1
        private const val HEAD = 8 + 4 + 32 + 4 + 4
        private const val MAX_INDEX = 1 shl 16
        private const val MAX_TEXT = 2 shl 20
        private const val MAX_PIECE = 32_000_000
        private const val TABLE = "table"
        private const val TEXT = "text "
        private const val BLOCK = "block "
        private const val LOOK = "look "

        /** Null if there is none, or none for the pack with this checksum. */
        fun of(sha256: String, open: () -> InputStream): QuickPack? = try {
            open().use { file ->
                val b = DataInputStream(file)
                val mark = ByteArray(8).also(b::readFully)
                val edition = b.readInt()
                val sha = ByteArray(32).also(b::readFully)
                val length = b.readInt()
                val crc = b.readInt()
                if (!mark.contentEquals(MARK) || edition != EDITION || !sha.contentEquals(PlaneBytes.raw(sha256)) || length !in 4..MAX_INDEX) return null
                val index = ByteArray(length).also(b::readFully)
                if (crc(index) != crc) return null
                val list = DataInputStream(ByteArrayInputStream(index))
                val pieces = HashMap<String, Piece>()
                repeat(list.readInt()) {
                    val name = list.readUTF()
                    val piece = Piece(list.readInt(), list.readInt(), list.readInt(), list.readInt())
                    if (piece.at < 0 || piece.size !in 0..MAX_PIECE || piece.length !in 0..MAX_TEXT) return null
                    pieces[name] = piece
                }
                QuickPack(open, HEAD + length, pieces)
            }
        } catch (_: IOException) {
            null
        }

        /** The whole file, for the tool that lays a pack open. [blocks]: name, and bytes as [PlaneBytes] writes them. */
        fun write(sha256: String, table: String, texts: Map<String, String>, blocks: List<Pair<String, ByteArray>>): ByteArray {
            val body = ByteArrayOutputStream()
            val index = ByteArrayOutputStream()
            val list = DataOutputStream(index)
            list.writeInt(1 + texts.size + blocks.size)
            fun piece(name: String, bytes: ByteArray, length: Int) {
                list.writeUTF(name)
                for (v in intArrayOf(body.size(), bytes.size, length, crc(bytes))) list.writeInt(v)
                body.write(bytes)
            }
            fun words(name: String, text: String) = text.toByteArray().let { piece(name, deflated(it), it.size) }
            words(TABLE, table)
            for ((id, text) in texts) words(TEXT + id, text)
            for ((name, bytes) in blocks) piece(BLOCK + name, bytes, 0)
            val out = ByteArrayOutputStream()
            DataOutputStream(out).run {
                write(MARK)
                writeInt(EDITION)
                write(PlaneBytes.raw(sha256))
                writeInt(index.size())
                writeInt(crc(index.toByteArray()))
                index.writeTo(this)
                body.writeTo(this)
            }
            return out.toByteArray()
        }

        private fun deflated(bytes: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
            try {
                deflater.setInput(bytes)
                deflater.finish()
                val buffer = ByteArray(1 shl 15)
                val out = ByteArrayOutputStream()
                while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
                return out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        private fun crc(bytes: ByteArray): Int = CRC32().apply { update(bytes) }.value.toInt()

        /** A file in the app or on the disk goes there in one step. */
        private fun InputStream.leave(many: Int) {
            var rest = many.toLong()
            while (rest > 0) {
                val gone = skip(rest)
                if (gone > 0) rest -= gone else if (read() < 0) throw IOException("shorter than it says") else rest--
            }
        }
    }
}
