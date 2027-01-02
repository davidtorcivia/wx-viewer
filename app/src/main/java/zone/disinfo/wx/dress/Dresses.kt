package zone.disinfo.wx.dress

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import zone.disinfo.wx.city.CityCatalogue
import zone.disinfo.wx.city.CityFetcher
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.CityUse
import zone.disinfo.wx.city.Fetched
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.upTo
import zone.disinfo.wx.data.NetworkAvailability
import zone.disinfo.wx.data.NetworkConnectivity
import zone.disinfo.wx.data.WeatherHttpClient
import zone.disinfo.wx.data.normalizeServerUrl

/** Where dresses are hosted: beside the packs. Empty, nothing is ever asked for and only those built into the app are worn. */
internal object DressHost {
    const val ADDRESS = "https://packs.disinfo.zone/dresses"
}

/**
 * What a page wears over its pack: one file, and for every hour of the page whether it is worn then. The press gets both by [PageDress] and learns no date
 * from them. [day] is a name for logs and tests and is shown nowhere.
 */
internal class Dress(
    val day: String,
    val sha256: String,
    private val days: DressDays,
    /** The switch in the settings, as it stands now. */
    private val isOn: () -> Boolean,
    private val bytes: () -> ByteArray,
    private val refused: (Refusal) -> Unit,
) {
    /** It could not be read: it was let go meanwhile, or spoilt on the disk. */
    @Volatile var isLost = false
        private set
    @Volatile private var isRefused = false

    /**
     * Whether it is worn at an hour of a page that has these [hours], 0 is the first. What is asked here is reckoned once, so that the answer may be asked for with every picture, from any thread.
     * Once it is switched off or refused, the answer is no, whatever is open.
     */
    fun kept(hours: PageHours): (Double) -> Boolean {
        val on = days.on(hours)
        return { hour -> !isRefused && on(hour) && isOn() }
    }

    /** The whole file, whose checksum has been found right. To be called when an hour is dressed and the first picture stands, on a worker. Throws [PackRefused]. */
    fun read(): ByteArray = try {
        bytes()
    } catch (e: PackRefused) {
        isLost = true
        throw e
    }

    /** Says that it was refused while it was read: then it is not given again, unless only memory was short. The page goes on without it. From any thread. */
    fun refuse(why: Refusal) {
        isRefused = true
        refused(why)
    }
}

/**
 * The door to the dresses. It knows which day is near, fetches what a place will wear and throws it away when the day is over. Nothing
 * waits for it: a page without an answer from here is the page of every day.
 */
internal class Dresses(
    /** Opens a file that is built into the app; [IOException] if there is none of this name. */
    private val built: (String) -> InputStream,
    private val store: CityStore,
    /** Null when nothing is hosted. */
    private val fetcher: CityFetcher?,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val own: DressCatalogue by lazy {
        try {
            built(DressCatalogue.FILE).use { it.upTo(CityCatalogue.MAX_BYTES + 1) }.decodeToString().let(DressCatalogue::read)
        } catch (_: IOException) {
            null
        } ?: DressCatalogue(emptyList(), 0)
    }

    /** The host's list with the text it was read from: it is asked for with every page, and read anew only when it has changed. */
    @Volatile private var hosted: Pair<String, DressCatalogue>? = null

    private val news = MutableStateFlow(0)

    /** Goes up whenever [of] may answer something else than before. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    private val answers = MutableStateFlow(0)

    /** Goes up whenever a dress that somebody has open may be worn no longer, or again: it was switched, refused or withdrawn. Nothing need be opened for that, but pictures of such hours are others now. */
    val answered: StateFlow<Int> = answers.asStateFlow()

    /** The switch in the settings. Until somebody has told it, nothing is fetched and nothing worn. */
    @Volatile private var isOn: Boolean? = null
    private val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What is being done, and whether it may be broken off. Every work waits for the one before it. */
    private var work: Job? = null
    private var fetching: Job? = null

    /** The one list that counts: the host's, or the app's own if that is newer or the host has none. Never both, or what was taken out of the one would live on in the other. */
    private fun list(): DressCatalogue {
        val theirs = fetcher?.listText()?.let { text -> (hosted?.takeIf { it.first == text } ?: DressCatalogue.read(text)?.let { text to it }?.also { hosted = it })?.second }
        return (theirs?.takeIf { it.serial >= own.serial } ?: own).also {
            val before = names
            names = it.names
            if (!it.names.containsAll(before)) {
                news.update { n -> n + 1 }
                answers.update { n -> n + 1 }
            }
        }
    }

    /** What is in the list, as it was last read. A dress that is taken out of it is worn no longer, on an open page too. */
    @Volatile private var names: Set<String> = emptySet()

    /** By the checksum of a file, that of the pack it lies over, as its head says it. */
    private val overs = ConcurrentHashMap<String, String>()

    private fun isHere(entry: DressEntry) = store.has(entry.stored) || isBuiltIn(entry)

    /** An older file of the same day over the same pack, which serves until [entry] itself is here. When it is worn the list says: that of two never meet was held only against that. */
    private fun elder(entry: DressEntry): DressEntry? {
        val stored = store.of(entry.name).filter { it.version < entry.version && it.sha256 !in broken && (overs[it.sha256] ?: store.read(it)?.let(DressHead::over)?.also { over -> overs[it.sha256] = over }) == entry.over.sha256 }
            .map { entry.copy(bytes = it.file.length().toInt(), sha256 = it.sha256, version = it.version) }
        val built = own.entries.filter { it.name == entry.name && it.over == entry.over && it.version < entry.version && it.sha256 !in broken && isBuiltIn(it) }.map { it.copy(days = entry.days) }
        return (stored + built).maxByOrNull { it.version }
    }

    /** The same for somebody who works where no page may be open, as a wallpaper does: what the page has said goes before what he has [read] in the settings, for that may be older. */
    fun keepIfUntold(read: Boolean) {
        if (isOn == null) keep(read)
    }

    /** The switch. Off, what is being fetched is broken off and all that was fetched goes. */
    fun keep(on: Boolean) {
        if (isOn == on) return
        isOn = on
        // The list is read while the page opens its pack, so that nobody waits for it.
        if (on) scope.launch { list() } else after { empty() }
        news.update { it + 1 }
        answers.update { it + 1 }
    }

    /**
     * Says from which packs the place on the screen and the [saved] ones are printed. Fetches, in the background, what they wear in the
     * next days. Whoever calls this has his first picture already.
     */
    fun look(shown: DressBase?, saved: List<DressBase>) {
        if (fetcher == null || isOn != true) return
        after(mayBreakOff = true) { fetch(fetcher, shown, saved) }
    }

    /** One after the other: a fetching that is no longer wanted is broken off, a clearing never. */
    private fun after(mayBreakOff: Boolean = false, next: suspend () -> Unit): Job = synchronized(this) {
        fetching?.cancel()
        val last = work
        scope.launch {
            last?.join()
            next()
        }.also {
            work = it
            fetching = it.takeIf { mayBreakOff }
        }
    }

    private suspend fun fetch(fetcher: CityFetcher, shown: DressBase?, saved: List<DressBase>) {
        // Before anything else, for a phone without a network too.
        store.keepOnly(due().flatMap(::files))
        fetcher.refreshCatalogue()
        val due = due()
        store.keepOnly(due.flatMap(::files))
        val wanted = (listOfNotNull(shown) + saved).distinct().flatMap { base -> due.filter { it.over == base } }
        if (wanted.isEmpty()) return
        val use = CityUse(wanted.first().name, wanted.mapTo(HashSet()) { it.name })
        for (entry in wanted) {
            if (entry.sha256 in broken || store.has(entry.stored) || isBuiltIn(entry)) continue
            if (fetcher.fetch(entry.stored, use, forShown = entry.over == shown) == Fetched.Here) news.update { it + 1 }
        }
    }

    /** What is kept of [entry]: the file, and until that is here the one before it. */
    private fun files(entry: DressEntry) = listOfNotNull(entry, if (store.has(entry.stored)) null else elder(entry)).map { it.stored }

    /**
     * What is worn somewhere between now and [BEFORE] days from now. Where, it does not ask: the day begins first and ends last at the
     * two ends of the world, and for the one day more nobody needs to know the zone of a place that is not on the screen.
     */
    private fun due(): List<DressEntry> {
        fun wall(offset: ZoneOffset) = LocalDateTime.ofInstant(Instant.ofEpochMilli(now()), offset)
        val until = wall(ZoneOffset.ofHours(14)).plusDays(BEFORE)
        return list().entries.filter { it.days.next(wall(ZoneOffset.ofHours(-12)), until) != null }.sortedBy { it.days.next(wall(ZoneOffset.ofHours(-12)), until) }
    }

    /** What the page with these [hours] wears over [base]: of two days the nearer one that is here. Null on most days. It looks at the disk, so not on the main thread. */
    fun of(base: DressBase, page: PageHours): Dress? {
        if (isOn != true) return null
        return list().entries.filter { it.over == base }
            .mapNotNull { e -> e.days.next(page)?.let { e to it } }.sortedBy { it.second }
            .firstNotNullOfOrNull { (e) -> e.takeIf { it.sha256 !in broken && isHere(it) } ?: elder(e) }
            ?.let { e -> Dress(e.day, e.sha256, e.days, { isOn == true && e.name in names }, { bytes(e) }, { refuse(e, it) }) }
    }

    private fun bytes(entry: DressEntry): ByteArray {
        if (isOn != true) throw PackRefused(Refusal.Closed, "no days are kept")
        store.of(entry.name).find { it.sha256 == entry.sha256 }?.let(store::read)?.let { return it }
        val own = try {
            built(entry.file).use { it.upTo(entry.bytes + 1) }
        } catch (_: IOException) {
            // It has been let go meanwhile. That says nothing against it.
            throw PackRefused(Refusal.Closed, "no ${entry.file}")
        }
        if (CityStore.sha256(own) != entry.sha256) throw PackRefused(Refusal.Checksum, entry.file)
        return own
    }

    private fun isBuiltIn(entry: DressEntry): Boolean = own.entries.any { it.name == entry.name && it.sha256 == entry.sha256 } && try {
        built(entry.file).close()
        true
    } catch (_: IOException) {
        false
    }

    private fun refuse(entry: DressEntry, why: Refusal) {
        if (why != Refusal.Closed) answers.update { it + 1 }
        if (why == Refusal.Big || why == Refusal.Closed || !broken.add(entry.sha256)) return
        Log.w(TAG, "${entry.file} is not worn: $why")
        news.update { it + 1 }
        scope.launch {
            for (d in store.of(entry.name)) if (d.sha256 == entry.sha256) {
                store.condemn(d.city, d.version, d.sha256)
                store.drop(d)
            }
        }
    }

    fun diskBytes(): Long = store.size()

    /** Forgets all that was fetched. It comes again when somebody [look]s. */
    suspend fun clear() = after { empty() }.join()

    private fun empty() {
        store.clear()
        fetcher?.invalidateCatalogue()
        news.update { it + 1 }
    }

    companion object {
        private const val TAG = "Dresses"

        /** Days from which on a dress is fetched. */
        const val BEFORE = 14L
        /** For a hundred of them. Nobody has so many at once. */
        const val MAX_BYTES = 8_000_000L
        /** In 30 days, over networks that may cost money. */
        const val METERED = 1_000_000L

        @Volatile private var one: Dresses? = null

        fun of(context: Context): Dresses = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val store = CityStore(File(app.filesDir, DressCatalogue.FOLDER), MAX_BYTES, ending = DressEntry.ENDING)
                val network = object : CityNetwork {
                    override fun isOnline() = NetworkConnectivity.status(app) != NetworkAvailability.OFFLINE
                    override fun isMetered() = NetworkConnectivity.isMetered(app)
                }
                Dresses(
                    built = { app.assets.open("${DressCatalogue.FOLDER}/$it") },
                    store = store,
                    fetcher = DressHost.ADDRESS.takeIf { it.isNotEmpty() }?.let { fetcher(normalizeServerUrl(it), store, network) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                ).also { one = it }
            }
        }

        /** The fetcher of the packs, with a list and an allowance of its own. */
        fun fetcher(
            address: String,
            store: CityStore,
            network: CityNetwork,
            http: WeatherHttpClient = WeatherHttpClient(Semaphore(3)),
            now: () -> Long = System::currentTimeMillis,
            pause: suspend (Long) -> Unit = { delay(it) },
        ) = CityFetcher(address, store, network, http, now, pause, list = DressCatalogue.FILE, isSound = { DressCatalogue.read(it) != null }, allowance = METERED)
    }
}
