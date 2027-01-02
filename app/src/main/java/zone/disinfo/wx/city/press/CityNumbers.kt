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
    /** Lights that only this city has, by the name it gives them: a clock key, an hour of the story or a front calls for them. */
    val ownLights: Map<String, NamedLight>,
    /** The ink of the words where the rule gets it wrong, by whole hour (`21`) or weather and clock (`rain@8`). */
    val wordInks: Map<String, WordInks>,
    /** What the city says itself at an hour of its own example. */
    val words: Map<Int, HourWords>,
    val inks: List<InkFacts>,
    val grades: List<List<Pair<Double, Double>>>,
    val lamps: List<LampFacts>,
    val flats: List<FlatFacts>,
    val figures: List<FigureFacts>,
    /** Clouds that the city has cut itself, and the size of the one sheet they all lie on. */
    val skies: List<SkyFacts> = emptyList(),
    val skyWidth: Int = 0,
    val skyHeight: Int = 0,
    /** Windows one by one; the place in this list + 1 is the number of a window everywhere. */
    val panes: List<PaneFacts> = emptyList(),
    /** What is laid over the city for a day; null: nothing ever. With it [figures] has those of the day behind its own, and [inks] as many places more as it needs. */
    val dress: Worn? = null,
) {
    /** The same city with a [dress] over it. At every hour for which [Hours.isDressed] says no it prints what it prints without. */
    fun wearing(dress: CityDress): CityNumbers {
        val places = inks.toMutableList()
        val shares = HashMap<Int, MutableList<Worn.Guest>>()
        for (i in dress.inks.indices.sortedBy { dress.places[it] }) {
            val place = dress.places[i] - 1
            if (place == places.size) places += dress.inks[i]
            else shares.getOrPut(place) { ArrayList() } += Worn.Guest(dress.inks[i], dress.printed[i].mapTo(HashSet()) { figures.size + it })
        }
        return with(places, figures + dress.figures, flats, Worn(dress.day, dress.quiet, dress.stay, dress.gone, dress.people, figures.size, shares, dress.pack.sha256))
    }

    /** For a shelf on which nothing else lies. */
    fun figuresAlone(figures: List<FigureFacts>): CityNumbers = with(inks, figures, emptyList(), null)

    private fun with(inks: List<InkFacts>, figures: List<FigureFacts>, flats: List<FlatFacts>, dress: Worn?) =
        CityNumbers(city, story, lights, ownLights, wordInks, words, inks, grades, lamps, flats, figures, if (flats.isEmpty()) emptyList() else skies, skyWidth, skyHeight, panes, dress)

    /** The two days that the city was drawn with, as an example. The press does not know them unless it is told. */
    fun example(): Hours = Hours(city.start, story.weather, listOf(DayLight(city.sunrise, city.sunset)), temperatures = city.temperatures, story = story)

    /**
     * Where strokes fall over a finished picture: what the city says, or else the whole sheet; and where somebody looks out of a house, what its floor, its beam and its posts leave free of that.
     * Small things of the house are passed over, a chair and a leaf alike.
     */
    val air: DoubleArray by lazy {
        city.air ?: city.master.copyOf().also { air ->
            val (left, top, right, bottom) = city.master
            for (f in flats) if (f.indoor) {
                val (x0, y0, x1, y1) = doubleArrayOf(f.box[0], f.box[1], f.box[0] + f.width / f.dots, f.box[1] + f.height / f.dots)
                if (x1 - x0 > .9 * (right - left)) { if (y0 + y1 > top + bottom) air[3] = minOf(air[3], y0) else air[1] = maxOf(air[1], y1) }
                else if (y1 - y0 > .6 * (bottom - top)) { if (x0 + x1 > left + right) air[2] = minOf(air[2], x0) else air[0] = maxOf(air[0], x1) }
            }
            if (air[0] >= air[2] || air[1] >= air[3]) city.master.copyInto(air)
        }
    }

    companion object {
        const val PART = "numbers"
        const val KIND = "kit"
        /** So many inks, flats, lamps and wipes have room on the press. */
        const val MAX_INKS = 250
        const val MAX_FLATS = 16
        const val MAX_LAMPS = 16
        const val MAX_GRADES = 16
        /** So many windows have a number in one byte, and so wide a sheet every chip takes. */
        const val MAX_PANES = 255
        const val MAX_SKY = 4096
        private const val MAX_SKIES = 64
        private const val MAX_WAYS = 200
        private const val MAX_KEYS = 64
        private const val MAX_SPANS = 64
        private const val MAX_OF_ONE = 62
        private val PAGE_WORDS = setOf("days", "ten", "wx")
        private const val MAX_FIGURES = 1000
        private const val MAX_PEOPLE = 4000
        /** Where windows are asked one by one, a picture of two dots a unit is made of the whole sheet: so wide it may be. */
        private const val MAX_PANE_SHEET = 2048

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
            val skies = if (all.has("skies")) all.list("skies", 0..MAX_SKIES).map(::sky) else emptyList()
            if (skies.map { it.name }.distinct().size != skies.size) all.wrong("skies")
            val sheet = if (skies.isEmpty()) intArrayOf(0, 0) else all.numbers("skz", 2).map { v -> v.toInt().also { if (it.toDouble() != v || it !in 1..MAX_SKY) all.wrong("skz") } }.toIntArray()
            skies.forEachIndexed { i, s -> if (s.u + s.width > sheet[0] || s.v + s.height > sheet[1]) all.wrong("skies[$i]") }
            val panes = if (all.has("panes")) all.list("panes", 0..MAX_PANES).map { p -> PaneFacts(p.name("id"), p.whole("flat", 1..flats.size), p.box("box")) } else emptyList()
            if (panes.isNotEmpty()) {
                val wide = city.master[2] - city.master[0]
                val high = city.master[3] - city.master[1]
                if (wide > MAX_PANE_SHEET || high > MAX_PANE_SHEET) all.wrong("city.master")
                // Windows lie side by side in walls. If all together are more than the sheet, nobody has drawn them, and the picture of them would take minutes.
                if (panes.sumOf { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) } > wide * high) all.wrong("panes")
            }
            val story = story(all.one("story"), skies)
            inks.forEachIndexed { i, ink -> if (ink.fronts.any { it !in story.fronts.indices }) all.wrong("inks[$i].fr") }
            return CityNumbers(
                city, story,
                lights?.names().orEmpty().mapNotNull { n -> LightName.of(n)?.let { it to own(lights!!.one(n), city) } }.toMap(),
                lights?.names().orEmpty().filter { it != "words" && LightName.of(it) == null }.associateWith { n -> lights!!.one(n).let { NamedLight(it.wordOr("like")?.let(LightName::of) ?: LightName.Noon, own(it, city)) } },
                lights?.oneOr("words")?.let { w -> w.names().associateWith { w.wordInks(it) } }.orEmpty(),
                // Only hours count here: its sentences for other days and weathers belong to the example page.
                all.oneOr("words")?.let { w -> w.names().filterNot { it in PAGE_WORDS }.associate { n -> (n.toIntOrNull() ?: w.wrong(n)) to w.one(n).let { HourWords(it.wordsOr("l"), it.wordOr("s")) } } }.orEmpty(),
                inks, grades, all.list("lamps", 0..MAX_LAMPS).map(::lamp), flats,
                all.list("figs", 0..MAX_FIGURES).map { figure(it, inks.size) },
                skies, sheet[0], sheet[1], panes,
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
            val snow = o.oneOr("snow")
            val strokes = if (o.has("strokes")) o.row("strokes").all(3..5) else null
            return CityFacts(
                id = o.word("id"), name = o.word("name"), places = o.wordsOr("places").orEmpty(), topInk = o.wordOr("topInk")?.let { n -> WordInk.entries.find { it.name.lowercase() == n } }, topOn = o.wordOr("topInk")?.takeIf { n -> WordInk.entries.none { it.name.lowercase() == n } }, band = o.flag("band", true),
                master = master, page = o.box("page"), horizon = horizon, sunrise = sunrise, sunset = sunset,
                start = o.oneOr("start")?.realOr("hour", 0.0..23.999) ?: 14.0, seed = (o.wholeOr("seed", 0..1_000_000) ?: 17),
                sun = SunFacts(sun?.realOr("from") ?: 60.0, sun?.realOr("to") ?: 350.0, sun?.realOr("top") ?: -30.0, /* 0: it is never seen. */ sun?.realOr("r", 0.0..200.0) ?: 17.0),
                moon = MoonFacts(MoonNight(moon?.realOr("age", 0.0..1.0) ?: .6, from[0], from[1]), moon?.realOr("r", 0.0..200.0) ?: 13.0, moon?.let(::moonPath) ?: listOf(doubleArrayOf(300.0, 330.0), doubleArrayOf(352.0, 120.0)),
                    if (moon?.has("low") == true) moon.rowOf("low", 2..2).let { MoonLow(it.real(0), Colour.lab(it.colour(1))) } else null, moon?.realOr("fog", 0.0..100.0) ?: .7),
                clouds = clouds, windFromRight = o.wordOr("windFrom") == "right", bolt = if (o.has("bolt")) o.rows("bolt", 2..2).map { it.numbers(2) } else null,
                number = NumberFacts(num.real("h", 1.0..1000.0), num.real("right"), num.real("bottom"), num.wordOr("side")),
                pan = o.realOr("pan") ?: .2, lintel = o.realOr("lintel"), least = o.realOr("least", .01..10.0), wide = o.realOr("wide", 1.0..10000.0), widePan = o.realOr("widePan"),
                boxes = if (o.has("boxes")) o.list("boxes", 0..200).map { b -> CameraBox(b.wordOr("n").orEmpty(), b.word("kind"), b.wordOr("flat").orEmpty(), b.box("box"), b.realOr("gap") ?: 0.0, b.realOr("cost")) } else emptyList(),
                air = o.numbersOr("air", 4), temperatures = if (o.has("temp")) o.rows("temp", 2..200).map { it.numbers(2).let { t -> t[0] to t[1] } }.also { t -> if (t.zipWithNext().any { (a, b) -> a.first >= b.first }) o.wrong("temp") } else emptyList(),
                leaves = o.numbersOr("leaves", 3)?.also { if (!Season.isYear(it)) o.wrong("leaves") }, turns = o.numbersOr("turns", 3)?.also { if (!SeasonColours.isYear(it)) o.wrong("turns") },
                fogIsLow = o.wordOr("fog") == "low", snowOn = snow?.let { it.wordsOr("on").orEmpty() }, hasDeck = o.flag("deck", true), hasHead = o.flag("head", true), twinkle = o.realOr("twinkle", 0.0..1.0) ?: 0.0,
                sunriseKeys = o.oneOr("keys")?.let { clockKeys(it, "sunrise") }, sunsetKeys = o.oneOr("keys")?.let { clockKeys(it, "sunset") }, hold = o.realOr("hold", 1.0..64.0), boltGap = o.realOr("boltgap") ?: 40.0,
                cloudsTold = o.has("clouds"), slides = if (o.has("slides")) o.row("slides").all(1..32).also { s -> if (s.any { it !in 0.0..1.0 }) o.wrong("slides") } else listOf(1.0),
                strokes = strokes?.let { s -> DoubleArray(5) { s.getOrNull(it) ?: if (it == 3) 1.0 else 0.0 } }, slant = o.realOr("slant", 0.0..10.0) ?: .55,
                hasSnowLight = snow?.flag("light") == true, wipesItself = o.flag("wipe"), snowIsCut = o.flag("snowflat"), fogTakesLines = o.flag("fogline"), hasSeams = o.flag("seam"), isRimless = o.flag("rimless"),
            )
        }

        /** Two points, or more with the share of its time in which the moon has come to each, from 0 to 1. */
        private fun moonPath(o: Told): List<DoubleArray>? {
            if (!o.has("path")) return null
            val path = o.rows("path", 2..MAX_KEYS).map { r -> r.all(2..3).toDoubleArray() }
            val timed = path.count { it.size == 3 }
            if (timed == 0 && path.size == 2) return path
            if (timed != path.size || path.zipWithNext().any { (a, b) -> a[2] > b[2] }) o.wrong("path")
            return path
        }

        private fun clockKeys(o: Told, name: String): List<ClockKey>? = if (!o.has(name)) null else
            o.rows(name, 1..24).map { ClockKey(it.real(0, -24.0..24.0), it.word(1)) }.also { k -> if (k.zipWithNext().any { (a, b) -> a.from >= b.from }) o.wrong(name) }

        private fun sky(o: Told) = SkyFacts(
            o.word("name"), o.box("box"), o.real("d", .1..16.0), o.real("reach", .1..1000.0), o.wholeOr("run", 0..15) ?: 0, o.flag("cut"),
            o.whole("u", 0..MAX_SKY), o.whole("v", 0..MAX_SKY), o.whole("w", 1..MAX_SKY), o.whole("h", 1..MAX_SKY),
        )

        private fun cue(o: Told) = Cue(
            o.wordsOr("wx")?.map { n -> Weather.entries.find { it.name.lowercase() == n } ?: o.wrong("wx") },
            o.wordOr("by")?.let { n -> Clockwork.entries.find { it.name.lowercase() == n } ?: o.wrong("by") },
            o.wordOr("only")?.let { n -> when (n) { "story" -> true; "forecast" -> false; else -> o.wrong("only") } },
        )

        /** Rows that begin with where on the way they are and go on with [many] numbers; they do not go back. */
        private fun Told.way(name: String, many: IntRange): List<DoubleArray> = rows(name, 1..MAX_WAYS).map { it.all(many.first + 1..many.last + 1).toDoubleArray() }.also { k ->
            if (k.zipWithNext().any { (a, b) -> a[0] > b[0] }) wrong(name)
        }

        private fun Told.paint(name: String): Paint? = wordOr(name)?.let { n -> Paint.Part.entries.find { it.name.lowercase() == n }?.let { Paint(it, null) } ?: Paint(null, Colour.lab(colour(name))) }

        private fun cloud(o: Told, skies: List<SkyFacts>): CloudFacts {
            val block = o.word("block")
            val edge = o.oneOr("edge")
            val ink = o.oneOr("ink")
            val front = o.oneOr("front")
            if (front == null && o.has("front")) o.wrong("front")
            return CloudFacts(
                sky = skies.indexOfFirst { it.name == block }.also { if (it < 0) o.wrong("block") }, cue = cue(o),
                // Where no strength is told it is 1, and stays so all the way to the next place: there it leaps.
                at = if (o.has("at")) o.way("at", 2..3).let { way ->
                    way.flatMapIndexed { i, a -> if (a.size == 4) listOf(a) else listOfNotNull(a + 1.0, way.getOrNull(i + 1)?.takeIf { it.size == 4 }?.let { b -> b.copyOf().also { it[3] = 1.0 } }) }
                } else null,
                inks = if (o.has("inks")) o.rows("inks", 1..MAX_WAYS).map { r -> CloudInks(r.real(0), List(3) { i -> if (r.has(i + 1) && r.wordOr(i + 1) != "") Colour.lab(r.colour(i + 1)) else null }, List(3) { i -> !r.has(i + 1) }) }.also { k -> if (k.zipWithNext().any { (a, b) -> a.at > b.at }) o.wrong("inks") } else null,
                body = ink?.paint("body"), shade = ink?.paint("shade"), edge = ink?.paint("edge"),
                shadeLoad = o.realOr("shade", 0.0..4.0) ?: 1.0, edgeWidth = edge?.realOr("w", -1000.0..1000.0) ?: .5, edgeStrength = edge?.let { it.realOr("a", 0.0..4.0) ?: .8 } ?: 0.0, edgeFades = edge?.flag("soft") ?: false,
                tear = if (!o.has("tear")) null else if (o.isNumber("tear")) listOf(doubleArrayOf(0.0, o.real("tear"))) else o.way("tear", 1..1),
                over = o.wordOr("over"), prints = o.wordOr("print") == "over", strength = o.realOr("a", 0.0..4.0) ?: 1.0, dark = o.realOr("dark", 0.0..4.0), size = o.realOr("size", .01..100.0) ?: 1.0, drift = o.realOr("drift") ?: 0.0,
                bank = front?.let { BankFacts(it.way("go", 1..1), it.wordOr("from") == "right", it.realOr("rise") ?: 95.0, it.realOr("soft", 0.0..10000.0) ?: 46.0) },
                // 1: the ground of words and number leaves it alone; 2: only below the words.
                plain = o.wholeOr("plain", 0..2) ?: 0, tall = o.numbersOr("tall", 2),
            )
        }

        private fun front(o: Told): FrontFacts {
            val wave = o.numbersOr("wave", 2)
            val shade = if (o.has("shade")) o.rowOf("shade", 1..2) else null
            val cast = o.wordOr("cast")
            // The light of a lamp in a room has no line: an ink is drawn where it falls.
            val line = if (cast != null) emptyList() else o.way("line", 4..4)
            if (cast != null && o.has("at")) o.wrong("at")
            if (o.has("at") && line.first()[0] >= line.last()[0]) o.wrong("line")
            return FrontFacts(
                at = o.realOr("at"), cue = cue(o), line = line,
                side = o.wordOr("side").let { n -> if (n == null) FrontFacts.Side.Below else FrontFacts.Side.entries.find { it.name.lowercase() == n } ?: o.wrong("side") },
                waveHeight = wave?.get(0) ?: 0.0, waveLength = (wave?.get(1) ?: 60.0).also { if (it <= 0) o.wrong("wave") }, tear = o.realOr("tear") ?: 0.0, soft = o.realOr("soft", 0.0..10000.0) ?: 0.0,
                seed = o.wholeOr("seed", 0..1_000_000), land = o.realOr("land", 0.0..10000.0), rim = o.oneOr("rim")?.let { RimFacts(Colour.lab(it.colour("ink")), it.realOr("w", -1000.0..1000.0) ?: 5.0) },
                on = o.wordsOr("on").orEmpty(), own = o.oneOr("is")?.let { c -> c.names().associateWith { Colour.lab(c.colour(it)) } }.orEmpty(),
                shade = shade?.let { Colour.lab(it.colour(0)) to if (it.has(1)) it.real(1, 0.0..4.0) else .5 }, light = o.wordOr("light"), strength = o.realOr("a", 0.0..4.0) ?: 1.0, sky = o.flag("sky", true),
                cast = cast, hours = if (cast != null && o.has("hours")) o.way("hours", 1..1) else null, pane = if (o.has("pane")) o.name("pane") else null,
            )
        }

        /** `[oil, room, [on, off, how] ..]`; the room may be left out. */
        private fun window(r: Row): WindowFacts {
            val words = (1 until r.size).filterNot(r::isRow)
            return WindowFacts(
                Oil.entries.find { it.name == r.word(0) } ?: Oil.B, words.firstOrNull()?.let(r::word) ?: "parlor",
                r.rowsFrom(1, 0..MAX_SPANS).map { s -> LitSpan(s.real(0), s.real(1), if (!s.has(2)) Lit.Plain else when (s.word(2)) { "s" -> Lit.Blind; "t" -> Lit.Television; "x" -> Lit.Shut; else -> Lit.Plain }).also { if (it.from > it.to) s.wrong("1") } },
            )
        }

        private fun story(o: Told, skies: List<SkyFacts>): Story {
            val weather = if (o.has("weather")) o.rows("weather", 1..500).map { s ->
                val name = s.word(1)
                Spell(s.real(0), Weather.entries.find { it.name.lowercase() == name } ?: s.wrong("1"), if (s.has(2)) s.real(2, 0.0..1.0) else .6, if (s.has(3)) s.real(3, 0.0..300.0) else null)
            } else listOf(Spell(0.0, Weather.Clear, .5))
            if (weather.zipWithNext().any { (a, b) -> a.from >= b.from }) o.wrong("weather")
            val people = if (o.has("people")) o.list("people", 0..MAX_PEOPLE).map(::person) else emptyList()
            val lamps = if (o.has("lamps")) o.row("lamps").all(2..32) else null
            if (lamps != null && (lamps.size % 2 != 0 || lamps.any { it !in 0.0..48.0 })) o.wrong("lamps")
            val lies = o.oneOr("lies")?.let { LiesFacts(it.wordsOr("on").orEmpty(), it.way("at", 1..1)) }
            val windows = o.oneOr("windows")?.let { w -> w.names().also { if (it.size > MAX_PANES) o.wrong("windows") }.associateWith { window(w.rowOf(it, 1..MAX_SPANS + 2)) } }.orEmpty()
            return Story(
                weather, people, lamps,
                if (o.has("clouds")) o.list("clouds", 0..MAX_WAYS).map { cloud(it, skies) } else emptyList(), if (o.has("fronts")) o.list("fronts", 0..MAX_WAYS).map(::front) else emptyList(),
                windows, o.oneOr("rooms")?.let { r -> r.names().associateWith { n -> r.rows(n, 0..24).map { it.numbers(2) } } }.orEmpty(), lies,
                if (o.has("lights")) o.rows("lights", 0..MAX_WAYS).map { r -> LightSpan(r.real(0), r.real(1), r.word(2), if (r.has(3)) r.real(3, .01..48.0) else .9).also { if (it.from > it.to) r.wrong("1") } } else emptyList(),
                o.oneOr("low")?.let { l -> LowSun(l.way("at", 2..2), l.realOr("lean") ?: .24, if (l.has("ink")) Colour.lab(l.colour("ink")) else Colour.lab("#ffb867")) },
                o.oneOr("shafts")?.let { f -> ShaftFacts(f.way("at", 4..5).map { it.copyOf(6) }, f.realOr("rest", 0.0..1.0) ?: .12, if (f.has("wx")) f.row("wx").all(4..5).toDoubleArray().copyOf(5) else doubleArrayOf(150.0, 50.0, 330.0, 40.0, 0.0)) },
                o.oneOr("steam")?.let { m ->
                    SteamFacts(
                        m.numbers("at", 2), m.wordOr("on").orEmpty(), if (m.has("hours")) m.rows("hours", 0..MAX_WAYS).map { it.numbers(2) } else emptyList(),
                        m.wordsOr("wx").orEmpty().map { n -> Weather.entries.find { it.name.lowercase() == n } ?: m.wrong("wx") }, m.realOr("len", .1..1000.0) ?: 58.0, if (m.has("ink")) Colour.lab(m.colour("ink")) else Colour.lab("#efe6d0"),
                    )
                },
                if (o.has("stars")) o.rows("stars", 0..Int.MAX_VALUE).take(PressFrame.STARS).map { r -> r.all(3..4).let { if (it.size == 4) it else it + 1.0 } } else emptyList(),
                o.flag("lampsFixed"), o.realOr("lampsSet", 12.0..24.0),
            )
        }

        fun person(p: Told): Person {
            val walk = if (p.has("walk")) p.rows("walk", 2..200).map { it.numbers(2) } else null
            val at = if (walk == null) p.numbers("at", 2) else null
            val poses = if (p.has("poses")) p.row("poses").all(1..1000).map { v -> v.toInt().also { if (v < 0 || it.toDouble() != v) p.wrong("poses") } } else null
            val lane = p.numbersOr("lane", 2) ?: doubleArrayOf(-190.0, 620.0)
            if (lane[0] >= lane[1]) p.wrong("lane")
            // Who sits at a window is there as long as the light in it burns.
            val window = if (p.has("win")) p.name("win") else null
            val from = if (window != null) p.realOr("from") ?: Double.NEGATIVE_INFINITY else p.real("from")
            val to = if (window != null) p.realOr("to").takeIf { p.has("from") } ?: Double.POSITIVE_INFINITY else p.real("to")
            if (window != null && walk != null && !(to > from && (to - from).isFinite())) p.wrong("walk")
            val sizes = if (p.has("sizes")) p.row("sizes").all(1..200).toDoubleArray().also { s -> if (s.size != (walk?.size ?: s.size) || s.any { it !in .01..100.0 }) p.wrong("sizes") } else null
            val weathers = p.wordsOr("wx")?.map { n -> Weather.entries.find { it.name.lowercase() == n } ?: p.wrong("wx") }
            if (weathers == null && window == null && from >= to) p.wrong("to")
            fun degrees(name: String) = p.numbersOr(name, 2)?.let { if (it[0] >= it[1]) p.wrong(name) else it[0]..it[1] }
            val throws = p.numbersOr("throws", 2) ?: DoubleArray(2)
            return Person(
                p.word("who"), p.wordOr("on").orEmpty(), from, to, walk, at, poses, p.wholeOr("pose", 0..1000) ?: 0, p.realOr("beat", .01..10000.0) ?: 5.0, p.flag("flip"),
                weathers, degrees("warm"), p.flag("soft"), p.realOr("glide") ?: 0.0, lane[0], lane[1],
                window, p.realOr("size", .01..100.0) ?: 1.0, sizes,
                degrees("temp"), p.realOr("wide", 0.0..10000.0) ?: 0.0, p.realOr("inside", 0.0..1.0) ?: 0.0, throws[0], throws[1], p.numbersOr("tall", 2),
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
            // `band: 0` is no colour: in this light the city has no dark band.
            val noBand = o.isNumber("band")
            if (noBand && o.real("band") != 0.0) o.wrong("band")
            for (name in o.names() - setOf("sky", "words", "like", if (noBand) "band" else "")) {
                val part = Tone.Part.entries.find { it.name == name }
                if (part != null && !part.colour) {
                    parts[part] = doubleArrayOf(o.real(name))
                    continue
                }
                // The colour of a part, or of the band, is also that of the inks with this name: `snow` is the light's word for snow, and `range.snow` an ink.
                val colour = Colour.lab(o.colour(name))
                if (part != null) parts[part] = colour
                inks[name] = colour
            }
            return OwnLight(sky, parts, inks, inks["band"], if (o.has("words")) o.wordInks("words") else null, !noBand)
        }

        fun ink(o: Told): InkFacts {
            val key = o.word("key")
            val manner = o.wordOr("as").let { name -> if (name == null) Manner.Plain else Manner.entries.find { it.name.equals(name, ignoreCase = true) } ?: o.wrong("as") }
            val mirror = if (!o.has("mirror")) null else if (o.isNumber("mirror")) doubleArrayOf(o.real("mirror"), 0.0) else o.numbers("mirror", 2)
            val win = o.wordOr("win")?.split(',')?.map { it.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: o.wrong("win") }?.also { if (it.size != 3) o.wrong("win") }
            val panes = o.flag("panes")
            if (manner == Manner.Glass && win == null && !panes) o.missing("win")
            val grade = if (o.has("grade")) o.wholeOr("gr", 1..MAX_GRADES) ?: o.missing("gr") else 0
            return InkFacts(
                key, o.real("depth", 0.0..1.0), Colour.lab(o.colour("c")), manner, o.realOr("load", 0.0..4.0) ?: 1.0, o.realOr("takes", 0.0..1.0), o.wordOr("side"),
                mirror, o.realOr("ripple", 0.0..4.0) ?: .4, (o.realOr("own") ?: 0.0).let { /* A water of its own has no mirror at all. */ if (it >= 1) 1.0 else clamp(it, 0.0, .9) }, grade, if (o.has("lit")) Colour.lab(o.colour("lit")) else null,
                win?.toDoubleArray(), o.flag("house"), o.flag("veil"), o.flag("pure"), o.flag("wet"), o.flag("fig"), o.wordOr("grain"),
                summer = if (o.has("summer")) Colour.lab(o.colour("summer")) else null, loose = o.flag("loose"), lies = o.wordOr("lies"),
                flat = o.wordOr("flat"), panes = panes, pane = if (o.has("pane")) o.name("pane") else null, snows = o.flag("sn"),
                fronts = if (o.has("fr")) o.row("fr").all(0..MAX_WAYS).map { v -> v.toInt().also { if (it.toDouble() != v) o.wrong("fr") } } else emptyList(),
                isGround = o.flag("ground"), isMatt = o.flag("matt"),
                year = if (o.has("year")) o.rowOf("year", 4..4).let { r -> List(4) { if (r.has(it)) Colour.lab(r.colour(it)) else null } } else null,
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
                if (o.has("winter")) Colour.lab(o.colour("winter")) else null, numbersOfInks(o, inks), if (o.has("key")) Colour.lab(o.colour("key")) else null, o.wholeOr("plain", 0..3) ?: 0, o.flag("unlit"),
            )
        }

        fun figure(o: Told, inks: Int): FigureFacts {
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
            return LampFacts(o.real("x"), o.real("y"), o.real("r", .01..1000.0), pool, o.realOr("kind") == 1.0, o.realOr("dx") ?: 0.0, o.realOr("dy") ?: 0.0, o.flag("soft"), o.flag("strong"),
                if (o.has("hours")) o.row("hours").all(2..32).also { h -> if (h.size % 2 != 0 || h.any { it !in 0.0..48.0 }) o.wrong("hours") } else null, o.flag("fixed"),
            )
        }

        private fun Row.pairs(many: IntRange): List<Pair<Double, Double>> = rows(many).map { it.numbers(2).let { p -> p[0] to p[1] } }.also { g -> if (g.zipWithNext().any { (a, b) -> a.first > b.first }) wrong("heights") }
    }
}

internal class CityFacts(
    val id: String, val name: String, val places: List<String>, val topInk: WordInk?, /** The key of the ink on which the names of places stand, where those are pale or dark by its light. */ val topOn: String?, val band: Boolean,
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
    val leaves: DoubleArray? = null,
    /** The same three days for a city whose inks have colours by season: see [SeasonColours]. */
    val turns: DoubleArray? = null,
    /** `fog: "low"`: fog lies in the land as clouds of the city's own; sky and light stay clear. */
    val fogIsLow: Boolean = false,
    /** Flats on which snow lies, while it rains on all others; null where it lies everywhere. */
    val snowOn: List<String>? = null,
    /** A closed cover has its picture of clouds, and thunder its great head; a city with clouds of its own may do without. */
    val hasDeck: Boolean = true,
    val hasHead: Boolean = true,
    /** How much lamps far away flicker while something moves, 0..1. */
    val twinkle: Double = 0.0,
    /** Which light holds how many hours from sunrise and from sunset; null: the four and four of every city. */
    val sunriseKeys: List<ClockKey>? = null,
    val sunsetKeys: List<ClockKey>? = null,
    /** So many MB of people may lie on the chip; null: as many as for every city. */
    val hold: Double? = null,
    /** How far lightning stands from a number at its right, in units. */
    val boltGap: Double = 40.0,
    /** The fair [clouds] stand where the city says, and do not go with a land that slides. */
    val cloudsTold: Boolean = true,
    /** The slides that the camera may choose from. With any but 1 the whole land goes with the page: see [moves]. */
    val slides: List<Double> = listOf(1.0),
    /** How close the strokes of rain stand, far, middle and near, how broad the near ones are, and how much nearer than the far flats the far ones still fall; null: the rule. */
    val strokes: DoubleArray? = null,
    /** The most that rain leans in the wind. */
    val slant: Double = .55,
    /** Where snow lies on some flats alone, a snowfall has the light of snow all the same. */
    val hasSnowLight: Boolean = false,
    /** Its sky tells the dark band itself; snow lies as whole flats; fog takes a drawn line before the colour; dots at a seam of two flats are whole, and so are those at the rim of a body. */
    val wipesItself: Boolean = false, val snowIsCut: Boolean = false, val fogTakesLines: Boolean = false, val hasSeams: Boolean = false, val isRimless: Boolean = false,
) {
    /** Horizon, mirrors, wipes, fronts and steam are told for the slide 0 and go with their flats. */
    val moves = slides.any { it != 1.0 }
}

/** [light] is one of ours or one of the city's own. */
internal class ClockKey(val from: Double, val light: String)

internal class SunFacts(val from: Double, val to: Double, val top: Double, val radius: Double)

internal class MoonFacts(
    val night: MoonNight, val radius: Double,
    /** x and y. Two points: where it rises, and the top of its curve. With a third number, the share of its time: straight from point to point. */
    val path: List<DoubleArray>,
    val low: MoonLow? = null,
    /** How much of it a fog takes away. */
    val fog: Double = .7,
)

/** Its [colour] on the way down, below the height [y]. OKLab. */
internal class MoonLow(val y: Double, val colour: DoubleArray)

internal class NumberFacts(val height: Double, val right: Double, val bottom: Double, val side: String?)

/** Something the camera must keep in sight or clear: hero, soft, life, post, frame, soft-life. */
internal class CameraBox(val name: String, val kind: String, val flat: String, val box: DoubleArray, val gap: Double = 0.0, val cost: Double? = null)

internal class Story(
    val weather: List<Spell>, val people: List<Person>, /** On, off, on, off by the clock; null where lamps follow the sky. */ val lamps: List<Double>?,
    /** The city's own clouds, from back to front. */
    val clouds: List<CloudFacts> = emptyList(),
    val fronts: List<FrontFacts> = emptyList(),
    /** By [PaneFacts.id]. A window that is not in here is never lit. */
    val windows: Map<String, WindowFacts> = emptyMap(),
    /** When somebody is up in a room, by the clock; rooms that are not in here have the hours of every city. */
    val rooms: Map<String, List<DoubleArray>> = emptyMap(),
    val lies: LiesFacts? = null,
    val lights: List<LightSpan> = emptyList(),
    val low: LowSun? = null,
    val shafts: ShaftFacts? = null,
    val steam: SteamFacts? = null,
    /** Stars that the city has cut itself: x, y, radius, how bright. None: they are strewn. */
    val stars: List<List<Double>> = emptyList(),
    /** [lamps] are meant by the clock on every day: see [CityLight.lampHours]. */
    val lampsAreFixed: Boolean = false,
    /** The sunset for which the hours of the lamps were written; null: that of the city's own day. */
    val lampsSet: Double? = null,
)

/** The low sun in a wet street: hour, x at the horizon and how much; its lean and its colour. */
internal class LowSun(val at: List<DoubleArray>, val lean: Double, val colour: DoubleArray)

/** Rain that stands in two shafts under its cloud: hour, x, breadth, x, breadth, how far the other shore goes under. [rest] falls between them, [forecast] is where they stand in any weather that is no story. */
internal class ShaftFacts(val at: List<DoubleArray>, val rest: Double, val forecast: DoubleArray)

/** Steam from a chimney or a cover: in these [hours] of the story, else on mornings of these [weathers]. */
internal class SteamFacts(val at: DoubleArray, val on: String, val hours: List<DoubleArray>, val weathers: List<Weather>, val length: Double, val colour: DoubleArray)

/** Snow that lies on the flats [on] in the story: hour and how much. */
internal class LiesFacts(val on: List<String>, val at: List<DoubleArray>)

/** From hour [from] to hour [to] of the story this [light] holds, one of ours or one of the city's own. */
internal class LightSpan(val from: Double, val to: Double, val light: String, /** So many hours outside of them it comes and goes. */ val soft: Double = .9)

/** What a cloud or a front goes by, `when` of the kit: see [Way]. */
internal class Cue(
    /** The amount of these weathers, 0 to 1; null: not by weather. */
    val weathers: List<Weather>?,
    val by: Clockwork?,
    /** Only in the city's own story, or only in a forecast; null in both. */
    val story: Boolean?,
)

/** Hours of the clock, or hours from sunrise or sunset. */
internal enum class Clockwork { Clock, Sunrise, Sunset }

/** A block of clouds as it was drawn: [box] in units, and [width] x [height] dots at [u], [v] of the sheet of clouds. */
internal class SkyFacts(
    val name: String, val box: DoubleArray, val dots: Double,
    /** How far from its edge the plane knows the distance, in units. */
    val reach: Double,
    /** 1 2 4 8: it goes on above, below, at the left, at the right of its box. */
    val run: Int,
    /** The second ink has an edge of its own. */
    val cut: Boolean,
    val u: Int, val v: Int, val width: Int, val height: Int,
)

/** One window: [flat] from 1, the farthest. */
internal class PaneFacts(val id: String, val flat: Int, val box: DoubleArray)

/** A colour as the noon sees it (OKLab), or a [part] of the light that holds. */
internal class Paint(val part: Part?, val colour: DoubleArray?) {
    enum class Part { Cl, Cs, Line, Snow, Lamp }
}

/** Body, second ink and edge of a cloud from [at] on, OKLab; null: not said here. */
internal class CloudInks(
    val at: Double, val colours: List<DoubleArray?>,
    /** Those that are not named at all: on the way to here the colour before goes on, while one named as nothing gives way at once to the rule. */
    val leftOut: List<Boolean>,
)

/** A bank of fog that comes over the land: how far it is ([go]), from which side, how deep it still lies and how soft its front is. */
internal class BankFacts(val go: List<DoubleArray>, val fromRight: Boolean, val rise: Double, val soft: Double)

/** One cloud of the story. [at]: where on its way, x and y it is moved by, strength; null: where it was drawn. */
internal class CloudFacts(
    /** Place in [CityNumbers.skies]. */
    val sky: Int, val cue: Cue, val at: List<DoubleArray>?, val inks: List<CloudInks>?, val body: Paint?, val shade: Paint?, val edge: Paint?,
    val shadeLoad: Double, /** In units; below nought it lies outside of the edge. */ val edgeWidth: Double, val edgeStrength: Double, val edgeFades: Boolean,
    /** How much it is torn, on its way; null: whole. */
    val tear: List<DoubleArray>?,
    /** The flat over which it lies; null: in the sky. */
    val over: String?,
    /** A transparent ink over the others. */
    val prints: Boolean,
    val strength: Double, /** Times this at night. */ val dark: Double?, val size: Double, /** Units a step. */ val drift: Double, val bank: BankFacts?,
    val plain: Int = 0, /** How far from there it stands on a page that shows the whole land, slide 0. */ val tall: DoubleArray? = null,
)

/** A line that goes over the sheet, with something else behind it: a change of weather ([at], the hour it belongs to) or of light. */
internal class FrontFacts(
    val at: Double?, val cue: Cue, /** Where on its way, x0, y0, x1, y1. */ val line: List<DoubleArray>, val side: Side,
    val waveHeight: Double, val waveLength: Double, val tear: Double, val soft: Double, val seed: Int?, /** How soft it is on land. */ val land: Double?, val rim: RimFacts?,
    /** The flats whose inks it changes; [InkFacts.fronts] says the same by ink. */
    val on: List<String>,
    /** What is behind a front of light: colours by ink or `flat.ink`, or a shade with its load, or the light of this name. */
    val own: Map<String, DoubleArray>, val shade: Pair<DoubleArray, Double>?, val light: String?,
    val strength: Double, /** It needs an open sky. */ val sky: Boolean,
    /** The light of a lamp in a room: the last word of the ink that is drawn where it falls. It burns in these [hours] of the story, or as the window [pane] does, or with the lamps of the house. */
    val cast: String? = null, val hours: List<DoubleArray>? = null, val pane: String? = null,
) {
    val begins get() = line.first()[0]
    val ends get() = line.last()[0]

    /** Where the new lies. */
    enum class Side { Below, Above, Right, Left }
}

/** A band of light in the sky along a front, behind its edge, or before it where [width] is below nought. */
internal class RimFacts(val colour: DoubleArray, val width: Double)

/** The lamp behind a window, for good: by the glass, bulb, amber, under a shade, a pale kitchen. */
internal enum class Oil { A, B, C, D, E }

/** How a window is lit: plainly, with the blind drawn, by a television; or it is a shop, and shut: dark behind its glass. */
internal enum class Lit { Plain, Blind, Television, Shut }

internal class LitSpan(val from: Double, val to: Double, val how: Lit)

/** The [spans] are hours of the story; in a forecast the [room] says when somebody is there. */
internal class WindowFacts(val oil: Oil, val room: String, val spans: List<LitSpan>)

/** A light of the city's own: what it says itself, laid over one of ours. */
internal class NamedLight(val like: LightName, val own: OwnLight)

/** The ink of headline, line and date, and that of the large number: they may lie on different grounds. */
internal class WordInks(val head: WordInk, val number: WordInk)

/** Somebody who comes: [from] and [to] are hours of the example, or hours of the clock if they belong to [weathers]. */
internal class Person(
    val who: String, val on: String, val from: Double, val to: Double, val walk: List<DoubleArray>?, val at: DoubleArray?, val poses: List<Int>?, val pose: Int, val beat: Double, val flip: Boolean,
    val weathers: List<Weather>?, /** The degrees Fahrenheit in which they are out like this; null: in all. */ val warm: ClosedFloatingPointRange<Double>?, val soft: Boolean, val glide: Double, val laneFrom: Double, val laneTo: Double,
    /** Somebody at home: there while this window is lit; in the story only from [from] to [to], where those are told. */
    val window: String? = null,
    val size: Double = 1.0,
    /** The size at each corner of the [walk]. */
    val sizes: DoubleArray? = null,
    /** The kit's word for [warm]. Where nobody tells how warm it is, it is [CityCast.MILD] to them. */
    val temp: ClosedFloatingPointRange<Double>? = null,
    /** Only on a page of so many dp. */
    val wide: Double = 0.0,
    /** How much of the lamp in a room falls on them, and how their shadow lies in it: sideways and down for each unit of height. */
    val inside: Double = 0.0,
    val throwsX: Double = 0.0,
    val throwsY: Double = 0.0,
    /** As [CloudFacts.tall]. */
    val tall: DoubleArray? = null,
)

internal class HourWords(val headline: List<String>?, val line: String?)

/** `as` of the kit: when an ink is there and what it does. */
internal enum class Manner { Plain, Shade, Damp, Lamp, Glass, Water, Wet, Snow, Ice, Dry, Bare, Beacon, WetLamp, Cast }

internal data class InkFacts(
    val key: String, val depth: Double, /** As it is printed at noon, OKLab. */ val colour: DoubleArray, val manner: Manner, val load: Double, val takes: Double?, val side: String?,
    val mirror: DoubleArray?, val ripple: Double, val own: Double, /** Which wipe, 0 none. */ val grade: Int, val lit: DoubleArray?,
    /** Of a window: how dark it must be, lit until, lit again from. */
    val window: DoubleArray?,
    val house: Boolean, val veil: Boolean, val pure: Boolean, val wet: Boolean, val figure: Boolean, val grain: String?,
    /** Its colour while the leaves are green, and whether it is of fallen leaves, which lie and fly only in autumn: what they lie on is printed in their place. See [Season]. */
    val summer: DoubleArray? = null, val loose: Boolean = false, val lies: String? = null,
    /** The flat it belongs to, where the pack says it: a light may name `flat.ink`. */
    val flat: String? = null,
    /** Windows one by one: each dot of it asks which window it is. */
    val panes: Boolean = false,
    /** Of light lying on wet ground: the window it comes from. */
    val pane: String? = null,
    /** Snow lies on it where the city says on which flats it lies. */
    val snows: Boolean = false,
    /** The fronts that change it, places in [Story.fronts]. */
    val fronts: List<Int> = emptyList(),
    /** Open ground, which shines when it is wet; and what takes no light of a lamp. */
    val isGround: Boolean = false, val isMatt: Boolean = false,
    /** Its colours in spring, summer, autumn and winter; where one is null it is [colour]. Only for a city with [CityFacts.turns]. */
    val year: List<DoubleArray?>? = null,
    /** The [colour] of the pack, if this ink has that of a season in its place. */
    val drawn: DoubleArray? = null,
)

internal class LampFacts(val x: Double, val y: Double, val radius: Double, val pool: DoubleArray, val beacon: Boolean, val dx: Double, val dy: Double, /** One wipe of light with the grain, and a stronger one. */ val soft: Boolean = false, val strong: Boolean = false, /** On and off by the clock; null: with all others. */ val hours: List<Double>? = null, /** They are so on every day: see [CityLight.lampHours]. */ val isFixed: Boolean = false)

internal class FlatFacts(val name: String, val box: DoubleArray, val width: Int, val height: Int, val dots: Double, val depth: Double, val indoor: Boolean, val slide: DoubleArray, val winter: DoubleArray?, val inks: IntArray, /** Its own drawing line. */ val key: DoubleArray? = null, /** 1: it keeps its own light and dark behind the words; 2, 3: only below them, only below the number. */ val plain: Int = 0, /** No lamp lights it. */ val isUnlit: Boolean = false)

internal class FigureFacts(
    val name: String, val box: DoubleArray, val width: Int, val height: Int, val dots: Double, val poses: Int, val columns: Int, val rows: Int,
    /** Ground covered from one pose to the next, in units. */
    val step: Double,
    /** The true box of each pose. */
    val each: List<DoubleArray>,
    val on: String, val plant: PlantFacts?, val inks: IntArray,
) {
    fun printedIn(inks: IntArray) = FigureFacts(name, box, width, height, dots, poses, columns, rows, step, each, on, plant, inks)
}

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

    /** One word for both, or `head/number`. */
    fun wordInks(name: String): WordInks {
        fun ink(word: String) = when (word) { "pale" -> WordInk.Pale; "dark" -> WordInk.Dark; else -> wrong(name) }
        val words = word(name).split('/')
        return when (words.size) { 1 -> ink(words[0]).let { WordInks(it, it) }; 2 -> WordInks(ink(words[0]), ink(words[1])); else -> wrong(name) }
    }

    /** A name that may be written as a whole number. */
    fun name(name: String): String = if (isNumber(name)) "${whole(name, 0..1_000_000)}" else word(name)

    fun rowOf(name: String, many: IntRange): Row = row(name).also { if (it.size !in many) wrong(name) }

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

    val size: Int get() = a.length()

    fun isRow(i: Int) = a.opt(i) is JSONArray
    fun rowAt(i: Int) = Row(a.opt(i) as? JSONArray ?: wrong("$i"), "$path[$i]")
    fun wordOr(i: Int): String? = a.opt(i) as? String

    /** The rows among the entries from [first] on. */
    fun rowsFrom(first: Int, many: IntRange): List<Row> = (first until a.length()).filter(::isRow).also { if (it.size !in many) wrong("${it.size} of them") }.map { Row(a.getJSONArray(it), "$path[$it]") }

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
