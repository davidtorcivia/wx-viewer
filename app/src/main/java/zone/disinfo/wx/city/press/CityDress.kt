package zone.disinfo.wx.city.press

import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.dress.DressHead

/**
 * A holiday as it is laid over a finished city: a small file of its own with more people and things, and with who of the usual company stays away. It changes nothing of the city: the
 * inks, flats and figures of that keep their numbers, and what is new comes behind them. Whether a day is kept is not in it. That is told hour by hour by [Hours.isDressed].
 *
 * It belongs to one pack alone, named by its checksum. [of] reads everything but the blocks, and proves those by their checksums, so that whatever is wrong with the file
 * shows here and never in the middle of an evening.
 */
internal class CityDress private constructor(
    val pack: CityPack,
    val day: String,
    /** Hours of the clock, from and to, in which everybody who comes by the weather is away, but for those who [stay]. They may pass midnight. */
    val quiet: DoubleArray?,
    val stay: Set<String>,
    /** Plants and figures of the city that are away for the whole day. */
    val gone: Set<String>,
    /** They come by weather, clock and warmth, as all company does. */
    val people: List<Person>,
    val inks: List<InkFacts>,
    /** Where each of the [inks] has its place, from 1. Two may have one place, and some have that of an ink of the city: then their figures are never there together. */
    val places: IntArray,
    /** Their inks are places already. */
    val figures: List<FigureFacts>,
    /** Which of the [figures] are printed in each of the [inks]. */
    val printed: List<Set<Int>>,
) {
    companion object {
        const val KIND = "dress"

        /** Opens the dress that lies in [pack] for the city of the pack [over], whose [numbers] these are. */
        fun of(pack: CityPack, over: CityPack, numbers: CityNumbers): CityDress {
            if (pack.kind != KIND) throw PackRefused(Refusal.Head, "a ${pack.kind} is no dress")
            val told = pack.over ?: throw PackRefused(Refusal.Head, "it does not say over what it lies")
            if (told.city != over.city || pack.city != over.city || told.sha256 != over.sha256) throw PackRefused(Refusal.Checksum, "made for ${told.city} ${told.sha256.take(12)}, this is ${over.city} ${over.sha256.take(12)}")
            pack.prove()
            return read(pack, pack.text(CityNumbers.PART), numbers)
        }

        fun read(pack: CityPack, text: String, city: CityNumbers): CityDress {
            val all = Told(PlainJson.read(text) ?: throw PackRefused(Refusal.Damaged, "the numbers do not read"), KIND)
            val own = city.inks.size
            val list = all.list("inks", 0..MAX_NEW_INKS)
            val inks = list.mapIndexed { i, o -> CityNumbers.ink(o).also { if (it.grade != 0 || it.mirror != null || it.manner == Manner.Cast || it.key.substringAfterLast('.') == "rain") all.wrong("inks[$i]") } }
            val places = IntArray(inks.size) { list[it].whole("at", 1..CityNumbers.MAX_INKS) }
            // Nobody may sit where a flat of the city is printed, and no place behind its inks may be empty.
            val fast = city.flats.flatMapTo(HashSet()) { f -> f.inks.filter { it > 0 } }
            places.forEachIndexed { i, p -> if (p in fast) all.wrong("inks[$i].at") }
            val last = maxOf(own, places.maxOrNull() ?: 0)
            if ((own + 1..last).any { it !in places }) all.wrong("inks")
            val figures = all.list("figs", 0..MAX_FIGURES).map { CityNumbers.figure(it, own + inks.size) }
            val known = city.figures.mapTo(HashSet()) { it.name }
            figures.forEachIndexed { i, f -> if (f.plant != null || !known.add(f.name)) all.wrong("figs[$i]") }
            val flats = city.flats.mapTo(HashSet()) { it.name }
            val people = all.list("people", 0..MAX_PEOPLE).mapIndexed { i, o ->
                CityNumbers.person(o).also { if (it.weathers == null) o.missing("wx"); if (it.window != null || it.who !in known || it.on !in flats) all.wrong("people[$i]") }
            }
            return CityDress(
                pack, all.word("day").also { if (!DressHead.DAY.matches(it)) all.wrong("day") }, all.numbersOr("quiet", 2), all.wordsOr("stay").orEmpty().toSet(), all.wordsOr("gone").orEmpty().toSet(), people, inks, places,
                figures.map { f -> f.printedIn(IntArray(f.inks.size) { i -> f.inks[i].let { if (it > own) places[it - own - 1] else it } }) },
                inks.indices.map { k -> figures.indices.filterTo(HashSet()) { own + 1 + k in figures[it].inks } },
            )
        }

        private const val MAX_NEW_INKS = 1000
        private const val MAX_FIGURES = 200
        private const val MAX_PEOPLE = 1000
    }
}

/** The dress that a city has on, as its press needs it: see [CityNumbers.wearing]. */
internal class Worn(
    val day: String, private val quiet: DoubleArray?, private val stay: Set<String>, private val gone: Set<String>, val people: List<Person>,
    /** The first figure of the dress; all before it are of the city. */
    val first: Int,
    /** Places that more than one ink has, from 0. Of each the inks that stand there only while one of their figures is there; while none is, the one in [CityNumbers.inks] does. */
    val shares: Map<Int, List<Guest>>,
    /** The checksum of its file. */
    val sha256: String,
) {
    class Guest(val ink: InkFacts, val figures: Set<Int>)

    fun isGone(name: String) = name in gone

    /** Somebody of the city stays away at this [clock]. */
    fun sendsAway(p: Person, clock: Double) = p.who in gone || p.weathers != null && quiet != null && p.who !in stay && holds(clock, quiet[0], quiet[1])

    companion object {
        /** Hours that go back pass midnight. */
        fun holds(clock: Double, from: Double, to: Double): Boolean {
            val c = if (from <= to || clock >= from) clock else clock + 24
            return c >= from && c <= if (to < from) to + 24 else to
        }
    }
}

/** A dress that has been held against its city, [numbers], in everything that can be known before one of its blocks is unpacked. [refused] hears if one cannot be. */
internal class Dressing(val dress: CityDress, numbers: CityNumbers, val refused: (PackRefused) -> Unit) {
    /** The city with the dress over it. */
    val worn = numbers.wearing(dress)
    /** Its blocks are read from the file only when somebody asks for one, and never laid by on the disk. Here they are held against its figures. */
    val planes = PlaneShelf(dress.pack, numbers.figuresAlone(dress.figures), null)
}

/** Whatever goes wrong with a dress is a word about the dress, and never one about the place that it lies over. */
internal inline fun <T> ofDress(work: () -> T): T = try {
    work()
} catch (e: OutOfMemoryError) {
    throw PackRefused(Refusal.Big, "no room for the dress")
} catch (e: RuntimeException) {
    throw PackRefused(Refusal.Damaged, "the dress makes no sense: $e")
}

/** The blocks of a city and those of its dress. One that the dress cannot give spoils no city: it is taken for nobody, and the whole dress is refused, so that no half of it is worn. */
internal class DressedShelf(private val city: PlaneShelf, numbers: CityNumbers, private val dressing: Dressing) : PressPlanes {
    private val first = numbers.figures.size
    private val own = dressing.planes

    val weights: IntArray = city.weights + own.weights

    override fun flat(number: Int) = city.flat(number)
    override fun cloud(cloud: Int) = city.cloud(cloud)
    override fun figure(figure: Int) = if (figure < first) city.figure(figure) else try {
        ofDress { own.sure(figure - first) }
    } catch (e: PackRefused) {
        if (e.why == Refusal.Closed) throw e
        dressing.refused(e)
        null
    }

    override fun close() {
        own.close()
        city.close()
    }
}

/** Whoever has the dresses. */
internal fun interface Wardrobe {
    /** The dress that belongs over the pack [over] in these days; null if there is none. It is called on a worker, when a city is opened. */
    fun dress(over: CityPack): HandedDress?

    companion object {
        val EMPTY = Wardrobe { null }
    }
}

/** One dress as it is handed out. Two cities may be open at once, so whatever is wrong is said to the very one that was read. */
internal class HandedDress(
    /** Hears that it was no good, and why: the city goes on without it. */
    val refused: (PackRefused) -> Unit = {},
    /** Opens it by [CityPack.open] with its checksum. */
    val read: () -> CityPack,
)
