package zone.disinfo.wx.sheet

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityUse
import zone.disinfo.wx.city.Fetched
import zone.disinfo.wx.city.Finished
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.StorageRefused
import zone.disinfo.wx.data.HttpReply
import zone.disinfo.wx.data.WeatherHttpClient
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * Fetches regional land sheets and their catalogue from the Cloudflare R2 host ([address]) into
 * [store], supporting ETag/304 catalogue checks, resumable Range downloads, metered caps, and
 * exact SHA-256 verification.
 */
internal class SheetFetcher(
    private val address: String,
    private val store: SheetStore,
    private val network: CityNetwork,
    private val http: WeatherHttpClient = WeatherHttpClient(Semaphore(1)),
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** Whether it is a sheet of that land; throws [PackRefused] for one that this app cannot show. */
    private val isOf: (ByteArray, SheetEntry) -> Boolean = { bytes, entry -> SheetReader.open(bytes, entry.sha256).run { close(); land == entry.land } },
) {
    private val turn = Mutex()
    private val restUntil = HashMap<String, Long>()
    @Volatile private var catalogueLoaded = false
    @Volatile private var cachedCatalogue: SheetCatalogue? = null

    fun invalidateCatalogue() {
        catalogueLoaded = false
        cachedCatalogue = null
    }

    @Volatile private var resumed = false

    suspend fun fetch(entry: SheetEntry, use: CityUse, forShown: Boolean, allowMetered: Boolean = false): Fetched = turn.withLock {
        if (store.has(entry)) return Fetched.Here
        if (store.isCondemned(entry)) return Fetched.Damaged
        if (!allowMetered && resting(entry.hosted)) return Fetched.Resting
        val result = try {
            attempts(entry, use, forShown, allowMetered)
        } catch (_: StorageRefused) {
            store.forget(entry)
            Fetched.NoRoom
        }
        if (result != Fetched.Here && result != Fetched.Offline && result != Fetched.Metered) rest(entry.hosted)
        result
    }

    private suspend fun attempts(entry: SheetEntry, use: CityUse, forShown: Boolean, allowMetered: Boolean): Fetched {
        var tries = 0
        while (true) {
            var begun = store.begun(entry)
            if (begun < entry.bytes) {
                if (!network.isOnline()) return Fetched.Offline
                if (!allowMetered && !mayTake(entry.bytes - begun)) return Fetched.Metered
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
            when (store.finish(entry) { readable(it, entry) }) {
                Finished.Right -> return Fetched.Here
                Finished.Short -> return Fetched.Interrupted
                Finished.Wrong -> Unit
                // Fetched as it is on the host: once more would bring the same.
                Finished.Foreign -> {
                    store.condemn(entry.land, entry.version, entry.sha256)
                    return Fetched.Damaged
                }
            }
            if (begun == 0 || ++tries >= TRIES) {
                store.condemn(entry.land, entry.version, entry.sha256)
                return Fetched.Damaged
            }
        }
    }

    private fun readable(bytes: ByteArray, entry: SheetEntry): Boolean = try {
        isOf(bytes, entry)
    } catch (e: PackRefused) {
        Log.w("Sheets", "The fetched sheets of ${entry.land} cannot be shown", e)
        false
    }

    private suspend fun request(entry: SheetEntry, begun: Int, allowMetered: Boolean): Fetched {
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
            Fetched.Interrupted
        } finally {
            writer.close()
        }
    }

    private fun take(reply: HttpReply, entry: SheetEntry, begun: Int, writer: SheetStore.Writer, allowMetered: Boolean): Fetched {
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
        if (told != null && told != rest.toLong() || reply.code == 206 && range?.startsWith("bytes $from-") != true) {
            store.forget(entry)
            return Fetched.Refused.also { reply.body.close() }
        }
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

    fun catalogue(): SheetCatalogue? {
        if (catalogueLoaded) return cachedCatalogue
        val parsed = store.text(SheetCatalogue.FILE)?.let { SheetCatalogue.read(it.substringAfter('\n'), hosted = true) }
        cachedCatalogue = parsed
        catalogueLoaded = true
        return parsed
    }

    suspend fun refreshCatalogue() = turn.withLock {
        val seen = store.text(SEEN)?.toLongOrNull()
        if (seen != null && now() - seen in 0 until CATALOGUE_AGE || resting(SheetCatalogue.FILE)) return
        if (!network.isOnline() || !mayTake(1)) return
        val old = store.text(SheetCatalogue.FILE)?.takeIf { catalogue() != null }
        val tag = old?.substringBefore('\n').orEmpty()
        val result = try {
            http.load("$address/${SheetCatalogue.FILE}", if (tag.isNotEmpty()) mapOf("If-None-Match" to tag) else emptyMap(), totalTimeoutMs = 30_000) { reply ->
                when (reply.code) {
                    304 -> old.orEmpty()
                    200 -> reply.body.use { stream ->
                        val bytes = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            if (bytes.size() + count > SheetCatalogue.MAX_BYTES) throw IOException("Sheet catalogue is too large")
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
        // hosted = true: a host may have more lands than fit into one app, and no phone fetches them all.
        val told = if (result.isEmpty()) null else SheetCatalogue.read(result.substringAfter('\n'), hosted = true)
        if (told == null) {
            rest(SheetCatalogue.FILE)
            return
        }
        if (result != old) {
            store.keepText(SheetCatalogue.FILE, result)
            cachedCatalogue = told
            catalogueLoaded = true
        }
        store.keepText(SEEN, now().toString())
    }

    private fun resting(name: String): Boolean = restUntil[name]?.let { it - now() in 1..REST } == true

    private fun rest(name: String) {
        restUntil[name] = now() + REST
    }

    private fun spent(): Pair<Long, Long> {
        val (since, bytes) = store.text(SheetStore.ALLOWANCE)?.split(' ')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 } ?: listOf(now(), 0L)
        return if (now() - since > MONTH) now() to 0L else minOf(since, now()) to bytes
    }

    private fun mayTake(bytes: Int): Boolean = !network.isMetered() || spent().second + bytes <= METERED

    private fun spend(bytes: Int) {
        if (bytes <= 0 || !network.isMetered()) return
        val (since, before) = spent()
        store.keepText(SheetStore.ALLOWANCE, "$since ${before + bytes}")
    }

    companion object {
        /** Over metered networks in 30 days: covers ~8 regional land sheets comfortably on cellular. */
        const val METERED = 25_000_000L
        const val MONTH = 30 * 24 * 3_600_000L
        const val CATALOGUE_AGE = 6 * 3_600_000L
        const val REST = 60_000L
        private const val TRIES = 3
        private const val PAUSE = 1_000L
        private const val SEEN = "seen"
    }
}
