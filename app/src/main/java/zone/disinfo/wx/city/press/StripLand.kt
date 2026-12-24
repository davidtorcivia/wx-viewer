package zone.disinfo.wx.city.press

import kotlin.math.floor
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.Refusal

/**
 * The land of a city as it is drawn on the strip of hours: a part of its own in the pack, and only its wood. A long band that begins again where it ends, in
 * layers from the back to the front, and what may float on the water before it. The hours give it their light, see [StripPainter].
 */
internal class StripLand(
    /** Dots of the sheets to a dp, and how many dp the band is long. */
    val dots: Int, val long: Int,
    /** Days of the year on which the leaves are out, turn, and have fallen; null: it has none that change. */
    val leaves: DoubleArray?,
    val inks: List<Ink>, val layers: List<Layer>, val afloat: Afloat?,
) {
    /** Colours in OKLab, as they are printed at noon in summer, and where they differ [dull] without the sun, in [autumn] and in [winter]. */
    class Ink(
        val colour: DoubleArray, val dull: DoubleArray?, val autumn: DoubleArray?, val winter: DoubleArray?,
        /** Leaves, which fall, and a beam, which is only there in the dark. */
        val dry: Boolean, val beam: Boolean, val load: Double,
        /** Snow: none under nought, on every upper edge from there on, on all of it at 1. */
        val takes: Double,
    )

    /** [depth] 0 far away, 1 on the near bank. [mirror]: it stands in the water once more, upside down. */
    class Layer(val depth: Double, val mirror: Boolean, val wood: Wood)

    /** What floats: a sheet with all of them side by side, whose upper edge lies at [top]. About every [from] to [to] dp there is place for one. */
    class Afloat(val wood: Wood, val top: Double, val from: Double, val to: Double, val list: List<Boat>)

    /** [x] and [wide] on the sheet, in dp; [clock]: from when to when it is out, and [from] how many degrees Fahrenheit on.
     * [often]: how many tickets it has when one is drawn. */
    class Boat(val x: Double, val wide: Double, val clock: DoubleArray, val from: Double, val often: Int)

    /** The dots of one sheet: the drawing line, the load of the colours and which ink it is (from 1, 0 none), panes and which number they have (1 is lit first, [PANES] last). */
    class Wood(val width: Int, val height: Int, val line: ByteArray?, val load: ByteArray, val ink: ByteArray, val pane: ByteArray?, val number: ByteArray?) {
        /** How many dots under open sky this one lies, from 1; 0: deeper, or nothing. There snow lies. */
        val under: ByteArray = ByteArray(load.size).also { out ->
            for (x in 0 until width) {
                var deep = 0
                for (y in 0 until height) {
                    val i = y * width + x
                    deep = if (load[i].toInt() and 255 < 128) 0 else deep + 1
                    if (deep <= RIM) out[i] = deep.toByte()
                }
            }
        }
    }

    /** Which panes are lit first, a sample every dp, without edges: so they shine through fog. */
    private val lamps: Array<FloatArray> by lazy {
        val from = layers.lastOrNull { it.wood.pane != null }?.wood
        var out = Array((from?.height ?: 0) / dots) { FloatArray(long) }
        if (from != null) for (i in from.pane!!.indices) {
            val y = i / from.width / dots
            if (y < out.size && (from.number!![i].toInt() and 255) in 1..EARLY) out[y][i % from.width / dots] += (from.pane[i].toInt() and 255) / 255f / dots
        }
        repeat(2) {
            val a = out
            out = Array(a.size) { y -> FloatArray(long) { x -> .5f * a[y][x] + .25f * (a[y][(x + 1) % long] + a[y][(x + long - 1) % long]) } }
            val b = out
            out = Array(b.size) { y -> FloatArray(long) { x -> .5f * b[y][x] + .25f * ((b.getOrNull(y - 1)?.get(x) ?: 0f) + (b.getOrNull(y + 1)?.get(x) ?: 0f)) } }
        }
        out
    }

    /** How much light comes through the fog at a place, [x] and [y] in dp. */
    fun glow(x: Float, y: Float): Float {
        val u = floor(x - .5f).toInt()
        val v = floor(y - .5f).toInt()
        val fx = x - .5f - u
        val fy = y - .5f - v
        fun at(v: Int): Float = lamps.getOrNull(v)?.let { it[u.mod(long)] * (1 - fx) + it[(u + 1).mod(long)] * fx } ?: 0f
        return at(v) * (1 - fy) + at(v + 1) * fy
    }

    companion object {
        /** Panes with a number up to this one shine far enough. */
        private const val EARLY = 14
        const val PANES = 60
        const val RIM = 4
        private const val TEXT = "strip"
        private const val SHEETS = "sheets/strip"
        private const val AFLOAT = "afloat"

        /** Null where a pack has none; then the strip is sky and weather alone. [block] knows the layers by their names. */
        fun of(pack: CityPack, block: (String) -> PressBlock? = blocks(pack)): StripLand? {
            if (pack.parts.none { it.id == TEXT && it.kind == CityPack.Kind.Text } || pack.parts.none { it.id == SHEETS && it.kind == CityPack.Kind.Sheets }) return null
            return read(pack.text(TEXT), block)
        }

        fun read(text: String, block: (String) -> PressBlock?): StripLand {
            val all = Told(PlainJson.read(text) ?: throw PackRefused(Refusal.Damaged, "the strip does not read"), TEXT)
            if (all.real("v") != 1.0) throw PackRefused(Refusal.Newer, "a strip of edition ${all.real("v")}")
            val dots = all.whole("dots", 1..8)
            val long = all.whole("long", 100..4096)
            val inks = all.list("inks", 1..60).map(::ink)
            fun wood(name: String, o: Told): Wood {
                val w = o.whole("w", 1..4096)
                val h = o.whole("h", 1..1024)
                val b = block(name) ?: throw PackRefused(Refusal.Missing, "no layer $name of the strip")
                if (b.width != w || b.height != h) o.wrong("w")
                val ink = whole(b, PlaneName.I0) ?: ByteArray(w * h)
                val number = whole(b, PlaneName.I1)
                val pane = whole(b, PlaneName.A2)
                if (ink.any { it.toInt() and 255 > inks.size }) o.wrong("inks")
                if (pane != null && (number == null || number.any { it.toInt() and 255 > PANES })) o.wrong("panes")
                return Wood(w, h, whole(b, PlaneName.A0), whole(b, PlaneName.A1) ?: ByteArray(w * h), ink, pane, number)
            }
            return StripLand(
                dots, long,
                all.numbersOr("leaves", 3)?.also { if (!(it[0] < it[1] && it[1] < it[2]) || it[0] < 1 || it[2] > 366) all.wrong("leaves") },
                inks,
                all.list("layers", 1..6).map { l -> Layer(l.real("depth", 0.0..1.0), l.flag("mirror"), wood(l.word("name"), l).also { if (it.width != long * dots) l.wrong("w") }) },
                all.oneOr(AFLOAT)?.let { a ->
                    val wood = wood(AFLOAT, a)
                    val every = a.numbers("every", 2).also { if (it[0] < 10 || it[1] < it[0]) a.wrong("every") }
                    Afloat(wood, a.real("top", 0.0..60.0), every[0], every[1], a.list("list", 1..60).map { b ->
                        val x = b.real("x", 0.0..4096.0)
                        Boat(x, b.real("w", 1.0..200.0).also { if ((x + it) * dots > wood.width) b.wrong("w") }, b.numbers("clock", 2), b.realOr("from", -100.0..100.0) ?: -100.0, b.whole("often", 1..100))
                    })
                },
            )
        }

        private fun ink(o: Told): Ink {
            fun colour(name: String) = if (o.has(name)) Colour.lab(o.colour(name)) else null
            val manner = o.wordOr("as")
            if (manner != null && manner != "dry" && manner != "beam") o.wrong("as")
            return Ink(Colour.lab(o.colour("c")), colour("dull"), colour("autumn"), colour("winter"), manner == "dry", manner == "beam", o.realOr("load", 0.0..1.0) ?: 1.0, o.realOr("takes", 0.0..1.0) ?: .2)
        }

        /** Without a shelf: all of it at once out of the pack. */
        private fun blocks(pack: CityPack): (String) -> PressBlock? {
            val all by lazy {
                val planes = HashMap<String, Array<PressPlane?>>()
                val sizes = HashMap<String, Pair<Int, Int>>()
                pack.sheets(listOf(SHEETS)) { s ->
                    val (block, letter) = s.name.removePrefix("strip.").split('/').let { it[0] to it.getOrNull(1) }
                    sizes[block] = s.width to s.height
                    s.planes.forEachIndexed { channel, bytes ->
                        if (bytes != null) PlaneName.entries.find { it.name == "$letter$channel" }?.let { planes.getOrPut(block) { arrayOfNulls(PlaneName.entries.size) }[it.ordinal] = PressPlane(bytes, 0, 0, s.width, s.height) }
                    }
                }
                planes.mapValues { (name, p) -> PressBlock(name, sizes.getValue(name).first, sizes.getValue(name).second, p) }
            }
            return { all[it] }
        }

        /** A plane with the empty land round it that the shelf has cut off. */
        private fun whole(b: PressBlock, name: PlaneName): ByteArray? {
            val p = b[name] ?: return null
            if (p.width == b.width && p.height == b.height) return p.bytes
            return ByteArray(b.width * b.height).also { out -> for (y in 0 until p.height) p.bytes.copyInto(out, (p.y + y) * b.width + p.x, y * p.width, (y + 1) * p.width) }
        }
    }
}
