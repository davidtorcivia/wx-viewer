package zone.disinfo.wx.city

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest

/** The phone's storage cannot take it. Another one than an [IOException] of the network, after which one would try again. */
internal class StorageRefused(cause: Throwable? = null) : IOException("The storage cannot take it", cause)

/** What [CityStore.finish] found. */
internal enum class Finished {
    Right,
    /** All of it is there, and it is something else. */
    Wrong,
    /** It is not all there, or gone: that says nothing about the pack. */
    Short,
}

/**
 * The fetched packs in [folder], at most [limit] bytes together. A pack lies here under the name of its whole checksum, and
 * only after that has been found right, so a file that is half there is never taken for a pack. Not for the main thread.
 */
internal class CityStore(
    private val folder: File,
    private val limit: Long = MAX_BYTES,
    private val now: () -> Long = System::currentTimeMillis,
    private val free: () -> Long = { roomAt(folder) },
    private val write: (File, Boolean) -> OutputStream = ::FileOutputStream,
) {
    class Stored(val file: File, val city: String, val version: Int, val sha256: String)

    private fun name(entry: CityEntry) = "${entry.city}.${entry.version}.${entry.sha256}"
    private fun file(entry: CityEntry) = File(folder, name(entry) + PACK)
    private fun part(entry: CityEntry) = File(folder, name(entry) + PART)
    private fun bad(entry: CityEntry) = File(folder, name(entry) + BAD)

    private fun files(): List<File> = folder.listFiles().orEmpty().toList()

    private fun stored(): List<Stored> = files().mapNotNull { f ->
        NAME.matchEntire(f.name)?.destructured?.let { (city, version, sha) -> Stored(f, city, version.toInt(), sha) }
    }

    @Synchronized
    fun size(): Long = files().sumOf { it.length() }

    @Synchronized
    fun has(entry: CityEntry): Boolean = file(entry).length() == entry.bytes.toLong()

    /** The packs of [city], the newest first. */
    @Synchronized
    fun of(city: String): List<Stored> = stored().filter { it.city == city }.sortedByDescending { it.version }

    /** All of it, if it is still what was put here; otherwise it is thrown away. */
    @Synchronized
    fun read(pack: Stored): ByteArray? {
        val bytes = try {
            if (pack.file.length() in 1..CityPack.MAX_FILE) pack.file.readBytes() else null
        } catch (_: IOException) {
            null
        }
        if (bytes == null || sha256(bytes) != pack.sha256) {
            pack.file.delete()
            return null
        }
        pack.file.setLastModified(now())
        return bytes
    }

    @Synchronized
    fun drop(pack: Stored) {
        pack.file.delete()
    }

    /** What this pack turned out to be shall not be fetched again today. */
    @Synchronized
    fun condemn(city: String, version: Int, sha256: String) {
        try {
            folder.mkdirs()
            File(folder, "$city.$version.$sha256$BAD").run { createNewFile(); setLastModified(now()) }
        } catch (_: IOException) {
            // Then it is fetched once more, that is all.
        }
    }

    @Synchronized
    fun isCondemned(entry: CityEntry): Boolean = bad(entry).run { exists() && now() - lastModified() in 0 until CONDEMNED }

    /**
     * Makes room for [bytes] more by throwing out the longest unused: first what a newer version has replaced, then cities of
     * no saved place, then those of [saved] ones, but these only if [evenSaved]. The city [shown] always stays. False if that
     * is not enough, or if the phone itself is too full; then nothing has been thrown out.
     */
    @Synchronized
    fun makeRoom(bytes: Long, shown: String?, saved: Set<String>, evenSaved: Boolean, keep: CityEntry? = null): Boolean {
        val packs = stored()
        val newest = packs.groupBy { it.city }.mapValues { (_, all) -> all.maxOf { it.version } }
        val kept = keep?.let(::part)
        // Beginnings of other packs are worth less than any whole one.
        val rest = files().filter { it.name.endsWith(PART) && it != kept }
        val order = rest + packs.filter { it.city != shown }
            .map { it to if (it.version < newest.getValue(it.city)) 0 else if (it.city in saved) 2 else 1 }
            .filter { it.second < 2 || evenSaved }
            .sortedWith(compareBy({ it.second }, { it.first.file.lastModified() }))
            .map { it.first.file }
        var over = maxOf(size() + bytes - limit, bytes + RESERVE - free())
        val out = ArrayList<File>()
        for (f in order) {
            if (over <= 0) break
            out += f
            over -= f.length()
        }
        if (over > 0) return false
        out.forEach { it.delete() }
        return true
    }

    /** Throws out what nobody can use any more: replaced packs, and beginnings and marks of packs that [catalogue] does not name. */
    @Synchronized
    fun tidy(catalogue: CityCatalogue, shown: String?) {
        val names = catalogue.entries.mapTo(HashSet()) { name(it) }
        val packs = stored()
        for (p in packs) if (p.city != shown && packs.any { it.city == p.city && it.version > p.version }) p.file.delete()
        for (f in files()) {
            val stem = f.name.removeSuffix(PART).removeSuffix(BAD).removeSuffix(TEMPORARY)
            if (stem != f.name && stem !in names) f.delete()
        }
    }

    /** Everything, but not the count of what came over networks that cost money: that has been paid. */
    @Synchronized
    fun clear() = files().filter { it.name != ALLOWANCE }.forEach { it.delete() }

    /** How much of it is here from an earlier time. */
    @Synchronized
    fun begun(entry: CityEntry): Int {
        val part = part(entry)
        if (part.length() > entry.bytes) part.delete()
        return part.length().toInt()
    }

    @Synchronized
    fun forget(entry: CityEntry) {
        part(entry).delete()
    }

    /** Writes what comes of [entry]. Several threads may hold it, and after [close] nothing more is written, whoever tries. */
    inner class Writer(private val entry: CityEntry) : AutoCloseable {
        private var out: OutputStream? = null
        private var closed = false
        private var size = 0L

        /** Goes on after the first [from] bytes; 0 begins anew. */
        fun begin(from: Int) = synchronized(this@CityStore) {
            if (closed) throw IOException("Too late")
            onDisk {
                if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder")
                out?.close()
                out = write(part(entry), from > 0)
                size = from.toLong()
            }
        }

        fun write(bytes: ByteArray, count: Int) = synchronized(this@CityStore) {
            val out = out
            if (closed || out == null) throw IOException("Too late")
            size += count
            if (size > entry.bytes) throw IOException("More than was told")
            onDisk { out.write(bytes, 0, count) }
        }

        override fun close() = synchronized(this@CityStore) {
            closed = true
            try {
                out?.close()
            } catch (_: IOException) {
                // What is missing is found when the pack is checked.
            }
            out = null
        }

        private inline fun onDisk(work: () -> Unit) = try {
            work()
        } catch (e: IOException) {
            throw StorageRefused(e)
        }
    }

    /** Takes the finished beginning in as a pack if it is one; otherwise it is thrown away. */
    @Synchronized
    fun finish(entry: CityEntry): Finished {
        val part = part(entry)
        try {
            val found = when {
                part.length() != entry.bytes.toLong() -> Finished.Short
                sha256(part.readBytes()) != entry.sha256 -> Finished.Wrong
                else -> Finished.Right
            }
            if (found != Finished.Right) return found.also { part.delete() }
            // The name must not be on the disk before the bytes are.
            FileOutputStream(part, true).use { it.fd.sync() }
            part.setLastModified(now())
            if (!part.renameTo(file(entry))) throw StorageRefused()
            return Finished.Right
        } catch (e: IOException) {
            part.delete()
            throw e as? StorageRefused ?: StorageRefused(e)
        }
    }

    /** A small text that lies beside the packs. It is there whole or not at all. */
    @Synchronized
    fun text(name: String): String? = try {
        File(folder, name).takeIf { it.length() in 1..2L * CityCatalogue.MAX_BYTES }?.readText()
    } catch (_: IOException) {
        null
    }

    @Synchronized
    fun keepText(name: String, text: String) {
        val temporary = File(folder, name + TEMPORARY)
        try {
            folder.mkdirs()
            write(temporary, false).use { it.write(text.toByteArray()) }
            if (!temporary.renameTo(File(folder, name))) temporary.delete()
        } catch (_: IOException) {
            temporary.delete()
        }
    }

    companion object {
        /** A dozen cities. */
        const val MAX_BYTES = 12_000_000L
        /** This much of the phone's storage is left to others. */
        const val RESERVE = 50_000_000L
        const val CONDEMNED = 24 * 3_600_000L
        const val ALLOWANCE = "allowance"
        private const val PACK = ".pack"
        private const val PART = ".part"
        private const val BAD = ".bad"
        private const val TEMPORARY = ".tmp"
        private val NAME = Regex("([a-z0-9_-]{1,32})\\.(\\d{1,9})\\.([0-9a-f]{64})\\.pack")

        /** The free bytes where [folder] is or will be: of a folder that is not there yet, the system says 0. */
        private fun roomAt(folder: File): Long = generateSequence(folder.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
