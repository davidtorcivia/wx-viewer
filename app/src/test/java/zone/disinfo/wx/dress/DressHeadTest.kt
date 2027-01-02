package zone.disinfo.wx.dress

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.sheet.press.SheetKit

/**
 * Lays the head of a dress open for scripts/places/add: with PLACE_DRESS=<files, put together as a path> what stands there is written to PLACE_PROOF=<file>, by the name of each. Without them it holds
 * itself against two made by hand. What is behind the head only the presses can read.
 */
class DressHeadTest {
    private fun head(bytes: ByteArray): JSONObject {
        val isLand = bytes.size >= 16 && String(bytes, 0, 8, Charsets.ISO_8859_1) == "WXSHEETS"
        val text = if (isLand) String(bytes, 16, ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)) else {
            require(bytes.size >= 32 && bytes[1] == 'C'.code.toByte() && bytes[2] == 'T'.code.toByte()) { "neither a city's nor a land's" }
            CityPack.tableOf(bytes)
        }
        return requireNotNull(PlainJson.read(text)) { "its table makes no sense" }
    }

    @Test
    fun theHeadSaysWhatItLiesOverAndWhen() {
        val files = System.getenv("PLACE_DRESS")?.split(File.pathSeparator)?.map(::File)
        if (files != null) {
            val told = JSONObject()
            for (f in files) told.put(f.name, try {
                // What fills the rest of the table says nothing to the tool.
                val all = head(f.readBytes())
                JSONObject().put("head", JSONObject().apply { for (k in listOf("kind", "day", "on", "over", "version", "licence")) if (all.has(k)) put(k, all.get(k)) })
            } catch (e: Exception) {
                JSONObject().put("wrong", "${e.message}")
            })
            return File(checkNotNull(System.getenv("PLACE_PROOF"))).writeText(told.toString())
        }
        fun JSONObject.dress() = put("kind", "dress").put("day", "halloween").put("over", JSONObject().put("id", "toy"))
        val city = PackKit.pack(PackKit.words("numbers", "ghosts")) { dress() }
        val land = SheetKit().file(JSONObject().dress())
        for (b in listOf(city, land)) assertEquals("halloween over toy", head(b).let { "${it["day"]} over ${it.getJSONObject("over")["id"]}" })
    }
}
