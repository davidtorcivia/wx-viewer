package zone.disinfo.wx.sheet

import org.json.JSONObject
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.all
import zone.disinfo.wx.city.whole
import zone.disinfo.wx.city.word

/** The sheets of one [land] as the app holds them. */
internal data class SheetEntry(val land: String, val bytes: Int, val sha256: String) {
    val file: String get() = "$land.sheets"
}

/** Which lands are built into the app. Which one a place has is no matter of this list: [SettingChoice] knows it. */
internal class SheetCatalogue(val entries: List<SheetEntry>) {
    operator fun get(land: String): SheetEntry? = entries.find { it.land == land }

    companion object {
        const val FOLDER = "sheets"
        const val FILE = "catalogue.json"
        const val MAX_BYTES = 64 shl 10
        /** The edition of the packs, FORMAT.md 1. */
        const val FORMAT = 2L
        /** One land, and all of them together. */
        const val MOST = 4_000_000
        const val MOST_OF_ALL = 32_000_000
        private val LAND = Regex("[a-z]{1,24}")
        private val SHA = Regex("[0-9a-f]{64}")

        /** Null if anything in it is not as it should be: a list that is half right is not trusted by half. */
        fun read(text: String): SheetCatalogue? {
            if (text.length > MAX_BYTES) return null
            val all = PlainJson.read(text) ?: return null
            if (all.whole("format", FORMAT..FORMAT) == null) return null
            val entries = all.optJSONArray("sheets")?.all<JSONObject>()?.map { o ->
                SheetEntry(
                    o.word("land")?.takeIf(LAND::matches) ?: return null,
                    o.whole("bytes", 1..MOST.toLong())?.toInt() ?: return null,
                    o.word("sha256")?.takeIf(SHA::matches) ?: return null,
                )
            } ?: return null
            return SheetCatalogue(entries).takeIf { entries.map { e -> e.land }.distinct().size == entries.size && entries.sumOf { it.bytes.toLong() } <= MOST_OF_ALL }
        }
    }
}
