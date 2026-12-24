package zone.disinfo.wx.city

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    const val ADDRESS = ""
}

/**
 * The door to the cities. Which one a place has is looked up on the phone; its pack is the newest sound one of those built
 * into the app and those fetched; and where there is none, there is null, and the river goes on. A pack comes through the
 * same checks whichever way it came.
 */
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

    /** Goes up when a pack has come. Whoever shows a place may then [open] it again. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    private class Wish(val shown: Place?, val saved: List<Place>)

    private val wish = AtomicReference<Wish?>(null)
    private val turn = Mutex()

    /** The app's own catalogue and the host's as one. */
    private fun catalogue(): CityCatalogue = fetcher?.catalogue()?.let(own::with) ?: own

    /**
     * Says that [shown] is on the screen and that these places are [saved]. Fetches what they lack, the shown one first, in
     * the background. Costs nothing when nothing is hosted.
     */
    fun look(shown: Place?, saved: List<Place>) {
        if (fetcher == null) return
        wish.set(Wish(shown, saved))
        scope.launch {
            turn.withLock {
                // Only the last wish counts: the places before it have gone from the screen.
                while (true) fetch(fetcher, wish.get() ?: return@withLock)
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
        store.tidy(catalogue, shown?.city)
        for (entry in (listOfNotNull(shown) + saved).distinct()) {
            if (changed()) return
            if (!entry.readable || entry.version <= builtIn(entry.city) || store.has(entry)) continue
            if (fetcher.fetch(entry, use, forShown = entry == shown) == Fetched.Here) news.update { it + 1 }
        }
        wish.compareAndSet(wished, null)
    }

    /** The version of [city] in the app itself; 0 if its pack was left out of the build. */
    private fun builtIn(city: String): Int = own[city]?.takeIf { it.readable && isBuiltIn(city) }?.version ?: 0

    private fun isBuiltIn(city: String) = try {
        built("$city.pack").close()
        true
    } catch (_: IOException) {
        false
    }

    /**
     * The opened pack of the city that [place] lies in, or null: then it has none, or none that can be used. Whoever takes it
     * must close it when its picture leaves the screen.
     */
    suspend fun open(place: Place): CityPack? = withContext(Dispatchers.IO) {
        catalogue().near(place)?.let { open(it.city) }
    }

    /** The newest sound pack of [city], wherever it lies. A spoilt one is thrown away and the next older one is taken. */
    fun open(city: String): CityPack? {
        val ours = own[city]?.takeIf { it.readable }
        val fetched = if (fetcher == null) emptyList() else store.of(city)
        for (pack in fetched) {
            if (ours != null && pack.version <= ours.version) break
            val bytes = store.read(pack) ?: continue
            opened(bytes, city, pack.version)?.let { return it }
            store.condemn(city, pack.version, pack.sha256)
            store.drop(pack)
        }
        if (ours != null) builtIn(ours)?.let { return it }
        // The own one is broken or left out. An older one from the host is better than none.
        return fetched.filter { ours != null && it.version <= ours.version }.firstNotNullOfOrNull { p -> store.read(p)?.let { opened(it, city, p.version) } }
    }

    private fun builtIn(entry: CityEntry): CityPack? = try {
        // One byte more than is told, to see whether there is more.
        val bytes = built("${entry.city}.pack").use { it.upTo(entry.bytes + 1) }
        if (bytes.size == entry.bytes && CityStore.sha256(bytes) == entry.sha256) opened(bytes, entry.city, entry.version) else null
    } catch (_: IOException) {
        null
    }

    private fun opened(bytes: ByteArray, city: String, version: Int): CityPack? = try {
        CityPack.open(bytes).takeIf { it.city == city && it.version == version }
    } catch (_: PackRefused) {
        null
    }

    /** Forgets every fetched pack. Those built in stay. */
    suspend fun clear() = withContext(Dispatchers.IO) { store.clear() }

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

private fun InputStream.upTo(most: Int): ByteArray {
    val out = ByteArray(most)
    var size = 0
    while (size < most) {
        val count = read(out, size, most - size)
        if (count < 0) break
        size += count
    }
    return if (size == most) out else out.copyOf(size)
}
