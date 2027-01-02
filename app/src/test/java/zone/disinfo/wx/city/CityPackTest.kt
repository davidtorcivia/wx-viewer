package zone.disinfo.wx.city

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The reader finds the dots that the kit packed, and refuses every other file by name, without a crash. */
class CityPackTest {
    private fun refused(what: String, vararg why: Refusal, work: () -> Unit) {
        try {
            work()
        } catch (e: PackRefused) {
            assertTrue("$what: $e", e.why in why)
            return
        }
        fail("$what was taken")
    }

    private fun refused(what: String, bytes: ByteArray, vararg why: Refusal) = refused(what, *why) { CityPack.open(bytes) }

    private fun JSONObject.part(at: Int) = getJSONArray("sections").getJSONObject(at)
    private fun JSONObject.parts() = getJSONArray("sections").let { all -> List(all.length()) { all.getJSONObject(it) } }
    private fun JSONObject.sheet(): JSONObject = parts().first { it.getString("type") == "sheets" }.getJSONArray("sheets").getJSONObject(0)
    private fun JSONObject.plane(): JSONObject = sheet().getJSONArray("p").let { p -> (0..2).firstNotNullOf { p.optJSONObject(it) } }

    private fun again(b: ByteArray, tail: ByteArray = ByteArray(0), change: JSONObject.() -> Unit) = PackKit.file(PackKit.table(b).apply(change).toString(), PackKit.body(b) + tail)

    /** One line a part, as scripts/cities/golden.js writes them with the kit's own reader. */
    private fun found(pack: CityPack): Map<String, String> = pack.parts.associate { part ->
        val sha = MessageDigest.getInstance("SHA-256")
        when (part.kind) {
            CityPack.Kind.Text -> sha.update(pack.text(part.id).toByteArray())
            CityPack.Kind.Sheets -> pack.sheets(listOf(part.id), Long.MAX_VALUE) { s ->
                sha.update("${s.name} ${s.width} ${s.height}".toByteArray())
                s.planes.forEachIndexed { k, plane -> plane?.let { sha.update(" $k ".toByteArray()); sha.update(it) } }
            }
            CityPack.Kind.First -> sha.update(pack.first()!!)
            CityPack.Kind.Moods -> sha.update(pack.moods()!!.second)
            CityPack.Kind.Soft -> pack.pictures(part.id) { _, bytes -> sha.update(bytes) }
            CityPack.Kind.Unknown -> fail("unknown part ${part.id}")
        }
        part.id to sha.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun everyPackGivesTheDotsAndWordsThatTheKitPacked() {
        val golden = checkNotNull(javaClass.getResourceAsStream("/cities-golden.txt")).reader().readLines().map { it.split(' ') }
            .groupBy({ it[0] }) { it[1] to it[2] }
        assertEquals("Run scripts/cities/golden.js", PackKit.cities.toSet(), golden.keys)
        for (city in PackKit.cities) {
            val start = System.nanoTime()
            val pack = CityPack.open(PackKit.file(city))
            assertEquals(city, pack.city)
            assertEquals(city, golden.getValue(city).toMap(), found(pack))
            println("$city ${(System.nanoTime() - start) / 1_000_000} ms, needs ${pack.roomFor(pack.parts.filter { it.kind == CityPack.Kind.Sheets }.map { it.id }) shr 20} MB")
        }
    }

    /* Other files. Each case that needs only the table is tried on every real pack. */

    @Test
    fun filesThatAreCutForeignOrDamagedAreRefused() {
        refused("empty", ByteArray(0), Refusal.Short)
        refused("31 bytes", PackKit.file("river").copyOf(31), Refusal.Short)
        refused("a web page", "<!doctype html><title>404</title>".padEnd(200).toByteArray(), Refusal.Magic)
        for (city in PackKit.cities) {
            val b = PackKit.file(city)
            for (n in listOf(32, 100, 1500, b.size / 2, b.size - 1)) refused("$city cut at $n", b.copyOf(n), Refusal.Length, Refusal.Head)
            refused("$city and 7 bytes", b.copyOf(b.size + 7), Refusal.Length)
            for (i in 0 until 32) refused("$city, byte $i", b.copyOf().also { it[i] = (it[i].toInt() xor (1 shl (i and 7))).toByte() }, Refusal.Magic, Refusal.Head)
            val table = b.size - PackKit.body(b).size - 32
            for (i in 0 until 40) refused("$city, table", b.copyOf().also { val at = 32 + i * 7919 % table; it[at] = (it[at].toInt() xor (1 shl (i and 7))).toByte() }, Refusal.Head)
        }
    }

    @Test
    fun oneWrongBitInAPartSpoilsThisPartAlone() {
        for (city in PackKit.cities) {
            val b = PackKit.file(city)
            val body = b.size - PackKit.body(b).size
            for (bad in CityPack.open(b).parts) {
                val pack = CityPack.open(b.copyOf().also { val at = body + bad.at + bad.size / 2; it[at] = (it[at].toInt() xor 4).toByte() })
                fun read(p: CityPack.Part) = when (p.kind) {
                    CityPack.Kind.Text -> pack.text(p.id).length
                    CityPack.Kind.Sheets -> pack.sheets(listOf(p.id), Long.MAX_VALUE) {}
                    CityPack.Kind.First -> pack.first()
                    CityPack.Kind.Moods -> pack.moods()
                    CityPack.Kind.Soft -> pack.pictures(p.id) { _, _ -> }
                    CityPack.Kind.Unknown -> fail()
                }
                refused("$city ${bad.id}", Refusal.Damaged) { read(bad) }
                pack.parts.filter { it.id != bad.id && it.kind != CityPack.Kind.Sheets && it.kind != CityPack.Kind.Text }.forEach(::read)
            }
        }
    }

    @Test
    fun laterFormatsAndEnginesAreRefusedAndLaterMinorOnesRead() {
        val b = PackKit.file("river")
        refused("format 2", PackKit.head(b) { it.putShort(8, 2) }, Refusal.Version)
        assertEquals("river", CityPack.open(PackKit.head(b) { it.putShort(10, 9) }).city)
        refused("engine 99", again(b) { put("engine", 99) }, Refusal.Engine)
        refused("no engine", again(b) { remove("engine") }, Refusal.Head)
        refused("a huge table", PackKit.head(b) { it.putInt(16, -294_967_296) }, Refusal.Head)
        refused("a long table", PackKit.head(b) { it.putInt(12, 96 * 1024 + 1) }, Refusal.Head)
        refused("another length", PackKit.head(b) { it.putInt(20, 99) }, Refusal.Length)
        val much = ByteArray(CityPack.MAX_FILE + 1)
        b.copyInto(much)
        refused("too big", PackKit.head(much) { it.putInt(20, much.size) }, Refusal.Big)
    }

    @Test
    fun aTableThatTellsNonsenseIsRefused() {
        val more = byteArrayOf(1, 2, 3, 4)
        fun plus(b: ByteArray, must: Int) = again(b, more) {
            val e = parts().last()
            getJSONArray("sections").put(JSONObject().put("id", "smell").put("type", "smell").put("must", must).put("at", e.getInt("at") + e.getInt("len")).put("len", 4).put("crc", PackKit.crc(more)))
        }
        // Some fifty tables a city, each packed anew: several cities at once. This needs little memory, unlike the tests that grow pictures.
        PackKit.cities.parallelStream().forEach { city ->
            val b = PackKit.file(city)
            assertEquals("the same table again", city, CityPack.open(again(b) {}).city)
            fun no(what: String, vararg why: Refusal, change: JSONObject.() -> Unit) = refused("$city: $what", again(b, change = change), *why)
            fun table(what: String, change: JSONObject.() -> Unit) = no(what, Refusal.Table, change = change)
            no("no licence", Refusal.Licence) { put("licence", JSONArray()) }
            no("licence without words", Refusal.Licence) { put("licence", JSONArray().put(JSONObject().put("what", "all"))) }
            no("another name", Refusal.Head) { put("city", "../x") }
            no("a number as name", Refusal.Head) { put("city", 7) }
            no("parts of another kind", Refusal.Head) { put("sections", JSONArray().put(1)) }
            no("too many parts", Refusal.Head) { put("sections", JSONArray(List(65) { JSONObject() })) }
            assertEquals(city, CityPack.open(plus(b, 0)).city)
            refused("$city: an unknown part that must be known", plus(b, 1), Refusal.Newer)
            assertEquals("unknown fields", city, CityPack.open(again(b) { put("later", JSONObject().put("a", 1)); part(0).put("later", 1) }).city)
            table("60000 wide") { sheet().put("w", 60000) }
            table("-1 high") { sheet().put("h", -1) }
            table("half a dot") { sheet().put("h", 10.5) }
            table("a size in words") { sheet().put("w", "400") }
            no("too many dots", Refusal.Big) { for (p in parts()) p.optJSONArray("sheets")?.let { s -> for (i in 0 until s.length()) s.getJSONObject(i).put("w", 4096).put("h", 4096) } }
            table("two parts of one name") { part(1).put("id", part(0).getString("id")) }
            table("over the end") { parts().last().let { it.put("len", it.getInt("len") + 1000) } }
            table("a hole") { part(2).put("at", part(2).getInt("at") + 3) }
            table("a negative length") { part(1).put("len", -5) }
            no("bytes nobody owns", Refusal.Length) { getJSONArray("sections").let { it.remove(it.length() - 1) } }
            table("a text of 1 GB") { parts().first { it.getString("type") == "text" }.put("n", 1_000_000_000) }
            table("tones out of order") { plane().put("v", JSONArray(listOf(0, 9, 8))) }
            table("no tone for nothing") { plane().put("v", JSONArray(listOf(1, 2))) }
            table("257 tones") { plane().put("v", JSONArray((0..256).toList())) }
            table("learns from nowhere") { plane().put("t", 8) }
            table("a kind of its own") { plane().put("k", 16) }
            table("builds on what is not there") { plane().put("r", JSONArray().put("nothing:0")) }
            table("builds on itself") { sheet().let { s -> plane().put("r", JSONArray().put("${s.getString("n")}:${(0..2).first { s.getJSONArray("p").optJSONObject(it) != null }}")) } }
            table("five to build on") { plane().put("r", JSONArray(List(5) { "a:0" })) }
            table("a mask that is not there") { plane().put("m", "nothing:1") }
            table("two sheets of one name") { parts().first { it.getString("type") == "sheets" }.getJSONArray("sheets").let { it.getJSONObject(1).put("n", it.getJSONObject(0).getString("n")) } }
            for ((x, y, w, h) in listOf(listOf(4000, 0, 200, 1), listOf(0, 4000, 1, 200), listOf(-1, 0, 1, 1), listOf(0, 0, 0, 1), listOf(0, 0, 1, 0)))
                table("a box outside its sheet") { plane().put("b", JSONArray(listOf(x, y, w, h))) }
            table("a box of three numbers") { plane().put("b", JSONArray(listOf(0, 0, 1))) }
            table("a box of five numbers") { plane().put("b", JSONArray(listOf(0, 0, 1, 1, 1))) }
            table("a box in words") { plane().put("b", "all") }
            table("another order") { parts().first { it.getString("type") == "sheets" }.put("order", JSONArray(listOf(0, 1, 2))) }
            // A pack of the kit has finished looks in their place.
            if (PackKit.table(b).parts().none { it.getString("type") == "moods" }) {
                assertEquals(city, "kit", CityPack.open(b).kind)
                return@forEach
            }
            fun JSONObject.moods() = parts().first { it.getString("type") == "moods" }
            fun mood(what: String, one: List<Any>) = table(what) { moods().put("list", JSONArray().put(JSONArray(one))) }
            mood("a mood at 99 o'clock", listOf("clear", 99))
            mood("a mood before midnight", listOf("clear", -1))
            mood("a mood without a clock", listOf("clear"))
            mood("a mood without a weather", listOf(7, 7))
            table("no list of moods") { moods().remove("list") }
            table("an empty list of moods") { moods().put("list", JSONArray()) }
            table("65 moods") { moods().put("list", JSONArray(List(65) { JSONArray(listOf("clear", 1)) })) }
            table("moods 65 wide") { moods().put("w", 65) }
        }
    }

    /** The parts of a real pack, put together again after [change] has seen the text of each part of words. */
    private fun rebuilt(b: ByteArray, change: (String, String) -> String): ByteArray {
        val pack = CityPack.open(b)
        val body = PackKit.body(b)
        val old = PackKit.table(b)
        val pieces = old.parts().map { o ->
            val id = o.getString("id")
            val text = if (o.getString("type") == "text") pack.text(id) else null
            val new = text?.let { change(id, it) }
            if (text != new) PackKit.words(id, new!!)
            else PackKit.Piece(id, o.getString("type"), body.copyOfRange(o.getInt("at"), o.getInt("at") + o.getInt("len"))) {
                for (key in o.keys()) if (key !in listOf("at", "len", "crc")) put(key, o.get(key))
            }
        }
        return PackKit.pack(*pieces.toTypedArray(), city = old.getString("city"))
    }

    @Test
    fun singleDotsAreLaidInAfterGrowingAndStayInsideTheirSheet() {
        val b = PackKit.file("river")
        fun planes(b: ByteArray) = HashMap<String, ByteArray>().also { all ->
            CityPack.open(b).sheets(listOf("sheets/place"), Long.MAX_VALUE) { s -> s.planes.forEachIndexed { k, p -> if (p != null) all["${s.name}:$k"] = p } }
        }
        fun with(text: String) = rebuilt(b) { id, old -> if (id == "dots/place") text else old }
        val told = JSONObject(CityPack.open(b).text("dots/place"))
        val right = planes(b)
        val bare = planes(with("{}"))
        val sheets = CityPack.open(b).parts.first { it.id == "sheets/place" }.sheets.associateBy { it.name }
        assertEquals(right.keys, bare.keys)
        var changed = 0
        for ((name, plane) in right) {
            val here = bare.getValue(name).copyOf()
            told.optJSONArray(name)?.let { list ->
                val tones = sheets.getValue(name.substringBeforeLast(':')).planes[name.substringAfterLast(':').toInt()]!!.tones
                var at = -1
                for (i in 0 until list.length() step 2) {
                    at += list.getInt(i)
                    here[at] = tones[list.getInt(i + 1)]
                    changed++
                }
            }
            assertTrue(name, plane.contentEquals(here))
        }
        assertTrue("$changed", changed > 100)
        val name = told.keys().next()
        val size = right.getValue(name).size
        assertEquals("the very last dot", right.keys, planes(with("{\"$name\":[$size,0]}")).keys)
        for (list in listOf("[0,1]", "[-1,1]", "[1]", "[1,1,1]", "[${size + 1},0]", "[$size,0,1,0]", "[1,256]", "[1,-1]", "[1.5,1]", "[\"1\",1]", "[4294967296,0]"))
            refused(list, Refusal.Table) { planes(with("{\"$name\":$list}")) }
        for (text in listOf("[]", "", "{\"$name\":[1,1}", "{'$name':[1,1]}")) refused(text, Refusal.Damaged) { planes(with(text)) }
        assertEquals("a sheet nobody knows", right.keys, planes(with("{\"x:1\":[0,0]}")).keys)
    }

    @Test
    fun boxesHoldEverythingAndAnOlderPackHasNone() {
        for (city in listOf("river", "door")) {
            val b = PackKit.file(city)
            val pack = CityPack.open(b)
            val part = pack.parts.filter { it.kind == CityPack.Kind.Sheets }.minBy { it.size }
            val plans = part.sheets.associateBy { it.name }
            pack.sheets(listOf(part.id), Long.MAX_VALUE) { s ->
                s.planes.forEachIndexed { k, plane ->
                    val (x, y, w, h) = plans.getValue(s.name).planes[k]?.box ?: return@forEachIndexed assertNull(plane)
                    for (i in plane!!.indices) if (plane[i] != 0.toByte()) assertTrue("${s.name}:$k", i % s.width - x in 0 until w && i / s.width - y in 0 until h)
                }
            }
            val older = CityPack.open(again(b) {
                for (p in parts()) if (p.getString("type") == "moods") p.put("type", "unknown") else if (p.getString("type") == "sheets")
                    for (s in p.getJSONArray("sheets").all<JSONObject>()!!) for (c in 0..2) s.getJSONArray("p").optJSONObject(c)?.remove("b")
            })
            assertNull(older.moods())
            assertTrue(older.parts.flatMap { it.sheets }.flatMap { it.planes }.all { it?.box == null })
        }
    }

    @Test
    fun piecesStayInsideTheirSheetAndAreNoMoreThanOne() {
        val b = PackKit.file("river")
        fun piece(o: JSONObject): JSONArray = o.parts().filter { it.getString("type") == "sheets" }.flatMap { s -> s.getJSONArray("sheets").all<JSONObject>()!! }
            .flatMap { s -> s.getJSONArray("p").let { p -> (0..2).mapNotNull { p.optJSONObject(it) } } }
            .firstNotNullOf { p -> p.optJSONArray("r")?.optJSONObject(0)?.optJSONArray("c") }
        fun with(what: String, c: List<Any>) = refused(what, again(b) { piece(this).put(0, JSONArray(c)) }, Refusal.Table)
        with("over the edge", listOf(4000, 0, 200, 1, 0, 0))
        with("from over the edge", listOf(0, 0, 1, 1, 4095, 4095))
        with("negative", listOf(0, 0, 1, 1, -1, 0))
        with("five numbers", listOf(0, 0, 1, 1, 0))
        refused("the same piece a thousand times", again(b) { piece(this).let { c -> repeat(1000) { c.put(JSONArray(c.getJSONArray(0).toString())) } } }, Refusal.Table)
    }

    @Test
    fun aTableOfNothingButBracketsDoesNotEndTheApp() {
        for (open in listOf("[", "{\"a\":")) refused(open, PackKit.file(open.repeat(150_000), ByteArray(0)), Refusal.Head)
        for (text in listOf("", "null", "7", "[]", "\u0000", "{\"city\"")) refused(text, PackKit.file(text, ByteArray(0)), Refusal.Head)
        assertNull(PlainJson.read("{\"a\":" + "[".repeat(16) + "]".repeat(16) + "}"))
        assertEquals("brackets in words are none", 40, PlainJson.read("{\"a\":\"" + "[".repeat(39) + "\\\"\"}")!!.getString("a").length)
    }

    @Test
    fun noBracketHidesFromTheCount() {
        // 17 are few enough for the parser of these tests: it takes them all, so whoever says no here is the walk before it.
        val sixteen = "[".repeat(16) + "]".repeat(16)
        val fifteen = "[".repeat(15) + "]".repeat(15)
        assertNotNull(PlainJson.read("{\"a\":$fifteen}"))
        for (text in listOf("{\"a\":$sixteen}", "{'\"':$sixteen}", "{\"a\":['\"',$fifteen]}", "{\"a\":'\"',\"b\":$sixteen}")) {
            assertTrue("the parser alone reads $text", runCatching { JSONObject(text).length() }.getOrDefault(0) > 0)
            assertNull(text, PlainJson.read(text))
            assertFalse(text, PlainJson.isStrict(text))
        }
        // Android's own parser also passes over comments and takes words without quotes; that of these tests does not.
        for (text in listOf("{/*\"*/\"a\":$sixteen}", "//\"\n{\"a\":$sixteen}", "{\"a\"#\"\n:$sixteen}", "/*'*/{\"a\":$sixteen}", "{b\":$sixteen}", "{\"a\":[b\",$fifteen]}"))
            assertFalse(text, PlainJson.isStrict(text))
        val many = "[".repeat(400) + "]".repeat(400)
        for (text in listOf("{'\"':$many}", "{\"a\":$many}", "{b\":$many}", "{#\"\n\"a\":$many}")) assertFalse(PlainJson.isStrict(text))
        refused("a table that hides them", PackKit.file("{'\"':$many}", ByteArray(0)), Refusal.Head)
        assertNull("nor in a catalogue", CityCatalogue.read("{\"format\":1,\"cities\":[],'\"':$many}"))
    }

    @Test
    fun onlyStrictJsonIsRead() {
        for (text in listOf(
            "{}", " { } ", "[ ]", "{\"a\":[1,-2.5e-3,0,0.5,1E+9],\"b\":{\"c\":null,\"d\":true,\"e\":false}}\n", "\"\\u00e9\\n\\\\\\\"\"", "{\"a\":\"/#'\"}", "{\"\u00e9\":\"\u2028\"}",
        )) assertTrue(text, PlainJson.isStrict(text))
        for (text in listOf(
            "", " ", "{", "}", "[1,]", "[,1]", "[1 2]", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{a:1}", "{'a':1}", "{\"a\":'b'}", "{\"a\"=1}", "{\"a\"=>1}", "{\"a\":1;\"b\":2}", "[1]]", "{} {}", "{}x",
            "[01]", "[+1]", "[.5]", "[1.]", "[1e]", "[-]", "[0x10]", "[NaN]", "[Infinity]", "[True]", "[nul]", "[tru e]", "\"a", "\"a\\\"", "\"\\x\"", "\"\\u12g4\"", "\"\\u12", "\"a\nb\"", "\uFEFF{}", "{\u0000}", "/**/{}",
        )) assertFalse(text, PlainJson.isStrict(text))
        val catalogue = File(PackKit.assets, "catalogue.json").readText().trimEnd()
        assertTrue(PlainJson.isStrict(catalogue))
        for (n in catalogue.indices step 7) assertFalse("$n", PlainJson.isStrict(catalogue.take(n)))
    }

    @Test
    fun rubbishWithARightChecksumEndsInARefusalOrInDots() {
        for (city in listOf("river", "door")) {
            val b = PackKit.file(city)
            val pack = CityPack.open(b)
            val part = pack.parts.filter { it.kind == CityPack.Kind.Sheets }.minBy { it.size }
            val body = PackKit.body(b)
            java.util.Random(7).let { r -> for (i in part.at until part.at + part.size) body[i] = r.nextInt().toByte() }
            val table = PackKit.table(b).apply { parts().first { it.getString("id") == part.id }.put("crc", PackKit.crc(body, part.at, part.at + part.size)) }
            val odd = CityPack.open(PackKit.file(table.toString(), body))
            try {
                odd.sheets(listOf(part.id), Long.MAX_VALUE) { s -> assertTrue(s.planes.all { it == null || it.size == s.width * s.height }) }
            } catch (e: PackRefused) {
                assertEquals(Refusal.Damaged, e.why)
            }
        }
        val text = PackKit.Piece("numbers", "text", ByteArray(4)) { put("n", 500_000) }
        refused("a long text from nothing", Refusal.Damaged) { CityPack.open(PackKit.pack(text)).text("numbers") }
        val noWords = PackKit.Piece("numbers", "text", PackKit.squeeze(byteArrayOf(-1, -2, -3))) { put("n", 3) }
        refused("bytes that are no words", Refusal.Damaged) { CityPack.open(PackKit.pack(noWords)).text("numbers") }
    }

    @Test
    fun picturesAreMeasuredBeforeADecoderSeesThem() {
        fun first(b: ByteArray) = CityPack.open(PackKit.pack(PackKit.Piece("first", "first", b))).first()
        assertEquals(40, first(PackKit.webp(206, 446))!!.size)
        refused("16000 wide", Refusal.Damaged) { first(PackKit.webp(16000, 446)) }
        refused("no picture", Refusal.Damaged) { first(ByteArray(40)) }
        fun soft(w: Int, h: Int, more: JSONObject.() -> Unit = {}) = CityPack.open(
            PackKit.pack(PackKit.Piece("sky", "webp", PackKit.webp(w, h)) { put("sheets", JSONArray().put(JSONObject().put("n", "c").put("w", 412).put("h", 300).put("at", 0).put("len", 40).apply(more))) }),
        )
        fun moods(b: ByteArray) = CityPack.open(PackKit.pack(PackKit.Piece("moods", "moods", b) { put("w", 12).put("h", 26).put("list", JSONArray("[[\"clear\",0],[\"rain\",19.5]]")) })).moods()!!
        assertEquals(listOf("clear" to 0.0, "rain" to 19.5), moods(PackKit.webp(24, 26)).first.map { it.weather to it.clock })
        for ((w, h) in listOf(12 to 26, 24 to 52, 9000 to 26)) refused("moods of another size", Refusal.Damaged) { moods(PackKit.webp(w, h)) }
        assertNull("a pack without moods", CityPack.open(PackKit.pack(PackKit.words("numbers", "1"))).moods())
        var seen = 0
        soft(412, 300).pictures("sky") { p, b -> seen += p.width + b.size }
        soft(412, 600) { put("grey", JSONArray(listOf(0, 1))) }.pictures("sky") { p, _ -> assertEquals(listOf(0, 1), p.grey) }
        assertEquals(452, seen)
        refused("larger than told", Refusal.Damaged) { soft(412, 3000).pictures("sky") { _, _ -> } }
        refused("over the end", Refusal.Table) { soft(412, 300) { put("len", 41) } }
        assertNull("a pack without a first picture", CityPack.open(PackKit.pack(PackKit.words("numbers", "1"))).first())
        assertEquals(206 to 446, CityPack.webpSize(CityPack.open(PackKit.file("river")).first()!!))
    }

    @Test
    fun aPackThatNeedsMoreMemoryThanThereIsIsRefusedBeforeItTakesAny() {
        for (city in PackKit.cities) {
            val pack = CityPack.open(PackKit.file(city))
            val parts = pack.parts.filter { it.kind == CityPack.Kind.Sheets }
            for (p in parts) {
                val need = pack.roomFor(listOf(p.id))
                println("$city ${p.id}${if (p.late) ", late" else ""}: ${need / 1_000_000} MB")
                assertTrue("$city ${p.id} needs $need", need < if (p.late) 110_000_000 else 90_000_000)
                refused("$city ${p.id}", Refusal.Big) { pack.sheets(listOf(p.id), need - 1) { fail("took it") } }
            }
        }
    }

    @Test
    fun lettingGoEndsAReadingThatIsUnderWay() {
        val pack = CityPack.open(PackKit.file("river"))
        val part = pack.parts.first { it.kind == CityPack.Kind.Sheets && it.sheets.size > 3 }
        var got = 0
        refused("a closed pack", Refusal.Closed) { pack.sheets(listOf(part.id), Long.MAX_VALUE) { got++; pack.close() } }
        assertEquals(1, got)
        refused("a closed pack", Refusal.Closed) { pack.text("numbers") }
        refused("a closed pack", Refusal.Closed) { pack.first() }
        val held = CityPack::class.java.getDeclaredField("file").apply { isAccessible = true }
        assertNull("its bytes are free", held.get(pack))
    }

    @Test
    fun partsThatAreNotThereAreMissing() {
        val pack = CityPack.open(PackKit.pack(PackKit.words("numbers", "{}")))
        assertEquals("{}", pack.text("numbers"))
        refused("no such text", Refusal.Missing) { pack.text("sheets/place") }
        refused("a text is no sheet", Refusal.Missing) { pack.sheets(listOf("numbers")) {} }
    }
}
