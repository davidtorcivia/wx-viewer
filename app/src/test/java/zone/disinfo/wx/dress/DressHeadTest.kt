package zone.disinfo.wx.dress

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.word
import zone.disinfo.wx.sheet.press.SheetKit

/**
 * Lays dresses open for scripts/places/add: with PLACE_DRESS=<a file with the path of one dress a line> what the head of each says is written to PLACE_PROOF=<file>, by its name, and what the app has against it
 * ([DressProof]). However many there are, it is one run. Without the two it holds itself against dresses made by hand and the finished ones of these tests.
 */
class DressHeadTest {
    private val proof = DressProof()

    private fun told(file: File): JSONObject {
        val bytes = file.readBytes()
        val all = try {
            DressHead.read(bytes)
        } catch (e: Exception) {
            return JSONObject().put("wrong", "${e.message}")
        }
        // What fills the rest of the table says nothing to the tool.
        val told = JSONObject().put("head", JSONObject().apply { for (k in listOf("kind", "day", "on", "over", "version", "licence")) if (all.has(k)) put(k, all.get(k)) })
        // Over a pack that the app has not got it cannot be opened: of that the tool speaks itself.
        val base = all.optJSONObject("over")?.word("sha256")?.let(proof::base) ?: return told
        val days = all.optJSONArray("on")
        return told.put("wrong", proof.wrong(bytes, base) ?: if (days != null && DressDays.read(days) == null) "the app does not read its days" else return told)
    }

    @Test
    fun theHeadSaysWhatItLiesOverAndWhenAndTheAppOpensTheRest() {
        System.getenv("PLACE_DRESS")?.let { list ->
            val all = JSONObject()
            for (f in File(list).readLines().map(::File)) all.put(f.name, told(f))
            return File(checkNotNull(System.getenv("PLACE_PROOF"))).writeText(all.toString())
        }
        fun JSONObject.dress() = put("kind", "dress").put("day", "halloween").put("over", JSONObject().put("id", "toy").put("sha256", "ab".repeat(32)))
        val city = PackKit.pack(PackKit.words("numbers", "ghosts")) { dress() }
        val land = SheetKit().file(JSONObject().dress())
        for (b in listOf(city, land)) assertEquals("halloween over toy", DressHead.read(b).let { "${it["day"]} over ${it.getJSONObject("over")["id"]}" })
        for (b in listOf(city, land)) assertEquals("ab".repeat(32), DressHead.over(b))
        assertNull(DressHead.over("no dress at all, and quite long enough for one".toByteArray()))
    }

    /** Each is broken where its head says nothing of it. */
    @Test
    fun whatTheReadersOfTheAppRefuseIsRefusedHere() {
        val folder = File("src/test/resources/dresses")
        val (city, land) = listOf("augusta-halloween.dress", "lakes-thanksgiving.dress").map { File(folder, it).readBytes() }
        fun base(b: ByteArray) = checkNotNull(proof.base(checkNotNull(DressHead.over(b)))) { "the app has another pack now: put another finished dress in its place" }
        for (b in listOf(city, land)) assertNull(proof.wrong(b, base(b)))
        fun broken(what: String, b: ByteArray, good: ByteArray) = assertNotNull(what, proof.wrong(b, base(good)))

        broken("over another city", city, land)
        broken("bits of the last block", city.copyOf().also { it[it.size - 40] = (it[it.size - 40] + 1).toByte() }, city)
        val last = PackKit.sections(PackKit.table(city)).last { it["type"] == "sheets" }["id"]
        broken("a block that ends too early, with a right checksum", PackKit.spoilt(city) { p, b -> if (p["id"] == last) b.copyOf(6) else b }, city)
        broken("somebody of another width", PackKit.spoilt(city) { p, b ->
            if (p["id"] == last) p.getJSONArray("sheets").let { s -> for (i in 0 until s.length()) s.getJSONObject(i).run { put("w", getInt("w") + 1) } }
            b
        }, city)
        broken("half a picture", land.copyOf(land.size - 300), land)
        broken("a picture of other dots than are told", land.copyOf().also { b ->
            val at = String(b, Charsets.ISO_8859_1).lastIndexOf("RIFF")
            for (i in at + 20 until at + 30) b[i] = (b[i] + 1).toByte()
        }, land)
    }
}
