package zone.disinfo.wx.city

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
    /** It is the right one, and this app cannot read it. */
    Foreign,
}

/**
 * The fetched packs in [folder], at most [limit] bytes together with what lies beside them. A pack lies here under the name of its
 * whole checksum, and only after that has been found right, so a file that is half there is never taken for a pack. Its `.quick` and
 * `.looks` have the same name with another ending, and go when it goes. Not for the main thread.
 */
internal class CityStore(
    private val folder: File,
    private val limit: Long = MAX_BYTES,
    private val now: () -> Long = System::currentTimeMillis,
    private val free: () -> Long = { roomAt(folder) },
    private val write: (File, Boolean) -> OutputStream = ::FileOutputStream,
    /** What the files in it end with: [CityEntry.ending]. */
    private val ending: String = PACK,
) {
    private val named = Regex("(" + NAME + ")\\.(\\d{1,9})\\.([0-9a-f]{64})" + Regex.escape(ending))

    class Stored(val file: File, val city: String, val version: Int, val sha256: String) {
        /** What the pack and the files beside it are called, without the ending. */
        val stem: String get() = "$city.$version.$sha256"
    }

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

    private fun name(entry: CityEntry) = "${entry.city}.${entry.version}.${entry.sha256}"
    private fun file(entry: CityEntry) = File(folder, name(entry) + ending)
    private fun part(entry: CityEntry) = File(folder, name(entry) + PART)
    private fun bad(entry: CityEntry) = File(folder, name(entry) + BAD)
    /** The pack and what lies beside it. */
    private fun together(pack: Stored): List<File> = listOf(pack.file) + BESIDE.map { File(folder, pack.stem + it) }.filter { it.exists() }
    private fun sidecarFile(city: String, version: Int, sha256: String, suffix: String) = File(folder, "$city.$version.$sha256$suffix")

    @Synchronized
    fun hasSidecar(entry: CityEntry, suffix: String): Boolean = sidecarFile(entry.city, entry.version, entry.sha256, suffix).length() > 0L

    /** Opens a validated cached sidecar (`.quick` or `.looks`) for a fetched [pack], or null if absent/invalid. */
    fun openSidecar(pack: Stored, suffix: String): QuickPack? {
        val f = sidecarFile(pack.city, pack.version, pack.sha256, suffix)
        if (!f.isFile || f.length() <= 0L) return null
        val opened = QuickPack.of(pack.sha256) { f.inputStream().buffered() }
        if (opened == null) f.delete()
        return opened
    }

    /**
     * Room for a sidecar of [entry] of so many [bytes], as [makeRoom] makes it. What is still to come of the pack itself is counted
     * too: what only makes it quicker must not take its place.
     */
    @Synchronized
    fun makeRoomBeside(entry: CityEntry, bytes: Long, use: CityUse, evenSaved: Boolean): Boolean {
        val rest = if (has(entry)) 0 else (entry.bytes - part(entry).length()).coerceAtLeast(0)
        return makeRoom(bytes + rest, use.shown, use.saved, evenSaved, keep = entry)
    }

    /** Atomically stores a validated sidecar (`.quick` or `.looks`) for [entry] if there is room for it; returns true if kept. */
    @Synchronized
    fun keepSidecar(entry: CityEntry, suffix: String, bytes: ByteArray, use: CityUse, evenSaved: Boolean): Boolean {
        // Looked at before anything is thrown out for it.
        if (bytes.isEmpty() || QuickPack.of(entry.sha256) { bytes.inputStream() } == null) return false
        if (!makeRoomBeside(entry, bytes.size.toLong(), use, evenSaved)) return false
        val target = sidecarFile(entry.city, entry.version, entry.sha256, suffix)
        val tmp = File(folder, "${name(entry)}$suffix$TEMPORARY")
        return try {
            folder.mkdirs()
            write(tmp, false).use { it.write(bytes) }
            tmp.setLastModified(now())
            if (!replaceFile(tmp, target)) {
                tmp.delete()
                false
            } else {
                invalidateIndex()
                true
            }
        } catch (_: IOException) {
            tmp.delete()
            false
        }
    }

    private fun files(): List<File> = folder.listFiles().orEmpty().toList()

    private fun stored(): List<Stored> = files().mapNotNull { f ->
        named.matchEntire(f.name)?.destructured?.let { (city, version, sha) -> Stored(f, city, version.toInt(), sha) }
    }

    @Synchronized
    fun size(): Long = files().sumOf { it.length() }

    /** Total bytes kept on disk for [city], including any `.quick`/`.looks` sidecars. */
    @Synchronized
    fun bytesOf(city: String): Long =
        files().filter { it.name.startsWith("$city.") && !it.name.endsWith(PART) && !it.name.endsWith(BAD) && !it.name.endsWith(TEMPORARY) }.sumOf { it.length() }

    /** Removes all fetched packs and sidecars for [city] from disk. */
    @Synchronized
    fun dropCity(city: String) {
        files().filter { OURS.matchEntire(it.name)?.groupValues?.get(1) == city }.forEach { it.delete() }
        invalidateIndex()
    }

    @Synchronized
    fun has(entry: CityEntry): Boolean = lengths()[name(entry) + ending] == entry.bytes.toLong()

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
            drop(pack)
            return null
        }
        pack.file.setLastModified(now())
        return bytes
    }

    @Synchronized
    fun drop(pack: Stored) {
        together(pack).forEach { it.delete() }
        invalidateIndex()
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
     * no saved place, then those of [saved] ones, but these only if [evenSaved]. A city goes with all that lies beside it. The city
     * [shown] always stays, and so does what is here of [keep], for which the room is. False if that is not enough, or if the phone
     * itself is too full; then nothing has been thrown out.
     */
    @Synchronized
    fun makeRoom(bytes: Long, shown: String?, saved: Set<String>, evenSaved: Boolean, keep: CityEntry? = null): Boolean {
        val packs = stored()
        val newest = packs.groupBy { it.city }.mapValues { (_, all) -> all.maxOf { it.version } }
        val coming = writing.filter { it != keep }
        val busy = (coming + listOfNotNull(keep)).mapTo(HashSet(), ::name)
        val whole = packs.mapTo(HashSet()) { it.stem }
        // Beginnings of other packs, and what lay beside a pack that is not here, are worth less than any whole one.
        val rest = files().filter { f ->
            val stem = f.name.substringBeforeLast('.')
            f.name.endsWith(TEMPORARY) || stem !in busy && (f.name.endsWith(PART) || stem !in whole && BESIDE.any(f.name::endsWith))
        }
        val order = rest.map(::listOf) + packs.filter { it.city != shown && it.stem !in busy }
            .map { it to if (it.version < newest.getValue(it.city)) 0 else if (it.city in saved) 2 else 1 }
            .filter { it.second < 2 || evenSaved }
            .sortedWith(compareBy({ it.second }, { it.first.file.lastModified() }))
            .map { together(it.first) }
        // What is just being written beside this will be as large as it was told to be.
        val more = bytes + coming.sumOf { (it.bytes - part(it).length()).coerceAtLeast(0) }
        var over = maxOf(size() + more - limit, more + RESERVE - free())
        val out = ArrayList<File>()
        for (files in order) {
            if (over <= 0) break
            out += files
            over -= files.sumOf { it.length() }
        }
        if (over > 0) return false
        out.forEach { it.delete() }
        if (out.isNotEmpty()) invalidateIndex()
        return true
    }

    /** The packs that somebody has open to write. */
    private val writing = HashSet<CityEntry>()

    /**
     * Throws out what nobody can use any more: replaced packs, beginnings and marks of packs that [catalogue] does not name, and what
     * lies beside a pack that is neither named nor here.
     */
    @Synchronized
    fun tidy(catalogue: CityCatalogue, shown: String?) {
        val names = catalogue.entries.mapTo(HashSet()) { name(it) }
        val packs = stored()
        for (p in packs) if (p.city != shown && packs.any { it.city == p.city && it.version > p.version }) drop(p)
        val here = stored().mapTo(HashSet()) { it.stem }
        for (f in files()) {
            val stem = f.name.removeSuffix(PART).removeSuffix(BAD).removeSuffix(TEMPORARY).removeSuffix(QuickPack.ENDING).removeSuffix(QuickPack.LOOKS)
            // An older pack that is still shown until the new one has come keeps what makes it quick.
            if (stem != f.name && stem !in names && !(stem in here && BESIDE.any(f.name::endsWith))) f.delete()
        }
        invalidateIndex()
    }

    /** Throws out every file, whole or begun, that belongs to none of [entries]: what was for a time only, and the time is over. */
    @Synchronized
    fun keepOnly(entries: Collection<CityEntry>) {
        val names = entries.mapTo(HashSet(), ::name)
        files().filter { f -> OURS.matches(f.name) && names.none { f.name.startsWith("$it.") } }.forEach { it.delete() }
        invalidateIndex()
    }

    private var clearEpoch = 0L

    /** Everything, but not the count of what came over networks that cost money: that has been paid. */
    @Synchronized
    fun clear() {
        clearEpoch++
        files().filter { it.name != ALLOWANCE }.forEach { it.delete() }
        invalidateIndex()
    }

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
        private var opened = false
        private var openedAt = 0L
        private var size = 0L

        /** Goes on after the first [from] bytes; 0 begins anew. */
        fun begin(from: Int) = synchronized(this@CityStore) {
            if (closed) throw IOException("Too late")
            onDisk {
                if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No folder")
                out?.close()
                out = write(part(entry), from > 0)
                opened = true
                writing += entry
                openedAt = clearEpoch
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
            if (opened) writing -= entry
            if (opened && openedAt != clearEpoch) part(entry).delete()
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
            if (!replaceFile(part, file(entry))) throw StorageRefused()
            invalidateIndex()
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
            if (!replaceFile(temporary, File(folder, name))) temporary.delete()
        } catch (_: IOException) {
            temporary.delete()
        }
    }

    companion object {
        /**
         * Twenty cities of today's weight with all that lies beside them, 3.7 MB each; and as many as the repository may hold at all
         * (16 MB of packs, 28 of `.quick`, 32 of `.looks`: docs/app-size.md). Only somebody who keeps nearly all of them gets there.
         */
        const val MAX_BYTES = 80_000_000L
        /** This much of the phone's storage is left to others. */
        const val RESERVE = 50_000_000L
        const val CONDEMNED = 24 * 3_600_000L
        const val ALLOWANCE = "allowance"
        const val PACK = ".pack"
        private const val PART = ".part"
        private const val BAD = ".bad"
        private const val TEMPORARY = ".tmp"
        private val BESIDE = listOf(QuickPack.ENDING, QuickPack.LOOKS)
        /** A city, or a place and its day. */
        private const val NAME = "[a-z0-9_-]{1,64}"
        /** Anything that belongs to one city, whatever its ending. */
        private val OURS = Regex("($NAME)\\.\\d{1,9}\\.[0-9a-f]{64}\\..+")

        /** The free bytes where [folder] is or will be: of a folder that is not there yet, the system says 0. */
        private fun roomAt(folder: File): Long = generateSequence(folder.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        internal fun replaceFile(from: File, to: File): Boolean = try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            } catch (_: IOException) {
                false
            }
        } catch (_: IOException) {
            false
        }
    }
}
