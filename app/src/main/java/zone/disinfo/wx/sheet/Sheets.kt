package zone.disinfo.wx.sheet

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.CityUse
import zone.disinfo.wx.city.Fetched
import zone.disinfo.wx.city.PackItem
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PackStatus
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.ProgramShelf
import zone.disinfo.wx.city.upTo
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.NetworkConnectivity
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.print.PackScene
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.sheet.press.SheetReader

/** Cloudflare R2/Worker host for regional land sheets. Empty disables network sheet fetching. */
internal object SheetHost {
    const val ADDRESS = "https://packs.disinfo.zone/sheets"
}

/**
 * The door to regional land sheets — seamlessly reads built-in assets when bundled, or fetches
 * and caches content-addressed `.sheets` on demand from Cloudflare R2 ([SheetHost.ADDRESS]).
 * Which land a place has, [SettingChoice] says; a bounding box from the host counts only for a land that it does not know.
 */
internal class Sheets(
    private val built: (String) -> InputStream,
    private val read: (ByteArray, String) -> SheetPack = SheetReader::open,
    private val store: SheetStore? = null,
    private val fetcher: SheetFetcher? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val programs: ProgramShelf? = null,
) {
    private val news = MutableStateFlow(0)

    /** Increments whenever a hosted sheet arrives or a sheet is marked broken. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    private val activeDownloads = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = activeDownloads.asStateFlow()

    private class Wish(val shown: Place?, val saved: List<Place>)

    private val wish = AtomicReference<Wish?>(null)
    private val turn = Mutex()
    /** Who was in front of the screen last: what he looks at must not go for what he takes from the shelf. */
    @Volatile private var lastUse = CityUse(null, emptySet())
    private val clearing = Mutex()

    /** The checksums of sheets that could not be shown since the app started. Not the lands: another sheet of the same land may be good. */
    private val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The checksum of the sheet that was opened last for a land. */
    private val openedLast = ConcurrentHashMap<String, String>()
    private val fetching: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val builtInKnown = ConcurrentHashMap<String, Boolean>()

    private val own: SheetCatalogue by lazy {
        try {
            built(SheetCatalogue.FILE).use { it.upTo(SheetCatalogue.MAX_BYTES + 1) }.decodeToString().let { SheetCatalogue.read(it, hosted = fetcher != null) }
        } catch (_: IOException) {
            null
        } ?: SheetCatalogue(emptyList())
    }

    val catalogue: SheetCatalogue get() = fetcher?.catalogue()?.let(own::with) ?: own

    /** The region for ([lat], [lon]): one that only the host knows, if its box holds the place, and otherwise what [SettingChoice] says. */
    fun land(lat: Double, lon: Double): String? {
        val cat = catalogue
        val dynamic = cat.matching(lat, lon, except = KNOWN)?.takeIf { !isLost(it) }?.land
        if (dynamic != null) return dynamic
        val chosen = SettingChoice.of(lat, lon).land
        return chosen.takeIf { cat[it]?.let { entry -> !isLost(entry) } == true }
    }

    /** Whether there is anything of the land of [entry] to show, be it a sheet from before the one that the list names. */
    private fun hasSomething(entry: SheetEntry): Boolean =
        store?.hasAny(entry.land) == true || isBuiltInGood(entry)

    private fun isBuiltInGood(entry: SheetEntry): Boolean = isBuiltIn(entry) && (own[entry.land] ?: entry).sha256 !in broken

    /** Nothing to show, and the sheet that the list names is no good: the place has the plain page until the list names another. */
    private fun isLost(entry: SheetEntry): Boolean =
        (entry.sha256 in broken || store != null && !store.hasAny(entry.land) && store.isCondemned(entry)) && !hasSomething(entry)

    /**
     * True if nothing of [land] can be shown yet, because it is being fetched from Cloudflare (or queued for fetch). While only a newer
     * sheet is on its way, the one before it is shown.
     */
    fun isPending(land: String): Boolean = fetcher != null && catalogue[land]?.let { !hasSomething(it) && !isLost(it) } == true

    /** The checksum of the sheet that a picture of [land] opened now would show; null if there is none. */
    fun standing(land: String): String? {
        val entry = catalogue[land] ?: return null
        val kept = store?.of(land).orEmpty()
        return (kept.find { it.sha256 == entry.sha256 } ?: kept.firstOrNull()?.takeIf { !isBuiltInGood(entry) })?.sha256
            ?: (own[land] ?: entry).sha256.takeIf { isBuiltInGood(entry) }
    }

    /** Prefetches the regional sheet for [shown] first, then [saved] places, in the background. */
    fun look(shown: Place?, saved: List<Place>) {
        val activeFetcher = fetcher ?: return
        val activeStore = store ?: return
        synchronized(wish) {
            wish.set(Wish(shown, saved))
            scope.launch {
                clearing.withLock { }
                turn.withLock {
                    while (true) fetch(activeFetcher, activeStore, wish.get() ?: return@withLock)
                }
            }
        }
    }

    private suspend fun fetch(fetcher: SheetFetcher, store: SheetStore, wished: Wish) {
        fun changed() = wish.get() !== wished
        fetcher.refreshCatalogue()
        val cat = catalogue
        fun entryFor(p: Place): SheetEntry? = land(p.lat, p.lon)?.let { cat[it] }
        val shown = wished.shown?.let(::entryFor)
        val saved = wished.saved.mapNotNull(::entryFor).distinct()
        val use = CityUse(shown?.land, saved.mapTo(HashSet()) { it.land })
        lastUse = use
        store.tidy(cat)
        for (entry in (listOfNotNull(shown) + saved).distinct()) {
            if (changed()) return
            if (entry.sha256 in broken || store.isCondemned(entry) || store.has(entry) || isBuiltInMatching(entry)) continue
            fetching += entry.land
            try {
                // One that is no good is news too: whoever waits for it waits in vain.
                val result = fetcher.fetch(entry, use, forShown = entry == shown)
                if (result == Fetched.Here || result == Fetched.Damaged) news.update { it + 1 }
            } finally {
                fetching -= entry.land
            }
        }
        wish.compareAndSet(wished, null)
    }

    private fun isBuiltIn(entry: SheetEntry): Boolean = builtInKnown.getOrPut(entry.file) {
        try {
            built(entry.file).close()
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Current bytes kept on disk for downloaded regional sheets. */
    fun diskBytes(): Long = store?.size() ?: 0L

    /** Offline trip pack shelf: every regional land sheet with status and size. */
    fun shelf(): List<PackItem> {
        val active = activeDownloads.value
        val activeStore = store
        return catalogue.entries
            .sortedBy { landTitle(it.land) }
            .map { entry ->
                val status = when {
                    entry.land in active -> PackStatus.Downloading
                    activeStore?.has(entry) == true -> PackStatus.Kept
                    isBuiltInMatching(entry) -> PackStatus.BuiltIn
                    else -> PackStatus.Available
                }
                val bytes = if (status == PackStatus.Kept) maxOf(entry.bytes.toLong(), activeStore?.bytesOf(entry.land) ?: 0L) else entry.bytes.toLong()
                PackItem(entry.land, landTitle(entry.land), bytes, status)
            }
    }

    /** Refreshes the hosted regional sheet catalogue on demand. */
    suspend fun refreshCatalogue() = withContext(Dispatchers.IO) {
        val activeFetcher = fetcher ?: return@withContext
        val before = activeFetcher.catalogue()?.entries
        activeFetcher.refreshCatalogue()
        if (activeFetcher.catalogue()?.entries != before) news.update { it + 1 }
    }

    /** Explicit user-initiated regional sheet download for offline travel. */
    suspend fun download(land: String): Fetched = withContext(Dispatchers.IO) {
        val activeFetcher = fetcher ?: return@withContext Fetched.Refused
        val activeStore = store ?: return@withContext Fetched.Refused
        val entry = catalogue[land] ?: return@withContext Fetched.Refused
        if (activeStore.has(entry)) return@withContext Fetched.Here
        activeDownloads.update { it + land }
        try {
            clearing.withLock { }
            val res = activeFetcher.fetch(entry, lastUse.run { copy(saved = saved + land) }, forShown = true, allowMetered = true)
            if (res == Fetched.Here) news.update { it + 1 }
            res
        } finally {
            activeDownloads.update { it - land }
        }
    }

    /** Removes a downloaded regional sheet from disk. */
    suspend fun remove(land: String) = withContext(Dispatchers.IO) {
        val activeStore = store ?: return@withContext
        clearing.withLock {
            activeStore.dropLand(land)
            news.update { it + 1 }
        }
    }

    private fun isBuiltInMatching(entry: SheetEntry): Boolean {
        val ours = own[entry.land] ?: return false
        return ours.sha256 == entry.sha256 && isBuiltIn(entry)
    }

    /** [dress]: what the page wears on some days, if it wears anything. The forecast says in which of its hours. */
    fun source(land: String, lat: Double, page: CityPage, dress: PageDress? = null, forecast: () -> CityForecast): SceneSource =
        PackScene(SheetSource(land, lat, { open(land) }, page, forecast, programs = programs, dress = { dress?.ofLand(land, it) }, kept = { it.hours::isDressed })) { refuse(land, it) }

    private fun open(land: String): SheetPack {
        val entry = catalogue[land]?.takeIf { !isLost(it) } ?: throw PackRefused(Refusal.Missing, "no sheets of $land")
        // 1. Prefer the fetched copy that the catalogue names; until it has come, the one before it
        val activeStore = store
        if (activeStore != null) {
            for (stored in activeStore.of(land).sortedByDescending { it.sha256 == entry.sha256 }) {
                val bytes = activeStore.read(stored) ?: continue
                if (stored.sha256 == entry.sha256 || !isBuiltInGood(entry)) {
                    openedLast[land] = stored.sha256
                    try {
                        val pack = read(bytes, stored.sha256)
                        if (pack.land == land) return pack
                        pack.close()
                    } catch (e: PackRefused) {
                        if (e.why == Refusal.Closed) throw e
                        Log.w(TAG, "A kept sheet of $land cannot be shown", e)
                    }
                    // One of them being no good says nothing of the others, nor of the one that is still to come.
                    spoil(activeStore, stored)
                }
            }
        }
        // 2. Built-in asset fallback, held against the app's own list: the host may name a newer one that has not come yet
        val ours = own[land] ?: entry
        openedLast[land] = ours.sha256
        val bytes = try {
            built(ours.file).use { it.upTo(ours.bytes + 1) }
        } catch (e: IOException) {
            // If hosted and not yet downloaded, treat as transient Closed/Missing without permanently breaking the land!
            if (isPending(land)) throw PackRefused(Refusal.Closed, "$land is downloading from host")
            throw PackRefused(Refusal.Missing, "$land cannot be read: ${e.message}")
        }
        if (bytes.size != ours.bytes) throw PackRefused(Refusal.Length, "$land has ${bytes.size} bytes, not ${ours.bytes}")
        if (CityStore.sha256(bytes) != ours.sha256) throw PackRefused(Refusal.Checksum, "$land is another one than the catalogue tells")
        val pack = read(bytes, ours.sha256)
        if (pack.land != land) {
            pack.close()
            throw PackRefused(Refusal.Damaged, "$land says it is ${pack.land}")
        }
        return pack
    }

    private fun refuse(land: String, why: PackRefused) {
        if (why.why == Refusal.Closed || why.why == Refusal.Big) return
        val sha256 = openedLast[land] ?: catalogue[land]?.sha256 ?: return
        if (!broken.add(sha256)) return
        Log.w(TAG, "The sheets of $land cannot be shown", why)
        store?.let { kept -> kept.of(land).find { it.sha256 == sha256 }?.let { spoil(kept, it) } }
        news.update { it + 1 }
    }

    /** Takes a sheet that is no good from the phone, and remembers for a day not to fetch it again. */
    private fun spoil(store: SheetStore, sheet: SheetStore.Stored) {
        broken += sheet.sha256
        store.condemn(sheet.land, sheet.version, sheet.sha256)
        store.drop(sheet)
        news.update { it + 1 }
    }

    suspend fun clear() {
        val activeStore = store ?: return
        clearing.withLock {
            val going = synchronized(wish) {
                wish.set(null)
                scope.coroutineContext.job.children.toList().onEach { it.cancel() }
            }
            going.joinAll()
            activeStore.clear()
            fetcher?.invalidateCatalogue()
        }
    }

    companion object {
        private const val TAG = "Sheets"

        /** The lands whose places [SettingChoice] knows. */
        private val KNOWN = Setting.entries.mapTo(HashSet()) { it.land }

        private val LAND_TITLES = mapOf(
            "alaska" to "Alaska",
            "appalachia" to "Appalachia",
            "coastal" to "Atlantic Coast",
            "desert" to "Desert Southwest",
            "gulf" to "Gulf Coast",
            "greatbasin" to "Great Basin",
            "hawaii" to "Hawaii",
            "hillcountry" to "Hill Country",
            "midwest" to "Midwest",
            "newengland" to "New England",
            "northwest" to "Pacific Northwest",
            "plains" to "Great Plains",
            "rockies" to "Rocky Mountains",
        )

        internal fun landTitle(land: String): String =
            LAND_TITLES[land] ?: land.replaceFirstChar { it.uppercase() }

        @Volatile private var one: Sheets? = null

        fun of(context: Context): Sheets = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val store = SheetStore(File(app.filesDir, SheetCatalogue.FOLDER))
                val network = object : CityNetwork {
                    override fun isOnline() = NetworkConnectivity.status(app) != NetworkAvailability.OFFLINE
                    override fun isMetered() = NetworkConnectivity.isMetered(app)
                }
                Sheets(
                    built = { app.assets.open("${SheetCatalogue.FOLDER}/$it") },
                    store = store,
                    fetcher = SheetHost.ADDRESS.takeIf { it.isNotEmpty() }?.let { SheetFetcher(normalizeServerUrl(it), store, network) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    programs = ProgramShelf(File(app.cacheDir, "sheet-programs"), Build.FINGERPRINT),
                ).also { one = it }
            }
        }
    }
}
