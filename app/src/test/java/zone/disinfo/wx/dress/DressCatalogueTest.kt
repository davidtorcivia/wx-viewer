package zone.disinfo.wx.dress

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.sheet.SheetCatalogue

/** The list of dresses, read as strictly as the lists of packs, and the one that the app brings along. */
class DressCatalogueTest {
    private val sha = "ab".repeat(32)

    private fun line(change: JSONObject.() -> Unit = {}): JSONObject = JSONObject().put("place", "nyc").put("kind", "city").put("day", "halloween")
        .put("on", JSONArray("""[{"on": "10-31"}]""")).put("over", sha).put("bytes", 40_000).put("sha256", "cd".repeat(32)).put("version", 2).apply(change)

    private fun read(vararg lines: JSONObject, format: Any = 1) = DressCatalogue.read(JSONObject().put("format", format).put("dresses", JSONArray(lines.toList())).toString())

    @Test
    fun aLineIsReadAndHasTheNamesOfItsFiles() {
        val one = read(line())!!.entries.single()
        assertEquals(DressBase(DressKind.City, "nyc", sha), one.over)
        assertEquals("nyc-halloween.dress", one.file)
        assertEquals("nyc-halloween.2.cdcdcdcdcdcd.dress", one.stored.hosted)
        assertEquals(DressKind.Land, read(line { put("kind", "land").put("place", "rockies") })!!.entries.single().over.kind)
        assertEquals(emptyList<DressEntry>(), read()!!.entries)
        // As everywhere, a word more is no harm.
        assertNotNull(read(line { put("note", "later") }))
    }

    @Test
    fun whatIsHalfRightIsNotTrustedByHalf() {
        val wrong = mapOf<String, JSONObject.() -> Unit>(
            "kind" to { put("kind", "sea") }, "no kind" to { remove("kind") }, "place" to { put("place", "../nyc") }, "a land with a line" to { put("kind", "land").put("place", "new_england") },
            "day" to { put("day", "new-year") }, "no day" to { remove("day") }, "no rule" to { put("on", JSONArray()) }, "a rule that is not known" to { put("on", JSONArray("""[{"moon": 14}]""")) },
            "over" to { put("over", "ab") }, "no over" to { remove("over") }, "bytes" to { put("bytes", 0) }, "too many bytes" to { put("bytes", 1_000_001) }, "bytes as a word" to { put("bytes", "40000") },
            "sha256" to { put("sha256", sha.uppercase()) }, "version" to { put("version", 0) }, "a broken version" to { put("version", 1.5) },
        )
        for ((what, change) in wrong) assertNull(what, read(line { put("day", "christmas") }, line(change)))
        assertNull("twice the same", read(line(), line { put("version", 3) }))
        assertNull("a city and a land under one name", read(line(), line { put("kind", "land") }))
        assertNotNull("another day", read(line(), line { put("day", "christmas") }))
        assertEquals("forty places with twelve each, and dates for ten years", 480, read(*Array(480) { n -> line { put("place", "place${n / 12}").put("day", "hanukkah${n % 12}").put("on", JSONArray().put(JSONObject().put("dates", JSONArray(List(10) { "${2027 + it}-12-20" })))) } })!!.entries.size)
        assertNull("another format", read(line(), format = 2))
        assertNull(DressCatalogue.read("""{"format": 1}"""))
        assertNull(DressCatalogue.read("""{"format": 1, "dresses": [], }"""))
    }

    /** What is in the repository: every dress is the one of its line, lies over the pack that the app has, and keeps its limit. */
    @Test
    fun theDressesInTheAppAreThoseOfTheList() {
        val folder = File("src/main/assets/dresses")
        val all = checkNotNull(DressCatalogue.read(File(folder, DressCatalogue.FILE).readText())).entries
        assertEquals(all.map { it.file }.toSet() + DressCatalogue.FILE, folder.list().orEmpty().toSet())
        val lands = checkNotNull(SheetCatalogue.read(File("src/main/assets/sheets/catalogue.json").readText()))
        for (e in all) {
            val bytes = File(folder, e.file).readBytes()
            assertEquals(e.file, e.bytes, bytes.size)
            assertEquals(e.file, e.sha256, PackKit.sha(bytes))
            assertTrue("${e.file}: ${e.bytes}", e.bytes <= if (e.over.kind == DressKind.City) 100_000 else 120_000)
            assertEquals("${e.file} lies over another pack", if (e.over.kind == DressKind.City) PackKit.catalogue[e.over.place]?.sha256 else lands[e.over.place]?.sha256, e.over.sha256)
        }
        assertTrue(all.sumOf { it.bytes.toLong() } <= 16_000_000)
    }
}
