package zone.disinfo.wx.city

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import zone.disinfo.wx.data.HttpReply
import zone.disinfo.wx.data.WeatherHttpClient

/** Whether there is a network, and whether it may cost money. */
internal interface CityNetwork {
    fun isOnline(): Boolean
    fun isMetered(): Boolean
}

/** Who is in front of the screen, for throwing out: the [shown] city never goes, the [saved] ones last. */
internal data class CityUse(val shown: String?, val saved: Set<String>)

/** What came of asking for a pack. Every "no" but [Here] leaves everything as it was, and asking again later is right. */
internal enum class Fetched {
    Here,
    Offline,
    /** The network costs money, and this month's small allowance for that does not hold the rest of the pack. */
    Metered,
    /** The store is full of what is wanted more, or the phone's storage is full. */
    NoRoom,
    /** It broke off. What came is kept, and the next time goes on from there. */
    Interrupted,
    /** The host does not have it, or answers something else. */
    Refused,
    /** All of it came and it was not what the catalogue promised. It is not asked for again for a day. */
    Damaged,
    /** Too short a time since the last failure. */
    Resting,
}

/**
 * Brings packs and the catalogue from the host [address] into the [store], one at a time through the app's own HTTP code,
 * and by nothing but plain requests for files whose names are in the catalogue. Where the phone is, is in none of them.
 */
internal class CityFetcher(
    private val address: String,
    private val store: CityStore,
    private val network: CityNetwork,
    private val http: WeatherHttpClient = WeatherHttpClient(Semaphore(3)),
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** The list beside the packs, and whether a text is a sound one. */
    private val list: String = CityCatalogue.FILE,
    private val isSound: (String) -> Boolean = { CityCatalogue.read(it) != null },
    /** So many bytes in 30 days over networks that may cost money. */
    private val allowance: Long = METERED,
) {
    private val turn = Mutex()
    private val restUntil = HashMap<String, Long>()
    @Volatile private var listLoaded = false
    @Volatile private var cachedList: String? = null
    @Volatile private var cachedCatalogue: CityCatalogue? = null

    fun invalidateCatalogue() {
        listLoaded = false
        cachedList = null
        cachedCatalogue = null
    }

    /** After this returns [Fetched.Here] the pack lies in the store. [forShown]: somebody waits for it on the screen. */
    suspend fun fetch(entry: CityEntry, use: CityUse, forShown: Boolean, allowMetered: Boolean = false): Fetched = turn.withLock {
        // Whoever waited for his turn may find it done by the one before.
        if (store.has(entry)) return Fetched.Here
        if (store.isCondemned(entry)) return Fetched.Damaged
        if (!allowMetered && resting(entry.hosted)) return Fetched.Resting
        val result = try {
            attempts(entry, use, forShown, allowMetered)
        } catch (_: StorageRefused) {
            // A full phone needs its last bytes more than we need half a city.
            store.forget(entry)
            Fetched.NoRoom
        }
        if (result != Fetched.Here && result != Fetched.Offline && result != Fetched.Metered) rest(entry.hosted)
        result
    }

    /**
     * Best-effort fetch of an optional `.quick` or `.looks` sidecar for a hosted `kit` city pack.
     * Validated by parent pack SHA-256 + CRC32 in [QuickPack.of]; failure never blocks the pack itself, and it takes neither the
     * room nor the allowance that the pack still needs.
     */
    suspend fun fetchSidecar(entry: CityEntry, suffix: String, use: CityUse, forShown: Boolean, allowMetered: Boolean = false): Boolean {
        if (store.hasSidecar(entry, suffix)) return true
        val remote = "${entry.city}.${entry.version}.${entry.sha256.take(12)}$suffix"
        if ((!allowMetered && resting(remote)) || !network.isOnline() || (!allowMetered && !mayTakeBeside(entry, 1))) return false
        return try {
            val bytes = http.load("$address/$remote", totalTimeoutMs = 45_000) { reply ->
                if (reply.code != 200) {
                    reply.body.close()
                    return@load ByteArray(0)
                }
                val told = reply.header("Content-Length")?.trim()?.toLongOrNull()
                if (told != null && (told !in 1..MAX_SIDECAR_BYTES || (!allowMetered && !mayTakeBeside(entry, told.toInt())) || !store.makeRoomBeside(entry, told, use, forShown))) {
                    reply.body.close()
                    return@load ByteArray(0)
                }
                val out = ByteArrayOutputStream(told?.toInt()?.coerceIn(4096, MAX_SIDECAR_BYTES.toInt()) ?: 65536)
                reply.body.use { stream ->
                    val buf = ByteArray(16 shl 10)
                    while (true) {
                        val n = stream.read(buf)
                        if (n < 0) break
                        if (out.size() + n > MAX_SIDECAR_BYTES) return@load ByteArray(0)
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray()
            }
            if (bytes.isNotEmpty()) spend(bytes.size)
            if (bytes.isNotEmpty() && store.keepSidecar(entry, suffix, bytes, use, forShown)) true
            else {
                rest(remote)
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            rest(remote)
            false
        }
    }

    private suspend fun attempts(entry: CityEntry, use: CityUse, forShown: Boolean, allowMetered: Boolean): Fetched {
        var tries = 0
        while (true) {
            var begun = store.begun(entry)
            if (begun < entry.bytes) {
                if (!network.isOnline()) return Fetched.Offline
                if (!allowMetered && !mayTake(entry.bytes - begun)) return Fetched.Metered
                // Whoever only added a place does not push out the city of another one he saved.
                if (!store.makeRoom((entry.bytes - begun).toLong(), use.shown, use.saved, evenSaved = forShown, keep = entry)) return Fetched.NoRoom
                val result = request(entry, begun, allowMetered)
                if (result != Fetched.Here) {
                    val brought = store.begun(entry) > begun
                    if (result != Fetched.Interrupted || !brought || ++tries >= TRIES) return result
                    pause(PAUSE * tries)
                    continue
                }
                begun = if (resumed) begun else 0
            }
            when (store.finish(entry)) {
                Finished.Right -> return Fetched.Here
                // All of it came, and then it was not there: somebody took the file away. The pack is not to blame.
                Finished.Short -> return Fetched.Interrupted
                Finished.Wrong, Finished.Foreign -> Unit
            }
            // Perhaps only the beginning from an earlier time was spoilt. A pack that came in one piece was not.
            if (begun == 0 || ++tries >= TRIES) {
                store.condemn(entry.city, entry.version, entry.sha256)
                return Fetched.Damaged
            }
        }
    }

    /** Whether the last answer went on from where we were. */
    @Volatile private var resumed = false

    private suspend fun request(entry: CityEntry, begun: Int, allowMetered: Boolean): Fetched {
        val writer = store.Writer(entry)
        return try {
            http.load(
                "$address/${entry.hosted}",
                if (begun > 0) mapOf("Range" to "bytes=$begun-") else emptyMap(),
            ) { take(it, entry, begun, writer, allowMetered) }
        } catch (e: StorageRefused) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Some phones throw other things than an IOException when a connection goes away.
            Fetched.Interrupted
        } finally {
            // The thread that reads may still be at it after a cancellation. From here on it writes nothing.
            writer.close()
        }
    }

    private fun take(reply: HttpReply, entry: CityEntry, begun: Int, writer: CityStore.Writer, allowMetered: Boolean): Fetched {
        val from = when (reply.code) {
            200 -> 0
            206 -> begun
            416 -> {
                store.forget(entry)
                return Fetched.Refused
            }
            else -> return Fetched.Refused
        }
        val rest = entry.bytes - from
        val told = reply.header("Content-Length")?.trim()?.toLongOrNull()
        val range = reply.header("Content-Range")
        // Something else under this name: a page of the host, or a server that counts in another way.
        if (told != null && told != rest.toLong() || reply.code == 206 && range?.startsWith("bytes $from-") != true) {
            store.forget(entry)
            return Fetched.Refused.also { reply.body.close() }
        }
        // It would send all of it again, and that may be more than was allowed.
        if (!allowMetered && !mayTake(rest)) return Fetched.Metered.also { reply.body.close() }
        resumed = from > 0
        writer.begin(from)
        var left = rest
        try {
            reply.body.use { stream ->
                val buffer = ByteArray(16 shl 10)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    left -= count
                    if (left < 0) {
                        writer.close()
                        store.forget(entry)
                        return Fetched.Refused
                    }
                    writer.write(buffer, count)
                }
            }
        } finally {
            spend(rest - left)
        }
        return if (left == 0) Fetched.Here else Fetched.Interrupted
    }

    /** The host's list as it was last seen, if it is sound; null if there is none yet. Kept in memory after it was read once. */
    fun listText(): String? {
        if (listLoaded) return cachedList
        cachedList = store.text(list)?.substringAfter('\n')?.takeIf(isSound)
        listLoaded = true
        return cachedList
    }

    /** The same as the catalogue of the cities. */
    fun catalogue(): CityCatalogue? = cachedCatalogue ?: listText()?.let(CityCatalogue::read)?.also { cachedCatalogue = it }

    /** Asks the host whether its catalogue is still the same, not more often than every [CATALOGUE_AGE]. */
    suspend fun refreshCatalogue() = turn.withLock {
        val seen = store.text(SEEN)?.toLongOrNull()
        if (seen != null && now() - seen in 0 until CATALOGUE_AGE || resting(list)) return
        if (!network.isOnline() || !mayTake(1)) return
        val old = store.text(list)?.takeIf { listText() != null }
        val tag = old?.substringBefore('\n').orEmpty()
        val result = try {
            http.load("$address/$list", if (tag.isNotEmpty()) mapOf("If-None-Match" to tag) else emptyMap(), totalTimeoutMs = 30_000) { reply ->
                when (reply.code) {
                    304 -> old.orEmpty()
                    200 -> reply.body.use { stream ->
                        val bytes = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            if (bytes.size() + count > CityCatalogue.MAX_BYTES) throw IOException("The catalogue is too large")
                            bytes.write(buffer, 0, count)
                        }
                        spend(bytes.size())
                        reply.header("ETag").orEmpty().replace('\n', ' ') + "\n" + bytes.toString("UTF-8")
                    }
                    else -> ""
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
        if (result.isEmpty() || !isSound(result.substringAfter('\n'))) {
            // The one from before stays, or the app's own.
            rest(list)
            return
        }
        if (result != old) {
            store.keepText(list, result)
            cachedList = result.substringAfter('\n')
            cachedCatalogue = null
            listLoaded = true
        }
        store.keepText(SEEN, now().toString())
    }

    private fun resting(name: String): Boolean = restUntil[name]?.let { it - now() in 1..REST } == true

    private fun rest(name: String) {
        restUntil[name] = now() + REST
    }

    /* The allowance: how many bytes came over networks that may cost money, since when. */

    private fun spent(): Pair<Long, Long> {
        val (since, bytes) = store.text(CityStore.ALLOWANCE)?.split(' ')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 } ?: listOf(now(), 0L)
        return if (now() - since > MONTH) now() to 0L else minOf(since, now()) to bytes
    }

    private fun mayTake(bytes: Int): Boolean = !network.isMetered() || spent().second + bytes <= allowance

    /** For what lies beside a pack. The pack comes at the same time and is counted only when it is here. */
    private fun mayTakeBeside(entry: CityEntry, bytes: Int): Boolean = mayTake(bytes + if (store.has(entry)) 0 else entry.bytes)

    private fun spend(bytes: Int) {
        if (bytes <= 0 || !network.isMetered()) return
        val (since, before) = spent()
        store.keepText(CityStore.ALLOWANCE, "$since ${before + bytes}")
    }

    companion object {
        /** In 30 days, over networks that may cost money: the packs of five cities or more, or one or two with all that lies beside them. */
        const val METERED = 5_000_000L
        const val MONTH = 30 * 24 * 3_600_000L
        const val CATALOGUE_AGE = 6 * 3_600_000L
        const val REST = 60_000L
        private const val TRIES = 3
        private const val PAUSE = 1_000L
        private const val SEEN = "seen"
        private const val MAX_SIDECAR_BYTES = 4_000_000L
    }
}
