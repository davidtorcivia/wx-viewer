package zone.disinfo.wx.sheet

import android.content.Context
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.upTo
import zone.disinfo.wx.print.PackScene
import zone.disinfo.wx.print.SceneSource
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * The door to the settings, all of which are built into the app. Which one a place has is decided on the phone; no place is sent anywhere.
 *
 * [built] opens a file of `assets/sheets`, [read] makes a pack of its bytes.
 */
internal class Sheets(private val built: (String) -> InputStream, private val read: (ByteArray, String) -> SheetPack = SheetReader::open) {
    private val news = MutableStateFlow(0)

    /** Goes up when a setting has turned out to be broken: whoever shows a place must ask for its [land] again. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    private val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()

    val catalogue: SheetCatalogue by lazy {
        try {
            built(SheetCatalogue.FILE).use { it.upTo(SheetCatalogue.MAX_BYTES + 1) }.decodeToString().let(SheetCatalogue::read)
        } catch (_: IOException) {
            null
        } ?: SheetCatalogue(emptyList())
    }

    /** The setting of a place by its name, or null: then it has none that can be shown. Known at once, without reading a pack. Cities come first; that is asked elsewhere. */
    fun land(lat: Double, lon: Double): String? = SettingChoice.of(lat, lon).land.takeIf { catalogue[it] != null && it !in broken }

    /**
     * The scene of [land] for one page of a place in the latitude [lat]. Nothing is read before it is asked for a picture. Whoever takes it closes it.
     * A pack that turns out to be broken is not offered again, and [arrived] says so.
     */
    fun source(land: String, lat: Double, page: CityPage, forecast: () -> CityForecast): SceneSource =
        PackScene(SheetSource(land, lat, { open(land) }, page, forecast)) { refuse(land, it) }

    private fun open(land: String): SheetPack {
        val entry = catalogue[land]?.takeIf { land !in broken } ?: throw PackRefused(Refusal.Missing, "no sheets of $land")
        // One byte more than is told, to see whether there is more.
        val bytes = try {
            built(entry.file).use { it.upTo(entry.bytes + 1) }
        } catch (e: IOException) {
            throw PackRefused(Refusal.Missing, "$land cannot be read: ${e.message}")
        }
        if (bytes.size != entry.bytes) throw PackRefused(Refusal.Length, "$land has ${bytes.size} bytes, not ${entry.bytes}")
        if (CityStore.sha256(bytes) != entry.sha256) throw PackRefused(Refusal.Checksum, "$land is another one than the catalogue tells")
        val pack = read(bytes, entry.sha256)
        if (pack.land != land) {
            pack.close()
            throw PackRefused(Refusal.Damaged, "$land says it is ${pack.land}")
        }
        return pack
    }

    /** One that was only let go is not broken, and where memory was short another time may go better: as with the cities. */
    private fun refuse(land: String, why: PackRefused) {
        if (why.why == Refusal.Closed || why.why == Refusal.Big || !broken.add(land)) return
        Log.w(TAG, "The sheets of $land cannot be shown", why)
        news.update { it + 1 }
    }

    companion object {
        private const val TAG = "Sheets"

        @Volatile private var one: Sheets? = null

        fun of(context: Context): Sheets = one ?: synchronized(this) {
            one ?: context.applicationContext.assets.let { assets -> Sheets({ assets.open("${SheetCatalogue.FOLDER}/$it") }) }.also { one = it }
        }
    }
}
