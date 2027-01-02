package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import kotlin.math.min
import zone.disinfo.wx.sheet.SheetFraming

/** What a light shows. Several of one kind differ by the height of the sun, the side of noon, or the months. */
internal enum class Kind(val word: String) {
    Clear("clear"), Grey("grey"), Storm("storm"), Snow("snow"), Fog("fog"), Dust("dust");

    companion object {
        fun of(word: String): Kind? = entries.find { it.word == word }
    }
}

/** Only one of the two framings has it. */
internal enum class Frame { Tall, Short }

/** Part number [part] of the file, laid at x, y, width, height in units of the land. */
internal class Laid(val part: Int, val at: FloatArray)

/** How a light looks after dark: what is c by day is c^k x ink. */
internal class NightInk(val ink: FloatArray, val k: Float) {
    companion object {
        val USUAL = NightInk(floatArrayOf(.34f, .38f, .52f), 1.15f)
    }
}

/** Colours 0..255 for the strip of hours. */
internal class StripInks(val ground: IntArray, val far: IntArray, val sky: List<IntArray>)

/** Parts with what hangs in the wind: the corners, and what is said of them. */
internal class CutsAt(val corners: Int, val head: Int)

/** The land in the inks of one hour or one weather: FORMAT.md 4. */
internal class Light(
    val id: String, val kind: Kind, val sun: Double, val isMorning: Boolean?, val months: Set<Int>?, val plate: Int, val pieces: List<Pair<Frame, Laid>>, val glow: Int?, val night: NightInk, val tint: FloatArray,
    val isFront: Boolean, val cuts: CutsAt?, val cutsTall: CutsAt?, val takes: Laid?, val takesTall: Laid?, val strip: StripInks?, private val open: Int? = null, private val openTall: Int? = null, val wash: FloatArray? = null,
) {
    /** The same land without its tree, for lights between which the tree changes. */
    fun open(tall: Boolean): Int? = openTall.takeIf { tall } ?: open

    fun cuts(tall: Boolean): CutsAt? = cutsTall.takeIf { tall } ?: cuts

    fun takes(tall: Boolean): Laid? = takesTall.takeIf { tall } ?: takes
}

/** Months in which another tree stands, and the map of steps for them. */
internal class Season(val months: Set<Int>, val steps: Int, val stepsTall: Int?)

/** From one number to another; hours may run over midnight, so the first may be the larger. */
internal class Span(val from: Double, val to: Double) {
    operator fun contains(x: Double): Boolean = if (from <= to) x in from..to else x >= from || x <= to
}

/** One set of conditions; null: it does not matter. [amounts]: of what the state has by that name. */
internal class When(
    val hours: Span?, val kinds: Set<String>?, val months: Set<Int>?, val degrees: Span?, val wind: Span?, val sun: Span?, val isMorning: Boolean?, val since: Span?, val after: Span?, val tide: Span?,
    val amounts: List<Pair<Amount, Span>>, val rain: Span, val stage: Int?, val isComing: Boolean, val inAnyStage: Boolean, val of: List<String>?, val unless: List<String>?,
)

/** An amount of the hour that company asks for, or that something grows with. */
internal enum class Amount(val word: String, val of: (SheetHour) -> Double) {
    Storm("storm", SheetHour::storm), Snow("snow", SheetHour::snow), Dust("dust", SheetHour::dust), White("white", SheetHour::white), Wet("wet", SheetHour::wet), Cloud("cloud", SheetHour::cloud), Fog("fog", SheetHour::fog),
    /** Of what grows only, and always 0 to 100: so it is full from 1 on. */
    Tide("tide", { it.tide ?: 0.0 }),
}

/** Somebody or something that comes and goes; never two of one [who]. [sheet] is null if it hangs among the cuts, if it moves by [turns], and if a dress only keeps the place of its [who]. */
internal class Somebody(
    val id: String, val who: String, val sheet: Laid?, val step: Int, val frame: Frame?, val ownInk: Boolean, val isOver: Boolean, val grows: Amount?, val whens: List<When>, val turns: Turns? = null,
) {
    /** Every picture of it. */
    val sheets: List<Laid> = listOfNotNull(sheet) + turns?.all.orEmpty().mapNotNull { it.sheet }
}

/** A cast shadow, or one of the moon. [turn]: y, a, b: it leans with the moon's way. */
internal class Shadow(val sheet: Laid, val ink: FloatArray, val sunFrom: Double, val sunTo: Double, val isMorning: Boolean?, val months: Set<Int>?, val of: String?, val isMoon: Boolean, val turn: FloatArray?)

/** Sun or moon: rise, highest and set. */
internal class Body(val way: List<FloatArray>, val radius: Float, val ink: FloatArray) {
    fun at(t: Double): DoubleArray = DoubleArray(2) { (1 - t) * (1 - t) * way[0][it] + 2 * t * (1 - t) * way[1][it] + t * t * way[2][it] }
}

internal class Stars(val count: Int, val top: Float, val bottom: Float, val ink: FloatArray)

/** Its light on the water, strongest when it stands over [x]. */
internal class LightPath(val sheet: Laid, val x: Float, val ink: FloatArray)

internal class Heaven(val sun: Body?, val moon: Body?, val stars: Stars?, val path: LightPath?, val sunPath: LightPath?)

internal class Veil(val top: Float, val bottom: Float, val land: Float, val ink: FloatArray, val strength: Float)

/** How rain, snow or hail falls here: FORMAT.md 7. */
internal class Fall(
    val amount: Double, val pace: Double, val slant: Double, val land: FloatArray, val dark: FloatArray, val pale: FloatArray, val keep: Float, val mix: Float, val flake: FloatArray?, val veil: Veil?, val face: FloatArray?,
    val ticks: List<FloatArray>, val off: FloatArray?, val spots: FloatArray?, val where: Int?, val drift: Double,
)

/** When it enters, how strong it is, how long it holds, and how many units it runs in a second. */
internal class Gust(val at: Double, val strength: Double, val holds: Double, val pace: Double)

/** The table of a `<land>.sheets`, every number of it checked. Parts are known by their numbers. */
internal class SheetLand(
    val land: String, val width: Float, val height: Float, val tall: SheetFraming, val short: SheetFraming, val steps: Int?, val stepsTall: Int?, private val open: Int?, private val openTall: Int?,
    private val gustLand: Int?, private val gustLandTall: Int?, val glow: Int?, val tone: Int?, val hasStages: Boolean, val back: Double?, val wet: Laid?, val wetInk: FloatArray, val lights: List<Light>, val company: List<Somebody>,
    val shadows: List<Shadow>, val heaven: Heaven, val rain: Fall, val snow: Fall, val hail: Fall, val fromLeft: Boolean, val gusts: List<Gust>?, val isCalm: Boolean, private val seasons: List<Season> = emptyList(),
) {
    /** 1: the wind comes from the left. */
    val dir: Double get() = if (fromLeft) 1.0 else -1.0

    /** Fog is there as company. */
    val hasBanks: Boolean = company.any { c -> c.sheet != null && c.whens.any { q -> q.amounts.any { (a, span) -> a == Amount.Fog && span.from > 0 } } }

    /**
     * The lights that count in a month, by kind. Weather does not keep to the months for which somebody has printed it: snow in October has the snow light of the month next to it. Only a light with cuts stays in its own,
     * for its tree hangs full of leaves.
     */
    fun lights(month: Int): Map<Kind, List<Light>> {
        val now = lights.filter { it.months == null || month in it.months }.groupBy { it.kind }
        val other = lights.filter { it.kind !in now && it.cuts == null && it.kind != Kind.Clear && it.kind != Kind.Grey }.groupBy { it.kind }
        fun far(l: Light) = l.months.orEmpty().minOfOrNull { abs(it - month).let { d -> min(d, 12 - d) } } ?: 12
        return now + other.mapValues { (_, all) -> all.minOf(::far).let { least -> all.filter { far(it) == least } } }
    }

    fun steps(tall: Boolean, month: Int): Int? {
        val s = seasons.find { month in it.months } ?: return stepsTall.takeIf { tall } ?: steps
        return s.stepsTall.takeIf { tall } ?: s.steps
    }

    /** Every map of steps. */
    val maps: Set<Int> get() = (listOf(steps, stepsTall) + seasons.flatMap { listOf(it.steps, it.stepsTall) }).filterNotNull().toSet()

    /** The land behind what stands nearest, and the land before the storm. */
    fun open(tall: Boolean): Int? = openTall.takeIf { tall } ?: open

    fun gustLand(tall: Boolean): Int? = gustLandTall.takeIf { tall } ?: gustLand
    val opens: Boolean get() = open != null
    val gustOpens: Boolean get() = gustLand != null

    /** The one light with cuts whose wind blows through the picture. */
    val cutLight: Light? = lights.find { it.cuts != null }

    /** Which pieces are to be laid into a plate before it goes to the chip. */
    fun pieces(plate: Int, tall: Boolean): List<Laid> =
        lights.find { it.plate == plate }?.pieces.orEmpty().filter { it.first == if (tall) Frame.Tall else Frame.Short }.map { it.second }

    fun of(id: String): Somebody? = company.find { it.id == id }
}
