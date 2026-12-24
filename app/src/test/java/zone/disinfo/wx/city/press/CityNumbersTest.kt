package zone.disinfo.wx.city.press

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** The numbers of a pack may come from anywhere: they are read as they are meant, or refused by name. */
class CityNumbersTest {
    private fun refused(what: String, why: Refusal, work: () -> Unit) {
        try {
            work()
        } catch (e: PackRefused) {
            assertEquals("$what, ${e.message}", why, e.why)
            return
        }
        fail("$what was taken")
    }

    private fun changed(change: JSONObject.() -> Unit) = JSONObject(Golden.sample.text).apply(change).toString()

    private fun JSONObject.first(list: String): JSONObject = getJSONArray(list).getJSONObject(0)

    @Test
    fun `a pack without a number the press needs is refused as missing`() {
        val top = listOf("v", "city", "story", "inks", "grades", "lamps", "flats", "figs")
        for (name in top) refused(name, Refusal.Missing) { CityNumbers.read(changed { remove(name) }) }
        for (name in listOf("id", "name", "master", "page", "num", "sunrise", "sunset")) refused("city.$name", Refusal.Missing) { CityNumbers.read(changed { getJSONObject("city").remove(name) }) }
        for (name in listOf("key", "depth", "c")) refused("ink $name", Refusal.Missing) { CityNumbers.read(changed { first("inks").remove(name) }) }
        for (name in listOf("name", "box", "w", "h", "d", "depth", "ids")) refused("flat $name", Refusal.Missing) { CityNumbers.read(changed { first("flats").remove(name) }) }
        for (name in listOf("name", "kind", "box", "w", "h", "d", "poses", "ids")) refused("figure $name", Refusal.Missing) { CityNumbers.read(changed { first("figs").remove(name) }) }
        for (name in listOf("who", "from", "to", "walk")) refused("person $name", Refusal.Missing) { CityNumbers.read(changed { getJSONObject("story").first("people").remove(name) }) }
        refused("null is no number", Refusal.Missing) { CityNumbers.read(changed { getJSONObject("city").put("sunrise", JSONObject.NULL) }) }
    }

    @Test
    fun `numbers that make no sense are refused by name`() {
        fun no(what: String, change: JSONObject.() -> Unit) = refused(what, Refusal.Table) { CityNumbers.read(changed(change)) }
        no("a word for a number") { getJSONObject("city").put("sunrise", "7.2") }
        no("a day that ends before it begins") { getJSONObject("city").put("sunset", 3) }
        no("a colour that is none") { first("inks").put("c", "#12345g") }
        no("a colour of two") { first("inks").put("c", JSONArray(listOf(1, 2))) }
        no("a manner nobody knows") { first("inks").put("as", "gold") }
        no("a weather nobody knows") { getJSONObject("story").put("weather", JSONArray("[[0,\"hail\",0.5]]")) }
        no("weather that goes back") { getJSONObject("story").put("weather", JSONArray("[[3,\"rain\",0.5],[1,\"clear\",0.5]]")) }
        no("an ink that is not there") { first("flats").put("ids", JSONArray(listOf(1, 999))) }
        no("half an ink") { first("flats").put("ids", JSONArray(listOf(1.5))) }
        no("63 inks in a flat") { first("flats").put("ids", JSONArray(List(63) { 1 })) }
        no("17 flats") { getJSONArray("flats").let { f -> while (f.length() < 17) f.put(JSONObject(f.getJSONObject(0).toString()).put("name", "f${f.length()}")) } }
        no("two flats of one name") { getJSONArray("flats").put(JSONObject(first("flats").toString())) }
        no("a box inside out") { first("figs").put("box", JSONArray(listOf(10, 0, -10, 5))) }
        no("a sheet with less room than poses") { first("figs").put("poses", 99) }
        no("a wipe that is not there") { first("inks").put("grade", JSONArray()).put("gr", 9) }
        refused("251 inks", Refusal.Table) { CityNumbers.read(changed { getJSONArray("inks").let { k -> while (k.length() < 251) k.put(k.getJSONObject(0)) } }) }
        refused("another edition", Refusal.Newer) { CityNumbers.read(changed { put("v", 2) }) }
        refused("no JSON", Refusal.Damaged) { CityNumbers.read(Golden.sample.text.dropLast(9)) }
        refused("nothing", Refusal.Damaged) { CityNumbers.read("") }
    }

    /** Every kind of number of both cities, one after the other, turned into nonsense: it is refused or there is a rule for it, and then there is a picture. */
    @Test
    fun `whatever one number says there is a refusal or a picture`() {
        var taken = 0
        var refused = 0
        val known = HashSet<String>()
        // The second city only for what the first has not got.
        for (g in listOf(Golden.sample, Golden.door)) {
            val seen = LinkedHashMap<String, List<Any>>()
            fun walk(v: Any?, path: List<Any>) {
                if (v is JSONObject) v.keys().forEach { walk(v.get(it), path + it) }
                if (v is JSONArray) for (i in 0 until v.length()) walk(v.get(i), path + i)
                if (path.isNotEmpty()) seen.putIfAbsent(path.joinToString(".") { if (it is Int) "#" else "$it" }, path)
            }
            walk(JSONObject(g.text), emptyList())
            seen.keys.removeAll { !known.add(it) }
            for (path in seen.values) for (bad in listOf(JSONObject.NULL, "x", -7, 0, 1e300, 3.5, JSONArray(), JSONObject())) {
                val all = JSONObject(g.text)
                var at: Any = all
                for (p in path.dropLast(1)) at = if (p is Int) (at as JSONArray).get(p) else (at as JSONObject).get(p as String)
                val last = path.last()
                if (last is Int) (at as JSONArray).put(last, bad) else (at as JSONObject).put(last as String, bad)
                val what = "${path.joinToString(".")} = $bad"
                val n = try {
                    CityNumbers.read(all.toString())
                } catch (e: PackRefused) {
                    assertTrue(what, e.why in setOf(Refusal.Missing, Refusal.Table, Refusal.Newer, Refusal.Damaged))
                    refused++
                    continue
                }
                taken++
                val mind = CityMind(n, n.example(), Company.Story)
                val page = PageLayout.place(PressWindow(412.0, 725.0, 2.0, 172.0, 46.0, 605.0, 1.73, 116.0), CameraScene.of(n, n.example(), Company.Story, 1.0)).page
                for (m in listOf(PressMoment(3.0, 100.0, true), PressMoment(9.5), PressMoment(0.0, wish = Wish(Weather.Thunder, 22.0)))) {
                    mind.needs(m)
                    sound(what, mind.frame(m, page))
                }
            }
        }
        println("numbers turned into nonsense: $refused refused, $taken taken")
        assertTrue(refused > 500)
    }

    private fun sound(what: String, p: PressFrame) {
        for (v in listOf(p.palette, p.sky, p.wx1, p.wx2, p.wx3, p.sunp, p.moonp, p.cw, p.lp, p.lq, p.bz, p.kFog, p.kCl, p.fd)) assertTrue(what, v.all { it.isFinite() })
        assertTrue(what, p.figures.all { it.x.isFinite() && it.y.isFinite() && it.bend.isFinite() && it.pose >= 0 })
    }

    @Test
    fun `fields that are new are passed over`() {
        val n = CityNumbers.read(changed { put("scent", "salt"); getJSONObject("city").put("anthem", JSONArray()); first("inks").put("gloss", 3); put("light", JSONObject("{\"aurora\":{\"lo\":1}}")) })
        assertEquals(Golden.sample.numbers.inks.size, n.inks.size)
        assertEquals(0, n.lights.size)
    }

    @Test
    fun `the open air is read if the pack tells it`() {
        assertNull(Golden.sample.numbers.city.air)
        val air = CityNumbers.read(changed { getJSONObject("city").put("air", JSONArray("[-130,48,329,640]")) }).city.air!!
        assertEquals(listOf(-130.0, 48.0, 329.0, 640.0), air.toList())
    }

    @Test
    fun `only packs of the kit are read`() {
        val pack = PackKit.pack(PackKit.words("numbers", Golden.sample.text))
        refused("a toy", Refusal.Engine) { CityNumbers.of(CityPack.open(pack)) }
        val right = PackKit.pack(PackKit.words("numbers", Golden.sample.text)) { put("kind", "kit") }
        assertEquals("sample", CityNumbers.of(CityPack.open(right)).city.id)
        refused("no numbers", Refusal.Missing) { CityNumbers.of(CityPack.open(PackKit.pack(PackKit.words("words", "{}")) { put("kind", "kit") })) }
        refused("one byte off", Refusal.Damaged) { CityNumbers.of(CityPack.open(right.copyOf().also { it[it.size - 30] = (it[it.size - 30] + 1).toByte() })) }
    }
}
