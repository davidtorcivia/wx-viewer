package zone.disinfo.wx.dress

import org.json.JSONObject
import zone.disinfo.wx.city.CityCatalogue
import zone.disinfo.wx.city.CityEntry
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.all
import zone.disinfo.wx.city.whole
import zone.disinfo.wx.city.word

/** Which of the two presses prints the place that a dress is for. */
internal enum class DressKind(val word: String, val place: Regex) {
    City("city", Regex("[a-z0-9_-]{1,32}")),
    Land("land", Regex("[a-z]{1,24}")),
}

/** The finished pack that a page is printed from. A dress is cut for one pack and for no other, so it is known by its checksum. */
internal data class DressBase(val kind: DressKind, val place: String, val sha256: String)

/** One dress as a catalogue tells it: [day] is its name there and is never shown, [days] is when it is worn. */
internal data class DressEntry(val over: DressBase, val day: String, val days: DressDays, val bytes: Int, val sha256: String, val version: Int) {
    val name: String get() = "${over.place}-$day"

    /** Where it is built in. */
    val file: String get() = name + ENDING

    /** The same for the store and the fetcher of the packs, to whom it is a file with a checksum. */
    val stored: CityEntry get() = CityEntry(name, name, version, 1, 1, bytes, sha256, null, ending = ENDING)

    companion object {
        const val ENDING = ".dress"
    }
}

/** All dresses that there are, built in or on the host: docs/holidays.md. */
internal class DressCatalogue(val entries: List<DressEntry>, /** Goes up with every change. Of two lists that of the higher number is the newer one. */ val serial: Long) {
    val names: Set<String> = entries.mapTo(HashSet()) { it.name }

    companion object {
        const val FOLDER = "dresses"
        const val FILE = "dresses.json"
        /** More than any may have (docs/app-size.md), so that an app from before a limit was raised still reads the list. */
        const val MOST = 1_000_000L
        private const val FORMAT = 1L
        private const val MAX_DRESSES = 1_000
        private val SHA = Regex("[0-9a-f]{64}")

        /** Null if anything in it is not as it should be: a list that is half right is not trusted by half. */
        fun read(text: String): DressCatalogue? {
            if (text.length > CityCatalogue.MAX_BYTES) return null
            val all = PlainJson.read(text) ?: return null
            if (all.whole("format", FORMAT..FORMAT) == null) return null
            val serial = all.whole("serial", 1..999_999_999L) ?: return null
            val list = all.optJSONArray("dresses")?.all<JSONObject>()?.takeIf { it.size <= MAX_DRESSES } ?: return null
            val entries = list.map { o ->
                val kind = DressKind.entries.find { it.word == o.word("kind") } ?: return null
                DressEntry(
                    DressBase(kind, o.word("place")?.takeIf(kind.place::matches) ?: return null, o.word("over")?.takeIf(SHA::matches) ?: return null),
                    o.word("day")?.takeIf(DressHead.DAY::matches) ?: return null,
                    o.optJSONArray("on")?.let(DressDays::read) ?: return null,
                    (o.whole("bytes", 1..MOST) ?: return null).toInt(),
                    o.word("sha256")?.takeIf(SHA::matches) ?: return null,
                    (o.whole("version", 1..999_999_999L) ?: return null).toInt(),
                )
            }
            // By the name of the file: a city and a land may not share one either.
            return DressCatalogue(entries, serial).takeIf { it.names.size == entries.size }
        }
    }
}
