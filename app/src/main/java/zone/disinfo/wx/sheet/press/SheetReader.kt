package zone.disinfo.wx.sheet.press

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.Grey
import zone.disinfo.wx.dress.DressHead
import zone.disinfo.wx.sheet.SheetFraming
import zone.disinfo.wx.sheet.SheetPack

/**
 * The bytes of `<land>.sheets`, lands/gallery/sheet/FORMAT.md. The only file that knows them: what else a pack holds, it hands to the press in types of its own.
 *
 * Whoever wrote a file is not known, so no number in it is believed: each has its bounds, room is made only for what has been measured, and a picture tells its size before it is unpacked.
 */
internal object SheetReader {
    const val VERSION = 2

    /** Throws [PackRefused] if anything in it is not as it should be; [Refusal.Newer] for a pack that this app is too old for. */
    fun open(file: ByteArray, sha256: String): SheetPack = open(file, sha256, SheetPictures.System)

    fun open(file: ByteArray, sha256: String, pictures: SheetPictures): SheetFile {
        val (table, store) = table(file, FILE)
        if (table.opt("kind") == "dress") wrong("this is a dress, no land")
        val parts = parts(table, file.size - store)
        return SheetFile(file, store, parts, TableReader(parts).land(table), sha256, pictures)
    }

    /** What a day lays [over] a land, FORMAT.md 12. Refused as a land is, and with [Refusal.Checksum] if it was made for another file. */
    fun dress(file: ByteArray, over: SheetFile): Robe {
        val (table, store) = table(file, DRESS)
        if (table.opt("kind") != "dress") wrong("this is no dress")
        val made = table.opt("over") as? JSONObject ?: wrong("a dress for nobody")
        if (made.opt("id") != over.land || made.opt("sha256") != over.sha256) refuse(Refusal.Checksum, "this dress was made for ${made.opt("id")} ${made.opt("sha256")}, not for ${over.land} ${over.sha256}")
        val parts = parts(table, file.size - store)
        return TableReader(over.parts + parts, over.table).robe(table, over.parts.size, parts, store, file)
    }

    /** The head of a file and where its store begins. */
    private fun table(file: ByteArray, most: Int): Pair<JSONObject, Int> {
        if (file.size < HEAD) refuse(Refusal.Short, "${file.size} bytes are no sheets")
        if (file.size > most) refuse(Refusal.Big, "${file.size} bytes, $most at most")
        if (String(file, 0, 8, Charsets.ISO_8859_1) != "WXSHEETS") refuse(Refusal.Magic, "this is no pack of sheets")
        val head = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        val version = head.getInt(8).toLong() and 0xffffffffL
        if (version > VERSION) refuse(Refusal.Newer, "these sheets are of version $version, this app reads $VERSION")
        if (version < VERSION) refuse(Refusal.Version, "these sheets are of version $version, from before the day was the page")
        val length = head.getInt(12).toLong() and 0xffffffffL
        if (length > TABLE || HEAD + length > file.size) refuse(Refusal.Length, "a table of $length bytes")
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file, HEAD, length.toInt())).toString()
        } catch (e: CharacterCodingException) {
            refuse(Refusal.Table, "the table is no text")
        }
        val table = PlainJson.read(text) ?: refuse(Refusal.Table, "the table does not read")
        return table to (HEAD + length.toInt() + 7) / 8 * 8
    }

    private fun parts(table: JSONObject, room: Int): List<Part> {
        val list = table.opt("parts") as? JSONArray ?: wrong("no parts")
        if (list.length() > PARTS) wrong("${list.length()} parts")
        return List(list.length()) { i ->
            val p = list.opt(i) as? JSONObject ?: wrong("part $i")
            fun whole(name: String, least: Int, most: Int) = p.whole(name, least, most, "part $i")
            val at = whole("at", 0, FILE)
            val size = whole("len", 1, FILE)
            if (at % 8 != 0) wrong("part $i begins at $at")
            if (at.toLong() + size > room) refuse(Refusal.Length, "part $i reaches out of the file")
            when (p.opt("as")) {
                "webp", "png" -> Part(at, size, true, whole("w", 1, SIDE), whole("h", 1, SIDE), 0)
                "deflate" -> Part(at, size, false, 0, 0, whole("raw", 1, FILE))
                else -> wrong("part $i is of an unknown kind")
            }
        }
    }

    private fun JSONObject.whole(name: String, least: Int, most: Int, what: String): Int {
        val v = (opt(name) as? Number)?.toDouble() ?: wrong("$what: no $name")
        return v.toInt().takeIf { it.toDouble() == v && it in least..most } ?: wrong("$what: $name is $v")
    }

    internal class Part(val at: Int, val size: Int, val isPicture: Boolean, val width: Int, val height: Int, val raw: Int)

    /** Turns the table into a [SheetLand]. Names and bounds are those of read.js; where that one lets a thing pass that no picture can be printed with, this one does not. */
    private class TableReader(private val parts: List<Part>, private val over: SheetLand? = null) {
        private var width = over?.width ?: 0f
        private var height = over?.height ?: 0f

        fun land(t: JSONObject): SheetLand {
            known(t)
            val size = t.numbers("size", 2, 412.0, 1600.0, "size") ?: wrong("no size")
            width = size[0]
            height = size[1]
            if (width > 1000 || height < 500) wrong("a land of $width x $height")
            val frame = t.opt("frame") as? JSONObject ?: wrong("no frame")
            fun framing(name: String) = (frame.numbers(name, 3, -2000.0, 2000.0, "frame.$name") ?: wrong("no frame.$name")).let {
                if (it[0] !in .5f..1.5f) wrong("frame.$name: ${it[0]}")
                SheetFraming(it[0], it[1], it[2])
            }
            fun picture(name: String) = t.picture(name, name)
            val lights = t.objects("lights", 16, "lights").map(::light)
            if (lights.isEmpty()) wrong("a land without light")
            if (lights.count { it.cuts != null } > 1) wrong("more than one light with cuts")
            val company = t.objects("company", 64, "company").map(::somebody)
            val ids = company.map { it.id }
            if (ids.toSet().size != ids.size) wrong("one of the company is there twice")
            val gust = t.opt("gust") as? JSONObject ?: JSONObject()
            val dir = gust.number("dir", -1.0, 1.0, "gust.dir") ?: 1.0
            if (dir != 1.0 && dir != -1.0) wrong("gust.dir is $dir")
            val gusts = if (gust.isNull("first")) null else gust.arrays("first", 16, "gust.first") { v -> exact(v, 4, 0.0, 1e5, "gust.first").also { if (it[3] !in 20.0..2000.0) wrong("gust.first") } }
                .map { Gust(it[0], it[1], it[2], it[3]) }.ifEmpty { wrong("gust.first") }
            val fall = t.opt("fall") as? JSONObject ?: JSONObject()
            return SheetLand(
                word(t, "land", "land"), width, height, framing("tall"), framing("short"), picture("steps"), picture("steps_tall"), picture("open"), picture("open_tall"), picture("gust_land"), picture("gust_land_tall"),
                picture("glow"), picture("tone"), (t.number("stages", 2.0, 3.0, "stages") ?: 2.0) == 3.0, t.number("back", .3, 1.0, "back"), (t.opt("wet") as? JSONObject)?.let { laid(it, "wet") },
                t.numbers("wetink", 3, 0.0, 1.2, "wetink") ?: floatArrayOf(.74f, .71f, .68f), lights, company, t.objects("shadows", 24, "shadows").map { shadow(it, ids) },
                heaven(t.opt("heaven") as? JSONObject ?: JSONObject()), fall(fall, "rain", .47), fall(fall, "snow", .62), fall(fall, "hail", .2), dir > 0, gusts, gust.opt("still").isSaid(),
                t.objects("seasons", 4, "seasons").map { Season(months(it, "seasons") ?: wrong("seasons without months"), part(it.opt("steps"), "seasons.steps", true), it.picture("steps_tall", "seasons.steps_tall")) },
            )
        }

        private fun known(t: JSONObject) {
            for (need in t.list("need", 100, "need")) if (need !in KNOWN) refuse(Refusal.Newer, "it needs \"$need\", which this app does not know")
        }

        /** `wear` of read.js. [parts] of the land come first, [first] of them. */
        fun robe(t: JSONObject, first: Int, own: List<Part>, store: Int, file: ByteArray): Robe {
            val land = checkNotNull(over)
            known(t)
            val day = word(t, "day", "a dress")
            if (!DressHead.DAY.matches(day)) wrong("a dress for $day")
            val months = months(t, "months")?.takeIf { it.isNotEmpty() } ?: wrong("a dress without months")
            fun names(name: String) = t.list(name, 64, name).map { it as? String ?: wrong(name) }.toSet()
            val quiet = if (t.isNull("quiet")) null else exact(t.opt("quiet"), 2, 0.0, 24.0, "quiet").let { Span(it[0], it[1]) }
            val gone = names("gone")
            val company = t.objects("company", 64, "company").map(::guest)
            val ids = company.map { it.id }
            if (ids.toSet().size != ids.size || land.company.any { it.id in ids }) wrong("one of the company is there twice")
            for (c in company) for (q in c.whens) for (id in q.of.orEmpty() + q.unless.orEmpty()) if (id !in ids) wrong("company ${c.id}: the dress has no $id")
            val shadows = t.objects("shadows", 24, "shadows").map { shadow(it, ids) }
            // Who of the land can be there on that day at all; only these count, and the parts that only they ask for.
            val there = land.company.filter { c -> c.who !in gone && c.id !in gone && c.whens.any { it.months == null || it.months.any(months::contains) } }
            val casts = land.shadows.filter { s -> (s.of == null || there.any { it.id == s.of }) && (s.months == null || s.months.any(months::contains)) }
            val used = (there.flatMap { it.sheets } + casts.map { it.sheet }).map { it.part }.toSet()
            val idle = (land.company.flatMap { it.sheets } + land.shadows.map { it.sheet }).map { it.part }.toSet() - used
            // One glass has one framing.
            val many = Frame.entries.maxOf { f -> (there + company).count { it.frame == null || it.frame == f } }
            if (many > 64) wrong("$many of the company, land and dress together")
            if (first - idle.size + own.size > PARTS) wrong("${first - idle.size + own.size} parts, land and dress together")
            if (casts.size + shadows.size > 24) wrong("${casts.size + shadows.size} shadows, land and dress together")
            return Robe(day, company, shadows, quiet, names("stay"), gone, own, store, file)
        }

        /** One of a dress. Without a picture it is nobody, and keeps the place of its who. */
        private fun guest(c: JSONObject): Somebody {
            val id = word(c, "id", "one of the company")
            val w = "company $id"
            if (c.opt("cut").isSaid()) wrong("$w: a dress has no cuts")
            val turns = if (c.isNull("turns")) null else c.objects("turns", 24, "$w.turns").ifEmpty { wrong("$w.turns") }.map { Turn(if (it.isNull("part")) null else laid(it, w), it.whole("beats", 1, 900, "$w.turns")) }
            fun whole(name: String, most: Int) = if (c.isNull(name)) 0 else c.whole(name, 0, most, w)
            val rest = if (turns == null || c.isNull("rest")) listOf(0, 0) else exact(c.opt("rest"), 2, 0.0, 9000.0, "$w.rest").map { v -> v.toInt().also { if (it.toDouble() != v) wrong("$w.rest") } }.also { if (it[0] > it[1]) wrong("$w.rest") }
            return somebody(c, 0, if (turns != null || c.isNull("part")) null else laid(c, w), turns?.let { Turns(it, rest[0], rest[1], whole("seed", 65_535), whole("still", it.size - 1)) })
        }

        private fun light(l: JSONObject): Light {
            val id = word(l, "id", "a light")
            val w = "light $id"
            val night = (l.opt("night") as? JSONObject)?.let { NightInk(it.numbers("ink", 3, 0.0, 1.2, "$w.night") ?: wrong("$w.night"), (it.number("k", .5, 3.0, "$w.night") ?: wrong("$w.night")).toFloat()) }
            fun cuts(name: String) = (l.opt(name) as? JSONObject)?.let { CutsAt(part(it.opt("bin"), "$w.$name", false), part(it.opt("head"), "$w.$name", false)) }
            fun takes(name: String) = (l.opt(name) as? JSONObject)?.let { laid(it, "$w.$name") }
            return Light(
                id, Kind.of(word(l, "kind", w)) ?: wrong("$w is of an unknown kind"), l.number("sun", -90.0, 90.0, "$w.sun") ?: wrong("$w: no sun"), half(l, w), months(l, w), part(l.opt("plate"), "$w.plate", true),
                l.objects("pieces", 8, "$w.pieces").map { (frame(it, "$w.pieces") ?: wrong("$w.pieces: no frame")) to laid(it, "$w.pieces") }, l.picture("glow", "$w.glow"), night ?: NightInk.USUAL,
                l.numbers("tint", 3, 0.0, 1.5, "$w.tint") ?: floatArrayOf(1f, 1f, 1f), choice(l, "comes", w, "mix", "front") == "front", cuts("cuts"), cuts("cuts_tall"), takes("takes"), takes("takes_tall"),
                (l.opt("strip") as? JSONObject)?.let { strip(it, "$w.strip") }, l.picture("open", "$w.open"), l.picture("open_tall", "$w.open_tall"), l.numbers("wash", 4, 0.0, 1.3, "$w.wash"),
            )
        }

        private fun strip(s: JSONObject, w: String): StripInks {
            fun ink(v: Any?): IntArray = (v as? String)?.takeIf { INK.matches(it) }?.let { c -> IntArray(3) { c.substring(1 + it * 2, 3 + it * 2).toInt(16) } } ?: wrong("$w: $v is no ink")
            val sky = s.opt("sky") as? JSONArray ?: wrong("$w: no sky")
            if (sky.length() !in 1..8) wrong("$w: a sky of ${sky.length()} inks")
            return StripInks(ink(s.opt("ground")), ink(s.opt("far")), List(sky.length()) { ink(sky.opt(it)) })
        }

        private fun somebody(c: JSONObject): Somebody = somebody(c, 1, if (c.opt("cut").isSaid()) null else laid(c, "company ${word(c, "id", "one of the company")}"), null)

        private fun somebody(c: JSONObject, least: Int, sheet: Laid?, turns: Turns?): Somebody {
            val id = word(c, "id", "one of the company")
            val w = "company $id"
            val grows = if (c.isNull("grows")) null else Amount.entries.filter { it in GROWS }.find { it.word == c.opt("grows") } ?: wrong("$w.grows")
            // Without a single condition it is there as [When] says when nothing is said.
            val whens = if (c.isNull("when")) listOf(condition(JSONObject(), w)) else c.objects("when", 8, "$w.when").map { condition(it, w) }
            return Somebody(
                id, if (c.isNull("who")) id else word(c, "who", w), sheet, (c.number("step", least.toDouble(), 3.0, "$w.step") ?: 2.0).also { if (it % 1 != 0.0) wrong("$w.step") }.toInt(), frame(c, w),
                (c.opt("tint") as? Number)?.toDouble() == 0.0, c.opt("over").isSaid(), grows, whens, turns,
            )
        }

        private fun condition(q: JSONObject, w: String): When {
            fun span(name: String, least: Double, most: Double) = if (q.isNull(name)) null else exact(q.opt(name), 2, least, most, "$w.$name").let { Span(it[0], it[1]) }
            /** From one amount to another, or one number: up to so much. */
            fun amount(name: String): Span? = if (q.opt(name) is JSONArray) span(name, 0.0, 9.0) else q.number(name, 0.0, 9.0, "$w.$name")?.let { Span(0.0, it) }
            fun ids(name: String): List<String>? = when (val v = q.opt(name)) {
                null, JSONObject.NULL -> null
                is String -> listOf(v)
                else -> q.list(name, 64, "$w.$name").map { it as? String ?: wrong("$w.$name") }
            }
            val kinds = if (q.isNull("kinds")) null else q.list("kinds", 12, "$w.kinds").map { it as? String ?: wrong("$w.kinds") }.toSet()
            return When(
                span("hours", 0.0, 24.0), kinds, months(q, w), span("deg", -90.0, 150.0), span("wind", 0.0, 2.0), span("sun", -90.0, 90.0), half(q, w), span("since", 0.0, 99.0), span("after", 0.0, 1000.0), span("tide", 0.0, 100.0),
                // A storm that is only a number is checked and passed over.
                Amount.entries.filter { it != Amount.Tide }.mapNotNull { a -> amount(a.word)?.takeIf { a != Amount.Storm || q.opt("storm") is JSONArray }?.let { a to it } },
                amount("rain") ?: Span(0.0, if (kinds != null && ("clear" in kinds || "grey" in kinds)) .35 else 9.0),
                q.number("stage", 0.0, 2.0, "$w.stage")?.also { if (it % 1 != 0.0) wrong("$w.stage") }?.toInt(), q.opt("coming").isSaid(), q.opt("any").isSaid(), ids("of"), ids("unless"),
            )
        }

        private fun shadow(s: JSONObject, ids: List<String>): Shadow {
            val w = "shadow ${word(s, "id", "a shadow")}"
            val isMoon = s.opt("moon").isSaid()
            val sun = s.numbers("sun", 2, -90.0, 90.0, "$w.sun") ?: if (isMoon) floatArrayOf(-90f, 90f) else wrong("$w: no sun")
            val of = if (s.isNull("of")) null else word(s, "of", w).also { if (it !in ids) wrong("$w: nobody is called $it") }
            return Shadow(laid(s, w), s.numbers("ink", 3, 0.0, 1.5, "$w.ink") ?: wrong("$w: no ink"), sun[0].toDouble(), sun[1].toDouble(), half(s, w), months(s, w), of, isMoon, s.numbers("turn", 3, -2000.0, 2000.0, "$w.turn"))
        }

        private fun heaven(h: JSONObject): Heaven {
            fun body(name: String): Body? = (h.opt(name) as? JSONObject)?.let { b ->
                val way = b.arrays("way", 3, "heaven.$name") { numbers(it, 2, -3000.0, 3000.0, "heaven.$name") }
                if (way.size != 3) wrong("heaven.$name has no way")
                Body(way, (b.number("r", 1.0, 60.0, "heaven.$name") ?: wrong("heaven.$name")).toFloat(), b.ink("heaven.$name"))
            }
            fun path(name: String): LightPath? = (h.opt(name) as? JSONObject)?.let { LightPath(laid(it, "heaven.$name"), (it.number("x", -3000.0, 3000.0, "heaven.$name") ?: wrong("heaven.$name")).toFloat(), it.ink("heaven.$name")) }
            val stars = (h.opt("stars") as? JSONObject)?.let { s ->
                val y = s.numbers("y", 2, -500.0, 1600.0, "heaven.stars") ?: wrong("heaven.stars")
                Stars((s.number("n", 0.0, 400.0, "heaven.stars") ?: wrong("heaven.stars")).toInt(), y[0], y[1], s.ink("heaven.stars"))
            }
            return Heaven(body("sun"), body("moon"), stars, path("path"), path("sunpath"))
        }

        private fun fall(all: JSONObject, name: String, slant: Double): Fall {
            val f = all.opt(name) as? JSONObject ?: JSONObject()
            val w = "fall.$name"
            val over = f.opt("over") as? JSONObject ?: JSONObject()
            fun share(key: String, usual: Double) = (over.number(key, 0.0, 1.0, "$w.over") ?: usual).toFloat()
            val veil = (f.opt("veil") as? JSONObject)?.let { v ->
                val y = v.numbers("y", 2, -2000.0, 2000.0, "$w.veil") ?: wrong("$w.veil")
                Veil(y[0], y[1], (v.number("land", -2000.0, 2000.0, "$w.veil") ?: wrong("$w.veil")).toFloat(), v.ink("$w.veil"), (v.number("a", 0.0, 1.0, "$w.veil") ?: wrong("$w.veil")).toFloat())
            }
            return Fall(
                f.number("amount", 0.0, 2.0, "$w.amount") ?: 1.0, f.number("pace", .05, 2.0, "$w.pace") ?: .5, f.number("slant", 0.0, 2.0, "$w.slant") ?: slant, f.numbers("land", 4, 0.0, 2000.0, "$w.land") ?: floatArrayOf(560f, 568f, 700f, 742f),
                over.numbers("dark", 3, 0.0, 1.0, "$w.over") ?: floatArrayOf(.17f, .18f, .18f), over.numbers("pale", 3, 0.0, 1.0, "$w.over") ?: floatArrayOf(.17f, .20f, .25f), share("keep", .45), share("mix", .35),
                over.numbers("flake", 3, 0.0, 1.0, "$w.over"), veil, f.numbers("face", 4, -2000.0, 2000.0, "$w.face"),
                f.arrays("ticks", 8, "$w.ticks") { v -> numbers(v, 8, -2000.0, 2000.0, "$w.ticks").also { if (it[0] < 0) wrong("$w.ticks") } },
                f.numbers("off", 3, -2000.0, 2000.0, "$w.off"), f.numbers("spots", 6, -2000.0, 2000.0, "$w.spots"), f.picture("where", "$w.where"), f.number("drift", -1000.0, 1000.0, "$w.drift") ?: 0.0,
            )
        }

        /* the smallest things */

        private fun part(v: Any?, w: String, picture: Boolean): Int {
            val n = (v as? Number)?.toDouble() ?: wrong("$w: no part")
            val i = n.toInt()
            if (i.toDouble() != n || i !in parts.indices) wrong("$w: there is no part $n")
            val p = parts[i]
            if (p.isPicture != picture) wrong("$w: part $i is of the wrong kind")
            // No picture of a land needs more than three dots a unit, so none may ask for the room.
            if (picture && (p.width > width * DENSE + 2 || p.height > height * DENSE + 2)) refuse(Refusal.Big, "$w: ${p.width} x ${p.height} dots for a land of $width x $height")
            return i
        }

        private fun JSONObject.picture(name: String, w: String): Int? = if (isNull(name)) null else part(opt(name), w, true)

        private fun laid(o: JSONObject, w: String): Laid {
            val at = o.numbers("at", 4, -2000.0, 2000.0, "$w.at") ?: wrong("$w: no place")
            if (at[2] <= 0 || at[3] <= 0) wrong("$w: ${at[2]} x ${at[3]} units")
            return Laid(part(o.opt("part"), w, true), at)
        }

        private fun JSONObject.ink(w: String): FloatArray = numbers("ink", 3, 0.0, 1.0, w) ?: wrong("$w: no ink")

        private fun word(o: JSONObject, name: String, w: String): String = (o.opt(name) as? String)?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: wrong("$w: no $name")

        private fun choice(o: JSONObject, name: String, w: String, vararg of: String): String? = if (o.isNull(name)) null else of.find { it == o.opt(name) } ?: wrong("$w.$name")

        private fun frame(o: JSONObject, w: String): Frame? = choice(o, "frame", w, "tall", "short")?.let { if (it == "tall") Frame.Tall else Frame.Short }

        private fun half(o: JSONObject, w: String): Boolean? = choice(o, "half", w, "am", "pm")?.let { it == "am" }

        private fun months(o: JSONObject, w: String): Set<Int>? = if (o.isNull("months")) null else o.list("months", 12, "$w.months").map { v ->
            (v as? Number)?.toDouble()?.takeIf { it in 1.0..12.0 && it % 1 == 0.0 }?.toInt() ?: wrong("$w.months")
        }.toSet()
    }

    /** What a script would take for true. */
    private fun Any?.isSaid(): Boolean = this == true || this is Number && toDouble() != 0.0

    /** A number that is there must be one, and between the two; null if nothing is said. */
    private fun JSONObject.number(name: String, least: Double, most: Double, what: String): Double? {
        if (isNull(name)) return null
        return (opt(name) as? Number)?.toDouble()?.takeIf { it in least..most } ?: wrong("$what: ${opt(name)} is not between $least and $most")
    }

    private fun JSONObject.numbers(name: String, count: Int, least: Double, most: Double, what: String): FloatArray? = if (isNull(name)) null else numbers(opt(name), count, least, most, what)

    private fun JSONObject.list(name: String, most: Int, what: String): List<Any?> {
        if (isNull(name)) return emptyList()
        val a = opt(name) as? JSONArray ?: wrong("$what is no list")
        if (a.length() > most) wrong("$what: ${a.length()} of them, $most at most")
        return List(a.length()) { a.opt(it) }
    }

    private fun JSONObject.objects(name: String, most: Int, what: String): List<JSONObject> = list(name, most, what).map { it as? JSONObject ?: wrong(what) }

    private inline fun <T> JSONObject.arrays(name: String, most: Int, what: String, read: (Any?) -> T): List<T> = list(name, most, what).map { read(it) }

    private fun numbers(v: Any?, count: Int, least: Double, most: Double, what: String): FloatArray = exact(v, count, least, most, what).let { a -> FloatArray(count) { a[it].toFloat() } }

    /** Exactly [count] numbers, all between the two. Not a number is between nothing. */
    internal fun exact(v: Any?, count: Int, least: Double, most: Double, what: String): DoubleArray {
        val a = v as? JSONArray ?: wrong("$what: $count numbers are wanted")
        if (a.length() != count) wrong("$what: ${a.length()} numbers instead of $count")
        return DoubleArray(count) { i -> (a.opt(i) as? Number)?.toDouble()?.takeIf { it in least..most } ?: wrong("$what: ${a.opt(i)} is not between $least and $most") }
    }

    /** [size] bytes from [at], unpacked to exactly [raw]. */
    internal fun unpacked(file: ByteArray, at: Int, size: Int, raw: Int, what: String): ByteArray {
        val out = ByteArray(raw)
        val inflater = Inflater(true)
        try {
            inflater.setInput(file, at, size)
            var n = 0
            while (n < raw) {
                val more = inflater.inflate(out, n, raw - n)
                if (more == 0) refuse(Refusal.Damaged, "$what ends after $n bytes of $raw")
                n += more
            }
            if (!inflater.finished() && (inflater.inflate(ByteArray(1)) != 0 || !inflater.finished())) refuse(Refusal.Damaged, "$what is longer than $raw bytes")
        } catch (e: DataFormatException) {
            refuse(Refusal.Damaged, "$what does not unpack: ${e.message}")
        } finally {
            inflater.end()
        }
        return out
    }

    /** Width and height as the first bytes of a PNG or WebP tell them; null if it is neither. */
    internal fun size(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 30 || b[0] != 0x89.toByte() || String(b, 1, 7, Charsets.ISO_8859_1) != "PNG\r\n\u001a\n" || String(b, 12, 4, Charsets.ISO_8859_1) != "IHDR") return CityPack.webpSize(b)
        return ByteBuffer.wrap(b).run { getInt(16) to getInt(20) }
    }

    internal fun wrong(what: String): Nothing = refuse(Refusal.Table, what)

    internal fun refuse(why: Refusal, what: String): Nothing = throw PackRefused(why, what)

    private const val HEAD = 16
    private const val FILE = 4_000_000
    private const val TABLE = 262_144
    /** A dress. */
    private const val DRESS = 120_000
    private const val PARTS = 160
    private const val SIDE = 4096
    private const val DENSE = 3
    private val INK = Regex("#[0-9a-fA-F]{6}")
    private val KNOWN = setOf("cuts", "where", "glow", "front", "company", "shadows", "heaven", "dust", "stages", "seasons")
    private val GROWS = setOf(Amount.White, Amount.Wet, Amount.Fog, Amount.Tide)
}

/** Unpacks pictures: the phone's own way, or another in tests. */
internal interface SheetPictures {
    /** Numbers, not colours: nothing multiplied, nothing converted. One dot for [shrink] x [shrink] if it is over 1. Null if it is no picture. */
    fun read(file: ByteArray, part: Int, shrink: Int): Dots?

    object System : SheetPictures {
        override fun read(file: ByteArray, part: Int, shrink: Int): Dots? {
            val exactly = android.graphics.BitmapFactory.Options().apply {
                inScaled = false
                inPremultiplied = false
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
                inSampleSize = shrink
            }
            val b = android.graphics.BitmapFactory.decodeByteArray(file, 0, file.size, exactly) ?: return null
            return try {
                // In memory it lies as red, green, blue, alpha.
                Dots(b.width, b.height, ByteBuffer.allocateDirect(b.width * b.height * 4).order(ByteOrder.nativeOrder()).also { b.copyPixelsToBuffer(it); it.flip() })
            } finally {
                b.recycle()
            }
        }
    }
}

/** Four bytes a dot: red, green, blue, and alpha that is not multiplied in. */
internal class Dots(val width: Int, val height: Int, val bytes: ByteBuffer) {
    init {
        require(bytes.isDirect && bytes.remaining() == width * height * 4) { "$width x $height is not ${bytes.remaining()}" }
    }

    /** Only the red. */
    fun grey(): Grey = Grey(width, height, ByteArray(width * height).also { out ->
        val row = ByteArray(width * 4)
        val from = bytes.duplicate()
        for (y in 0 until height) {
            from.get(row)
            for (x in 0 until width) out[y * width + x] = row[x * 4]
        }
    })
}
