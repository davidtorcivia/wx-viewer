package zone.disinfo.wx.dress

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.word

/** The first lines of a dress, whichever press it is for. Nothing in them is checked here: the readers of the two presses do that. */
internal object DressHead {
    /** The place of a day in its name. One rule for the list, for the file over a city and for that over a land; scripts/places/places.py has the same. */
    val DAY = Regex("[a-z0-9]{1,24}")

    fun isLand(bytes: ByteArray): Boolean = bytes.size >= 16 && String(bytes, 0, 8, Charsets.ISO_8859_1) == "WXSHEETS"

    fun read(bytes: ByteArray): JSONObject {
        val text = if (isLand(bytes)) String(bytes, 16, ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)) else {
            require(bytes.size >= 32 && bytes[1] == 'C'.code.toByte() && bytes[2] == 'T'.code.toByte()) { "neither a city's nor a land's" }
            CityPack.tableOf(bytes)
        }
        return requireNotNull(PlainJson.read(text)) { "its table makes no sense" }
    }

    /** The checksum of the pack that it was cut for; null if it does not say. */
    fun over(bytes: ByteArray): String? = try {
        read(bytes).optJSONObject("over")?.word("sha256")
    } catch (_: Exception) {
        null
    }
}
