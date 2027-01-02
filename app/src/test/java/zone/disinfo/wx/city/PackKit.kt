package zone.disinfo.wx.city

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import org.json.JSONArray
import org.json.JSONObject

/** Writes packs for the tests: real ones with another table, and small ones of their own. */
internal object PackKit {
    val assets = File("src/main/assets/cities")
    val catalogue by lazy { checkNotNull(CityCatalogue.read(File(assets, "catalogue.json").readText())) }
    /** All that the app has: a new one is held by every test that goes through them. */
    val cities by lazy { catalogue.entries.map { it.city } }

    fun file(city: String): ByteArray = File(assets, "$city.pack").readBytes()

    fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The other half of [PlaneCoder.PackedBits]: the reader itself runs over [data], and is told what it should find. */
    fun squeeze(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var low = 0L
        var high = 0xffffffffL
        var n = 0
        PlaneCoder.bytes({ p ->
            val bit = data[n shr 3].toInt() shr (7 - (n and 7)) and 1
            n++
            val range = high - low
            val middle = low + (range ushr 16) * p + ((range and 65535) * p ushr 16)
            if (bit == 1) high = middle else low = middle + 1
            while (low xor high and 0xff000000L == 0L) {
                out.write((high ushr 24).toInt())
                low = low shl 8 and 0xffffffffL
                high = high shl 8 and 0xffffffffL or 255
            }
            bit
        }, PlaneCoder.Learnt.forBytes(), ByteArray(data.size))
        for (shift in listOf(24, 16, 8, 0)) out.write((low ushr shift).toInt())
        return out.toByteArray()
    }

    private fun number(b: ByteArray, at: Int) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(at)

    fun crc(b: ByteArray, from: Int = 0, to: Int = b.size): Long = CRC32().apply { update(b, from, to - from) }.value

    /** The first lines changed, with a right checksum. */
    fun head(b: ByteArray, change: (ByteBuffer) -> Unit): ByteArray = b.copyOf().also {
        val head = ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN)
        change(head)
        head.putInt(28, crc(it, 0, 28).toInt())
    }

    /** A whole file of a table and its parts, with right checksums and lengths. */
    fun file(table: String, body: ByteArray): ByteArray {
        val raw = table.toByteArray()
        val packed = squeeze(raw)
        val out = ByteArray(32 + packed.size + body.size)
        packed.copyInto(out, 32)
        body.copyInto(out, 32 + packed.size)
        return head(out) {
            it.put(byteArrayOf(0x89.toByte(), 0x43, 0x54, 0x59, 0x0D, 0x0A, 0x1A, 0x0A))
            it.putShort(8, 1).putInt(12, packed.size).putInt(16, raw.size).putInt(20, out.size).putInt(24, crc(packed).toInt())
        }
    }

    fun body(b: ByteArray): ByteArray = b.copyOfRange(32 + number(b, 12), b.size)

    /** The file that this thread unpacked last, and the words of its table: one test spoils the same table fifty times, and unpacking is what takes long. */
    private val last = ThreadLocal<Pair<ByteArray, String>>()

    fun table(b: ByteArray): JSONObject {
        val known = last.get()?.takeIf { it.first === b } ?: run {
            val raw = ByteArray(number(b, 16))
            PlaneCoder.bytes(PlaneCoder.PackedBits(b, 32, 32 + number(b, 12)), PlaneCoder.Learnt.forBytes(), raw)
            (b to String(raw)).also(last::set)
        }
        return JSONObject(known.second)
    }

    fun sections(table: JSONObject): List<JSONObject> = table.getJSONArray("sections").let { List(it.length(), it::getJSONObject) }

    /** The blocks that lie in this part of a table. */
    fun blocks(part: JSONObject): Set<String> = part.optJSONArray("sheets")?.let { s -> List(s.length()) { s.getJSONObject(it).getString("n").substringBefore('/') } }.orEmpty().toSet()

    /** The same pack with other parts in it: [change] is given the line of each and its bytes. Lengths and checksums are right again, as they are when somebody has built a broken one with a whole kit. */
    fun spoilt(file: ByteArray, change: (JSONObject, ByteArray) -> ByteArray): ByteArray {
        val (table, body) = table(file) to body(file)
        var all = ByteArray(0)
        for (p in sections(table)) {
            val bytes = change(p, body.copyOfRange(p.getInt("at"), p.getInt("at") + p.getInt("len")))
            p.put("at", all.size).put("len", bytes.size).put("crc", crc(bytes))
            all += bytes
        }
        return file(table.toString(), all)
    }

    class Piece(val id: String, val type: String, val bytes: ByteArray, val more: JSONObject.() -> Unit = {})

    fun words(id: String, text: String) = Piece(id, "text", squeeze(text.toByteArray())) { put("n", text.toByteArray().size) }

    /** A small sound pack of [pieces]; [change] may spoil its table. */
    fun pack(vararg pieces: Piece, city: String = "toy", version: Int = 1, change: JSONObject.() -> Unit = {}): ByteArray {
        var at = 0
        val parts = JSONArray()
        for (p in pieces) {
            parts.put(JSONObject().put("id", p.id).put("type", p.type).put("must", 1).put("at", at).put("len", p.bytes.size).put("crc", crc(p.bytes)).apply(p.more))
            at += p.bytes.size
        }
        val table = JSONObject().put("city", city).put("name", "Toy").put("kind", "toy").put("engine", 1).put("version", version)
            .put("licence", JSONArray().put(JSONObject().put("what", "drawing").put("licence", "ours"))).put("sections", parts).apply(change)
        return file(table.toString(), pieces.fold(ByteArray(0)) { all, p -> all + p.bytes })
    }

    /** The first lines of a lossy WebP picture of this size, and nothing behind them. */
    fun webp(w: Int, h: Int): ByteArray = ByteArray(40).also {
        "RIFF    WEBPVP8 ".toByteArray().copyInto(it)
        byteArrayOf(0x9d.toByte(), 1, 0x2a, w.toByte(), (w shr 8).toByte(), h.toByte(), (h shr 8).toByte()).copyInto(it, 23)
    }
}
