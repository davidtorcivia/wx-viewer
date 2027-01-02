package zone.disinfo.wx.city

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.NetworkConnectivity
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.normalizeServerUrl

/**
 * Where packs are hosted: the one place that says so. Empty, nothing is ever asked for and only the cities that are built
 * into the app are used. docs/scene-packs.md says what a host must do.
 */
internal object CityHost {
    const val ADDRESS = "https://packs.disinfo.zone/cities"
}

/**
 * The door to the cities. Which one a place has is looked up on the phone; its pack is the newest sound one of those built
 * into the app and those fetched; and where there is none, there is null, and the river goes on. A pack comes through the
 * same checks whichever way it came.
 */
internal enum class PackStatus { BuiltIn, Kept, Available, Downloading }

internal data class PackItem(val id: String, val name: String, val bytes: Long, val status: PackStatus)

internal class Cities(
    /** Opens a file that is built into the app; [IOException] if there is none of this name. */
    private val built: (String) -> InputStream,
    private val store: CityStore,
    /** Null when nothing is hosted. */
    private val fetcher: CityFetcher?,
    private val scope: CoroutineScope,
) {
    private val own: CityCatalogue by lazy {
        try {
            built(CityCatalogue.FILE).use { CityCatalogue.read(String(it.readBytes())) }
        } catch (_: IOException) {
            null
        } ?: CityCatalogue(emptyList())
    }

    private val news = MutableStateFlow(0)

    /** Goes up when a pack has come, and when one has turned out to be broken. Whoever shows a place must then [open] it again. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    private val activeDownloads = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = activeDownloads.asStateFlow()

    private class Wish(val shown: Place?, val saved: List<Place>)

    private val wish = AtomicReference<Wish?>(null)
    private val turn = Mutex()
    /** Who was in front of the screen last: what he looks at must not go for what he takes from the shelf. */
    @Volatile private var lastUse = CityUse(null, emptySet())
    /** Held while the store is emptied; nobody begins to fetch meanwhile. */
    private val clearing = Mutex()
    /** The checksums of packs that broke while they were read. What is built in would come again and again otherwise. */
    private val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val builtInKnown = ConcurrentHashMap<String, Boolean>()

    /** The app's own catalogue and the host's as one. */
    private fun catalogue(): CityCatalogue = fetcher?.catalogue()?.let(own::with) ?: own

    /**
     * Says that [shown] is on the screen and that these places are [saved]. Fetches what they lack, the shown one first, in
     * the background. Costs nothing when nothing is hosted.
     */
    fun look(shown: Place?, saved: List<Place>) {
        if (fetcher == null) return
        // Together, so that whoever clears finds either both or neither.
        synchronized(wish) {
            wish.set(Wish(shown, saved))
            scope.launch {
                clearing.withLock { }
                turn.withLock {
                    // Only the last wish counts: the places before it have gone from the screen.
                    while (true) fetch(fetcher, wish.get() ?: return@withLock)
                }
            }
        }
    }

    private suspend fun fetch(fetcher: CityFetcher, wished: Wish) {
        fun changed() = wish.get() !== wished
        fetcher.refreshCatalogue()
        val catalogue = catalogue()
        val shown = wished.shown?.let(catalogue::near)
        val saved = wished.saved.mapNotNull(catalogue::near).distinct()
        val use = CityUse(shown?.city, saved.mapTo(HashSet()) { it.city })
        lastUse = use
        store.tidy(catalogue, shown?.city)
        for (entry in (listOfNotNull(shown) + saved).distinct()) {
            if (changed()) return
            val forShown = entry == shown
            if (!entry.readable || entry.version <= builtIn(entry.city) || entry.sha256 in broken) continue
            val isKit = entry.kind == zone.disinfo.wx.city.press.CityNumbers.KIND
            if (store.has(entry)) {
                // Backfill missing .looks / .quick accelerators for already-cached kit cities.
                if (isKit && (!store.hasSidecar(entry, QuickPack.LOOKS) || !store.hasSidecar(entry, QuickPack.ENDING))) {
                    coroutineScope {
                        val looks = async { fetcher.fetchSidecar(entry, QuickPack.LOOKS, use, forShown) }
                        val quick = async { fetcher.fetchSidecar(entry, QuickPack.ENDING, use, forShown) }
                        if (looks.await() || quick.await()) news.update { it + 1 }
                    }
                }
                continue
            }
            // For kit cities, fetch .pack + .looks + .quick concurrently over HTTP/2 so the city
            // opens immediately with HD first pictures and 60x faster zlib plane decoding.
            val arrivedPack = if (isKit) {
                coroutineScope {
                    val packJob = async { fetcher.fetch(entry, use, forShown) }
                    val looksJob = async { fetcher.fetchSidecar(entry, QuickPack.LOOKS, use, forShown) }
                    val quickJob = async { fetcher.fetchSidecar(entry, QuickPack.ENDING, use, forShown) }
                    val res = packJob.await()
                    if (res == Fetched.Here) {
                        // Let .quick / .looks finish alongside .pack before signalling arrival so open() sees them on the first read.
                        looksJob.await()
                        quickJob.await()
                        true
                    } else {
                        looksJob.cancel()
                        quickJob.cancel()
                        false
                    }
                }
            } else {
                fetcher.fetch(entry, use, forShown) == Fetched.Here
            }
            if (arrivedPack) news.update { it + 1 }
        }
        wish.compareAndSet(wished, null)
    }

    /** The version of [city] in the app itself; 0 if its pack was left out of the build. */
    private fun builtIn(city: String): Int = own[city]?.takeIf { it.readable && isBuiltIn(city) }?.version ?: 0

    private fun isBuiltIn(city: String): Boolean = builtInKnown.getOrPut(city) {
        try {
            built("$city.pack").close()
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Current bytes kept on disk for downloaded city packs and sidecars. */
    fun diskBytes(): Long = store.size()

    /** Offline trip pack shelf: every known city with its local/hosted status and size. */
    fun shelf(): List<PackItem> {
        val active = activeDownloads.value
        return catalogue().entries
            .filter { it.readable && it.around != null }
            .sortedBy { it.name }
            .map { entry ->
                val status = when {
                    entry.city in active -> PackStatus.Downloading
                    store.has(entry) -> PackStatus.Kept
                    isBuiltIn(entry.city) && entry.version <= builtIn(entry.city) -> PackStatus.BuiltIn
                    else -> PackStatus.Available
                }
                val bytes = if (status == PackStatus.Kept) maxOf(entry.bytes.toLong(), store.bytesOf(entry.city)) else entry.bytes.toLong()
                PackItem(entry.city, entry.name, bytes, status)
            }
    }

    /** Refreshes the hosted catalogue on demand (e.g. when opening the Offline Trip Pack Shelf). */
    suspend fun refreshCatalogue() = withContext(Dispatchers.IO) {
        val activeFetcher = fetcher ?: return@withContext
        val before = activeFetcher.catalogue()?.entries
        activeFetcher.refreshCatalogue()
        if (activeFetcher.catalogue()?.entries != before) news.update { it + 1 }
    }

    /** Explicit user-initiated download for pre-trip offline storage (allowed over metered connections). */
    suspend fun download(city: String): Fetched = withContext(Dispatchers.IO) {
        val activeFetcher = fetcher ?: return@withContext Fetched.Refused
        val entry = catalogue()[city]?.takeIf { it.readable } ?: return@withContext Fetched.Refused
        if (store.has(entry)) return@withContext Fetched.Here
        activeDownloads.update { it + city }
        try {
            clearing.withLock { }
            val use = lastUse.run { copy(saved = saved + city) }
            val isKit = entry.kind == zone.disinfo.wx.city.press.CityNumbers.KIND
            val res = if (isKit) {
                coroutineScope {
                    val packJob = async { activeFetcher.fetch(entry, use, forShown = true, allowMetered = true) }
                    val looksJob = async { activeFetcher.fetchSidecar(entry, QuickPack.LOOKS, use, forShown = true, allowMetered = true) }
                    val quickJob = async { activeFetcher.fetchSidecar(entry, QuickPack.ENDING, use, forShown = true, allowMetered = true) }
                    val r = packJob.await()
                    if (r == Fetched.Here) {
                        looksJob.await()
                        quickJob.await()
                    } else {
                        looksJob.cancel()
                        quickJob.cancel()
                    }
                    r
                }
            } else {
                activeFetcher.fetch(entry, use, forShown = true, allowMetered = true)
            }
            if (res == Fetched.Here) news.update { it + 1 }
            res
        } finally {
            activeDownloads.update { it - city }
        }
    }

    /** Removes a downloaded city pack (and its sidecars) from this phone. */
    suspend fun remove(city: String) = withContext(Dispatchers.IO) {
        clearing.withLock {
            store.dropCity(city)
            news.update { it + 1 }
        }
    }

    /**
     * The opened pack of the city that [place] lies in, or null: then it has none, or none that can be used. Whoever takes it
     * must close it when its picture leaves the screen.
     */
    suspend fun open(place: Place): CityPack? = withContext(Dispatchers.IO) {
        catalogue().near(place)?.let { open(it.city) }
    }

    /** The [CityPack.kind] of the city that [place] lies in, as its catalogue tells it, or null. No pack is opened for it, so this is known at once. */
    fun kind(place: Place): String? = catalogue().near(place)?.takeIf { it.sha256 !in broken }?.kind

    /** True if [place] belongs to a hosted city whose pack is not yet stored locally (still downloading). */
    fun isPending(place: Place): Boolean {
        if (fetcher == null) return false
        val entry = catalogue().near(place)?.takeIf { it.readable && it.sha256 !in broken } ?: return false
        return !isBuiltIn(entry.city) && !store.has(entry)
    }

    /** The name of the city of [place] and the checksum of the pack that [open] would take for it now; null if it would find none. */
    fun standing(place: Place): Pair<String, String>? {
        val city = catalogue().near(place)?.city ?: return null
        val ours = own[city]?.takeIf { it.readable }
        val fetched = if (fetcher == null) emptyList() else store.of(city).filter { it.sha256 !in broken }
        val sha256 = fetched.firstOrNull { ours == null || it.version > ours.version }?.sha256
            ?: ours?.sha256?.takeIf { it !in broken && isBuiltIn(city) }
            ?: fetched.firstOrNull()?.sha256
        return sha256?.let { city to it }
    }

    /** The newest sound pack of [city], wherever it lies. A spoilt one is thrown away and the next older one is taken. */
    fun open(city: String): CityPack? {
        val ours = own[city]?.takeIf { it.readable }
        val fetched = if (fetcher == null) emptyList() else store.of(city).filter { it.sha256 !in broken }
        for (pack in fetched) {
            if (ours != null && pack.version <= ours.version) break
            val bytes = store.read(pack) ?: continue
            val quick = store.openSidecar(pack, QuickPack.ENDING)
            val looks = store.openSidecar(pack, QuickPack.LOOKS)
            opened(bytes, city, pack.version, pack.sha256, quick, looks)?.let { return it }
            store.condemn(city, pack.version, pack.sha256)
            store.drop(pack)
        }
        if (ours != null) builtIn(ours)?.let { return it }
        // The own one is broken or left out. An older one from the host is better than none.
        return fetched.filter { ours != null && it.version <= ours.version }.firstNotNullOfOrNull { p ->
            store.read(p)?.let {
                opened(it, city, p.version, p.sha256, store.openSidecar(p, QuickPack.ENDING), store.openSidecar(p, QuickPack.LOOKS))
            }
        }
    }

    /**
     * Says that [pack], opened here, was refused while it was read, and [why]. True if that is the pack's own fault: then it is
     * thrown away if it was fetched, and not opened again, and [arrived] goes up, so that the next best one is opened. False if
     * another time may go better, because memory was short, or if it had only been let go. From any thread.
     */
    fun refuse(pack: CityPack, why: Refusal): Boolean {
        if (why == Refusal.Big || why == Refusal.Closed) return false
        if (!broken.add(pack.sha256)) return true
        news.update { it + 1 }
        if (fetcher != null) scope.launch {
            for (p in store.of(pack.city)) if (p.sha256 == pack.sha256) {
                store.condemn(p.city, p.version, p.sha256)
                store.drop(p)
            }
        }
        return true
    }

    private fun builtIn(entry: CityEntry): CityPack? = if (entry.sha256 in broken) null else try {
        // One byte more than is told, to see whether there is more.
        val bytes = built("${entry.city}.pack").use { it.upTo(entry.bytes + 1) }
        if (bytes.size == entry.bytes && CityStore.sha256(bytes) == entry.sha256) opened(bytes, entry.city, entry.version, entry.sha256, beside(entry, QuickPack.ENDING), beside(entry, QuickPack.LOOKS)) else null
    } catch (_: IOException) {
        null
    }

    private fun beside(entry: CityEntry, ending: String) = QuickPack.of(entry.sha256) { built(entry.city + ending) }

    private fun opened(bytes: ByteArray, city: String, version: Int, sha256: String, quick: QuickPack? = null, looks: QuickPack? = null): CityPack? = try {
        CityPack.open(bytes, sha256, quick, looks).takeIf { it.city == city && it.version == version }
    } catch (_: PackRefused) {
        null
    }

    /**
     * Forgets every fetched pack. Those built in stay. Whatever is being fetched is broken off first and not taken up again
     * before somebody says once more what he wants to see: it would go on into a file that is no longer there.
     */
    suspend fun clear() = withContext(Dispatchers.IO) {
        clearing.withLock {
            val going = synchronized(wish) {
                wish.set(null)
                scope.coroutineContext.job.children.toList().onEach { it.cancel() }
            }
            going.joinAll()
            store.clear()
            fetcher?.invalidateCatalogue()
        }
    }

    companion object {
        private const val FOLDER = "cities"

        @Volatile private var one: Cities? = null

        fun of(context: Context): Cities = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val store = CityStore(File(app.filesDir, FOLDER))
                val network = object : CityNetwork {
                    override fun isOnline() = NetworkConnectivity.status(app) != NetworkAvailability.OFFLINE
                    override fun isMetered() = NetworkConnectivity.isMetered(app)
                }
                Cities(
                    built = { app.assets.open("$FOLDER/$it") },
                    store = store,
                    fetcher = CityHost.ADDRESS.takeIf { it.isNotEmpty() }?.let { CityFetcher(normalizeServerUrl(it), store, network) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                ).also { one = it }
            }
        }
    }
}

internal fun InputStream.upTo(most: Int): ByteArray {
    val out = ByteArray(most)
    var size = 0
    while (size < most) {
        val count = read(out, size, most - size)
        if (count < 0) break
        size += count
    }
    return if (size == most) out else out.copyOf(size)
}
