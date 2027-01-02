package zone.disinfo.wx.city

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONObject
import zone.disinfo.wx.data.Place

/** One pack as a catalogue tells it. [around] null: it serves no place, as the river, which stands in everywhere. */
internal data class CityEntry(
    val city: String,
    val name: String,
    val version: Int,
    val format: Int,
    val engine: Int,
    val bytes: Int,
    val sha256: String,
    val around: Circle?,
    /** The [CityPack.kind] of its pack; null for the first kind of all. */
    val kind: String? = null,
    /** What its file ends with. A dress is stored and fetched as a pack is, under its own ending. */
    val ending: String = CityStore.PACK,
) {
    data class Circle(val lat: Double, val lon: Double, val km: Double)

    /** On a host. A file of this name never changes, so it may be kept for ever by everybody on the way. */
    val hosted: String get() = "$city.$version.${sha256.take(12)}$ending"

    /** Whether this app can print it. What is too new is not even fetched. */
    val readable: Boolean get() = format == CityPack.FORMAT && engine <= CityPack.ENGINE
}

/**
 * Which cities there are and which places they serve. The app has one, and a host may have a newer one of the same form.
 * The phone looks a place up in here by itself: no place is sent anywhere.
 */
internal class CityCatalogue(val entries: List<CityEntry>) {
    operator fun get(city: String): CityEntry? = entries.find { it.city == city }

    /** The city whose circle holds the place; the nearest one where circles overlap. */
    fun near(lat: Double, lon: Double): CityEntry? = entries
        .mapNotNull { e -> e.around?.let { c -> kilometres(lat, lon, c.lat, c.lon).takeIf { it <= c.km }?.let { e to it } } }
        .minByOrNull { it.second }?.first

    fun near(place: Place): CityEntry? = near(place.lat, place.lon)

    /**
     * Both catalogues as one. For each city the higher version counts, for places the host's circle; a city that a host does
     * not name stays. One that this app cannot print yet does not hide the one it can.
     */
    fun with(hosted: CityCatalogue): CityCatalogue {
        val theirs = hosted.entries.filter { it.readable }
        val names = (entries + theirs).map { it.city }.distinct()
        return CityCatalogue(
            names.map { city ->
                val ours = get(city)
                val their = theirs.find { it.city == city }
                val best = if (ours == null || their != null && their.version > ours.version) their!! else ours
                best.copy(around = their?.around ?: ours?.around)
            },
        )
    }

    companion object {
        const val FILE = "catalogue.json"
        const val MAX_BYTES = 256 shl 10
        private const val FORMAT = 1L
        private const val MAX_CITIES = 500
        private val SHA = Regex("[0-9a-f]{64}")

        /** Null if anything in it is not as it should be: a catalogue that is half right is not trusted by half. */
        fun read(text: String): CityCatalogue? {
            if (text.length > MAX_BYTES) return null
            val all = PlainJson.read(text) ?: return null
            if (all.whole("format", FORMAT..FORMAT) == null) return null
            val list = all.optJSONArray("cities")?.all<JSONObject>()?.takeIf { it.size <= MAX_CITIES } ?: return null
            val entries = list.map { o ->
                val city = o.word("city")?.takeIf { CityPack.isCityName(it) } ?: return null
                val circle = if (o.has("km")) CityEntry.Circle(
                    o.real("lat", -90.0, 90.0) ?: return null, o.real("lon", -180.0, 180.0) ?: return null, o.real("km", 0.0, 500.0) ?: return null,
                ) else null
                CityEntry(
                    city,
                    o.word("name") ?: city,
                    (o.whole("version", 1..999_999_999L) ?: return null).toInt(),
                    (o.whole("format", 0..65535L) ?: return null).toInt(),
                    (o.whole("engine", 0..1_000_000L) ?: return null).toInt(),
                    (o.whole("bytes", 1L..CityPack.MAX_FILE) ?: return null).toInt(),
                    o.word("sha256")?.takeIf(SHA::matches) ?: return null,
                    circle,
                    o.word("kind"),
                )
            }
            return CityCatalogue(entries).takeIf { entries.distinctBy { it.city }.size == entries.size }
        }

        /** Over the ground, so that it is right near the poles and across the date line too. */
        fun kilometres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            fun half(a: Double, b: Double) = sin(Math.toRadians(b - a) / 2).pow(2)
            val h = half(lat1, lat2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * half(lon1, lon2)
            return 2 * 6371 * asin(min(1.0, sqrt(h)))
        }
    }
}
