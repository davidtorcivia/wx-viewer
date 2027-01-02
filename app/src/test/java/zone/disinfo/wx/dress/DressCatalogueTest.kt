package zone.disinfo.wx.dress

import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackKit

/** The list of dresses, read as strictly as the lists of packs, and the one that the app brings along. */
class DressCatalogueTest {
    private val sha = "ab".repeat(32)

    private fun line(change: JSONObject.() -> Unit = {}): JSONObject = JSONObject().put("place", "nyc").put("kind", "city").put("day", "halloween")
        .put("on", JSONArray("""[{"on": "10-31"}]""")).put("over", sha).put("bytes", 40_000).put("sha256", "cd".repeat(32)).put("version", 2).apply(change)

    private fun read(vararg lines: JSONObject, format: Any = 1, serial: Any? = 1) = DressCatalogue.read(JSONObject().put("format", format).put("serial", serial).put("dresses", JSONArray(lines.toList())).toString())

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
        assertEquals("forty places with thirteen each, and dates for ten years", 520, read(*Array(520) { n -> line { put("place", "place${n / 13}").put("day", "hanukkah${n % 13}").put("on", JSONArray().put(JSONObject().put("dates", JSONArray(List(10) { "${2027 + it}-12-20" })))) } })!!.entries.size)
        assertNull("another format", read(line(), format = 2))
        assertEquals(7L, read(line(), serial = 7)!!.serial)
        for (no in listOf(null, 0, -1, 1.5, "7", 1_000_000_000)) assertNull("the number of the list is $no", read(line(), serial = no))
        assertNull(DressCatalogue.read("""{"format": 1, "serial": 1}"""))
        assertNull(DressCatalogue.read("""{"format": 1, "serial": 1, "dresses": [], }"""))
    }

    /** What is in the repository: every dress is the one of its line, lies over the pack that the app has, and keeps its limit. */
    @Test
    fun theDressesInTheAppAreThoseOfTheList() {
        val folder = File("src/main/assets/dresses")
        val all = checkNotNull(DressCatalogue.read(File(folder, DressCatalogue.FILE).readText())).entries
        assertEquals(all.map { it.file }.toSet() + DressCatalogue.FILE, folder.list().orEmpty().toSet())
        val proof = DressProof()
        assertEquals("they lie over another pack than the app has", emptyList<String>(), all.filter { proof.today(it.over.kind, it.over.place) != it.over.sha256 }.map { it.file })
        for (e in all) {
            val bytes = File(folder, e.file).readBytes()
            assertEquals(e.file, e.bytes, bytes.size)
            assertEquals(e.file, e.sha256, PackKit.sha(bytes))
            assertTrue("${e.file}: ${e.bytes}", e.bytes <= if (e.over.kind == DressKind.City) 100_000 else 120_000)
        }
        assertTrue(all.sumOf { it.bytes.toLong() } <= 16_000_000)
        assertEquals("two of one place at the same hour", emptyList<String>(), bothWorn(all))
    }

    /** Every one of them, over the pack of the app and to its last block, with the readers that open it on a phone. */
    @Test
    fun theAppOpensEveryDressOfItsList() {
        val folder = File("src/main/assets/dresses")
        val proof = DressProof()
        val all = checkNotNull(DressCatalogue.read(File(folder, DressCatalogue.FILE).readText())).entries
        assertEquals(emptyList<String>(), all.mapNotNull { e ->
            val bytes = File(folder, e.file).readBytes()
            val day = DressHead.read(bytes).opt("day")
            (proof.wrong(bytes, e.over) ?: "it is for $day".takeIf { day != e.day })?.let { "${e.file}: $it" }
        })
    }

    /** Which two over the same pack would be worn at the same hour in ten years, and when first. The app has no rule for who gives way: whoever makes them strikes the date. */
    private fun bothWorn(all: List<DressEntry>): List<String> {
        val from = LocalDate.of(2027, 1, 1).atStartOfDay()
        val until = LocalDate.of(2037, 1, 1).atStartOfDay()
        return all.groupBy { it.over }.values.flatMap { worn ->
            val spans = worn.map { it.name to it.days.spans(from, until) }
            spans.flatMapIndexed { i, (one, mine) ->
                spans.drop(i + 1).mapNotNull { (other, theirs) ->
                    mine.flatMap { a -> theirs.filter { b -> a.from < b.until && b.from < a.until }.map { b -> maxOf(a.from, b.from, from) } }.minOrNull()?.let { "$one $other $it" }
                }
            }
        }
    }

    @Test
    fun twoThatMeetAreFound() {
        fun both(one: String, other: String, place: String = "nyc") = bothWorn(read(line { put("on", JSONArray(one)) }, line { put("day", "christmas").put("on", JSONArray(other)).put("place", place) })!!.entries)
        assertEquals(listOf("nyc-halloween nyc-christmas 2027-12-25T16:00"), both("""[{"on": "12-24"}, {"on": "12-25"}]""", """[{"dates": ["2027-12-25"], "from": 16}]"""))
        assertEquals("past midnight", listOf("nyc-halloween nyc-christmas 2027-01-01T00:00"), both("""[{"on": "12-31", "from": 18, "to": 3}]""", """[{"on": "01-01"}]"""))
        assertEquals("they touch", emptyList<String>(), both("""[{"on": "12-24", "from": 16}]""", """[{"on": "12-25"}]"""))
        assertEquals("they touch in the night", emptyList<String>(), both("""[{"on": "07-04", "from": 20, "to": 2}]""", """[{"on": "07-05", "from": 2}]"""))
        assertEquals("another place", emptyList<String>(), both("""[{"on": "12-25"}]""", """[{"on": "12-25"}]""", "boston"))
    }
}
