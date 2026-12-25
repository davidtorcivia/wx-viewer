package zone.disinfo.wx.city.press

import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PlainJson
import zone.disinfo.wx.city.Refusal

/**
 * The part `numbers` of a pack made by the kit: everything of a city but its blocks, read once and strictly. A number the press needs
 * and does not find is refused as [Refusal.Missing], one that makes no sense as [Refusal.Table], each with its place in the text; what the kit itself
 * has a rule for when it is left out gets that rule here. Fields nobody knows are passed over. Nothing in it is run.
 */
internal class CityNumbers(
    val city: CityFacts,
    val story: Story,
    val lights: Map<LightName, OwnLight>,
    /** The ink of the words where the rule gets it wrong, by whole hour (`21`) or weather and clock (`rain@8`). */
    val wordInks: Map<String, WordInk>,
    /** What the city says itself at an hour of its own example. */
    val words: Map<Int, HourWords>,
    val inks: List<InkFacts>,
    val grades: List<List<Pair<Double, Double>>>,
    val lamps: List<LampFacts>,
    val flats: List<FlatFacts>,
    val figures: List<FigureFacts>,
) {
    /** The two days that the city was drawn with, as an example. The press does not know them unless it is told. */
    fun example(): Hours = Hours(city.start, story.weather, listOf(DayLight(city.sunrise, city.sunset)), temperatures = city.temperatures)

    companion object {
        const val PART = "numbers"
        const val KIND = "kit"
        /** So many inks, flats, lamps and wipes have room on the press. */
        const val MAX_INKS = 250
        const val MAX_FLATS = 16
        const val MAX_LAMPS = 16
        const val MAX_GRADES = 16
        private const val MAX_OF_ONE = 62
        private const val MAX_FIGURES = 1000
        private const val MAX_PEOPLE = 4000

        fun of(pack: CityPack): CityNumbers {
            if (pack.kind != KIND) throw PackRefused(Refusal.Engine, "the press of the kit does not print a ${pack.kind}")
            return read(pack.text(PART))
        }

        fun read(text: String): CityNumbers {
            val all = Told(PlainJson.read(text) ?: throw PackRefused(Refusal.Damaged, "the numbers do not read"), PART)
            val version = all.real("v")
            if (version != 1.0) throw PackRefused(Refusal.Newer, "numbers of edition $version")
            val city = city(all.one("city"))
            val lights = all.oneOr("light")
            val inks = all.list("inks", 1..MAX_INKS).map(::ink)
            val flats = all.list("flats", 1..MAX_FLATS).map { flat(it, inks.size) }
            if (flats.map { it.name }.distinct().size != flats.size) all.wrong("flats")
            val grades = all.rows("grades", 0..MAX_GRADES).map { g -> g.pairs(2..64) }
            inks.forEachIndexed { i, ink -> if (ink.grade > grades.size) all.wrong("inks[$i].gr") }
            return CityNumbers(
                city, story(all.one("story")),
                lights?.names().orEmpty().mapNotNull { n -> LightName.of(n)?.let { it to own(lights!!.one(n), city) } }.toMap(),
                lights?.oneOr("words")?.let { w -> w.names().associateWith { w.wordInk(it) } }.orEmpty(),
                all.oneOr("words")?.let { w -> w.names().associate { n -> (n.toIntOrNull() ?: w.wrong(n)) to w.one(n).let { HourWords(it.wordsOr("l"), it.wordOr("s")) } } }.orEmpty(),
                inks, grades, all.list("lamps", 0..MAX_LAMPS).map(::lamp), flats,
                all.list("figs", 0..MAX_FIGURES).map { figure(it, inks.size) },
            )
        }

        private fun city(o: Told): CityFacts {
            val horizon = o.realOr("horizon") ?: 470.0
            val sunrise = o.real("sunrise", 0.0..24.0)
            val sunset = o.real("sunset", 0.0..24.0)
            if (sunrise >= sunset) o.wrong("sunset")
            val sun = o.oneOr("sun")
            val moon = o.oneOr("moon")
            val num = o.one("num")
            val from = moon?.numbersOr("from", 2) ?: doubleArrayOf(20.0, 29.0)
            if (from[0] >= from[1]) o.wrong("moon.from")
            val clouds = if (o.has("clouds")) o.rows("clouds", 0..12).map { it.numbers(4) } else
                listOf(doubleArrayOf(40.0, horizon - 46, .62, 0.0), doubleArrayOf(250.0, horizon - 92, .8, 1.0), doubleArrayOf(430.0, horizon - 30, .5, 2.0), doubleArrayOf(-60.0, horizon - 128, .72, 3.0), doubleArrayOf(330.0, horizon - 150, .9, 0.0))
            if (clouds.any { it[3] !in 0.0..4.0 || it[3] % 1 != 0.0 || it[2] <= 0 }) o.wrong("clouds")
            val master = o.box("master")
            if (horizon <= master[1]) o.wrong("horizon")
            return CityFacts(
                id = o.word("id"), name = o.word("name"), places = o.wordsOr("places").orEmpty(), topInk = if (o.has("topInk")) o.wordInk("topInk") else null, band = o.flag("band", true),
                master = master, page = o.box("page"), horizon = horizon, sunrise = sunrise, sunset = sunset,
                start = o.oneOr("start")?.realOr("hour", 0.0..23.999) ?: 14.0, seed = (o.wholeOr("seed", 0..1_000_000) ?: 17),
                sun = SunFacts(sun?.realOr("from") ?: 60.0, sun?.realOr("to") ?: 350.0, sun?.realOr("top") ?: -30.0, sun?.realOr("r", 1.0..200.0) ?: 17.0),
                moon = MoonFacts(MoonNight(moon?.realOr("age", 0.0..1.0) ?: .6, from[0], from[1]), moon?.realOr("r", 1.0..200.0) ?: 13.0, (if (moon?.has("path") == true) moon.rows("path", 2..2).map { it.numbers(2) } else listOf(doubleArrayOf(300.0, 330.0), doubleArrayOf(352.0, 120.0)))),
                clouds = clouds, windFromRight = o.wordOr("windFrom") == "right", bolt = if (o.has("bolt")) o.rows("bolt", 2..2).map { it.numbers(2) } else null,
                number = NumberFacts(num.real("h", 1.0..1000.0), num.real("right"), num.real("bottom"), num.wordOr("side")),
                pan = o.realOr("pan") ?: .2, lintel = o.realOr("lintel"), least = o.realOr("least", .01..10.0), wide = o.realOr("wide", 1.0..10000.0), widePan = o.realOr("widePan"),
                boxes = if (o.has("boxes")) o.list("boxes", 0..200).map { b -> CameraBox(b.wordOr("n").orEmpty(), b.word("kind"), b.wordOr("flat").orEmpty(), b.box("box"), b.realOr("gap") ?: 0.0, b.realOr("cost")) } else emptyList(),
                air = o.numbersOr("air", 4), temperatures = if (o.has("temp")) o.rows("temp", 2..200).map { it.numbers(2).let { t -> t[0] to t[1] } }.also { t -> if (t.zipWithNext().any { (a, b) -> a.first >= b.first }) o.wrong("temp") } else emptyList(),
                leaves = o.numbersOr("leaves", 3)?.also { if (!Season.isYear(it)) o.wrong("leaves") },
            )
        }

        private fun story(o: Told): Story {
            val weather = if (o.has("weather")) o.rows("weather", 1..500).map { s ->
                val name = s.word(1)
                Spell(s.real(0), Weather.entries.find { it.name.lowercase() == name } ?: s.wrong("1"), if (s.has(2)) s.real(2, 0.0..1.0) else .6, if (s.has(3)) s.real(3, 0.0..300.0) else null)
            } else listOf(Spell(0.0, Weather.Clear, .5))
            if (weather.zipWithNext().any { (a, b) -> a.from >= b.from }) o.wrong("weather")
            val people = if (o.has("people")) o.list("people", 0..MAX_PEOPLE).map(::person) else emptyList()
            val lamps = if (o.has("lamps")) o.row("lamps").all(2..32) else null
            if (lamps != null && (lamps.size % 2 != 0 || lamps.any { it !in 0.0..48.0 })) o.wrong("lamps")
            return Story(weather, people, lamps)
        }

        private fun person(p: Told): Person {
            val walk = if (p.has("walk")) p.rows("walk", 2..200).map { it.numbers(2) } else null
            val at = if (walk == null) p.numbers("at", 2) else null
            val poses = if (p.has("poses")) p.row("poses").all(1..1000).map { v -> v.toInt().also { if (v < 0 || it.toDouble() != v) p.wrong("poses") } } else null
            val lane = p.numbersOr("lane", 2) ?: doubleArrayOf(-190.0, 620.0)
            if (lane[0] >= lane[1]) p.wrong("lane")
            val from = p.real("from")
            val to = p.real("to")
            val weathers = p.wordsOr("wx")?.map { n -> Weather.entries.find { it.name.lowercase() == n } ?: p.wrong("wx") }
            if (weathers == null && from >= to) p.wrong("to")
            val warm = p.numbersOr("warm", 2)?.let { if (it[0] >= it[1]) p.wrong("warm") else it[0]..it[1] }
            return Person(
                p.word("who"), p.wordOr("on").orEmpty(), from, to, walk, at, poses, p.wholeOr("pose", 0..1000) ?: 0, p.realOr("beat", .01..10000.0) ?: 5.0, p.flag("flip"),
                weathers, warm, p.flag("soft"), p.realOr("glide") ?: 0.0, lane[0], lane[1],
            )
        }

        private fun own(o: Told, city: CityFacts): OwnLight {
            val sky = if (!o.has("sky")) null else DoubleArray(Tone.ROWS * 3).also { v ->
                val stops = o.rows("sky", 1..64).map { s -> Colour.lab(s.colour(1)) to (s.real(0) - city.master[1]) / (city.horizon - city.master[1]) }
                if (stops.zipWithNext().any { (a, b) -> a.second >= b.second }) o.wrong("sky")
                Tone.laySky(v, stops)
            }
            val parts = HashMap<Tone.Part, DoubleArray>()
            val inks = HashMap<String, DoubleArray>()
            for (name in o.names() - setOf("sky", "band", "words")) {
                val part = Tone.Part.entries.find { it.name == name }
                when {
                    part == null -> inks[name] = Colour.lab(o.colour(name))
                    part.colour -> parts[part] = Colour.lab(o.colour(name))
                    else -> parts[part] = doubleArrayOf(o.real(name))
                }
            }
            return OwnLight(sky, parts, inks, if (o.has("band")) Colour.lab(o.colour("band")) else null, if (o.has("words")) o.wordInk("words") else null)
        }

        private fun ink(o: Told): InkFacts {
            val key = o.word("key")
            val manner = o.wordOr("as").let { name -> if (name == null) Manner.Plain else Manner.entries.find { it.name.equals(name, ignoreCase = true) } ?: o.wrong("as") }
            val mirror = if (!o.has("mirror")) null else if (o.isNumber("mirror")) doubleArrayOf(o.real("mirror"), 0.0) else o.numbers("mirror", 2)
            val win = o.wordOr("win")?.split(',')?.map { it.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: o.wrong("win") }?.also { if (it.size != 3) o.wrong("win") }
            if (manner == Manner.Glass && win == null) o.missing("win")
            val grade = if (o.has("grade")) o.wholeOr("gr", 1..MAX_GRADES) ?: o.missing("gr") else 0
            return InkFacts(
                key, o.real("depth", 0.0..1.0), Colour.lab(o.colour("c")), manner, o.realOr("load", 0.0..4.0) ?: 1.0, o.realOr("takes", 0.0..1.0), o.wordOr("side"),
                mirror, o.realOr("ripple", 0.0..4.0) ?: .4, clamp(o.realOr("own") ?: 0.0, 0.0, .9), grade, if (o.has("lit")) Colour.lab(o.colour("lit")) else null,
                win?.toDoubleArray(), o.flag("house"), o.flag("veil"), o.flag("pure"), o.flag("wet"), o.flag("fig"), o.wordOr("grain"),
                if (o.has("summer")) Colour.lab(o.colour("summer")) else null, o.flag("loose"), o.wordOr("lies"),
            )
        }

        private fun numbersOfInks(o: Told, inks: Int): IntArray = IntArray(64).also { lut ->
            val ids = o.row("ids").all(0..MAX_OF_ONE)
            ids.forEachIndexed { i, v -> lut[i + 1] = v.toInt().also { if (it.toDouble() != v || it !in 1..inks) o.wrong("ids") } }
        }

        private fun flat(o: Told, inks: Int): FlatFacts {
            val box = o.box("box")
            val d = o.real("d", .1..16.0)
            return FlatFacts(
                o.word("name"), box, o.whole("w", 1..4096), o.whole("h", 1..4096), d, o.real("depth", 0.0..1.0), o.flag("indoor"), o.numbersOr("slide", 2) ?: DoubleArray(2),
                if (o.has("winter")) Colour.lab(o.colour("winter")) else null, numbersOfInks(o, inks),
            )
        }

        private fun figure(o: Told, inks: Int): FigureFacts {
            val poses = o.whole("poses", 1..1000)
            val columns = o.wholeOr("cols", 1..1000) ?: poses
            val rows = o.wholeOr("rows", 1..1000) ?: 1
            if (columns * rows < poses) o.wrong("rows")
            val box = o.box("box")
            val each = if (o.has("each")) o.rows("each", 0..1000).map { it.numbers(4) } else emptyList()
            val plant = when (o.word("kind")) {
                "plant" -> PlantFacts(o.real("x"), o.real("y"), o.realOr("sway") ?: 1.0, o.real("size"), o.flag("flip"))
                "figure" -> null
                else -> o.wrong("kind")
            }
            return FigureFacts(o.word("name"), box, o.whole("w", 1..4096), o.whole("h", 1..4096), o.real("d", .1..16.0), poses, columns, rows, o.realOr("step", 0.0..10000.0) ?: 0.0, each, o.wordOr("on").orEmpty(), plant, numbersOfInks(o, inks))
        }

        private fun lamp(o: Told): LampFacts {
            val pool = o.numbers("pool", 3)
            if (pool[0] <= 0 || pool[1] <= 0) o.wrong("pool")
            return LampFacts(o.real("x"), o.real("y"), o.real("r", .01..1000.0), pool, o.realOr("kind") == 1.0, o.realOr("dx") ?: 0.0, o.realOr("dy") ?: 0.0)
        }

        private fun Row.pairs(many: IntRange): List<Pair<Double, Double>> = rows(many).map { it.numbers(2).let { p -> p[0] to p[1] } }.also { g -> if (g.zipWithNext().any { (a, b) -> a.first > b.first }) wrong("heights") }
    }
}

internal class CityFacts(
    val id: String, val name: String, val places: List<String>, val topInk: WordInk?, val band: Boolean,
    /** The whole sheet, and the page of the old size, in units: left, top, right, bottom. */
    val master: DoubleArray, val page: DoubleArray,
    val horizon: Double, val sunrise: Double, val sunset: Double,
    /** The clock of the first hour of the city's own example. */
    val start: Double,
    val seed: Int, val sun: SunFacts, val moon: MoonFacts,
    /** Left edge, foot, size, kind. */
    val clouds: List<DoubleArray>,
    val windFromRight: Boolean, val bolt: List<DoubleArray>?, val number: NumberFacts,
    val pan: Double, val lintel: Double?, val least: Double?, val wide: Double?, val widePan: Double?, val boxes: List<CameraBox>,
    /** The box of the open air, for strokes of rain over a finished picture; null if the pack does not say. */
    val air: DoubleArray?,
    /** Of the example: hour and degrees Fahrenheit. */
    val temperatures: List<Pair<Double, Double>>,
    /** Days of the year on which the leaves are out, turn, and have fallen; null: as they are drawn, always. */
    val leaves: DoubleArray?,
)

internal class SunFacts(val from: Double, val to: Double, val top: Double, val radius: Double)

internal class MoonFacts(val night: MoonNight, val radius: Double, val path: List<DoubleArray>)

internal class NumberFacts(val height: Double, val right: Double, val bottom: Double, val side: String?)

/** Something the camera must keep in sight or clear: hero, soft, life, post, frame, soft-life. */
internal class CameraBox(val name: String, val kind: String, val flat: String, val box: DoubleArray, val gap: Double = 0.0, val cost: Double? = null)

internal class Story(val weather: List<Spell>, val people: List<Person>, /** On, off, on, off by the clock; null where lamps follow the sky. */ val lamps: List<Double>?)

/** Somebody who comes: [from] and [to] are hours of the example, or hours of the clock if they belong to [weathers]. */
internal class Person(
    val who: String, val on: String, val from: Double, val to: Double, val walk: List<DoubleArray>?, val at: DoubleArray?, val poses: List<Int>?, val pose: Int, val beat: Double, val flip: Boolean,
    val weathers: List<Weather>?, /** The degrees Fahrenheit in which they are out like this; null: in all. */ val warm: ClosedFloatingPointRange<Double>?, val soft: Boolean, val glide: Double, val laneFrom: Double, val laneTo: Double,
)

internal class HourWords(val headline: List<String>?, val line: String?)

/** `as` of the kit: when an ink is there and what it does. */
internal enum class Manner { Plain, Shade, Damp, Lamp, Glass, Water, Wet, Snow, Ice, Dry, Bare, Beacon, WetLamp }

internal class InkFacts(
    val key: String, val depth: Double, /** As it is printed at noon, OKLab. */ val colour: DoubleArray, val manner: Manner, val load: Double, val takes: Double?, val side: String?,
    val mirror: DoubleArray?, val ripple: Double, val own: Double, /** Which wipe, 0 none. */ val grade: Int, val lit: DoubleArray?,
    /** Of a window: how dark it must be, lit until, lit again from. */
    val window: DoubleArray?,
    val house: Boolean, val veil: Boolean, val pure: Boolean, val wet: Boolean, val figure: Boolean, val grain: String?,
    /** Its colour while the leaves are green, and whether it is of fallen leaves, which lie and fly only in autumn: what they lie on is printed in their place. See [Season]. */
    val summer: DoubleArray? = null, val loose: Boolean = false, val lies: String? = null,
)

internal class LampFacts(val x: Double, val y: Double, val radius: Double, val pool: DoubleArray, val beacon: Boolean, val dx: Double, val dy: Double)

internal class FlatFacts(val name: String, val box: DoubleArray, val width: Int, val height: Int, val dots: Double, val depth: Double, val indoor: Boolean, val slide: DoubleArray, val winter: DoubleArray?, val inks: IntArray)

internal class FigureFacts(
    val name: String, val box: DoubleArray, val width: Int, val height: Int, val dots: Double, val poses: Int, val columns: Int, val rows: Int,
    /** Ground covered from one pose to the next, in units. */
    val step: Double,
    /** The true box of each pose. */
    val each: List<DoubleArray>,
    val on: String, val plant: PlantFacts?, val inks: IntArray,
)

internal class PlantFacts(val x: Double, val y: Double, val sway: Double, val size: Double, val flip: Boolean)

/** An object somebody else has written; it knows where it stands, and refuses with that. */
internal class Told(private val o: JSONObject, private val path: String) {
    fun missing(name: String): Nothing = throw PackRefused(Refusal.Missing, "$path.$name")
    fun wrong(name: String): Nothing = throw PackRefused(Refusal.Table, "$path.$name")

    fun names(): List<String> = o.keys().asSequence().toList()

    fun has(name: String): Boolean = o.opt(name).let { it != null && it != JSONObject.NULL }

    private fun any(name: String): Any = o.opt(name).let { if (it == null || it == JSONObject.NULL) missing(name) else it }

    fun one(name: String) = Told(any(name) as? JSONObject ?: wrong(name), "$path.$name")
    fun oneOr(name: String): Told? = if (has(name)) one(name) else null

    fun isNumber(name: String) = o.opt(name) is Number
    fun real(name: String, range: ClosedFloatingPointRange<Double> = ALL): Double = (any(name) as? Number)?.toDouble()?.takeIf { it in range } ?: wrong(name)
    fun realOr(name: String, range: ClosedFloatingPointRange<Double> = ALL): Double? = if (has(name)) real(name, range) else null

    fun whole(name: String, range: IntRange): Int = real(name, range.first.toDouble()..range.last.toDouble()).let { v -> v.toInt().also { if (it.toDouble() != v) wrong(name) } }
    fun wholeOr(name: String, range: IntRange): Int? = if (has(name)) whole(name, range) else null

    /** 1 and 0 stand for yes and no in the kit's numbers. */
    fun flag(name: String, unsaid: Boolean = false): Boolean = when (val v = o.opt(name)) {
        null, JSONObject.NULL -> unsaid
        is Boolean -> v
        is Number -> v.toDouble() != 0.0
        else -> wrong(name)
    }

    fun word(name: String): String = any(name) as? String ?: wrong(name)
    fun wordOr(name: String): String? = if (has(name)) word(name) else null
    fun wordInk(name: String): WordInk = when (word(name)) {
        "pale" -> WordInk.Pale
        "dark" -> WordInk.Dark
        else -> wrong(name)
    }

    fun row(name: String) = Row(any(name) as? JSONArray ?: wrong(name), "$path.$name")
    fun rows(name: String, many: IntRange): List<Row> = row(name).rows(many)
    fun list(name: String, many: IntRange): List<Told> = row(name).ones(many)
    fun numbers(name: String, many: Int): DoubleArray = row(name).numbers(many)
    fun numbersOr(name: String, many: Int): DoubleArray? = if (has(name)) numbers(name, many) else null
    fun wordsOr(name: String): List<String>? = if (has(name)) row(name).words() else null
    fun colour(name: String): DoubleArray = colour(any(name)) ?: wrong(name)

    /** Left, top, right, bottom. */
    fun box(name: String): DoubleArray = numbers(name, 4).also { if (it[0] >= it[2] || it[1] >= it[3]) wrong(name) }

    companion object {
        /** No number of a drawing is larger. */
        val ALL = -1e6..1e6

        fun colour(v: Any?): DoubleArray? = when (v) {
            is String -> Colour.written(v)
            is JSONArray -> if (v.length() != 3) null else DoubleArray(3) { (v.opt(it) as? Number)?.toDouble()?.takeIf { c -> c in 0.0..255.0 } ?: return null }
            else -> null
        }
    }
}

internal class Row(private val a: JSONArray, private val path: String) {
    fun wrong(at: String): Nothing = throw PackRefused(Refusal.Table, "$path[$at]")

    private fun many(range: IntRange) {
        if (a.length() !in range) wrong("${a.length()} of them")
    }

    fun has(i: Int) = a.opt(i).let { it != null && it != JSONObject.NULL }
    fun real(i: Int, range: ClosedFloatingPointRange<Double> = Told.ALL): Double = (a.opt(i) as? Number)?.toDouble()?.takeIf { it in range } ?: wrong("$i")
    fun word(i: Int): String = a.opt(i) as? String ?: wrong("$i")
    fun colour(i: Int): DoubleArray = Told.colour(a.opt(i)) ?: wrong("$i")
    fun numbers(many: Int): DoubleArray = many(many..many).let { DoubleArray(many) { real(it) } }
    fun all(many: IntRange): List<Double> = many(many).let { List(a.length()) { real(it) } }
    fun words(): List<String> = List(a.length(), ::word)
    fun rows(many: IntRange): List<Row> = many(many).let { List(a.length()) { Row(a.opt(it) as? JSONArray ?: wrong("$it"), "$path[$it]") } }
    fun ones(many: IntRange): List<Told> = many(many).let { List(a.length()) { Told(a.opt(it) as? JSONObject ?: wrong("$it"), "$path[$it]") } }
}
