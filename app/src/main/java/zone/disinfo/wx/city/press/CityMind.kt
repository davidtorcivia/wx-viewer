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

    override val city: PressCity = PressCity(
        facts.id, facts.seed, grain(numbers), tint(facts.seed),
        numbers.flats.mapIndexed { i, f -> PressFlat(i + 1, f.name, sheetBox(f.box, f.width, f.height, f.dots), f.slide[0].toFloat(), f.slide[1].toFloat(), f.inks) },
        numbers.figures.map { f -> PressFigure(f.name, sheetBox(f.box, f.width, f.height, f.dots), f.columns, f.rows, f.poses, f.inks) },
        facts.master[0].toFloat(), facts.master[1].toFloat(), (facts.master[2] - facts.master[0]).toFloat(), (facts.master[3] - facts.master[1]).toFloat(),
        numbers.panes.map { p -> numbers.flats[p.flat - 1].slide.let { PressPane(p.flat, p.box, it[0], it[1]) } },
        numbers.skies.map { PressCloud(it.name, it.u, it.v, it.width, it.height) }, numbers.skyWidth, numbers.skyHeight, numbers.story.fronts.isNotEmpty(),
    )

    private val palette = FloatArray(PressFrame.PALETTE_WIDTH * PressFrame.PALETTE_HEIGHT * 4)
    private var paletteTurn = 0
    /** What the palette holds now. */
    private var laid: Light? = null
    private var laidTop = 0.0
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
            v[i * 4 + 7] = if (f.inks.any { it > 0 && numbers.inks[it - 1].run { mirror != null && manner == Manner.Water } }) 1f else 0f
        }
    }
    private val hasWater = numbers.inks.any { it.mirror != null }
    private val paper = FloatArray(3) { (Colour.PAPER[it] / 255).toFloat() }
    private val kMoon = Colour.density(MOON)
    private val kWarm = Colour.density(Colour.lab("#f0b95e"))

    private val skies = CitySkies(numbers)
    private val windows = CityWindows(numbers)
    /** Only such a city has anything in these rows of the palette; the others are not asked for it. */
    private val hasSkies = numbers.story.fronts.isNotEmpty() || numbers.story.clouds.isNotEmpty()
    /** What the light behind a front of light makes of the inks, by the place of the front. */
    private val behindOf = numbers.story.fronts.map { f -> f.light?.let(lights::alone) }

    private class Overhead(val light: Light, val step: Double, val clouds: List<CloudNow>, val fronts: List<FrontNow>)

    private var overhead: Overhead? = null

    /** Clouds and fronts belong to the light; only what drifts needs new numbers for a step. */
    private fun overhead(a: Light, step: Double): Overhead {
        val now = overhead
        if (now != null && now.light === a && (now.step == step || now.clouds.none { numbers.story.clouds[it.place].drift != 0.0 })) return now
        return Overhead(a, step, skies.clouds(a, step), if (now?.light === a) now.fronts else skies.fronts(a)).also { overhead = it }
    }

    private class Burning(val light: Light, val step: Double, val panes: List<PaneNow?>)

    private var burning: Burning? = null

    /** Every window of the house, in the order of the pack. Only a television needs new numbers for a step. */
    private fun burning(a: Light, step: Double): Burning {
        val now = burning
        if (now != null && now.light === a && (now.step == step || now.panes.none { it?.how == Lit.Television && it.on > 0 })) return now
        return Burning(a, step, numbers.panes.map { pane(it.id, a, step) }).also { burning = it }
    }

    private fun pane(id: String, a: Light, step: Double = 0.0): PaneNow? = windows.at(id, a.hour, a.clock, a.story != null, step) { (a.sides.firstOrNull() ?: a).air.lid }

    /** What of an ink does not change with the hour. */
    private class Wood(val takes: Double, val darkens: Double, val people: Boolean, val key: Boolean)

    private val woods = numbers.inks.map { k ->
        Wood(k.takes ?: takes(k.key), if (DRY.containsMatchIn(k.key)) 0.0 else .12, k.figure && !RIM.containsMatchIn(k.key), k.key.endsWith("key"))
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
        val name = a.wish?.let { "${it.weather.name.lowercase()}@${whole(it.clock)}" } ?: "${whole(a.hour)}"
        // What the pack says to an hour belongs to the hours of its own example.
        return numbers.wordInks[name].takeIf { a.wish != null || company == Company.Story } ?: CityLight.words(a.tone).let { WordInks(it, it) }
    }

    fun topWords(a: Light, words: WordInk = words(a)): WordInk = facts.topInk ?: if (a.band > .5) WordInk.Pale else words

    private var needed: PressNeeds? = null

    override fun needs(moment: PressMoment): PressNeeds {
        val near = cast.near(hours, moment.hour, moment.wish, company, REACH, last)
        val now = near.filterValues { it == 0.0 }.keys.sorted()
        var room = NEXT_BYTES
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
        val horizon = facts.horizon
        val seen = beaconOn(a, step, moving)
        palette(a, min(0.0, lay.y0.toDouble()), step, moving)

        val foot = page.foot
        // A thing (soft) that stands on the floor before us, in the house we look out of, is shown whole or not at all, never half behind the hours.
        val actors = cast.at(hours, moment.hour, a.clock, w, moment.wish, company, step, moving, lay.slide.toDouble())
            .filterNot { it.soft && foot != null && numbers.flats[it.flat - 1].indoor && cast.box(it)[3] > foot[0] - 5 }

        val words = page.wordsBox?.takeIf { it[3] > it[1] }
        val number = page.numberBox
        val sun = sun(a, before.air, words, number)
        val moon = facts.moon
        val way = a.moonWay
        val told = moonAt(way)
        var moonX = told?.get(0) ?: mix(moon.path[0][0], moon.path[1][0], way)
        var moonY = told?.get(1) ?: (horizon + 30 - (horizon + 30 - min(moon.path[0][1], moon.path[1][1])) * sin(PI * .5 * min(1.0, way * 2.2)))
        if (words != null) moonY = max(moonY, words[3] + moon.radius + 8)
        if (number != null && moonY < number[3] + moon.radius + 6 && moonX > number[0] - moon.radius - 10 && moonX < number[2] + moon.radius) moonX = number[0] - moon.radius - 10

        val falls = w.falls || a.sides.any { it.air.falls }
        val clouds = clouds(a, step, moving)
        val lamps = if (max(a.house, seen) > .02) numbers.lamps else emptyList()
        val bolt = if (moment.bare) FloatArray(0) else bolt(a, step, moving, page)
        val over = overhead(a, step)
        if (behind != null) behind(a, behind, step, sun(a, behind.air, words, number)[3], moment.bare)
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
            figures = actors.map { FigureAt(it.figure, it.x.toFloat(), it.y.toFloat(), it.pose, it.flat, it.flip, it.bend.toFloat(), it.size.toFloat()) },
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
            lp = lamps.flat(4) { l -> floats(l.x + l.dx * lay.slide, l.y + l.dy * lay.slide, l.radius, if (l.beacon) seen * .95 else a.house * twinkle(l, step, moving)) },
            lq = lamps.flat(4) { l -> floats(l.pool[0], l.pool[1], l.pool[2], if (l.beacon) 0.0 else max(w.wet, w.rain)) },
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
            skies = over.clouds.size, skiesOverLand = over.clouds.any { it.over > 0 }, fronts = over.fronts.size, frontOfWeather = behind != null,
        )
    }

    /**
     * The least and the most brightness behind letters of an [ink]. Near the hour at which it turns, the ground holds the one brightness that carries either ink. From there it opens
     * softly: to the side of the ink until it is as deep or as light as that ink likes it, to the other side without end.
     */
    private fun limits(ink: WordInk, sure: Double, forPale: Double, forDark: Double): Pair<Double, Double> {
        val open = max(1e-3, 1 - sure)
        return if (ink == WordInk.Pale) (if (sure < 1) .17 * open else -1.0) to mix(.19, forPale, sure) else mix(.17, forDark, sure) to if (sure < 1) .19 / open else 9.0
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
        floats(if (facts.hasDeck) w.lid else 0.0, w.fog, if (heavy > .02 && !bare) heavy + POUR * soft(.88, .98, heavy) else 0.0, if (bare) 0.0 else w.fall)
    }

    /** The [wind] and the slant of what falls belong to the whole sheet. */
    private fun wx2(a: Light, wind: Double) = a.air.let { w -> floats(maxOf(w.lie, w.up, w.ice * .22), w.wet, wind, min(.55, wind * .013) * if (facts.windFromRight) 1 else -1) }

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
    private fun sun(a: Light, air: Air, words: FloatArray?, number: FloatArray?): FloatArray {
        val s = a.sun ?: return FloatArray(4)
        val r = facts.sun.radius
        var x = s.x
        if (number != null && s.y > number[1] - r - 6 && s.y < number[3] + r + 6 && x > number[0] - r) {
            val right = number[2] + r + 9
            if (x < right && !(x < (number[0] + number[2]) / 2 && s.y > number[3] - 20)) x = right
        }
        var strength = clamp(1 - air.lid * 1.15) * (1 - air.fog * .55)
        if (words != null) strength *= soft(words[3] - 6.0, words[3] + r + 10, s.y)
        if (number != null) strength *= soft(r * .4, r + 10, hypot(max(max(number[0] - x, x - number[2]), 0.0), max(max(number[1] - s.y, s.y - number[3]), 0.0)))
        return floats(x, s.y, r * (1 + .12 * s.low), strength)
    }

    /** How brightly the tower burns. A flash goes up and down once in eight seconds; without motion it stands. */
    private fun beaconOn(a: Light, step: Double, moving: Boolean): Double =
        soft(.3, .75, a.tone[Tone.Part.lamp]) * (if (a.beacon.flash && moving && step % 56 >= 34) .10 else 1.0) * (1 - a.air.fog * .92) * (1 - a.air.smoke * .6)

    private class Cloud(val place: FloatArray, val cut: FloatArray)

    private fun clouds(a: Light, step: Double, moving: Boolean): List<Cloud> {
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
            out += Cloud(floats(at, y, size, strength), floats(c[0], c[1], c[2], 0.0))
        }
        return out
    }

    /**
     * One strike: born high in the cloud, uneven, with two branches that die in the air. Three numbers a point: x, y, half its width; below nought a
     * new branch begins. It is there for 3 steps of every 46, another one each time, and always where nothing moves.
     */
    private fun bolt(a: Light, step: Double, moving: Boolean, page: PressPage): FloatArray {
        if (a.air.bolt <= .45 || moving && step % 46 >= 3) return FloatArray(0)
        val r = Chance(7 + whole(if (a.wish != null) a.clock else a.hour) * 3 + if (moving) floor(step / 46).toLong() else 0)
        val number = page.numberBox
        val horizon = facts.horizon
        val own = facts.bolt
        var x0 = (own?.get(0)?.get(0) ?: (horizon * .3 + 90)) + (r.next() - .5) * 16
        var y0 = own?.get(0)?.get(1) ?: (horizon - 190)
        var x1 = (own?.get(1)?.get(0) ?: (horizon * .3 + 80)) + (r.next() - .5) * 18
        val y1 = own?.get(1)?.get(1) ?: (horizon - 4)
        page.wordsBox?.let { if (it[3] > it[1]) y0 = max(y0, it[3] + 8.0) }
        var side = 0
        if (number != null && number[3] > y0) {
            if (own != null) {
                if (number[0] < 200) x0 = max(x0, number[2] + 22.0)
            } else {
                // The whole strike stands beside the number, on the left if there is room, and its branches grow away from it.
                val room = number[0] - page.lay.x0 > 90
                val aside = if (room) min(0.0, number[0] - 40 - max(x0, x1)) else max(0.0, number[2] + 40 - min(x0, x1))
                x0 += aside
                x1 += aside
                side = if (room) -1 else 1
            }
        }
        val out = FloatArray(PressFrame.BOLT * 3)
        var n = 0
        fun put(line: List<DoubleArray>) = line.forEachIndexed { i, p ->
            if (n + 3 > out.size) return@forEachIndexed
            out[n++] = p[0].toFloat()
            out[n++] = p[1].toFloat()
            out[n++] = (if (i > 0) p[2] else -p[2]).toFloat()
        }
        // Its head grows out of the cloud: it has no end there.
        val trunk = List(TRUNK) { i ->
            val t = i / (TRUNK - 1.0)
            val inside = i in 1 until TRUNK - 1
            val aside = if (inside) (if (i % 2 != 0) 1 else -1) * (4 + r.next() * 11) * (1 - .35 * t) else 0.0
            doubleArrayOf(mix(x0, x1, t) + aside, mix(y0, y1, t.pow(.94)) + if (inside) (r.next() - .5) * 8 else 0.0, mix(1.9, .55, t) * min(1.0, .10 + i * .40))
        }
        put(trunk)
        for ((from, way) in listOf(4 to if (side != 0) side else 1, 7 to if (side != 0) side else -1)) {
            var (x, y, wide) = trunk[from]
            val branch = arrayListOf(doubleArrayOf(x, y, wide * .55))
            for (i in 0 until 6) {
                x += way * (5 + r.next() * 13)
                y += 5 + r.next() * 13
                branch += doubleArrayOf(x, y, mix(wide * .5, .22, i / 5.0))
            }
            put(branch)
        }
        return out.copyOf(n)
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

    private fun palette(a: Light, skyTop: Double, step: Double, moving: Boolean) {
        val before = a.sides.getOrNull(0) ?: a
        val behind = a.sides.getOrNull(1)
        val beacon = beaconOn(before, step, moving)
        val beaconBehind = if (behind == null) 0.0 else beaconOn(behind, step, moving)
        val isNew = a !== laid || skyTop != laidTop || beacon != laidBeacon || beaconBehind != laidBeaconBehind
        if (isNew) {
            val first = laid == null
            laid = a
            laidTop = skyTop
            laidBeacon = beacon
            laidBeaconBehind = beaconBehind
            paletteTurn++
            season = if (facts.leaves != null && hours.day != null) Season.of(facts.leaves, hours, a.hour) else null
            if (first) grades()
            if (hasSkies) {
                clear(PaletteDots.ROW, 0, PaletteDots.LINES)
                for (y in PaletteDots.INKS_BEHIND..PaletteDots.SKY_BEHIND) clear(y, 0, PressFrame.PALETTE_WIDTH)
            }
            light(before, skyTop, beacon, isBehind = false)
            if (behind != null) light(behind, skyTop, beaconBehind, isBehind = true)
        }
        if (hasSkies) {
            val over = overhead(a, step)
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

    private fun clear(y: Int, from: Int, to: Int) = palette.fill(0f, (y * PressFrame.PALETTE_WIDTH + from) * 4, (y * PressFrame.PALETTE_WIDTH + to) * 4)

    /** The place of the ink that ink [j] is printed with: while no fallen leaves lie, theirs is that of the ground. */
    private fun shown(j: Int): Int {
        val k = numbers.inks[j]
        if (k.lies == null || (season?.fallen ?: 1.0) > .5) return j
        return numbers.inks.indexOfFirst { it.key == k.lies && it.depth == k.depth }.takeIf { it >= 0 } ?: j
    }

    /** An ink at noon, with its leaves as green as the season has them. */
    private fun colour(k: InkFacts): DoubleArray = season?.let { s -> k.summer?.let { Colour.mix(it, k.colour, s.turned) } } ?: k.colour

    /** Behind a front of light the inks that it names are others; the fourth number of their manner says which front it is. */
    private fun lightBehind(a: Light, f: FrontNow, place: Int) {
        val shade = f.facts.shade?.let { Colour.density(it.first) }
        for (j in numbers.inks.indices) {
            val shown = shown(j)
            val k = numbers.inks[shown]
            if (f.place !in k.fronts) continue
            val from = (j + 1) * 4
            val to = (PaletteDots.INKS_BEHIND * PressFrame.PALETTE_WIDTH + j + 1) * 4
            val name = k.key.substringAfterLast('.')
            val named = f.facts.own["${k.flat}.$name"] ?: f.facts.own[name]
            val other = behindOf[f.place]
            when {
                named != null -> Colour.density(named, palette, to)
                shade != null -> for (c in 0..2) palette[to + c] = palette[from + c] + shade[c] * f.facts.shade.second.toFloat()
                other != null -> Colour.density(a.on(colour(k), Light.said(other.own) { it.ink(k.key) }, k.depth, woods[shown].key, woods[shown].people, other.tone), palette, to)
                else -> Colour.density(a.on(colour(k), a.said(k.key), k.depth, woods[shown].key, woods[shown].people), palette, to)
            }
            palette[to + 3] = palette[from + 3]
            val manner = (PressFrame.PALETTE_WIDTH + j + 1) * 4
            val there = (PaletteDots.MANNERS_BEHIND * PressFrame.PALETTE_WIDTH + j + 1) * 4
            for (c in 0..2) palette[there + c] = palette[manner + c]
            palette[there + 3] = (place + 1).toFloat()
        }
    }

    /** All inks, the sky, lines and bare paper in one light: rows 0 to 4, or their places for what is behind a change of weather. */
    private fun light(a: Light, skyTop: Double, beacon: Double, isBehind: Boolean) {
        for (j in numbers.inks.indices) shown(j).let { ink(j + 1, numbers.inks[it], woods[it], a, beacon, isBehind) }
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
            a.tone.skyAt((mix(top, bottom, i / 254.0) - skyTop) / (facts.horizon - skyTop), colour)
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
    private fun grades() {
        val top = facts.master[1]
        val bottom = facts.master[3]
        numbers.grades.forEachIndexed { j, g ->
            for (i in 0 until PressFrame.PALETTE_WIDTH) {
                val y = mix(top, bottom, i / 254.0)
                var n = 0
                while (n < g.size - 2 && y >= g[n + 1].first) n++
                val t = clamp((y - g[n].first) / (g[n + 1].first - g[n].first).let { if (it == 0.0) 1.0 else it })
                set(i, 8 + j, mix(g[n].second, g[n + 1].second, t * t * (3 - 2 * t)), 0.0, 0.0, 0.0)
            }
        }
    }

    private fun ink(x: Int, k: InkFacts, wood: Wood, a: Light, beacon: Double, isBehind: Boolean) {
        val w = a.air
        val own = a.said(k.key)
        val s = season
        var c = a.on(colour(k), own, k.depth, wood.key, wood.people)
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
            Manner.Wet -> kind = 2
            Manner.WetLamp -> {
                kind = 7
                if (k.pane != null) pane(k.pane, a).let { p ->
                    // The light of that window in the wet street.
                    load *= p?.on ?: 0.0
                    p?.colour?.let { c = it }
                } else load *= if (k.house) a.house else a.lamp
            }
            Manner.Ice -> kind = 6
            Manner.Snow -> kind = 3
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
            kind = 9
            load = burns
            c = LIT
        }
        if (k.panes) kind = PaletteDots.PANE_KIND
        val row = if (isBehind) PaletteDots.INKS_BEHIND else 0
        if (k.pure) setInk(x, row, k.colour, load, Colour.PURE) else setInk(x, row, c, load)
        set(x, row + 1, kind.toDouble(), takes, darkens, if (isBehind) 1.0 else k.grade.toDouble())
        if (!isBehind) k.mirror?.let { set(x, 2, it[0], it[1], k.ripple, 1 + k.own) }
    }

    companion object {
        /** How many hours before somebody comes their sheet is wanted, and how much of such sheets may lie ready. */
        private const val REACH = 3.0
        private const val NEXT_BYTES = 8_000_000

        private const val MAX_FLATS = CityNumbers.MAX_FLATS
        private const val MAX_CLOUDS = 6
        private const val TRUNK = 13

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
