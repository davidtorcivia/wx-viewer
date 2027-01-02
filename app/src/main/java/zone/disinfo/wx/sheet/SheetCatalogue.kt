package zone.disinfo.wx.sheet

import org.json.JSONObject
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.all
import zone.disinfo.wx.city.whole
import zone.disinfo.wx.city.word

/** Optional geographic bounding box [south, west, north, east] of a hosted region that [SettingChoice] does not know yet. */
internal data class SheetBounds(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east
    val area: Double get() = (north - south) * (east - west)
}

/** The sheets of one [land] as the app holds or fetches them. */
internal data class SheetEntry(
    val land: String,
    val bytes: Int,
    val sha256: String,
    val version: Int = 1,
    val bounds: SheetBounds? = null,
) {
    val file: String get() = "$land.sheets"

    /** Content-addressed filename on the Cloudflare R2 host. */
    val hosted: String get() = if (version > 1) "$land.$version.${sha256.take(12)}.sheets" else "$land.${sha256.take(12)}.sheets"
}

/** Which lands are available, built in or hosted on Cloudflare R2. */
internal class SheetCatalogue(val entries: List<SheetEntry>) {
    operator fun get(land: String): SheetEntry? = entries.find { it.land == land }

    /**
     * Dynamically declared region whose bounding box covers ([lat], [lon]); smallest box wins.
     * Lets new regions be published on Cloudflare without an app release. Lands in [except] have no say: a box is far coarser
     * than the lines by which the app knows them.
     */
    fun matching(lat: Double, lon: Double, except: Set<String> = emptySet()): SheetEntry? = entries
        .filter { it.land !in except && it.bounds?.contains(lat, lon) == true }
        .minByOrNull { it.bounds!!.area }

    /**
     * Merges a hosted catalogue with the bundled one: newer versions or changed checksums win,
     * dynamic regions added on the host become available immediately, and local entries stay.
     */
    fun with(hosted: SheetCatalogue): SheetCatalogue {
        val names = (entries + hosted.entries).map { it.land }.distinct()
        return SheetCatalogue(
            names.map { land ->
                val ours = get(land)
                val theirs = hosted[land]
                when {
                    ours == null -> theirs!!
                    theirs == null -> ours
                    theirs.version > ours.version || (theirs.version == ours.version && theirs.sha256 != ours.sha256) -> theirs
                    else -> ours.copy(bounds = theirs.bounds ?: ours.bounds)
                }
            },
        )
    }

    companion object {
        const val FOLDER = "sheets"
        const val FILE = "catalogue.json"
        const val MAX_BYTES = 64 shl 10
        /** The edition of the packs, FORMAT.md 1. */
        const val FORMAT = 2L
        /**
         * One land, and all of them together where they are built into one app (`-Pwx.bundlePlaces=true`) and in the repository. A list
         * from the host is not held to the second: read it with `hosted`. docs/app-size.md says who set them.
         */
        const val MOST = 4_000_000
        const val MOST_OF_ALL = 48_000_000
        const val MAX_HOSTED_LANDS = 64
        private val LAND = Regex("[a-z]{1,24}")
        private val SHA = Regex("[0-9a-f]{64}")

        /** Null if anything in it is not as it should be: a list that is half right is not trusted by half. */
        fun read(text: String, hosted: Boolean = false): SheetCatalogue? {
            if (text.length > MAX_BYTES) return null
            val all = PlainJson.read(text) ?: return null
            if (all.whole("format", FORMAT..FORMAT) == null) return null
            val rawList = all.optJSONArray("sheets")?.all<JSONObject>() ?: return null
            if (rawList.size > MAX_HOSTED_LANDS) return null
            val entries = rawList.map { o ->
                val version = if (o.has("version")) (o.whole("version", 1..999_999_999L) ?: return null).toInt() else 1
                val bounds = if (o.has("bounds")) {
                    val arr = o.optJSONArray("bounds")?.takeIf { it.length() == 4 } ?: return null
                    val vals = DoubleArray(4) { idx ->
                        val v = arr.optDouble(idx, Double.NaN)
                        if (!v.isFinite()) return null
                        v
                    }
                    if (!(vals[0] >= -90.0 && vals[2] <= 90.0 && vals[0] < vals[2] && vals[1] >= -180.0 && vals[3] <= 180.0 && vals[1] < vals[3])) return null
                    SheetBounds(vals[0], vals[1], vals[2], vals[3])
                } else null
                SheetEntry(
                    o.word("land")?.takeIf(LAND::matches) ?: return null,
                    o.whole("bytes", 1..MOST.toLong())?.toInt() ?: return null,
                    o.word("sha256")?.takeIf(SHA::matches) ?: return null,
                    version,
                    bounds,
                )
            }
            if (entries.map { it.land }.distinct().size != entries.size) return null
            if (!hosted && entries.sumOf { it.bytes.toLong() } > MOST_OF_ALL) return null
            return SheetCatalogue(entries)
        }
    }
}
