package zone.disinfo.wx.city.press

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.concurrent.withLock
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/**
 * The blocks of one opened pack. If the pack lies open beside itself ([CityPack.quick]), they are read there. Unpacking a part of a pack takes a good part of a second, and most parts hold several blocks, so whatever has been
 * unpacked is kept in [root], where the system may throw it away. What lies there belongs to one pack, by its whole
 * checksum; whatever is wrong with it is thrown away and read from the pack again. Without a [root], without a checksum or with a full
 * disk the same bytes stay in memory instead.
 *
 * Two or three threads may ask at once ([workers]). A part is only unpacked once, and two at the same time only if both have room. The shelf owns the [pack] and closes it.
 */
internal class PlaneShelf(private val pack: CityPack, private val numbers: CityNumbers, root: File?, limit: Long = MAX_BYTES, tidy: () -> Unit = System::gc, room: () -> Long = ::spareRoom) : PressPlanes {
    private val isOpen = pack.quick != null && pack.parts.all { part -> part.sheets.all { pack.quick.hasBlock(it.name.substringBefore('/')) } }
    private val cache = if (root != null && !isOpen && SHA.matches(pack.sha256)) PlaneCache(root, pack.city, pack.sha256, limit) else null
    /** What an earlier version of the app has unpacked of this city. */
    private val old = root?.takeIf { isOpen }
    private val kept = ConcurrentHashMap<String, ByteArray>()
    private val partOf = HashMap<String, CityPack.Part>()
    private val sizeOf = HashMap<String, CityPack.SheetPlan>()
    private val locks = HashMap<String, Any>()
    private val room = UnpackRoom(room, tidy)

    init {
        for (part in pack.parts) for (sheet in part.sheets) {
            val name = sheet.name.substringBefore('/')
            if (partOf.getOrPut(name) { part } !== part) throw PackRefused(Refusal.Table, "$name lies in two parts")
            val first = sizeOf.getOrPut(name) { sheet }
            if (first.width != sheet.width || first.height != sheet.height) throw PackRefused(Refusal.Table, "$name has two sizes")
            locks.getOrPut(part.id) { Any() }
        }
        for (f in numbers.flats) {
            val sheet = sizeOf[FLAT + f.name] ?: throw PackRefused(Refusal.Missing, "no sheets of the flat ${f.name}")
            if (sheet.width != f.width || sheet.height != f.height) throw PackRefused(Refusal.Table, "the flat ${f.name} is ${sheet.width} x ${sheet.height}")
        }
        for (f in numbers.figures) sizeOf[FIGURE + f.name]?.let {
            if (it.width != f.width * f.columns || it.height != f.height * f.rows) throw PackRefused(Refusal.Table, "the figure ${f.name} is ${it.width} x ${it.height}")
        }
        for (s in numbers.skies) sizeOf[SKY + s.name]?.let {
            if (it.width != s.width || it.height != s.height) throw PackRefused(Refusal.Table, "the cloud ${s.name} is ${it.width} x ${it.height}")
        }
    }

    /** How many blocks came from where: for the log. */
    val fromCache = AtomicInteger()
    val fromPack = AtomicInteger()

    /** Bytes that each figure takes on the chip, as the pack tells its boxes. */
    val weights: IntArray = IntArray(numbers.figures.size) { i ->
        val name = FIGURE + numbers.figures[i].name
        partOf[name]?.sheets.orEmpty().filter { it.name.substringBefore('/') == name }.sumOf { s -> s.planes.sumOf { p -> if (p == null) 0 else p.box?.let { it[2] * it[3] } ?: (s.width * s.height) } }
    }

    override fun flat(number: Int): PressBlock = block(FLAT + numbers.flats[number - 1].name)

    override fun figure(figure: Int): PressBlock? = notNeeded(FIGURE + numbers.figures[figure].name)

    /** The same, but it says so if there should be one and the pack cannot give it. */
    fun sure(figure: Int): PressBlock? = (FIGURE + numbers.figures[figure].name).let { if (it in partOf) block(it) else null }

    /** The city goes on without somebody, or a cloud, that only comes in some weather: null if the pack cannot give it and does not say that it must. */
    private fun notNeeded(name: String): PressBlock? {
        val part = partOf[name] ?: return null
        return try {
            block(name)
        } catch (e: PackRefused) {
            if (part.must || e.why == Refusal.Closed) throw e
            null
        }
    }

    override fun cloud(cloud: Int): PressBlock? = notNeeded(SKY + numbers.skies[cloud].name)

    /** A layer of the strip of hours; null if the pack has none of that name. */
    fun strip(name: String): PressBlock? = (STRIP + name).let { if (it in partOf) block(it) else null }

    private fun block(name: String): PressBlock {
        val part = partOf.getValue(name)
        stored(name)?.let { return it }
        synchronized(locks.getValue(part.id)) {
            // Somebody may have unpacked it while we waited.
            stored(name)?.let { return it }
            var mine: PressBlock? = null
            unpack(part) { b ->
                if (b.name == name) mine = b
                keep(b)
            }
            return mine ?: throw PackRefused(Refusal.Missing, "no $name")
        }
    }

    /**
     * Unpacks what is not in the cache yet, part by part, for a quicker next time. It stops when [goOn] says no. For the time after the first picture: it
     * takes a thread for seconds.
     */
    fun fill(goOn: () -> Boolean) {
        old?.let { PlaneCache.forget(it, pack.city) }
        val cache = cache ?: return
        for (part in pack.parts) {
            val names = part.sheets.map { it.name.substringBefore('/') }.distinct()
            if (names.isEmpty()) continue
            if (!goOn()) return
            synchronized(locks.getValue(part.id)) {
                if (names.any { !cache.has(it) && !kept.containsKey(it) }) try {
                    unpack(part, ::keep)
                } catch (e: PackRefused) {
                    // Whoever needs it will hear of it.
                    if (e.why == Refusal.Closed) return
                }
            }
        }
    }

    private fun stored(name: String): PressBlock? {
        val sheet = sizeOf.getValue(name)
        val bytes = kept[name]
        val block = if (bytes != null) PlaneBytes.read(bytes, pack.sha256, name) else pack.quick?.block(name)?.let { PlaneBytes.read(it, pack.sha256, name) } ?: cache?.read(name)
        if (block == null || block.width != sheet.width || block.height != sheet.height) return null
        fromCache.incrementAndGet()
        return block
    }

    private fun keep(block: PressBlock) {
        val bytes = PlaneBytes.write(block, pack.sha256)
        if (cache?.write(block.name, bytes) != true) kept[block.name] = bytes
    }

    /** Every block, out of the pack itself: for the tool that lays it open. */
    fun all(take: (PressBlock) -> Unit) = pack.parts.filter { it.sheets.isNotEmpty() }.forEach { unpack(it, take) }

    private fun unpack(part: CityPack.Part, take: (PressBlock) -> Unit) {
        val need = pack.roomFor(listOf(part.id))
        room.take(need) { all ->
            var name: String? = null
            var planes = arrayOfNulls<PressPlane>(PlaneName.entries.size)
            fun done() = name?.let {
                take(PressBlock(it, sizeOf.getValue(it).width, sizeOf.getValue(it).height, planes))
                planes = arrayOfNulls(PlaneName.entries.size)
                fromPack.incrementAndGet()
            }
            val seen = HashSet<String>()
            pack.sheets(listOf(part.id), all) { sheet ->
                val (block, letter) = sheet.name.split('/').let { it[0] to it.getOrNull(1) }
                if (block != name) {
                    done()
                    if (!seen.add(block)) throw PackRefused(Refusal.Table, "the sheets of $block are not together")
                    name = block
                }
                sheet.planes.forEachIndexed { channel, bytes ->
                    if (bytes != null) PlaneName.entries.find { it.name == "$letter$channel" }?.let { planes[it.ordinal] = cut(bytes, sheet.width, sheet.height) }
                }
            }
            done()
        }
    }

    override fun close() {
        pack.close()
        kept.clear()
    }

    companion object {
        private const val FLAT = "place."
        private const val FIGURE = "people."
        private const val STRIP = "strip."
        private const val SKY = "sky."
        /** In the cache folder, all cities together. */
        const val MAX_BYTES = 16_000_000L
        private val SHA = Regex("[0-9a-f]{64}")

        private fun spareRoom(): Long = Runtime.getRuntime().run { (maxMemory() - totalMemory() + freeMemory()) / 2 }

        /** Two or three threads, and one core left for the glass. */
        fun workers(): ExecutorService {
            val many = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 3)
            return Executors.newFixedThreadPool(many) { Thread(it, "city planes").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }
        }

        /** The part of a plane that holds anything, with a rim of nought where the sheet goes on; null if it is nought all over. */
        fun cut(bytes: ByteArray, w: Int, h: Int): PressPlane? {
            val none = 0.toByte()
            fun empty(y: Int): Boolean {
                for (i in y * w until y * w + w) if (bytes[i] != none) return false
                return true
            }
            var top = 0
            while (top < h && empty(top)) top++
            if (top == h) return null
            var bottom = h - 1
            while (empty(bottom)) bottom--
            var left = w
            var right = -1
            for (y in top..bottom) {
                val row = y * w
                var x = 0
                while (x < left && bytes[row + x] == none) x++
                if (x < left) left = x
                x = w - 1
                while (x > right && bytes[row + x] == none) x--
                if (x > right) right = x
            }
            val x = maxOf(0, left - 1)
            val y = maxOf(0, top - 1)
            val cw = minOf(w - 1, right + 1) - x + 1
            val ch = minOf(h - 1, bottom + 1) - y + 1
            if (cw == w && ch == h) return PressPlane(bytes, 0, 0, w, h)
            val out = ByteArray(cw * ch)
            for (v in 0 until ch) bytes.copyInto(out, v * cw, (y + v) * w + x, (y + v) * w + x + cw)
            return PressPlane(out, x, y, cw, ch)
        }
    }
}

/** The memory in which the workers of one shelf unpack. [free] says how much there is, and [tidy] collects what nobody needs any more: until then it counts as taken. */
internal class UnpackRoom(private val free: () -> Long, private val tidy: () -> Unit) {
    private val turn = ReentrantLock()
    private val less = turn.newCondition()
    private var taken = 0L

    /** Does a [work] that needs so many bytes, and tells it how many it may take. That can be less than it needs: then it has to refuse. */
    fun <T> take(need: Long, work: (Long) -> T): T {
        val all = turn.withLock {
            var all = free()
            // Two at once only if both fit. Whoever was waited for has given his room back, so it is measured anew each time.
            while (taken > 0 && taken + need > all) {
                less.await()
                all = free()
            }
            if (need > all) {
                tidy()
                all = free()
            }
            taken += need
            all
        }
        try {
            return work(all)
        } finally {
            turn.withLock {
                taken -= need
                less.signalAll()
            }
        }
    }
}

/**
 * The folder of one pack among those of others. When a city comes with another pack, what was unpacked of the old one goes; and the longest
 * unused cities go when all together take more than [limit].
 */
internal class PlaneCache(private val root: File, city: String, private val sha256: String, limit: Long) {
    private val folder = File(root, "$city.$sha256")

    init {
        val others = root.listFiles().orEmpty().filter { it != folder && it.isDirectory && NAME.matches(it.name) }
        val (old, rest) = others.partition { it.name.substringBeforeLast('.') == city }
        old.forEach { it.deleteRecursively() }
        var sum = folder.size()
        for (f in rest.sortedByDescending { it.lastModified() }) {
            sum += f.size()
            if (sum > limit) f.deleteRecursively()
        }
        folder.mkdirs()
        folder.setLastModified(System.currentTimeMillis())
        // What was being written when the app ended.
        folder.listFiles().orEmpty().forEach { if (it.name.endsWith(PART)) it.delete() }
    }

    private fun File.size() = listFiles().orEmpty().sumOf { it.length() }

    /** Names come out of a pack, so they are no names for files. */
    private fun file(name: String) = File(folder, CityStore.sha256(name.toByteArray()).take(20))

    fun has(name: String) = file(name).isFile

    fun read(name: String): PressBlock? {
        val file = file(name)
        if (!file.isFile) return null
        if (file.length() > MAX_FILE) {
            file.delete()
            return null
        }
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return null
        }
        return PlaneBytes.read(bytes, sha256, name) ?: null.also { file.delete() }
    }

    /** False if the disk does not take it. */
    fun write(name: String, bytes: ByteArray): Boolean = file(name).replace(bytes)

    companion object {
        private const val MAX_FILE = 32_000_000L
        const val PART = ".part"
        private val NAME = Regex("[a-z0-9_-]{1,32}\\.[0-9a-f]{64}")

        /** Whatever lies there of [city], whichever pack it came from. */
        fun forget(root: File, city: String) = root.listFiles().orEmpty().filter { NAME.matches(it.name) && it.name.substringBeforeLast('.') == city }.forEach { it.deleteRecursively() }
    }
}

/** Puts [bytes] in the place of this file, whole or not at all. False if the disk does not take them. */
internal fun File.replace(bytes: ByteArray): Boolean {
    val part = File(path + PlaneCache.PART)
    return try {
        FileOutputStream(part).use { it.write(bytes) }
        CityStore.replaceFile(part, this) || false.also { part.delete() }
    } catch (_: IOException) {
        part.delete()
        false
    }
}

/**
 * A block as bytes: mark, edition, checksum of the pack, length and CRC of all that follows; then name, size, and each plane with its
 * cut, deflated. [read] gives null for whatever is not exactly that.
 */
internal object PlaneBytes {
    private val MARK = "CITYPLAN".toByteArray()
    private const val EDITION = 1
    private const val HEAD = 8 + 4 + 32 + 4 + 4
    private const val MAX_SIDE = 4096
    private const val MAX_DOTS = 96_000_000L

    fun write(block: PressBlock, sha256: String, level: Int = Deflater.BEST_SPEED): ByteArray {
        val out = ByteArrayOutputStream(1 shl 16)
        val name = block.name.toByteArray()
        fun number(v: Int) = repeat(4) { out.write(v ushr (24 - it * 8)) }
        out.write(ByteArray(HEAD))
        number(name.size)
        out.write(name)
        number(block.width)
        number(block.height)
        val buffer = ByteArray(1 shl 15)
        val deflater = Deflater(level, true)
        try {
            for (n in PlaneName.entries) {
                val p = block[n] ?: continue
                deflater.reset()
                deflater.setInput(p.bytes)
                deflater.finish()
                val packed = ByteArrayOutputStream(p.bytes.size / 16 + 64)
                while (!deflater.finished()) packed.write(buffer, 0, deflater.deflate(buffer))
                for (v in intArrayOf(n.ordinal, p.x, p.y, p.width, p.height, packed.size())) number(v)
                packed.writeTo(out)
            }
        } finally {
            deflater.end()
        }
        val bytes = out.toByteArray()
        val crc = CRC32().apply { update(bytes, HEAD, bytes.size - HEAD) }.value.toInt()
        ByteBuffer.wrap(bytes).put(MARK).putInt(EDITION).put(raw(sha256)).putInt(bytes.size).putInt(crc)
        return bytes
    }

    fun read(bytes: ByteArray, sha256: String, name: String): PressBlock? {
        if (bytes.size < HEAD + 12) return null
        val b = ByteBuffer.wrap(bytes)
        val mark = ByteArray(8).also(b::get)
        if (!mark.contentEquals(MARK) || b.getInt() != EDITION) return null
        val sha = ByteArray(32).also(b::get)
        if (!sha.contentEquals(raw(sha256)) || b.getInt() != bytes.size) return null
        if (b.getInt() != CRC32().apply { update(bytes, HEAD, bytes.size - HEAD) }.value.toInt()) return null
        val inflater = Inflater(true)
        return try {
            val length = b.getInt()
            if (length !in 1..b.remaining() - 8 || String(ByteArray(length).also(b::get)) != name) return null
            val w = b.getInt()
            val h = b.getInt()
            if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE) return null
            val planes = arrayOfNulls<PressPlane>(PlaneName.entries.size)
            var dots = 0L
            while (b.hasRemaining()) {
                if (b.remaining() < 24) return null
                val (n, x, y, cw, ch) = IntArray(5) { b.getInt() }
                val packed = b.getInt()
                if (n !in planes.indices || planes[n] != null || cw !in 1..w || ch !in 1..h || x !in 0..w - cw || y !in 0..h - ch || packed !in 1..b.remaining()) return null
                dots += cw.toLong() * ch
                if (dots > MAX_DOTS) return null
                val plane = ByteArray(cw * ch)
                inflater.reset()
                inflater.setInput(bytes, b.position(), packed)
                var at = 0
                while (at < plane.size) at += inflater.inflate(plane, at, plane.size - at).also { if (it == 0) return null }
                // All of it, and nothing more.
                if (inflater.inflate(ByteArray(1)) != 0 || !inflater.finished()) return null
                b.position(b.position() + packed)
                planes[n] = PressPlane(plane, x, y, cw, ch)
            }
            PressBlock(name, w, h, planes)
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    fun raw(sha256: String) = ByteArray(32) { sha256.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
