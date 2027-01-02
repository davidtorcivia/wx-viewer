package zone.disinfo.wx.sheet

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.Finished
import zone.disinfo.wx.city.StorageRefused

/**
 * Fetched regional land sheets in [folder], capped at [limit] bytes. Mirrors [CityStore]: every
 * sheet is staged in a `.part` file, verified by exact byte size + SHA-256, fsync'd, and atomically
 * renamed under its checksummed name so no partial download is ever read as a sheet.
 */
internal class SheetStore(
    private val folder: File,
    private val limit: Long = MAX_BYTES,
    private val now: () -> Long = System::currentTimeMillis,
    private val free: () -> Long = { roomAt(folder) },
    private val write: (File, Boolean) -> OutputStream = ::FileOutputStream,
) {
    class Stored(val file: File, val land: String, val version: Int, val sha256: String)

    @Volatile private var knownLengths: Map<String, Long>? = null

    private fun lengths(): Map<String, Long> {
        knownLengths?.let { return it }
        val map = files().associate { it.name to it.length() }
        knownLengths = map
        return map
    }

    private fun invalidateIndex() {
        knownLengths = null
    }

    private fun stem(entry: SheetEntry) = "${entry.land}.${entry.version}.${entry.sha256}"
    private fun file(entry: SheetEntry) = File(folder, stem(entry) + EXT)
    private fun part(entry: SheetEntry) = File(folder, stem(entry) + PART)
    private fun bad(entry: SheetEntry) = File(folder, stem(entry) + BAD)

    private fun files(): List<File> = folder.listFiles().orEmpty().toList()

    private fun stored(): List<Stored> = files().mapNotNull { f ->
        NAME.matchEntire(f.name)?.destructured?.let { (land, ver, sha) -> Stored(f, land, ver.toInt(), sha) }
    }

    @Synchronized
    fun size(): Long = files().sumOf { it.length() }

    @Synchronized
    fun bytesOf(land: String): Long =
        files().filter { it.name.startsWith("$land.") && it.name.endsWith(EXT) }.sumOf { it.length() }

    @Synchronized
    fun dropLand(land: String) {
        for (s in of(land)) drop(s)
        files().filter { it.name.startsWith("$land.") && (it.name.endsWith(PART) || it.name.endsWith(BAD)) }.forEach { it.delete() }
        invalidateIndex()
    }

    @Synchronized
    fun has(entry: SheetEntry): Boolean = lengths()[stem(entry) + EXT] == entry.bytes.toLong()

    /** Whether there is any sheet of [land] here, the one that the catalogue names or the one before it. */
    @Synchronized
    fun hasAny(land: String): Boolean = lengths().any { (name, length) -> length > 0 && NAME.matchEntire(name)?.groupValues?.get(1) == land }

    /** Stored copies of [land], newest version first. */
    @Synchronized
    fun of(land: String): List<Stored> = stored().filter { it.land == land }.sortedWith(compareBy({ -it.version }, { -it.file.lastModified() }))

    /** Reads and checksum-verifies [sheet]; corrupt files are deleted immediately. */
    @Synchronized
    fun read(sheet: Stored): ByteArray? {
        val bytes = try {
            if (sheet.file.length() in 1..SheetCatalogue.MOST.toLong()) sheet.file.readBytes() else null
        } catch (_: IOException) {
            null
        }
        if (bytes == null || CityStore.sha256(bytes) != sheet.sha256) {
            sheet.file.delete()
            invalidateIndex()
            return null
        }
        sheet.file.setLastModified(now())
        return bytes
    }

    @Synchronized
    fun drop(sheet: Stored) {
        sheet.file.delete()
        invalidateIndex()
    }

    @Synchronized
    fun condemn(land: String, version: Int, sha256: String) {
        try {
            folder.mkdirs()
            File(folder, "$land.$version.$sha256$BAD").run { createNewFile(); setLastModified(now()) }
        } catch (_: IOException) {
            // Transient disk issue; retry next cycle.
        }
    }

    @Synchronized
    fun isCondemned(entry: SheetEntry): Boolean = bad(entry).run { exists() && now() - lastModified() in 0 until CONDEMNED }

    @Synchronized
    fun makeRoom(bytes: Long, shown: String?, saved: Set<String>, evenSaved: Boolean, keep: SheetEntry? = null): Boolean {
        val sheets = stored()
        val newest = sheets.groupBy { it.land }.mapValues { (_, all) -> all.maxOf { it.version } }
        val kept = keep?.let(::part)
        val partials = files().filter { it.name.endsWith(PART) && it != kept || it.name.endsWith(TMP) }
        val order = partials + sheets.filter { it.land != shown }
            .map { it to if (it.version < newest.getValue(it.land)) 0 else if (it.land in saved) 2 else 1 }
            .filter { it.second < 2 || evenSaved }
            .sortedWith(compareBy({ it.second }, { it.first.file.lastModified() }))
            .map { it.first.file }
        var over = maxOf(size() + bytes - limit, bytes + RESERVE - free())
        val drop = ArrayList<File>()
        for (f in order) {
            if (over <= 0) break
            drop += f
            over -= f.length()
        }
        if (over > 0) return false
        drop.forEach { it.delete() }
        if (drop.isNotEmpty()) invalidateIndex()
        return true
    }

    /**
     * Leaves one sheet of each land: the one that [catalogue] names, or, until that has come, the newest of those before it. A new sheet
     * may have the same version as the old one, so the checksum says which it is. Beginnings and marks of others go too.
     */
    @Synchronized
    fun tidy(catalogue: SheetCatalogue) {
        val stems = catalogue.entries.mapTo(HashSet()) { stem(it) }
        for (land in stored().map { it.land }.distinct()) {
            val all = of(land)
            val best = all.find { it.file.name.removeSuffix(EXT) in stems } ?: all.first()
            for (s in all) if (s !== best) s.file.delete()
        }
        for (f in files()) {
            val s = f.name.removeSuffix(PART).removeSuffix(BAD).removeSuffix(TMP)
            if (s != f.name && s !in stems) f.delete()
        }
        invalidateIndex()
    }

    private var clearEpoch = 0L

    @Synchronized
    fun clear() {
        clearEpoch++
        files().filter { it.name != ALLOWANCE }.forEach { it.delete() }
        invalidateIndex()
    }

    @Synchronized
    fun begun(entry: SheetEntry): Int {
        val p = part(entry)
        if (p.length() > entry.bytes) p.delete()
        return p.length().toInt()
    }

    @Synchronized
    fun forget(entry: SheetEntry) {
        part(entry).delete()
    }

    inner class Writer(private val entry: SheetEntry) : AutoCloseable {
        private var out: OutputStream? = null
        private var closed = false
        private var opened = false
        private var openedAt = 0L
        private var size = 0L

        fun begin(from: Int) = synchronized(this@SheetStore) {
            if (closed) throw IOException("Too late")
            onDisk {
                if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder")
                out?.close()
                out = write(part(entry), from > 0)
                opened = true
                openedAt = clearEpoch
                size = from.toLong()
            }
        }

        fun write(bytes: ByteArray, count: Int) = synchronized(this@SheetStore) {
            val stream = out
            if (closed || stream == null) throw IOException("Too late")
            size += count
            if (size > entry.bytes) throw IOException("More than told")
            onDisk { stream.write(bytes, 0, count) }
        }

        override fun close() = synchronized(this@SheetStore) {
            closed = true
            try {
                out?.close()
            } catch (_: IOException) {
            }
            out = null
            if (opened && openedAt != clearEpoch) part(entry).delete()
        }

        private inline fun onDisk(work: () -> Unit) = try {
            work()
        } catch (e: IOException) {
            throw StorageRefused(e)
        }
    }

    /** Puts a fetched sheet in the place of the one before it, but only if [reads] can read it: one from a later time must not cost the phone the picture that it has. */
    @Synchronized
    fun finish(entry: SheetEntry, reads: (ByteArray) -> Boolean = { true }): Finished {
        val p = part(entry)
        try {
            val bytes = if (p.length() == entry.bytes.toLong()) p.readBytes() else null
            val status = when {
                bytes == null -> Finished.Short
                CityStore.sha256(bytes) != entry.sha256 -> Finished.Wrong
                !reads(bytes) -> Finished.Foreign
                else -> Finished.Right
            }
            if (status != Finished.Right) return status.also { p.delete() }
            FileOutputStream(p, true).use { it.fd.sync() }
            p.setLastModified(now())
            if (!CityStore.replaceFile(p, file(entry))) throw StorageRefused()
            // The one before it has served until now. Whoever shows it has read all of it long ago.
            for (s in of(entry.land)) if (s.file != file(entry)) s.file.delete()
            invalidateIndex()
            return Finished.Right
        } catch (e: IOException) {
            p.delete()
            throw e as? StorageRefused ?: StorageRefused(e)
        }
    }

    @Synchronized
    fun text(name: String): String? = try {
        File(folder, name).takeIf { it.length() in 1..2L * SheetCatalogue.MAX_BYTES }?.readText()
    } catch (_: IOException) {
        null
    }

    @Synchronized
    fun keepText(name: String, text: String) {
        val tmp = File(folder, name + TMP)
        try {
            folder.mkdirs()
            write(tmp, false).use { it.write(text.toByteArray()) }
            if (!CityStore.replaceFile(tmp, File(folder, name))) tmp.delete()
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    companion object {
        /** Fifteen lands of the most that one may weigh, and one more that is just coming in the place of an older one. */
        const val MAX_BYTES = 64_000_000L
        const val RESERVE = 50_000_000L
        const val CONDEMNED = 24 * 3_600_000L
        const val ALLOWANCE = "allowance"
        private const val EXT = ".sheets"
        private const val PART = ".part"
        private const val BAD = ".bad"
        private const val TMP = ".tmp"
        private val NAME = Regex("([a-z]{1,24})\\.(\\d{1,9})\\.([0-9a-f]{64})\\.sheets")

        private fun roomAt(folder: File): Long = generateSequence(folder.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0
    }
}
