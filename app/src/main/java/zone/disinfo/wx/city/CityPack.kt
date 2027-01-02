package zone.disinfo.wx.city

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.util.zip.CRC32
import org.json.JSONArray
import org.json.JSONObject

/** Why a pack is not taken. The names are those of docs/scene-packs.md. */
internal enum class Refusal { Short, Magic, Head, Version, Length, Big, Engine, Licence, Table, Newer, Missing, Damaged, Checksum, Closed }

internal class PackRefused(val why: Refusal, message: String) : IOException("$why: $message")

/**
 * One city as a file, opened: docs/scene-packs.md. Nothing in it is run, and every number in it is measured before it is
 * believed or room is made for it. Whatever is wrong with the file ends in [PackRefused], here or when a part is read.
 *
 * Reading takes seconds and tens of megabytes, so it belongs on a worker. [close] may come from any thread: it lets go of
 * the file, and a reading that is under way ends at its next rows.
 */
internal class CityPack private constructor(
    bytes: ByteArray,
    private val body: Int,
    table: Table,
    /** Of the whole file, for whoever has to say which one it was; empty if nobody told it. */
    val sha256: String,
    /** The same laid open, if it lies beside the pack. */
    val quick: QuickPack?,
    /** Its finished pictures, sharp, if they lie beside the pack. */
    val looks: QuickPack?,
) : AutoCloseable {
    val city: String = table.city
    val name: String = table.name
    /** Which of the engine's presses prints it. */
    val kind: String = table.kind
    val version: Int = table.version
    /** The engine it was made for. */
    val engine: Int = table.engine
    val licences: List<Licence> = table.licences
    /** Of a dress: the one pack over which it may lie. */
    val over: Over? = table.over
    val parts: List<Part> = table.parts

    @Volatile private var file: ByteArray? = bytes

    data class Over(val city: String, val version: Int, val sha256: String)

    data class Licence(val what: String, val licence: String)

    enum class Kind { First, Moods, Text, Sheets, Soft, Unknown }

    /** [must]: no city without it. [late]: the first living picture does not need it. */
    class Part(val id: String, val kind: Kind, val must: Boolean, val late: Boolean, val at: Int, val size: Int, val crc: Long, val length: Int, val sheets: List<SheetPlan>, val pictures: List<Picture>, val moods: List<Mood>)

    /** Three planes: whose load or whose number, in the order red, green and blue of the kit. */
    class SheetPlan(val name: String, val width: Int, val height: Int, val planes: List<PlanePlan?>)

    /** [box]: x, y, width and height of what holds anything at all; outside it all is nought. Null: the pack does not say. */
    class PlanePlan(val tones: ByteArray, val table: Int, val kind: Int, val under: List<Under>, val mask: String?, val grow: Boolean, val box: IntArray?)

    /** A plane known already, whole or the [pieces] of it, each dx, dy, width, height, sx, sy. */
    class Under(val plane: String, val pieces: List<IntArray>?)

    /** A soft picture, still packed as WebP. [grey]: the channels that lie one under the other in it, empty if all are the same. */
    class Picture(val name: String, val width: Int, val height: Int, val at: Int, val size: Int, val grey: List<Int>?)

    /** One of the tiny pictures of [moods]: what [weather] does to the colours of the first picture at [clock], 0 to 24. */
    class Mood(val weather: String, val clock: Double, val width: Int, val height: Int)

    /** One block of the place: [planes] are its loads and numbers, a byte a dot; null where there is nothing. */
    class Sheet(val name: String, val width: Int, val height: Int, val planes: List<ByteArray?>)

    class Table(val city: String, val name: String, val kind: String, val version: Int, val engine: Int, val licences: List<Licence>, val parts: List<Part>, val over: Over? = null)

    override fun close() {
        file = null
    }

    private fun open(): ByteArray = file ?: throw PackRefused(Refusal.Closed, "$city was let go")

    private fun part(id: String, kind: Kind): Part =
        parts.find { it.id == id && it.kind == kind } ?: throw PackRefused(Refusal.Missing, "no $kind $id")

    private fun sound(part: Part): ByteArray {
        val all = open()
        if (crc(all, body + part.at, part.size) != part.crc) throw PackRefused(Refusal.Damaged, "part ${part.id}")
        return all
    }

    /** Holds every part against its checksum, for a file that is small and must be sound as a whole. */
    fun prove() = parts.forEach { sound(it) }

    private fun piece(part: Part, at: Int = 0, size: Int = part.size): ByteArray = sound(part).let { it.copyOfRange(body + part.at + at, body + part.at + at + size) }

    /** The small picture that is shown while the rest is read, as WebP; null if the pack has none. */
    fun first(): ByteArray? {
        val part = parts.find { it.kind == Kind.First } ?: return null
        return piece(part).also { webp(it, part.id) { w, h -> w <= FIRST_SIDE && h <= FIRST_SIDE } }
    }

    /**
     * The colours of other hours and weathers, to be laid over [first]: the [Mood]s side by side in one WebP. Null if the pack
     * has none.
     */
    fun moods(): Pair<List<Mood>, ByteArray>? {
        val part = parts.find { it.kind == Kind.Moods } ?: return null
        return part.moods to piece(part).also { webp(it, part.id) { w, h -> w == part.moods.sumOf(Mood::width) && h == part.moods[0].height } }
    }

    /** The words or numbers of the part [id]. */
    fun text(id: String): String {
        val part = part(id, Kind.Text)
        open()
        quick?.text(id)?.let { return it }
        val file = sound(part)
        return reading(part) { utf8(unpacked(file, body + part.at, part.size, part.length) { open() }) }
    }

    /** The soft pictures of the part [id], one after the other, as WebP of the told size. */
    fun pictures(id: String, take: (Picture, ByteArray) -> Unit) {
        val part = part(id, Kind.Soft)
        for (p in part.pictures) {
            val bytes = piece(part, p.at, p.size)
            webp(bytes, "$id, ${p.name}") { w, h -> w == p.width && h == p.height * maxOf(1, p.grey?.size ?: 1) }
            take(p, bytes)
        }
    }

    /**
     * Unpacks the blocks of the parts [ids] and hands them over one by one, so that the caller can put each on the chip and
     * forget it. Other parts they build on are read too, but not handed over. [room] is how many bytes may be used here at a
     * time; a pack that needs more is refused before any of it is taken.
     */
    fun sheets(ids: Collection<String>, room: Long = spareRoom(), take: (Sheet) -> Unit) {
        val order = order(ids)
        val last = lastUses(order)
        val most = most(order, last)
        if (most > room) throw PackRefused(Refusal.Big, "needs ${most shr 20} MB at a time, has ${room shr 20}")
        val known = HashMap<String, ByteArray>()
        var step = 0
        for (part in order) reading(part) {
            val bits = PlaneCoder.PackedBits(sound(part), body + part.at, body + part.at + part.size)
            val learnt = arrayOfNulls<PlaneCoder.Learnt>(TABLES)
            val dots = dots(part)
            for (sheet in part.sheets) {
                val w = sheet.width
                val h = sheet.height
                val out = arrayOfNulls<ByteArray>(3)
                for (channel in CHANNELS) {
                    val plan = sheet.planes[channel] ?: continue
                    val plane = ByteArray(w * h)
                    val table = learnt[plan.table] ?: PlaneCoder.Learnt.forPlanes().also { learnt[plan.table] = it }
                    val under = plan.under.map { laid(known.getValue(it.plane), it, sheetOf.getValue(it.plane.substringBeforeLast(':')), w, h) }
                    PlaneCoder.plane(bits, table, plane, w, h, plan.tones.size, under, plan.mask?.let(known::getValue), plan.kind) { open() }
                    known["${sheet.name}:$channel"] = plane
                    out[channel] = plane
                    step++
                }
                // Others build on the numbers of the tones, so those that are asked for later stay as they are, in a copy.
                known.keys.removeAll { last.getValue(it) < step }
                for (channel in CHANNELS) {
                    val plan = sheet.planes[channel] ?: continue
                    val plane = out[channel]!!
                    known.computeIfPresent("${sheet.name}:$channel") { _, it -> it.copyOf() }
                    if (plan.grow) {
                        grow(plane, w, h)
                        dots?.optJSONArray("${sheet.name}:$channel")?.let { lay(it, plane, plan.tones.size) }
                    }
                    for (i in plane.indices) plane[i] = plan.tones[plane[i].toInt() and 255]
                }
                if (part.id in ids) take(Sheet(sheet.name, w, h, out.asList()))
            }
        }
    }

    /** The single dots that growing does not hit, a list for each plane that has some. They lie in a part of their own. */
    private fun dots(part: Part): JSONObject? {
        val own = dotsOf(part) ?: return null
        return PlainJson.read(text(own.id)) ?: throw PackRefused(Refusal.Damaged, "part ${own.id} does not read")
    }

    private fun dotsOf(part: Part): Part? = "dots/${part.id.removePrefix("sheets/")}".let { id -> parts.find { it.id == id && it.kind == Kind.Text } }

    /** [list]: how many dots further on, which number, and so on; the first counts from the one before the sheet. */
    private fun lay(list: JSONArray, plane: ByteArray, tones: Int) {
        var at = -1L
        for (i in 0 until list.length() step 2) {
            val number = list.whole(i + 1, 0L until tones)
            at += list.whole(i, 1L..plane.size) ?: Long.MAX_VALUE / 2
            if (at >= plane.size || number == null) throw PackRefused(Refusal.Table, "a dot outside its sheet")
            plane[at.toInt()] = number.toByte()
        }
    }

    /** Whatever goes wrong inside a part is a refusal with a name. */
    private fun <T> reading(part: Part, work: () -> T): T = try {
        work()
    } catch (e: PlaneCoder.Nonsense) {
        throw PackRefused(Refusal.Damaged, "part ${part.id} does not read: ${e.message}")
    } catch (e: CharacterCodingException) {
        throw PackRefused(Refusal.Damaged, "part ${part.id} holds no words")
    } catch (e: OutOfMemoryError) {
        // It was measured before, but somebody else may have taken the room meanwhile.
        throw PackRefused(Refusal.Big, "no room for part ${part.id}")
    }

    private val sheetOf: Map<String, SheetPlan> = parts.flatMap { it.sheets }.associateBy { it.name }
    private val partOf: Map<String, Part> = parts.flatMap { p -> p.sheets.map { it.name to p } }.toMap()

    /** [ids] and what they build on, in the order of the file; there a part builds only on earlier ones. */
    private fun order(ids: Collection<String>): List<Part> {
        val wanted = LinkedHashSet<Part>()
        fun want(part: Part) {
            if (wanted.add(part)) for (s in part.sheets) for (p in s.planes) p?.uses()?.forEach { want(partOf.getValue(it.substringBeforeLast(':'))) }
        }
        ids.forEach { want(part(it, Kind.Sheets)) }
        return parts.filter { it in wanted }
    }

    private fun PlanePlan.uses(): List<String> = under.map { it.plane } + listOfNotNull(mask)

    /** The step in which each plane is needed for the last time. */
    private fun lastUses(order: List<Part>): Map<String, Int> {
        val last = HashMap<String, Int>()
        var step = 0
        for (part in order) for (sheet in part.sheets) for (channel in CHANNELS) {
            val plan = sheet.planes[channel] ?: continue
            last["${sheet.name}:$channel"] = step
            plan.uses().forEach { last[it] = step }
            step++
        }
        return last
    }

    /** The bytes that [sheets] holds at its worst moment; it follows every step of it. */
    private fun most(order: List<Part>, last: Map<String, Int>): Long {
        val known = HashMap<String, Long>()
        var most = 0L
        var step = 0
        // The words of all lists of single dots, as if they lay there at once.
        val lists = order.sumOf { (dotsOf(it)?.length ?: 0).toLong() } * DOT_BYTES
        for (part in order) for (sheet in part.sheets) {
            val dots = sheet.width.toLong() * sheet.height
            val planes = CHANNELS.filter { sheet.planes[it] != null }
            for (channel in planes) {
                most = maxOf(most, known.values.sum() + dots * (planes.size + sheet.planes[channel]!!.under.count { it.pieces != null }))
                step++
            }
            for (channel in planes) known["${sheet.name}:$channel"] = dots
            known.keys.removeAll { last.getValue(it) < step }
            most = maxOf(most, known.values.sum() + dots * (planes.size + if (planes.any { sheet.planes[it]!!.grow }) 1 else 0))
        }
        return most + lists + TABLES * LEARNT_BYTES
    }

    /** The bytes that reading the parts [ids] needs at a time, without what the caller keeps. */
    fun roomFor(ids: Collection<String>): Long = order(ids).let { most(it, lastUses(it)) }

    companion object {
        /** The only format this reader knows. Another number is refused; a later minor number is read. */
        const val FORMAT = 1
        /** The engine this app has: it prints packs that ask for this one or an earlier one. */
        const val ENGINE = 4
        /** How much of dresses this app knows: see `CityDress`. A file that asks for more is refused like a city for a newer engine. */
        const val DRESS = 1

        const val MAX_FILE = 4 shl 20
        private const val MAX_TABLE = 96 shl 10
        private const val MAX_TABLE_OPEN = 1 shl 20
        private const val MAX_PARTS = 64
        private const val MAX_SHEETS = 400
        private const val MAX_SIDE = 4096L
        private const val MAX_DOTS = 96_000_000L
        private const val MAX_TEXT = 2L shl 20
        private const val FIRST_SIDE = 1024
        private const val HEAD = 32
        private const val TABLES = 8
        private const val LEARNT_BYTES = 2_100_000L
        /** What a letter of such a list takes at most while it is read: itself twice, and a number for every second one. */
        private const val DOT_BYTES = 16L
        private const val MAX_MOODS = 64
        private val MAGIC = byteArrayOf(0x89.toByte(), 0x43, 0x54, 0x59, 0x0D, 0x0A, 0x1A, 0x0A)
        /** The numbers come before the loads, because they tell more. */
        private val CHANNELS = intArrayOf(1, 2, 0)
        private val CITY = Regex("[a-z0-9_-]{1,32}")
        private val SHA = Regex("[0-9a-f]{64}")

        fun isCityName(text: String?) = text != null && CITY.matches(text)

        /** Half of what the app may still take. The other half is for the rest of the app. */
        private fun spareRoom(): Long = Runtime.getRuntime().run { (maxMemory() - totalMemory() + freeMemory()) / 2 }

        private fun crc(bytes: ByteArray, at: Int, size: Int): Long = CRC32().apply { update(bytes, at, size) }.value

        private fun unpacked(bytes: ByteArray, at: Int, size: Int, length: Int, goOn: () -> Unit = {}) =
            ByteArray(length).also { PlaneCoder.bytes(PlaneCoder.PackedBits(bytes, at, at + size), PlaneCoder.Learnt.forBytes(), it, goOn) }

        /** Throws where the bytes are no words, instead of putting signs in their place. */
        private fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()

        private fun no(why: Refusal, message: String): Nothing = throw PackRefused(why, message)

        /** The first lines of the pack as text, for the tool that lays it open. */
        fun tableOf(bytes: ByteArray): String = ByteBuffer.wrap(bytes, 0, HEAD).order(ByteOrder.LITTLE_ENDIAN).let { utf8(unpacked(bytes, HEAD, it.getInt(12), it.getInt(16))) }

        /** Opens the file whose bytes these are; they are not copied and must not change. [quick] saves the unpacking of what is in it, and must be of this very file. */
        fun open(bytes: ByteArray, sha256: String = "", quick: QuickPack? = null, looks: QuickPack? = null): CityPack {
            if (bytes.size < HEAD) no(Refusal.Short, "no head")
            if (MAGIC.indices.any { bytes[it] != MAGIC[it] }) no(Refusal.Magic, "no city pack")
            val head = ByteBuffer.wrap(bytes, 0, HEAD).order(ByteOrder.LITTLE_ENDIAN)
            fun number(at: Int) = head.getInt(at).toLong() and 0xffffffffL
            if (crc(bytes, 0, 28) != number(28)) no(Refusal.Head, "damaged first lines")
            val format = head.getShort(8).toInt() and 0xffff
            if (format != FORMAT) no(Refusal.Version, "format $format")
            val packed = number(12)
            val open = number(16)
            if (number(20) != bytes.size.toLong()) no(Refusal.Length, "tells ${number(20)} bytes, has ${bytes.size}")
            if (bytes.size > MAX_FILE) no(Refusal.Big, "${bytes.size} bytes")
            if (packed > MAX_TABLE || open > MAX_TABLE_OPEN || HEAD + packed > bytes.size) no(Refusal.Head, "table too long")
            if (crc(bytes, HEAD, packed.toInt()) != number(24)) no(Refusal.Head, "damaged table")
            val text = quick?.table() ?: try {
                utf8(unpacked(bytes, HEAD, packed.toInt(), open.toInt()))
            } catch (e: PlaneCoder.Nonsense) {
                no(Refusal.Head, "table does not read")
            } catch (e: CharacterCodingException) {
                no(Refusal.Head, "table does not read")
            }
            val table = PlainJson.read(text) ?: no(Refusal.Head, "table makes no sense")
            val body = HEAD + packed.toInt()
            return CityPack(bytes, body, table(table, bytes.size - body), sha256, quick, looks)
        }

        private fun table(o: JSONObject, bytes: Int): Table {
            val city = o.word("city")
            if (!isCityName(city)) no(Refusal.Head, "no name")
            val list = o.optJSONArray("sections")?.all<JSONObject>() ?: no(Refusal.Head, "no parts")
            if (list.size > MAX_PARTS) no(Refusal.Head, "too many parts")
            val engine = o.whole("engine", 0..1_000_000L) ?: no(Refusal.Head, "no engine")
            if (engine > ENGINE) no(Refusal.Engine, "needs engine $engine")
            if (o.has("dress") && o.whole("dress", 1L..DRESS.toLong()) == null) no(Refusal.Engine, "a dress of edition ${o.opt("dress")}")
            val licences = o.optJSONArray("licence")?.all<JSONObject>()?.map { Licence(it.word("what").orEmpty(), it.word("licence").orEmpty()) }
            if (licences.isNullOrEmpty() || licences.any { it.what.isBlank() || it.licence.isBlank() }) no(Refusal.Licence, "no licence")
            val names = HashSet<String>()
            // The planes that a part may build on: those told before it.
            val told = HashMap<String, SheetPlan>()
            val sheetNames = HashSet<String>()
            var end = 0L
            var dots = 0L
            var sheets = 0
            val parts = list.map { s ->
                val id = s.word("id") ?: no(Refusal.Table, "a part without a name")
                val at = s.whole("at", 0L..MAX_FILE)
                val size = s.whole("len", 0L..MAX_FILE)
                val crc = s.whole("crc", 0..0xffffffffL)
                if (!names.add(id) || at != end || size == null || crc == null || at + size > bytes) no(Refusal.Table, "part $id")
                end += size
                val must = s.flag("must")
                val kind = when (s.word("type")) {
                    "first" -> Kind.First
                    "moods" -> Kind.Moods
                    "text" -> Kind.Text
                    "sheets" -> Kind.Sheets
                    "webp" -> Kind.Soft
                    else -> if (must) no(Refusal.Newer, "needs a part this app does not know: $id") else Kind.Unknown
                }
                val length = if (kind == Kind.Text) s.whole("n", 0..MAX_TEXT) ?: no(Refusal.Table, "text $id") else 0
                val inside = if (kind == Kind.Sheets || kind == Kind.Soft) s.optJSONArray("sheets")?.all<JSONObject>() ?: no(Refusal.Table, "no sheets in $id") else emptyList()
                sheets += inside.size
                if (sheets > MAX_SHEETS) no(Refusal.Big, "too many sheets")
                for (i in inside) dots += side(i, "w") * side(i, "h")
                if (dots > MAX_DOTS) no(Refusal.Big, "too many dots")
                if (kind == Kind.Sheets && inside.any { !sheetNames.add(it.word("n").orEmpty()) }) no(Refusal.Table, "two sheets of one name in $id")
                // The kit's reader could take the planes in another order. No pack does.
                if (s.optJSONArray("order")?.toString().let { it != null && it != "[1,2,0]" }) no(Refusal.Table, "order of $id")
                Part(
                    id, kind, must, s.flag("late"), at.toInt(), size.toInt(), crc, length.toInt(),
                    if (kind == Kind.Sheets) inside.map { sheet(it, told) } else emptyList(),
                    if (kind == Kind.Soft) inside.map { picture(it, size) } else emptyList(),
                    if (kind == Kind.Moods) moods(s) else emptyList(),
                )
            }
            if (end != bytes.toLong()) no(Refusal.Length, "bytes nobody owns")
            return Table(city!!, o.word("name") ?: city, o.word("kind").orEmpty(), (o.whole("version", 0..1_000_000_000L) ?: 0).toInt(), engine.toInt(), licences, parts, over(o))
        }

        /** Over which pack a dress lies, said so that nothing else is meant. */
        private fun over(o: JSONObject): Over? = o.optJSONObject("over")?.let {
            val city = it.word("id")
            val sha = it.word("sha256")
            if (!isCityName(city) || sha == null || !SHA.matches(sha)) no(Refusal.Head, "over what does not read")
            Over(city!!, (it.whole("version", 0..1_000_000_000L) ?: 0).toInt(), sha)
        }

        private fun JSONObject.flag(name: String) = when (opt(name)) {
            null, 0, false, JSONObject.NULL -> false
            else -> true
        }

        private fun side(o: JSONObject, name: String): Long = o.whole(name, 1..MAX_SIDE) ?: no(Refusal.Table, "size of ${o.opt("n")}")

        private fun moods(o: JSONObject): List<Mood> {
            fun wrong(): Nothing = no(Refusal.Table, "moods")
            val w = (o.whole("w", 1..64L) ?: wrong()).toInt()
            val h = (o.whole("h", 1..64L) ?: wrong()).toInt()
            val list = o.optJSONArray("list")?.all<JSONArray>()?.takeIf { it.size in 1..MAX_MOODS } ?: wrong()
            return list.map { m ->
                val clock = (m.opt(1) as? Number)?.toDouble()?.takeIf { it in 0.0..24.0 }
                Mood(m.opt(0) as? String ?: wrong(), clock ?: wrong(), w, h)
            }
        }

        private fun picture(o: JSONObject, size: Long): Picture {
            val name = o.word("n") ?: no(Refusal.Table, "a picture without a name")
            val at = o.whole("at", 0..size)
            val length = o.whole("len", 0..size)
            if (at == null || length == null || at + length > size) no(Refusal.Table, "picture $name")
            val grey = when (val g = o.opt("grey")) {
                null, JSONObject.NULL, 0, false -> null
                "all" -> emptyList()
                is JSONArray -> List(g.length()) { (g.whole(it, 0..2L) ?: no(Refusal.Table, "picture $name")).toInt() }
                    .also { if (it.isEmpty() || it.distinct().size != it.size) no(Refusal.Table, "picture $name") }
                else -> no(Refusal.Table, "picture $name")
            }
            return Picture(name, side(o, "w").toInt(), side(o, "h").toInt(), at.toInt(), length.toInt(), grey)
        }

        private fun sheet(o: JSONObject, told: MutableMap<String, SheetPlan>): SheetPlan {
            val name = o.word("n") ?: no(Refusal.Table, "a sheet without a name")
            fun wrong(): Nothing = no(Refusal.Table, "sheet $name")
            val w = side(o, "w").toInt()
            val h = side(o, "h").toInt()
            val given = o.optJSONArray("p")?.takeIf { it.length() == 3 } ?: wrong()
            val planes = arrayOfNulls<PlanePlan>(3)
            val plan = SheetPlan(name, w, h, planes.asList())
            fun known(plane: String?) = told[plane] ?: no(Refusal.Table, "$name asks for a sheet not told yet: $plane")
            for (channel in CHANNELS) {
                val p = when (val it = given.opt(channel)) {
                    null, JSONObject.NULL, 0, false -> continue
                    is JSONObject -> it
                    else -> wrong()
                }
                val list = p.optJSONArray("v")?.takeIf { it.length() in 1..256 } ?: wrong()
                val tones = IntArray(list.length()) { (list.whole(it, 0..255L) ?: wrong()).toInt() }
                if (tones[0] != 0 || (1 until tones.size).any { tones[it] <= tones[it - 1] }) wrong()
                val refs = p.opt("r").let { if (it == null || it == JSONObject.NULL) JSONArray() else it as? JSONArray ?: wrong() }
                if (refs.length() > 4) wrong()
                val under = List(refs.length()) { i ->
                    when (val r = refs.opt(i)) {
                        is String -> Under(r, null).also { known(r).let { if (it.width != w || it.height != h) wrong() } }
                        is JSONObject -> r.word("f").let { f -> Under(f ?: wrong(), r.optJSONArray("c")?.let { pieces(it, known(f), w, h) ?: wrong() } ?: wrong()) }
                        else -> wrong()
                    }
                }
                val mask = when (val m = p.opt("m")) {
                    null, JSONObject.NULL, "", 0, false -> null
                    is String -> m.also { known(it).let { if (it.width != w || it.height != h) wrong() } }
                    else -> wrong()
                }
                val box = when (val b = p.opt("b")) {
                    null, JSONObject.NULL -> null
                    is JSONArray -> IntArray(4) { (b.whole(it, 0..MAX_SIDE) ?: wrong()).toInt() }
                        .also { (x, y, bw, bh) -> if (b.length() != 4 || bw < 1 || bh < 1 || x + bw > w || y + bh > h) wrong() }
                    else -> wrong()
                }
                planes[channel] = PlanePlan(
                    ByteArray(tones.size) { tones[it].toByte() }, (p.whole("t", 0L until TABLES) ?: wrong()).toInt(), (p.whole("k", 0..15L) ?: wrong()).toInt(), under, mask, p.flag("g"), box,
                )
                if (told.put("$name:$channel", plan) != null) wrong()
            }
            return plan
        }

        /** The pieces of a sheet of [from]'s size that are laid on one of [w] x [h]; null if one hangs over or they are more than one sheet. */
        private fun pieces(list: JSONArray, from: SheetPlan, w: Int, h: Int): List<IntArray>? {
            var dots = 0L
            val out = list.all<JSONArray>()?.map { c ->
                if (c.length() != 6) return null
                val (dx, dy, cw, ch, sx) = IntArray(5) { (c.whole(it, 0..MAX_SIDE) ?: return null).toInt() }
                val sy = (c.whole(5, 0..MAX_SIDE) ?: return null).toInt()
                if (dx + cw > w || dy + ch > h || sx + cw > from.width || sy + ch > from.height) return null
                dots += cw.toLong() * ch
                intArrayOf(dx, dy, cw, ch, sx, sy)
            }
            return out?.takeIf { dots <= w.toLong() * h }
        }

        private fun laid(plane: ByteArray, under: Under, from: SheetPlan, w: Int, h: Int): ByteArray {
            val pieces = under.pieces ?: return plane
            val out = ByteArray(w * h)
            for (c in pieces) for (y in 0 until c[3]) {
                val at = (c[5] + y) * from.width + c[4]
                plane.copyInto(out, (c[1] + y) * w + c[0], at, at + c[2])
            }
            return out
        }

        /** Numbers were told only where there is load. Two dots further out each dot takes the highest number beside it. */
        private fun grow(d: ByteArray, w: Int, h: Int) {
            val before = ByteArray(d.size)
            repeat(2) {
                d.copyInto(before)
                for (y in 0 until h) for (x in 0 until w) {
                    if (before[y * w + x] != 0.toByte()) continue
                    var most = 0
                    for (v in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (u in maxOf(0, x - 1)..minOf(w - 1, x + 1)) most = maxOf(most, before[v * w + u].toInt() and 255)
                    d[y * w + x] = most.toByte()
                }
            }
        }

        /** Refuses a picture whose own head tells another size than [fits], before a decoder makes room for it. */
        private fun webp(b: ByteArray, name: String, fits: (Int, Int) -> Boolean) {
            val (w, h) = webpSize(b) ?: no(Refusal.Damaged, "$name is no WebP")
            if (!fits(w, h)) no(Refusal.Damaged, "$name is $w x $h")
        }

        /** Width and height as the first lines of a WebP file tell them; null if it is none. */
        internal fun webpSize(b: ByteArray): Pair<Int, Int>? {
            fun u(at: Int) = b[at].toInt() and 255
            fun word(at: Int) = String(b, at, 4, Charsets.ISO_8859_1)
            if (b.size < 30 || word(0) != "RIFF" || word(8) != "WEBP") return null
            return when (word(12)) {
                "VP8 " -> if (u(23) != 0x9d || u(24) != 1 || u(25) != 0x2a) null else (u(26) or (u(27) and 63 shl 8)) to (u(28) or (u(29) and 63 shl 8))
                "VP8L" -> if (u(20) != 0x2f) null else (1 + (u(21) or (u(22) and 63 shl 8))) to (1 + ((u(22) shr 6) or (u(23) shl 2) or (u(24) and 15 shl 10)))
                "VP8X" -> (1 + (u(24) or (u(25) shl 8) or (u(26) shl 16))) to (1 + (u(27) or (u(28) shl 8) or (u(29) shl 16)))
                else -> null
            }
        }
    }
}
