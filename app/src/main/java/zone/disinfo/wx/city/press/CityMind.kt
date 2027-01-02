package zone.disinfo.wx.city.press

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The mind of the press: `frame` of the kit without the chip. It turns the numbers of one pack and a description of the [hours] into everything
 * the hand needs. [company] says who comes, [weights] how many bytes each figure takes on the chip.
 */
internal class CityMind(
    private val numbers: CityNumbers,
    private val hours: Hours,
    private val company: Company = Company.Weather,
    private val weights: IntArray = IntArray(numbers.figures.size),
    private val last: Double = 47.0,
) : PressMind {
    private val facts = numbers.city
    private val lights = CityLight(numbers)
    private val cast = CityCast(numbers)

    /** The inks of this page: in the colours of its day, where the city has some for it. */
    private val inks: List<InkFacts> = numbers.inks.map(::ofTheDay)

    private fun ofTheDay(k: InkFacts): InkFacts {
        val turns = facts.turns
        if (k.year == null || turns == null || hours.day == null) return k
        val colour = SeasonColours.of(k.year, k.colour, turns, hours.day)
        // In the season it was drawn in nothing is reckoned at all.
        return k.copy(colour = colour, drawn = k.colour.takeIf { c -> c.indices.any { abs(c[it] - colour[it]) > 1e-9 } })
    }

    override val city: PressCity = PressCity(
        facts.id, facts.seed, grain(numbers), tint(facts.seed),
        numbers.flats.mapIndexed { i, f -> PressFlat(i + 1, f.name, sheetBox(f.box, f.width, f.height, f.dots), f.slide[0].toFloat(), f.slide[1].toFloat(), f.inks) },
        numbers.figures.mapIndexed { i, f -> PressFigure(f.name, sheetBox(f.box, f.width, f.height, f.dots), f.columns, f.rows, f.poses, f.inks, isLate = numbers.dress != null && i >= numbers.dress.first) },
        facts.master[0].toFloat(), facts.master[1].toFloat(), (facts.master[2] - facts.master[0]).toFloat(), (facts.master[3] - facts.master[1]).toFloat(),
        numbers.panes.map { p -> numbers.flats[p.flat - 1].slide.let { PressPane(p.flat, p.box, it[0], it[1]) } },
        numbers.skies.map { PressCloud(it.name, it.u, it.v, it.width, it.height) }, numbers.skyWidth, numbers.skyHeight, numbers.story.fronts.isNotEmpty(), inks.any { it.manner == Manner.Cast },
    )

    private val palette = FloatArray(PressFrame.PALETTE_WIDTH * PressFrame.PALETTE_HEIGHT * 4)
    private var paletteTurn = 0
    /** What the palette holds now. */
    private var laid: Light? = null
    /** Whether that was a kept hour. It may change while the light stays, when the dress is switched off. */
    private var laidDressed = false
    private var laidTop = 0.0
    private var laidSlide = 1.0
    private var laidBeacon = 0.0
    private var laidBeaconBehind = 0.0
    /** The leaves of that light; null: the city is printed as it is drawn. */
    private var season: Season? = null

    /** The light last asked for: a step of the water needs no new one. */
    private var light: Light? = null

    private val depths = FloatArray((MAX_FLATS + 1) * 4).also { v ->
        numbers.flats.forEachIndexed { i, f ->
            v[i * 4 + 4] = f.depth.toFloat()
            v[i * 4 + 5] = if (f.indoor) 1f else 0f
            v[i * 4 + 7] = if (f.inks.any { it > 0 && inks[it - 1].run { mirror != null && manner == Manner.Water } }) 1f else floatArrayOf(0f, -1f, -1.2f, -1.4f)[f.plain] - if (f.isUnlit) 2f else 0f
        }
    }
    private val hasWater = inks.any { it.mirror != null }
    private val paper = FloatArray(3) { (Colour.PAPER[it] / 255).toFloat() }
    private val kMoon = Colour.density(MOON)
    private val kWarm = Colour.density(Colour.lab("#f0b95e"))

    private val windows = CityWindows(numbers)
    private val skies = CitySkies(numbers, windows)
    /** Only such a city has anything in these rows of the palette; the others are not asked for it. */
    private val hasSkies = numbers.story.fronts.isNotEmpty() || numbers.story.clouds.isNotEmpty()
    /** What the light behind a front of light makes of the inks, by the place of the front. */
    private val behindOf = numbers.story.fronts.map { f -> f.light?.let(lights::alone) }

    private class Overhead(val light: Light, val step: Double, val slide: Double, val clouds: List<CloudNow>, val fronts: List<FrontNow>)

    private var overhead: Overhead? = null

    /** Clouds and fronts belong to the light; only what drifts needs new numbers for a step. */
    private fun overhead(a: Light, step: Double, slide: Double): Overhead {
        val now = overhead?.takeIf { it.slide == slide }
        if (now != null && now.light === a && (now.step == step || now.clouds.none { numbers.story.clouds[it.place].drift != 0.0 })) return now
        return Overhead(a, step, slide, skies.clouds(a, step, slide), if (now?.light === a) now.fronts else skies.fronts(a, slide)).also { overhead = it }
    }

    private class Burning(val light: Light, val step: Double, val panes: List<PaneNow?>)

    private var burning: Burning? = null

    /** Every window of the house, in the order of the pack. Only a television needs new numbers for a step. */
    private fun burning(a: Light, step: Double): Burning {
        val now = burning
        if (now != null && now.light === a && (now.step == step || now.panes.none { it?.how == Lit.Television && it.on > 0 })) return now
        return Burning(a, step, numbers.panes.map { windows.of(it.id, a, step) }).also { burning = it }
    }

    /** What of an ink does not change with the hour. */
    private class Wood(val takes: Double, val darkens: Double, val people: Boolean, val key: Boolean)

    private val woods = inks.map(::wood)

    private fun wood(k: InkFacts) = Wood(k.takes ?: takes(k.key), if (DRY.containsMatchIn(k.key)) 0.0 else .12, k.figure && !RIM.containsMatchIn(k.key), k.key.endsWith("key"))

    private class Seat(val ink: InkFacts, val wood: Wood, val figures: Set<Int>)

    /** A city that has filled its places for inks lends some to a dress: of each, by its number from 0, who may sit there. */
    private val seats: Map<Int, List<Seat>> = numbers.dress?.shares.orEmpty().mapValues { (_, l) -> l.map { g -> ofTheDay(g.ink).let { Seat(it, wood(it), g.figures) } } }
    /** Who sits there in the light that is laid: whoever is called for by somebody who is there. The others have their own ink. */
    private val sitting = HashMap<Int, Seat>()

    private fun seat(a: Light) {
        if (seats.isEmpty()) return
        sitting.clear()
        val there = cast.at(hours, a.hour, a.clock, a.air, a.wish, company, 0.0, false, 1.0).mapTo(HashSet()) { it.figure }
        for ((place, guests) in seats) guests.firstOrNull { g -> g.figures.any { it in there } }?.let { sitting[place] = it }
    }

    fun light(moment: PressMoment): Light {
        light?.let { l -> if (l.hour == moment.hour && l.wish === moment.wish) return l }
        return lights.at(hours, moment.hour, moment.wish).also { light = it }
    }

    private class Turn(val hour: Long, val wish: Wish?, val before: WordInks, val after: WordInks, val at: Double)

    private var turn: Turn? = null

    /**
     * The ink of headline and date, and that of the number, at this moment. It belongs to the whole hours, for there the page rests. Where two neighbours have
     * different inks it turns between them: where the sky carries either ink, but never nearer to a whole hour than 21 minutes.
     */
    fun pen(a: Light): Pen {
        val x = if (a.wish == null) a.hour else a.clock - (hours.start - floor(hours.start))
        val hour = floor(x)
        val f = x - hour
        if (f < 1e-6 || f > 1 - 1e-6) return rule(a).let { Pen(it.head, 1.0, it.number, 1.0) }
        val known = turn?.takeIf { t ->
            t.hour == hour.toLong() && (t.wish == null) == (a.wish == null) && (a.wish == null || t.wish!!.weather == a.wish.weather && t.wish.amount == a.wish.amount && t.wish.wind == a.wish.wind)
        }
        val t = known ?: turn(a, hour.toLong(), f).also { turn = it }
        val sure = soft(0.0, .3, abs(f - t.at))
        val now = if (f < t.at) t.before else t.after
        return Pen(now.head, if (t.before.head == t.after.head) 1.0 else sure, now.number, if (t.before.number == t.after.number) 1.0 else sure)
    }

    private fun turn(a: Light, hour: Long, f: Double): Turn {
        fun at(d: Double) = if (a.wish != null) lights.one(hours, a.hour, a.wish.later(d - f)) else lights.one(hours, a.hour + d - f)
        val before = rule(at(0.0))
        val after = rule(at(1.0))
        var t = .5
        if (before.head != after.head) {
            fun dark(d: Double) = CityLight.bright(at(d).tone) > CityLight.EITHER
            val first = dark(0.0)
            if (dark(1.0) != first) {
                var lo = 0.0
                var hi = 1.0
                repeat(12) {
                    val m = (lo + hi) / 2
                    if (dark(m) == first) lo = m else hi = m
                }
                t = clamp((lo + hi) / 2, .35, .65)
            }
        }
        return Turn(hour, a.wish, before, after, t)
    }

    fun words(a: Light): WordInk = pen(a).ink

    /** Of the large number: it may stand on another ground than the words. */
    fun number(a: Light): WordInk = pen(a).number

    /** The inks of a whole hour. */
    private fun rule(a: Light): WordInks {
        a.named?.words?.let { return it }
        // What the pack says to an hour alone belongs to the hours of its own example; what it says to a weather at a clock, to every such hour.
        val name = if (a.wish == null && company == Company.Story) "${whole(a.hour)}" else "${(a.wish?.weather ?: hours.weather(a.hour)).name.lowercase()}@${whole(a.clock) % 24}"
        return numbers.wordInks[name] ?: CityLight.words(a.tone).let { WordInks(it, it) }
    }

    fun topWords(a: Light, words: WordInk = words(a)): WordInk = facts.topInk ?: onBeam(a) ?: if (a.band > .5) WordInk.Pale else words

    /** Whichever letters read better on the ink that the names of places stand on, in this light. Null: the city names none. */
    private fun onBeam(a: Light): WordInk? {
        val key = facts.topOn ?: return null
        val j = inks.indexOfFirst { it.key == key }
        val colour = if (j >= 0) inks[j].let { a.on(it.colour, a.said(key), it.depth, woods[j].key, woods[j].people, drawn = it.drawn) } else a.said(key)?.part ?: return null
        val ground = Colour.brightness(Colour.rgb(colour)) + .05
        fun WordInk.bright() = Colour.brightness(doubleArrayOf(red.toDouble(), green.toDouble(), blue.toDouble())) + .05
        return if (WordInk.Pale.bright() / ground > ground / WordInk.Dark.bright()) WordInk.Pale else WordInk.Dark
    }

    private var needed: PressNeeds? = null

    override fun needs(moment: PressMoment): PressNeeds {
        val near = cast.near(hours, moment.hour, moment.wish, company, REACH, last)
        val now = near.filterValues { it == 0.0 }.keys.sorted()
        // A city whose people are near and heavy says how much of them all may lie on the chip.
        var room = facts.hold?.let { min(NEXT_BYTES, (it * 1_000_000).toInt() - now.sumOf { i -> weights[i] }) } ?: NEXT_BYTES
        val next = near.entries.filter { it.value > 0 }.sortedWith(compareBy({ it.value }, { it.key })).map { it.key }.filter { i -> (weights[i] <= room).also { if (it) room -= weights[i] } }
        needed?.let { if (it.now == now && it.next == next) return it }
        return PressNeeds(now, next).also { needed = it }
    }

    override fun frame(moment: PressMoment, page: PressPage): PressFrame {
        val a = light(moment)
        val w = a.air
        // While a front divides two weathers, the picture is that before it, and what is behind it stands in the palette.
        val before = a.sides.getOrNull(0) ?: a
        val behind = a.sides.getOrNull(1)
        val lay = page.lay
        val step = if (moment.moving) moment.step else 0.0
        val moving = moment.moving
        val slide = lay.slide.toDouble()
        // Where the land goes with the page, its horizon does.
        val risen = off(numbers.flats.first(), slide)
        val horizon = facts.horizon + risen
        val seen = beaconOn(a, step, moving)
        palette(a, min(0.0, lay.y0.toDouble()), step, moving, slide)

        val foot = page.foot
        // A thing (soft) that stands on the floor before us, in the house we look out of, is shown whole or not at all, never half behind the hours.
        val actors = cast.at(hours, moment.hour, a.clock, w, moment.wish, company, step, moving, lay.slide.toDouble())
            .filterNot { !it.isShown(page.wide) || it.soft && foot != null && numbers.flats[it.flat - 1].indoor && cast.box(it)[3] > foot[0] - 5 }

        val words = page.wordsBox?.takeIf { it[3] > it[1] }
        val number = page.numberBox
        val sun = sun(a, before.air, words, number, risen)
        val moon = facts.moon
        val way = a.moonWay
        val told = moonAt(way)
        var moonX = told?.get(0) ?: mix(moon.path[0][0], moon.path[1][0], way)
        var moonY = told?.get(1) ?: (horizon + 30 - (horizon + 30 - min(moon.path[0][1], moon.path[1][1])) * sin(PI * .5 * min(1.0, way * 2.2)))
        if (words != null) moonY = max(moonY, words[3] + moon.radius + 8)
        if (number != null && moonY < number[3] + moon.radius + 6 && moonX > number[0] - moon.radius - 10 && moonX < number[2] + moon.radius) moonX = number[0] - moon.radius - 10

        val falls = w.falls || a.sides.any { it.air.falls }
        val clouds = clouds(a, step, moving, risen)
        val lamps = if (max(a.house, seen) > .02) numbers.lamps else emptyList()
        val bolt = if (moment.bare) FloatArray(0) else bolt(a, step, moving, page, horizon)
        val over = overhead(a, step, slide)
        if (behind != null) behind(a, behind, step, sun(a, behind.air, words, number, risen)[3], moment.bare)
        val heavy = max(w.rain, w.drizzle * .55)
        val pen = pen(a)
        val ink = pen.ink
        val sure = pen.sure
        val behindWords = limits(pen.ink, pen.sure, .12, .25)
        // Rain falls over the number too, in pale strokes, so its ground is deeper there.
        val behindNumber = if (page.numberBox == null) 1.0 to 0.0 else limits(pen.number, pen.numberSure, mix(.20, .172, min(1.0, heavy * 1.6)), .165)
        val fade = mix(110.0, 46.0, sure).let { if (number != null && number[3] > number[1]) it else it - 20 }
        val quiet = page.wordsBox != null || page.numberBox != null
        return PressFrame(
            palette = palette, paletteTurn = paletteTurn,
            figures = actors.map { FigureAt(it.figure, it.x.toFloat(), it.y.toFloat(), it.pose, it.flat, it.flip, it.bend.toFloat(), it.size.toFloat(), it.person?.inside?.toFloat() ?: 0f, it.person?.throwsX?.toFloat() ?: 0f, it.person?.throwsY?.toFloat() ?: 0f) },
            sky = floats(facts.master[1], facts.master[3], horizon, w.ice),
            band = if (page.band != null) floats(page.band[0].toDouble(), page.band[1].toDouble(), head(before), a.band) else floats(0.0, 1.0, head(before), 0.0),
            wx1 = wx1(before, moment.bare), wx2 = wx2(before, w.wind), wx3 = wx3(before, step),
            sunp = sun, moonp = floats(moonX, moonY, if (max(before.moonUp, behind?.moonUp ?: 0.0) > .01) moon.radius else 0.0, a.moonAge), moonk = soft(.05, .3, before.moonUp).toFloat(),
            // How near the turn is, where the words begin, how softly the ground ends below, where they end.
            qb1 = if (quiet) floats(1 - sure, (page.wordsBox?.get(1) ?: 0f).toDouble(), fade, (page.wordsBox?.get(3) ?: 0f).toDouble()) else FloatArray(4), qb2 = page.numberBox ?: FloatArray(4),
            // The least and the most brightness behind words and number: contrast by rule.
            qb3 = if (!quiet) floats(1.0, 0.0, 1.0, 0.0) else floats(behindWords.first, behindWords.second, behindNumber.first, behindNumber.second),
            foot = if (foot != null) floatArrayOf(foot[0], foot[1], .098f) else FloatArray(3),
            nc = clouds.size, cw = clouds.flat(4) { it.place }, ci = clouds.flat(4) { it.cut },
            fd = depths.also { d -> numbers.flats.forEachIndexed { i, f -> d[i * 4 + 6] = (f.slide[1] * lay.slide).toFloat() } },
            nl = lamps.size,
            lp = lamps.flat(4) { l -> floats(l.x + l.dx * lay.slide, l.y + l.dy * lay.slide, l.radius, if (l.beacon) seen * .95 else a.house * (l.hours?.let { CityLight.lampsBy(CityLight.lampHours(it, facts, a.sunlight, numbers.story.lampsSet, l.isFixed), a.skyClock) } ?: 1.0) * twinkle(l, step, moving)) },
            lq = lamps.flat(4) { l -> floats(if (l.soft) -l.pool[0] else l.pool[0], if (l.strong) -l.pool[1] else l.pool[1], l.pool[2], if (l.beacon) 0.0 else max(w.wet, w.rain)) },
            lc = lamps.flat(3) { l -> if (l.beacon) Colour.density(Colour.lab(a.beacon.colour)) else kWarm },
            nz = bolt.size / 3, bz = bolt,
            paper = paper, kBand = a.bandColour?.let { Colour.density(it) } ?: FloatArray(3),
            kCl = kCl(before), kCs = kCs(before),
            // Always lighter than its sky; red only in smoke.
            kSun = Colour.density(Colour.mix(Colour.mix(SUN, LOW_SUN, a.sun?.low ?: 0.0), RED_SUN, soft(.15, .8, w.smoke))),
            // It may redden on its way down.
            kMoon = moon.low?.let { Colour.density(Colour.mix(MOON, it.colour, soft(it.y - 20, it.y + 40, moonY))) } ?: kMoon,
            kFog = kFog(before), kLine = kLine(before), kSnow = kSnow(before), kWarm = kWarm, kFlake = kFlake(before),
            words = ink, number = pen.number, top = topWords(a, ink), falls = falls,
            moves = moving && (hasWater || falls || w.bolt > .45 || w.fog > 0 || w.lid > .02 || clouds.isNotEmpty() && w.wind > 0 || a.beacon.flash && numbers.lamps.any { it.beacon } || actors.any { it.moves } ||
                over.clouds.any { numbers.story.clouds[it.place].drift != 0.0 } || facts.twinkle > 0 && lamps.any { !it.beacon } || burning?.panes?.any { it?.how == Lit.Television && it.on > 0 } == true),
            skies = over.clouds.size, skiesOverLand = over.clouds.any { it.over > 0 }, fronts = over.fronts.size, frontOfWeather = behind != null, casts = over.fronts.any { it.facts.cast != null },
        )
    }

    /**
     * The least and the most brightness behind letters of an [ink]. Near the hour at which it turns, the ground holds the one brightness that carries either ink. From there it opens
     * softly: to the side of the ink until it is as deep or as light as that ink likes it, to the other side without end.
     * A dark number asks for .165 at least, a pale one for less at every moment: by that the press tells them apart.
     */
    private fun limits(ink: WordInk, sure: Double, forPale: Double, forDark: Double): Pair<Double, Double> {
        val open = max(1e-3, 1 - sure)
        return if (ink == WordInk.Pale) (if (sure < 1) .164 * open else -1.0) to mix(.19, forPale, sure) else mix(.17, forDark, sure) to if (sure < 1) .19 / open else 9.0
    }

    /** Where the city itself says the way of the moon: x and y at the part [way] of its time. */
    private fun moonAt(way: Double): DoubleArray? = moonWay?.let { wayAt(it, way, hold = true) }

    private val moonWay = facts.moon.path.takeIf { it[0].size > 2 }?.map { doubleArrayOf(it[2], it[0], it[1]) }

    /** Lamps far away are never quite still. */
    private fun twinkle(l: LampFacts, step: Double, moving: Boolean): Double =
        if (facts.twinkle > 0 && moving) 1 - .45 * facts.twinkle * max(0.0, sin(step * (.7 + .13 * (l.x % 7)) + l.x) * sin(step * .37 + l.y)) else 1.0

    // Of one light, or of one side of a front: the weather at a dot, in three rows, and the inks that no block has.

    private fun head(a: Light) = if (facts.hasHead) a.air.bolt * (1 - a.air.fog) else 0.0

    private fun wx1(a: Light, bare: Boolean) = a.air.let { w ->
        val heavy = max(w.rain, w.drizzle * .55)
        floats(if (facts.hasDeck) w.lid else 0.0, w.fog, if (heavy > .02 && !bare) heavy + if (saysItsRain) 0.0 else POUR * soft(.88, .98, heavy) else 0.0, if (bare) 0.0 else w.fall)
    }

    /** The [wind] and the slant of what falls belong to the whole sheet. */
    private fun wx2(a: Light, wind: Double) = a.air.let { w -> floats(maxOf(w.lie, w.up, w.ice * .22), w.wet, wind, min(facts.slant, wind * .013) * if (facts.windFromRight) 1 else -1) }

    private fun wx3(a: Light, step: Double) = a.air.let { w -> floats(step, clamp(1 - a.day * 3) * (1 - w.lid) * (1 - w.fog) * (1 - w.smoke) * (1 - .45 * a.moonUp), w.heat, soft(.15, .6, a.day)) }

    private fun kCl(a: Light) = Colour.density(a.tone.colour(Tone.Part.cl))
    private fun kCs(a: Light) = Colour.density(a.tone.colour(Tone.Part.cs))
    private fun kFog(a: Light) = Colour.density(Colour.mix(a.tone.sky(Tone.ROWS - 1), a.tone.colour(Tone.Part.cl), .35))
    private fun kLine(a: Light) = Colour.density(a.tone.colour(Tone.Part.line))
    private fun kSnow(a: Light) = Colour.density(a.tone.colour(Tone.Part.snow), Colour.PURE)
    private fun kFlake(a: Light) = Colour.density(Colour.mix(FLAKE, a.tone.colour(Tone.Part.snow), if (a.day > .5) 0.0 else .35), Colour.PURE)

    /** What holds behind a change of weather, for the last pass: ten dots of the palette. They follow the page, so they are laid for every picture. */
    private fun behind(a: Light, behind: Light, step: Double, sun: Float, bare: Boolean) {
        val rows = listOf(
            wx1(behind, bare), wx2(behind, a.air.wind), wx3(behind, step), kCl(behind), kCs(behind), kFog(behind), kLine(behind), kSnow(behind), kFlake(behind),
            floatArrayOf(sun, soft(.05, .3, behind.moonUp).toFloat(), head(behind).toFloat()),
        )
        var isNew = false
        rows.forEachIndexed { i, v -> if (put(PaletteDots.BEHIND + i, PaletteDots.ROW, v)) isNew = true }
        if (isNew) paletteTurn++
    }

    /** Lays the numbers [v], as many as there are, into dot [x] of row [y]. False: they lay there already. */
    private fun put(x: Int, y: Int, v: FloatArray, from: Int = 0, many: Int = v.size): Boolean {
        val i = (y * PressFrame.PALETTE_WIDTH + x) * 4
        var isNew = false
        for (k in 0 until many) if (palette[i + k] != v[from + k]) {
            palette[i + k] = v[from + k]
            isNew = true
        }
        return isNew
    }

    /** x, y, radius and strength in this [air]. Beside the number the sun steps aside, it is never half there; under letters it goes out. */
    private fun sun(a: Light, air: Air, words: FloatArray?, number: FloatArray?, risen: Double): FloatArray {
        val s = a.sun ?: return FloatArray(4)
        val r = facts.sun.radius
        var x = s.x
        val y = s.y + risen
        if (number != null && y > number[1] - r - 6 && y < number[3] + r + 6 && x > number[0] - r) {
            val right = number[2] + r + 9
            if (x < right && !(x < (number[0] + number[2]) / 2 && y > number[3] - 20)) x = right
        }
        var strength = clamp(1 - air.lid * 1.15) * (1 - air.fog * .55)
        if (words != null) strength *= soft(words[3] - 6.0, words[3] + r + 10, y)
        if (number != null) strength *= soft(r * .4, r + 10, hypot(max(max(number[0] - x, x - number[2]), 0.0), max(max(number[1] - y, y - number[3]), 0.0)))
        return floats(x, y, r * (1 + .12 * s.low), strength)
    }

    /** How brightly the tower burns. A flash goes up and down once in eight seconds; without motion it stands. */
    private fun beaconOn(a: Light, step: Double, moving: Boolean): Double =
        soft(.3, .75, a.tone[Tone.Part.lamp]) * (if (a.beacon.flash && moving && step % 56 >= 34) .10 else 1.0) * (1 - a.air.fog * .92) * (1 - a.air.smoke * .6)

    private class Cloud(val place: FloatArray, val cut: FloatArray)

    private fun clouds(a: Light, step: Double, moving: Boolean, risen: Double): List<Cloud> {
        val w = a.air
        val drift = (if (a.wish != null) a.clock else a.hour) * 26 + if (moving) step * .02 * w.wind * .1 else 0.0
        val left = facts.master[0]
        val span = facts.master[2] - left + 200
        val out = ArrayList<Cloud>()
        facts.clouds.forEachIndexed { j, (x, y, size, kind) ->
            val strength = clamp((w.few * (facts.clouds.size + .4) - j) * 1.4) * (1 - w.lid * .9) * (1 - w.fog * .9) * (1 - w.smoke * .8)
            if (strength <= .02 || out.size >= MAX_CLOUDS) return@forEachIndexed
            val c = CLOUDS[kind.toInt()]
            val wide = c[1] * size
            val at = left - wide + ((x - left + wide + drift * .5) % (span + wide) + span + wide) % (span + wide)
            out += Cloud(floats(at, if (facts.cloudsTold) y else y + risen, size, strength), floats(c[0], c[1], c[2], 0.0))
        }
        return out
    }

    /**
     * One strike, as lightning goes: a few long runs that are almost straight, between them a short sharp jog, no two alike, and fewer when the way is short. It is thick at its head and a
     * hair at its foot; one branch or two go on where the stem turns off, and die in the air. Three numbers a point: x, y, half its width; below nought a new branch begins. It is there
     * for 3 steps of every 46, another one each time, and always where nothing moves. Line by line that of the kit: the order in which chance is asked counts.
     */
    private fun bolt(a: Light, step: Double, moving: Boolean, page: PressPage, horizon: Double): FloatArray {
        if (a.air.bolt <= .45 || moving && step % 46 >= 3) return FloatArray(0)
        val r = Chance(7 + whole(if (a.wish != null) a.clock else a.hour) * 3 + if (moving) floor(step / 46).toLong() else 0)
        val number = page.numberBox
        val own = facts.bolt
        var x0 = (own?.get(0)?.get(0) ?: (horizon * .3 + 90)) + (r.next() - .5) * 16
        var y0 = own?.get(0)?.get(1) ?: (horizon - 190)
        var x1 = (own?.get(1)?.get(0) ?: (horizon * .3 + 80)) + (r.next() - .5) * 18
        val y1 = own?.get(1)?.get(1) ?: (horizon - 4)
        page.wordsBox?.let { if (it[3] > it[1]) y0 = max(y0, it[3] + 8.0) }
        var side = 0
        if (number != null && number[3] > y0) {
            val left = page.lay.x0
            val atRight = number[0] + number[2] > 2 * left + page.lay.width / page.lay.dots
            if (own != null && !atRight) {
                if (number[0] < 200) x0 = max(x0, number[2] + 22.0)
            } else if (own == null || max(x0, x1) + 17 > number[0] && min(x0, x1) < number[2]) {
                // The whole strike stands beside the number, on the left if there is room, and its branches grow away from it.
                val room = number[0] - left > 90
                val aside = if (room) min(0.0, number[0] - facts.boltGap - max(x0, x1)) else max(0.0, number[2] + 40 - min(x0, x1))
                x0 += aside
                x1 += aside
                side = if (room) -1 else 1
            }
        }
        class Run(val long: Double, val jog: Double, val leans: Double, val back: Double)
        class Corner(val at: Int, val way: Int)

        val high = max(20.0, hypot(x1 - x0, y1 - y0))
        val n = clamp(whole(high / 46).toDouble(), 2.0, 5.0).toInt()
        val scale = clamp(high / 170, .55, 1.0)
        val first = if (n > 3) 1 else 0
        var way = if (r.next() < .5) -1 else 1
        var all = 0.0
        val runs = List(n) { i ->
            // A branch goes on in the way of its run, so that it never crosses the stem.
            if (side != 0 && i == first) way = side
            val long = (if (i > 0) .55 else .40) + (if (i > 0) 1.5 else .75) * r.next()
            val jog = if (i < n - 1) .09 + .13 * r.next() else 0.0
            Run(long, jog, way * (1.5 + 4.5 * r.next()) * scale, -way * (6 + 8.5 * r.next()) * scale).also {
                all += long + jog
                if (r.next() < .78) way = -way
            }
        }
        val stem = ArrayList<DoubleArray>()
        val turns = ArrayList<Corner>()
        var aside = 0.0
        var t = 0.0
        // Its head grows out of the cloud: it has no end there.
        fun wide(t: Double) = mix(1.9, .26, t.pow(.8)) * mix(.72, 1.0, scale) * min(1.0, .10 + t * 4.6)
        fun go(t: Double, aside: Double) = stem.add(doubleArrayOf(mix(x0, x1, t) + aside, mix(y0, y1, t), wide(t)))
        go(0.0, 0.0)
        runs.forEachIndexed { i, run ->
            val end = t + run.long / all
            // The hand is never quite straight.
            go(mix(t, end, .42 + .2 * r.next()), mix(aside, aside + run.leans, .5) + (r.next() - .5) * 2.6 * scale)
            aside = clamp(aside + run.leans, -15.0, 15.0)
            if (i == n - 1) aside *= .4
            go(end, aside)
            if (run.jog != 0.0) {
                turns += Corner(stem.lastIndex, if (run.back > 0) -1 else 1)
                aside = clamp(aside + run.back, -15.0, 15.0)
                t = end + run.jog / all
                go(t, aside)
            }
        }
        val out = ArrayList<Float>()
        fun put(line: List<DoubleArray>) = line.forEachIndexed { i, p ->
            out += p[0].toFloat()
            out += p[1].toFloat()
            out += (if (i > 0) p[2] else -p[2]).toFloat()
        }
        put(stem)
        val branches = arrayListOf(first to .27 + .13 * r.next())
        if (turns.size > first + 1 && r.next() < .6) branches += first + 1 to .15 + .10 * r.next()
        for ((k, share) in branches) {
            val d = turns[k].way
            val (x, y, w) = stem[turns[k].at]
            val long = high * share
            val steep = .5 + .4 * r.next()
            val bend = .42 + .3 * r.next()
            val jog = .05 + .12 * r.next()
            val bx = x + d * long * steep * bend
            val by = y + long * bend
            if (side != 0 && d != side) continue
            put(listOf(
                doubleArrayOf(x, y, w * .6), doubleArrayOf(bx, by, w * .42), doubleArrayOf(bx + d * long * jog, by + long * .05, w * .36),
                doubleArrayOf(bx + d * long * (jog + steep * (1 - bend) * .6), by + long * (1 - bend), .16),
            ))
        }
        return FloatArray(min(out.size, PressFrame.BOLT * 3)) { out[it] }
    }

    private fun set(x: Int, y: Int, a: Double, b: Double, c: Double, d: Double) {
        val i = (y * PressFrame.PALETTE_WIDTH + x) * 4
        palette[i] = a.toFloat()
        palette[i + 1] = b.toFloat()
        palette[i + 2] = c.toFloat()
        palette[i + 3] = d.toFloat()
    }

    private fun setInk(x: Int, y: Int, lab: DoubleArray, last: Double, lightest: Double = Colour.INK) {
        val i = (y * PressFrame.PALETTE_WIDTH + x) * 4
        Colour.density(lab, palette, i, lightest)
        palette[i + 3] = last.toFloat()
    }

    private fun palette(a: Light, skyTop: Double, step: Double, moving: Boolean, slide: Double) {
        val before = a.sides.getOrNull(0) ?: a
        val behind = a.sides.getOrNull(1)
        val beacon = beaconOn(before, step, moving)
        val beaconBehind = if (behind == null) 0.0 else beaconOn(behind, step, moving)
        val slides = facts.moves && slide != laidSlide
        val isDressed = seats.isNotEmpty() && hours.isDressed(a.hour)
        val isNew = a !== laid || isDressed != laidDressed || slides || skyTop != laidTop || beacon != laidBeacon || beaconBehind != laidBeaconBehind
        if (isNew) {
            val first = laid == null
            laid = a
            laidDressed = isDressed
            laidTop = skyTop
            laidBeacon = beacon
            laidBeaconBehind = beaconBehind
            paletteTurn++
            seat(a)
            season = if (facts.leaves != null && hours.day != null) Season.of(facts.leaves, hours, a.hour) else null
            laidSlide = slide
            if (first || slides) grades(slide)
            if (hasSkies) {
                clear(PaletteDots.ROW, 0, PaletteDots.LINES)
                for (y in PaletteDots.INKS_BEHIND..PaletteDots.SKY_BEHIND) clear(y, 0, PressFrame.PALETTE_WIDTH)
            }
            light(before, skyTop, beacon, isBehind = false, slide)
            if (behind != null) light(behind, skyTop, beaconBehind, isBehind = true, slide)
        }
        if (hand(step, a, slide) && !isNew) paletteTurn++
        if (hasSkies) {
            val over = overhead(a, step, slide)
            var turned = false
            over.clouds.forEachIndexed { i, c -> for (k in 0 until PaletteDots.CLOUD) if (put(PaletteDots.CLOUDS + i * PaletteDots.CLOUD + k, PaletteDots.ROW, c.dots, k * 4, 4)) turned = true }
            if (isNew) {
                over.fronts.firstOrNull()?.rim?.let { put(PaletteDots.RIM, PaletteDots.ROW, it) }
                over.fronts.forEachIndexed { i, f ->
                    for (k in 0 until PaletteDots.FRONT) put(PaletteDots.FRONTS + i * PaletteDots.FRONT + k, PaletteDots.ROW, f.dots, k * 4, 4)
                    if (f.facts.at == null) lightBehind(a, f, i)
                }
            } else if (turned) paletteTurn++
        }
        if (numbers.panes.isNotEmpty()) {
            val now = burning(a, step)
            var turned = false
            val dot = FloatArray(4)
            now.panes.forEachIndexed { i, p ->
                dot.fill(0f)
                p?.takeIf { it.on > 0 }?.let {
                    Colour.density(it.colour!!, dot)
                    dot[3] = (it.on * (1 - before.air.fog * .2)).toFloat()
                }
                if (put(i + 1, PaletteDots.PANES, dot)) turned = true
            }
            if (turned && !isNew) paletteTurn++
        }
    }

    /** How far a flat has gone on a page of this [slide]: only where the whole land goes with the page. Elsewhere all is told as it stands there. */
    private fun off(flat: FlatFacts?, slide: Double) = if (facts.moves && flat != null) flat.slide[1] * slide else 0.0
    private fun off(flat: String?, slide: Double) = if (!facts.moves) 0.0 else off(numbers.flats.find { it.name == flat }, slide)

    /** The height in the sky of the city that is seen at [y], where the horizon has [risen]: only its lower part gives way, what stands behind the words stays. */
    private fun rest(y: Double, risen: Double): Double {
        if (risen == 0.0) return y
        val foot = facts.horizon + risen
        val from = foot * .75
        val u = clamp((y - from) / (foot * 1.04 - from))
        return y - risen * u * u * u
    }

    /** It says how thick its rain falls, so the rule of this app has nothing to add. */
    private val saysItsRain = facts.strokes != null || numbers.story.shafts != null
    /** `rain` in a light is the ink of the strokes, unless a cloak or a coat is printed in an ink of that name. */
    private val rainIsAnInk = inks.any { it.key.substringAfterLast('.') == "rain" }

    /** What falls, low sun, steam, stars and seams: dots of row 4 that every city has, `lines` of the kit. True if any of it is new. */
    private fun hand(step: Double, a: Light, slide: Double): Boolean {
        var isNew = false
        fun lay(x: Int, v: FloatArray) { if (put(x, PaletteDots.ROW, v)) isNew = true }
        fun lay(x: Int, a: Double, b: Double, c: Double, d: Double) = lay(x, floats(a, b, c, d))
        val air = a.air
        val story = numbers.story
        val told = a.story != null

        val rain = FloatArray(4)
        val inks = if (rainIsAnInk) emptyList() else a.own.mapNotNull { s -> s.own.ink("rain")?.let { Colour.density(it) to s.share } }
        val much = inks.sumOf { it.second }
        for ((ink, share) in inks) for (k in 0..2) rain[k] += (ink[k] * share / much).toFloat()
        rain[3] = min(1.0, much).toFloat()
        lay(PaletteDots.RAIN, rain)
        val strokes = facts.strokes
        if (strokes == null) lay(PaletteDots.STROKES, 1.0, 1.0, 1.0, 1.0) else lay(PaletteDots.STROKES, strokes[0], strokes[1], strokes[2], strokes[3])

        val low = story.low?.takeIf { told && a.hour > it.at.first()[0] && a.hour < it.at.last()[0] }
        val sun = low?.let { softWayAt(it.at, a.hour) }
        lay(PaletteDots.LOW_SUN, sun?.get(0) ?: 0.0, sun?.get(1) ?: 0.0, low?.lean ?: 0.0, 0.0)
        if (low != null) lay(PaletteDots.LOW_SUN + 1, Colour.density(low.colour))

        val shafts = story.shafts?.takeIf { air.rain > .01 || air.drizzle > .01 }
        val at = shafts?.let { if (told) softWayAt(it.at, a.hour) else it.forecast } ?: DoubleArray(5)
        val drizzles = shafts != null && !told && air.drizzle > air.rain
        lay(PaletteDots.SHAFTS, at[0], at[1], at[2], at[3])
        lay(PaletteDots.SHAFTS + 1, if (shafts != null) 1.0 else 0.0, if (drizzles) .85 else story.shafts?.rest ?: .12, at[4], if (drizzles) 1.0 else 0.0)

        // The clock of what falls is that of the sheet; where nothing falls nobody asks for it.
        lay(PaletteDots.FALL_CLOCK, if (air.falls || a.sides.any { it.air.falls }) step else 0.0, 0.0, 0.0, 0.0)

        val steam = story.steam
        val rises = if (steam == null) 0.0 else if (told) steam.hours.maxOfOrNull { (from, to) -> soft(from - .25, from + .25, a.hour) * (1 - soft(to - .25, to + .25, a.hour)) } ?: 0.0
        else steam.weathers.maxOfOrNull { (air.has[it] ?: 0.0) * (1 - soft(9.5, 11.0, a.clock)) * soft(4.0, 5.0, a.clock) } ?: 0.0
        lay(PaletteDots.HAND, (if (facts.wipesItself) 1.0 else 0.0) + if (facts.snowIsCut) 2.0 else 0.0, if (facts.fogTakesLines) 1.0 else 0.0, rises, if (rises > 0) floor(step / 4) * .37 else 0.0)
        if (steam != null) {
            lay(PaletteDots.HAND + 1, steam.at[0], steam.at[1] + off(steam.on, slide), if (air.wind < 7) .34 else if (air.wind < 20) 1.1 else 2.6, numbers.flats.indexOfFirst { it.name == steam.on }.let { if (it < 0) 99.0 else it + 1.0 })
            lay(PaletteDots.HAND + 2, Colour.density(steam.colour) + steam.length.toFloat())
        }
        for (i in 0 until PressFrame.STARS) story.stars.getOrNull(i).let { s -> if (s == null) lay(PaletteDots.STARS + i, 0.0, 0.0, 0.0, 0.0) else lay(PaletteDots.STARS + i, s[0], s[1], s[2], s[3]) }
        lay(PaletteDots.SEAMS, if (facts.hasSeams) 1.0 else 0.0, if (facts.isRimless) 1.0 else 0.0, strokes?.get(4) ?: 0.0, 0.0)
        return isNew
    }

    /** As [wayAt], but softly from one to the next, and holding at both ends. */
    private fun softWayAt(way: List<DoubleArray>, v: Double): DoubleArray {
        val h = clamp(v, way.first()[0], way.last()[0])
        var i = 0
        while (i < way.size - 2 && h > way[i + 1][0]) i++
        val a = way[i]
        val b = way.getOrElse(i + 1) { a }
        val t = if (b[0] > a[0]) soft(a[0], b[0], h) else 0.0
        return DoubleArray(a.size - 1) { mix(a[it + 1], b[it + 1], t) }
    }

    private fun clear(y: Int, from: Int, to: Int) = palette.fill(0f, (y * PressFrame.PALETTE_WIDTH + from) * 4, (y * PressFrame.PALETTE_WIDTH + to) * 4)

    /** The place of the ink that ink [j] is printed with: while no fallen leaves lie, theirs is that of the ground. */
    private fun shown(j: Int): Int {
        val k = inks[j]
        if (k.lies == null || (season?.fallen ?: 1.0) > .5) return j
        return inks.indexOfFirst { it.key == k.lies && it.depth == k.depth }.takeIf { it >= 0 } ?: j
    }

    /** An ink at noon, with its leaves as green as the season has them. */
    private fun colour(k: InkFacts): DoubleArray = season?.let { s -> k.summer?.let { Colour.mix(it, k.colour, s.turned) } } ?: k.colour

    /** Behind a front of light the inks that it names are others; the fourth number of their manner says which front it is. */
    private fun lightBehind(a: Light, f: FrontNow, place: Int) {
        val shade = f.facts.shade?.let { Colour.density(it.first) }
        for (j in inks.indices) {
            val shown = shown(j)
            val k = sitting[j]?.ink ?: inks[shown]
            val wood = sitting[j]?.wood ?: woods[shown]
            if (f.place !in k.fronts) continue
            val from = (j + 1) * 4
            val to = (PaletteDots.INKS_BEHIND * PressFrame.PALETTE_WIDTH + j + 1) * 4
            val name = k.key.substringAfterLast('.')
            val named = f.facts.own["${k.flat}.$name"] ?: f.facts.own[name]
            val other = behindOf[f.place]
            when {
                named != null -> Colour.density(named, palette, to)
                shade != null -> for (c in 0..2) palette[to + c] = palette[from + c] + shade[c] * f.facts.shade.second.toFloat()
                other != null -> Colour.density(a.on(colour(k), Light.said(other.own) { it.ink(k.key) }, k.depth, wood.key, wood.people, other.tone, k.drawn), palette, to)
                else -> Colour.density(a.on(colour(k), a.said(k.key), k.depth, wood.key, wood.people, drawn = k.drawn), palette, to)
            }
            palette[to + 3] = palette[from + 3]
            val manner = (PressFrame.PALETTE_WIDTH + j + 1) * 4
            val there = (PaletteDots.MANNERS_BEHIND * PressFrame.PALETTE_WIDTH + j + 1) * 4
            for (c in 0..2) palette[there + c] = palette[manner + c]
            palette[there + 3] = (place + 1).toFloat()
        }
    }

    /** All inks, the sky, lines and bare paper in one light: rows 0 to 4, or their places for what is behind a change of weather. */
    private fun light(a: Light, skyTop: Double, beacon: Double, isBehind: Boolean, slide: Double) {
        for (j in inks.indices) {
            val guest = sitting[j]
            if (guest != null) ink(j + 1, guest.ink, guest.wood, a, beacon, isBehind, slide) else shown(j).let { ink(j + 1, inks[it], woods[it], a, beacon, isBehind, slide) }
        }
        val w = a.air
        val top = facts.master[1]
        val bottom = facts.master[3]
        val colour = DoubleArray(3)
        val sky = if (isBehind) PaletteDots.SKY_BEHIND else 3
        val lines = if (isBehind) PaletteDots.LINES_BEHIND else PaletteDots.LINES
        val bares = if (isBehind) PaletteDots.BARES_BEHIND else PaletteDots.BARES
        // A sky over snow or ice may be colder than the paper.
        val lightest = if (w.lie > .1 || w.ice > .1) Colour.PURE else Colour.INK
        for (i in 0 until PressFrame.PALETTE_WIDTH) {
            a.tone.skyAt((rest(mix(top, bottom, i / 254.0), off(numbers.flats.first(), slide)) - skyTop) / (facts.horizon - skyTop), colour)
            setInk(i, sky, colour, 0.0, lightest)
        }
        for (f in 0..MAX_FLATS) {
            val flat = if (f > 0) numbers.flats.getOrNull(f - 1) else null
            val depth = if (f == 0) .7 else flat?.depth ?: 1.0
            // A line may have a colour of its own on a flat, or the light says it for `flat.key`.
            val line = flat?.key?.let { a.on(it, a.said("fline"), depth) } ?: a.on(BARE, a.said("key"), depth, line = true)
            setInk(lines + f, PaletteDots.ROW, flat?.let { a.said("${it.name}.key") }?.over(line) ?: line, 1.0)
            val bare = a.on(BARE, a.said("bare"), depth)
            val cold = if (flat?.winter != null) max(soft(.2, .6, max(w.lie, w.ice)), season?.bare ?: 0.0) else 0.0
            setInk(bares + f, PaletteDots.ROW, if (cold > 0) Colour.mix(bare, a.on(flat!!.winter!!, a.said("bare"), depth), cold) else bare, 1.0)
        }
    }

    /** The wipes belong to the city, not to the hour. */
    private fun grades(slide: Double) {
        val top = facts.master[1]
        val bottom = facts.master[3]
        numbers.grades.forEachIndexed { j, g ->
            val gone = off(inks.firstOrNull { it.grade == j + 1 }?.flat, slide)
            for (i in 0 until PressFrame.PALETTE_WIDTH) {
                val y = mix(top, bottom, i / 254.0) - gone
                var n = 0
                while (n < g.size - 2 && y >= g[n + 1].first) n++
                val t = clamp((y - g[n].first) / (g[n + 1].first - g[n].first).let { if (it == 0.0) 1.0 else it })
                set(i, 8 + j, mix(g[n].second, g[n + 1].second, t * t * (3 - 2 * t)), 0.0, 0.0, 0.0)
            }
        }
    }

    private fun ink(x: Int, k: InkFacts, wood: Wood, a: Light, beacon: Double, isBehind: Boolean, slide: Double) {
        val w = a.air
        val own = a.said(k.key)
        val s = season
        var c = a.on(colour(k), own, k.depth, wood.key, wood.people, drawn = k.drawn)
        var load = k.load
        if (s != null && k.loose) load *= s.fallen
        var kind = 0
        var takes = 0.0
        var darkens = 0.0
        var burns = 0.0
        when (k.manner) {
            // A shadow darkens, whatever lies under it.
            Manner.Shade, Manner.Damp -> {
                if (k.manner == Manner.Shade) {
                    val shade = a.tone[Tone.Part.shade]
                    val falls = when (k.side) {
                        "L" -> shade * (a.sun?.left ?: 0.0)
                        "R" -> shade * (a.sun?.right ?: 0.0)
                        null -> .35 * a.day + .65 * shade
                        else -> shade
                    }
                    load *= falls * (1 - w.lid * .7) * (1 - w.fog * .8)
                }
                kind = 1
                takes = wood.takes
            }
            // A puddle brighter than its road says how much of that it takes away.
            Manner.Wet -> {
                kind = 2
                takes = k.takes ?: 0.0
            }
            Manner.WetLamp -> {
                kind = 7
                if (k.pane != null) windows.of(k.pane, a).let { p ->
                    // The light of that window in the wet street.
                    load *= p?.on ?: 0.0
                    p?.colour?.let { c = it }
                } else load *= if (k.house) a.house else a.lamp
            }
            Manner.Ice -> kind = 6
            Manner.Snow -> kind = 3
            // Not printed: where it is drawn the lamp of a room falls.
            Manner.Cast -> kind = PaletteDots.CAST_KIND
            Manner.Dry -> {
                kind = 5
                if (s != null && !k.loose) load *= 1 - s.bare
            }
            // Twigs come out under the snow, which takes the leaves, and in winter without it.
            Manner.Bare -> if (s != null && s.bare > .5) load *= s.bare else kind = 8
            Manner.Beacon -> if (beacon > 0) {
                c = Colour.mix(c, Colour.lab(a.beacon.colour), beacon)
                kind = 4
                darkens = soft(0.0, .5, beacon)
            }
            Manner.Lamp, Manner.Glass -> {
                val dark = if (numbers.story.lamps != null) max(a.lamp, .9 * a.house) else a.lamp
                burns = if (k.house) a.house else dark
                // Each window of its own says in row 24 of the palette whether it is lit.
                if (k.panes) burns = 0.0 else if (k.manner == Manner.Glass) {
                    val (from, until, again) = k.window!!
                    val clock = if (a.clock < 4) a.clock + 24 else a.clock
                    // Somebody puts the light out or on: it takes a few minutes.
                    burns = clamp((dark - from * .6) * 3) * max(1 - soft(until - .15, until, clock), if (a.clock < 4) soft(3.85, 4.0, a.clock) else 0.0)
                    if (again >= 0 && a.clock < 12) burns = max(burns, dark * soft(again - .15, again, a.clock))
                }
                if (k.wet) burns *= clamp(w.wet * 1.3 - .1)
                if (burns <= .3) takes = k.takes ?: 0.0
                if (burns > 0) {
                    val shine = if (k.manner == Manner.Glass) k.lit ?: LIT else (k.lit ?: k.colour).let { own?.over(it) ?: it }
                    c = Colour.mix(c, shine, burns * (1 - w.fog * .35 * (1 - k.depth)))
                    if (burns > .3) {
                        kind = 4
                        darkens = soft(.3, .7, burns)
                    }
                }
            }
            Manner.Plain, Manner.Water -> {
                takes = wood.takes
                darkens = wood.darkens
            }
        }
        // Where snow lies on some flats alone, no other ink has any.
        if (w.up > 0) when {
            k.snows -> if (kind == 0) takes = k.takes ?: max(takes, .9)
            else -> {
                takes = 0.0
                if (kind == 3 || kind == 8) load = 0.0 else if (kind == 5) kind = 0
            }
        }
        if (k.veil) {
            kind = if (k.lit != null) PaletteDots.OWN_VEIL_KIND else 9
            load = burns
            c = k.lit ?: LIT
        }
        if (k.panes) kind = PaletteDots.PANE_KIND
        val row = if (isBehind) PaletteDots.INKS_BEHIND else 0
        if (k.pure) setInk(x, row, k.colour, load, Colour.PURE) else setInk(x, row, c, load)
        set(x, row + 1, kind.toDouble(), takes, darkens, if (isBehind) 1.0 else k.grade + if (k.isGround) .3 else if (k.isMatt) .15 else 0.0)
        if (!isBehind) k.mirror?.let { set(x, 2, it[0] + off(k.flat, slide), it[1], k.ripple, 1 + k.own) }
    }

    companion object {
        /** How many hours before somebody comes their sheet is wanted, and how much of such sheets may lie ready. */
        private const val REACH = 3.0
        private const val NEXT_BYTES = 8_000_000

        private const val MAX_FLATS = CityNumbers.MAX_FLATS
        private const val MAX_CLOUDS = 6

        private val MOON = Colour.lab("#f3e9cb")
        private val SUN = Colour.lab("#fff3d2")
        private val LOW_SUN = Colour.lab("#ffe2a6")
        private val RED_SUN = Colour.lab("#d8512f")
        private val FLAKE = Colour.lab("#f3f5f4")
        private val BARE = Colour.lab("#f1e3c1")
        /** A window with somebody at home. */
        private val LIT = Colour.lab("#f3cf83")

        /** The kinds of clouds in the picture `cums`: left edge, width, height. Heap, low heap, small, twin, tower. */
        private val CLOUDS = arrayOf(doubleArrayOf(4.0, 312.0, 100.0), doubleArrayOf(326.0, 214.0, 86.0), doubleArrayOf(548.0, 162.0, 60.0), doubleArrayOf(994.0, 230.0, 70.0), doubleArrayOf(722.0, 274.0, 232.0))

        private val DRY = Regex("skin|hair|glass")
        private val RIM = Regex("^(rim|footshade|shade)")
        private val ROOF = Regex("roof|snow")
        private val GROUND = Regex("^(ground|grass|road|path|bank|deck|field|hill|sand|slope|meadow)")
        private val LEAF = Regex("leaf|green|tree|bush|branch|bough|foliage")
        private val WOOD = Regex("stone|wood|stem|trunk|boat|fence")
        private val HAT = Regex("hat|umbrella")

        /** How much of the snow stays on an ink that does not say it itself. */
        private fun takes(key: String): Double = key.substringAfterLast('.').let { n ->
            when {
                ROOF.containsMatchIn(n) -> 1.0
                GROUND.containsMatchIn(n) -> .92
                LEAF.containsMatchIn(n) -> .55
                WOOD.containsMatchIn(n) -> .3
                HAT.containsMatchIn(n) -> .5
                else -> 0.0
            }
        }

        private fun floats(a: Double, b: Double, c: Double, d: Double) = floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat())

        private inline fun <T> List<T>.flat(many: Int, of: (T) -> FloatArray) = FloatArray(size * many).also { v -> forEachIndexed { i, t -> of(t).copyInto(v, i * many) } }

        private fun sheetBox(box: DoubleArray, w: Int, h: Int, dots: Double) = floats(box[0], box[1], box[0] + w / dots, box[1] + h / dots)

        /** What a downpour has over a steady rain: strokes stand in nearly every column then. A rule of this app, the web press has none. */
        const val POUR = .6

        /** Loads of grain, by kind of wood: s p h k, a q f m, g d b qz of the kit. */
        private val GRAIN: Map<String, DoubleArray> = mapOf(
            "plain" to doubleArrayOf(0.0, 1.0, 0.0, .016, 0.0, .016, .028, .05, 0.0, 0.0, 0.0, 1.0),
            "sky" to doubleArrayOf(.024, 1.5, .04, .036, 0.0, 0.0, .03, .05, .026, .22, 0.0, 1.0),
            "wood" to doubleArrayOf(.02, 2.0, .05, .056, 6.0, 0.0, .03, .08, .03, .2, 0.0, 1.0),
            "stone" to doubleArrayOf(0.0, .5, 0.0, .03, 12.0, .05, .05, .09, .03, 0.0, 0.0, 1.0),
            "cloth" to doubleArrayOf(0.0, 1.0, 0.0, .02, 80.0, .01, .024, .04, 0.0, 0.0, 0.0, 1.0),
            "foliage" to doubleArrayOf(0.0, .5, 0.0, .036, 84.0, .026, .038, .17, 0.0, 0.0, .08, .6),
            "water" to doubleArrayOf(.034, .85, .044, .05, -1.0, .012, .024, .08, 0.0, .6, 0.0, 1.0),
            "straw" to doubleArrayOf(0.0, .5, 0.0, .046, 78.0, .022, .036, .13, .02, 0.0, 0.0, .8),
            "soot" to doubleArrayOf(0.0, .5, 0.0, .034, 87.0, .012, .044, .05, .018, 0.0, 0.0, 1.0),
            // Upright wood, long level strokes, a brick wall printed level, light ground: only by name.
            "stave" to doubleArrayOf(0.0, 1.0, 0.0, .07, 88.0, .02, .03, .09, 0.0, 0.0, 0.0, 1.0),
            "board" to doubleArrayOf(.036, .7, .04, .036, 2.0, .012, .034, .08, 0.0, .34, 0.0, .6),
            "course" to doubleArrayOf(.024, 1.5, .036, .03, 3.0, .012, .034, .05, .02, .08, 0.0, 1.0),
            "paving" to doubleArrayOf(.018, 1.2, .026, .022, 88.0, .016, .026, .05, 0.0, .06, 0.0, .5),
            "field" to doubleArrayOf(0.0, .5, 0.0, .03, 84.0, .008, .032, .09, 0.0, 0.0, .018, .6),
        )

        /** Which wood an ink is cut in, by the last word of its key. The order counts. */
        private val WOODS = listOf(
            "water" to Regex("water|canal|river|sea|puddle"), "straw" to Regex("straw|reed|sand|hay|rice"), "field" to Regex("^(slope|field|hill|grass|ground|meadow|bank)"),
            "foliage" to Regex("leaf|green|tree|bush|moss|foliage"), "stone" to Regex("wall|stone|road|path|brick|concrete"), "wood" to Regex("wood|deck|fence|trunk|bark|stem|boat"),
            "cloth" to Regex("coat|skirt|shirt|cloth|dress|trouser|scarf"),
        )

        private fun grain(numbers: CityNumbers): FloatArray {
            val r = Chance(numbers.city.seed.toLong())
            val out = FloatArray(PressCity.GRAIN_ROWS * 16)
            fun put(row: Int, g: DoubleArray) {
                for (i in 0..3) out[row * 16 + i] = floor(r.next() * 500).toFloat()
                g.forEachIndexed { i, v -> out[row * 16 + 4 + i] = (if (i == 4) v * PI / 180 else v).toFloat() }
            }
            put(0, GRAIN.getValue("sky"))
            numbers.inks.forEachIndexed { i, k ->
                // `hill.road` is a road, whatever it lies in.
                val name = k.key.substringAfterLast('.')
                put(i + 1, GRAIN[k.grain] ?: GRAIN.getValue(WOODS.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "plain"))
            }
            return out
        }

        private fun tint(seed: Int): FloatArray = Chance(seed * 29L + 11).let { floatArrayOf(1f, (1 + (it.next() - .5) * .01).toFloat(), (1 + (it.next() - .6) * .045).toFloat()) }
    }
}
