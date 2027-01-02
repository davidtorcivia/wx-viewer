package zone.disinfo.wx.city.press

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** The lights of the kit by name, `light.js`. The names in packs are the same in small letters. */
internal enum class LightName(sky: List<Pair<String, Double>>, vararg numbers: Any) {
    //          sky, top to horizon                                      lo   hi   g    sat   tint         haze shade line       clouds, body and shade  snow     lamp
    Night(listOf("#141e36" to 0.0, "#1d2b4c" to .45, "#33476c" to 1.0), .15, .50, 1.1, .46, -.010, -.042, .42, 0, "#0c1220", "#3c4a68", "#263352", "#8c9bb8", 1),
    Moon(listOf("#172340" to 0.0, "#243862" to .45, "#476288" to 1.0), .16, .58, 1.1, .50, -.010, -.040, .40, .35, "#0c1220", "#6d7d9c", "#33456b", "#a8b6cc", 1),
    Dawn(listOf("#26365f" to 0.0, "#5a6b96" to .45, "#b98f97" to .80, "#ecbb8c" to 1.0), .16, .72, 1.05, .66, .008, -.018, .52, 0, "#171a2c", "#8f86a0", "#5e648c", "#a9b3cb", .7),
    Sunrise(listOf("#5b86b2" to 0.0, "#9db9c8" to .45, "#efd2a8" to .82, "#f0ad74" to 1.0), .08, .93, 1.0, .96, .014, .016, .52, .55, "#28242a", "#f3dcc0", "#b9a7ae", "#eedfca", .1),
    Morning(listOf("#6399c2" to 0.0, "#a6c8d2" to .5, "#eae2c6" to 1.0), .02, .98, 1.0, 1.0, .004, .006, .44, .85, "#2a282a", "#f3ead2", "#a7b6bd", "#f0e6cd", 0),
    Noon(listOf("#4f90be" to 0.0, "#93c1d1" to .5, "#e6e3cb" to 1.0), 0, 1, 1.0, 1.02, 0, 0, .40, .9, "#2a282a", "#f3ead2", "#9fb3bf", "#f0e6cd", 0),
    Late(listOf("#5f97bd" to 0.0, "#abc7cb" to .5, "#eedcb6" to 1.0), .02, .98, 1.0, 1.02, .006, .012, .44, .9, "#2a272a", "#f3e6cb", "#aab0b5", "#f0e4c8", 0),
    Gold(listOf("#6d90ae" to 0.0, "#c7c2a6" to .5, "#f2c384" to .85, "#ec9c5a" to 1.0), .05, .93, 1.0, 1.10, .020, .034, .50, .8, "#2b2226", "#f6dcae", "#c39a86", "#f2dcb4", .05),
    Dusk(listOf("#2a3e6c" to 0.0, "#66698f" to .48, "#c98a7c" to .82, "#eba670" to 1.0), .12, .66, 1.05, .74, .012, -.010, .52, 0, "#181829", "#a78a96", "#5a5a80", "#a8aac2", .85),
    Grey(listOf("#8f9ea5" to 0.0, "#adb7b6" to .5, "#cfd0c2" to 1.0), .06, .92, 1.0, .74, -.002, -.004, .56, 0, "#2b2a2c", "#c3c8c2", "#8b999e", "#ebe3cd", 0),
    GreyNight(listOf("#1a2130" to 0.0, "#262f42" to .5, "#3d4757" to 1.0), .14, .44, 1.1, .36, -.006, -.026, .50, 0, "#0d111b", "#343d50", "#1d2433", "#7d879b", 1),
    Rain(listOf("#64757f" to 0.0, "#84949a" to .5, "#b1b8b0" to 1.0), .06, .80, 1.05, .70, -.004, -.012, .66, 0, "#24262b", "#98a5a8", "#5d6d77", "#d3d3c5", .35),
    RainNight(listOf("#151b29" to 0.0, "#212a3a" to .5, "#364152" to 1.0), .13, .40, 1.1, .34, -.006, -.028, .60, 0, "#0b0f18", "#2c3547", "#171d2a", "#6f7a8e", 1),
    Snow(listOf("#8b9aa8" to 0.0, "#afbbc3" to .5, "#d2d7d6" to 1.0), .08, .88, 1.0, .62, -.002, -.008, .62, 0, "#2b2b30", "#c6cccb", "#8f9da6", "#e9eff2", .3),
    SnowNight(listOf("#28324a" to 0.0, "#3b4760" to .5, "#5b6880" to 1.0), .16, .52, 1.05, .36, -.006, -.026, .56, 0, "#10151f", "#4a566e", "#2a344a", "#a3aec2", 1),
    /** Snow on the ground under a clear sky. */
    Winter(listOf("#6a94b6" to 0.0, "#a6c3d0" to .5, "#e2e4dc" to 1.0), .04, .97, 1.0, .82, -.003, -.010, .46, .95, "#2a2c33", "#f2efe4", "#9db0be", "#f0f4f5", 0),
    WinterNight(listOf("#17223e" to 0.0, "#293b60" to .5, "#53698b" to 1.0), .17, .57, 1.08, .46, -.008, -.034, .46, .3, "#0e1422", "#5d6d8c", "#2c3d60", "#aebdd6", 1),
    Ice(listOf("#879eab" to 0.0, "#aec1c8" to .5, "#dfe5e1" to 1.0), .07, .93, 1.0, .60, -.006, -.012, .52, .1, "#282e36", "#ced8d9", "#8597a2", "#ebf1f2", .12),
    Storm(listOf("#3a4553" to 0.0, "#5a676e" to .5, "#d3c795" to 1.0), .06, .66, 1.05, .72, -.004, .002, .58, 0, "#1d2026", "#7d8688", "#343f4a", "#c4c3b2", .55),
    Heat(listOf("#8bb4be" to 0.0, "#d5d2ae" to .5, "#eed69c" to 1.0), .10, .98, .95, .82, .010, .026, .66, .8, "#35302e", "#f1e2bd", "#c4b492", "#f0e4c8", 0),
    Smoke(listOf("#a9835a" to 0.0, "#c89a62" to .5, "#d9ad74" to 1.0), .10, .74, 1.0, .66, .018, .040, .82, .2, "#2c2420", "#c79f6d", "#94714f", "#d8c39c", .25),
    SmokeNight(listOf("#1f1b20" to 0.0, "#33292a" to .5, "#554039" to 1.0), .13, .42, 1.1, .40, .010, .002, .72, 0, "#0f0c10", "#463830", "#251e20", "#7d7570", 1),
    ;

    val tone = Tone(DoubleArray(Tone.SIZE).also { v ->
        Tone.laySky(v, sky.map { (c, y) -> Colour.lab(c) to y })
        Tone.Part.entries.forEachIndexed { i, part ->
            when (val n = numbers[i]) {
                is String -> Colour.lab(n).copyInto(v, part.at)
                else -> v[part.at] = (n as Number).toDouble()
            }
        }
    })

    companion object {
        fun of(name: String): LightName? = entries.find { it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * One light: the sky from top to horizon and what it does to the inks. All in one row of numbers, so that two lights mix number by
 * number; colours are OKLab.
 */
internal class Tone(val v: DoubleArray) {
    /** A number, or the first of three. The names are those of the kit. */
    enum class Part(val at: Int, val colour: Boolean = false) {
        lo(SKY), hi(SKY + 1), g(SKY + 2), sat(SKY + 3), ta(SKY + 4), tb(SKY + 5), haze(SKY + 6), shade(SKY + 7),
        line(SKY + 8, true), cl(SKY + 11, true), cs(SKY + 14, true), snow(SKY + 17, true), lamp(SKY + 20),
    }

    operator fun get(part: Part): Double = v[part.at]

    fun colour(part: Part): DoubleArray = v.copyOfRange(part.at, part.at + 3)

    /** One of the [ROWS] colours of the sky, 0 the highest. */
    fun sky(row: Int): DoubleArray = v.copyOfRange(row * 3, row * 3 + 3)

    /** The sky at [y], 0 at the top and 1 at the horizon. */
    fun skyAt(y: Double, out: DoubleArray) {
        val at = clamp(y) * (ROWS - 1)
        val i = minOf(ROWS - 2, at.toInt())
        for (k in 0..2) out[k] = mix(v[i * 3 + k], v[i * 3 + 3 + k], at - i)
    }

    fun with(change: (DoubleArray) -> Unit) = Tone(v.copyOf().also(change))

    companion object {
        const val ROWS = 25
        private const val SKY = ROWS * 3
        const val SIZE = SKY + 21

        fun mix(a: Tone, b: Tone, t: Double): Tone = if (t <= 0) a else if (t >= 1) b else Tone(DoubleArray(SIZE) { mix(a.v[it], b.v[it], t) })

        /** Lays colours that stand at their heights, 0 to 1, into the rows of the sky. */
        fun laySky(v: DoubleArray, stops: List<Pair<DoubleArray, Double>>) {
            for (row in 0 until ROWS) {
                val y = row / (ROWS - 1.0)
                val i = if (y <= stops[0].second) 0 else stops.indexOfFirst { y <= it.second }
                val c = when (i) {
                    -1 -> stops.last().first
                    0 -> stops[0].first
                    else -> Colour.mix(stops[i - 1].first, stops[i].first, (y - stops[i - 1].second) / (stops[i].second - stops[i - 1].second))
                }
                c.copyInto(v, row * 3)
            }
        }
    }
}

/** What a tower tells of the weather to come: steady blue for clear, flashing blue for clouds, steady red for rain, flashing red for snow. */
internal enum class Beacon(val colour: String, val flash: Boolean) {
    Clear("#4f95ff", false), Clouds("#4f95ff", true), Rain("#ff3f28", false), Snow("#ff3f28", true);

    companion object {
        private val WET = setOf(Weather.Rain, Weather.Drizzle, Weather.Thunder, Weather.Ice)
        private val CLOUDS = setOf(Weather.Few, Weather.Overcast)

        fun of(weather: Weather) = when (weather) {
            Weather.Snow -> Snow
            in WET -> Rain
            in CLOUDS -> Clouds
            else -> Clear
        }

        /** It reads the forecast of the next hours, never the light of this one. */
        fun ahead(spells: List<Spell>, hour: Double): Beacon {
            var i = 0
            while (i < spells.size - 1 && hour + .05 >= spells[i + 1].from) i++
            val near = spells.filterIndexed { j, s -> j == i || j > i && s.from - hour <= 12 }.map { it.weather }
            return when {
                Weather.Snow in near -> Snow
                near.any { it in WET } -> Rain
                spells.withIndex().any { (j, s) -> j > i && s.from - hour <= 8 && s.weather in CLOUDS } -> Clouds
                else -> Clear
            }
        }
    }
}

/** Where the sun stands, in units. [side] 1 in the morning, -1 after noon; [low] 1 at the horizon. */
internal class Sun(
    val x: Double,
    val y: Double,
    val side: Int,
    val low: Double,
    /** How far shadows fall that come with a sun at the left and at the right. They come up with it and go over at noon. */
    val left: Double,
    val right: Double,
)

/** What a city says to one light, and the [share] that this light has in a moment. */
internal class Share(val own: OwnLight, val share: Double)

/** A colour that the city says itself, already weighed; [rest] is the share of the lights that say nothing. */
internal class Said(val part: DoubleArray, val rest: Double) {
    fun over(rule: DoubleArray): DoubleArray = DoubleArray(3) { part[it] + rule[it] * rest }
}

/** The light of one moment with everything that follows from the clock and the weather. */
internal class Light(
    val hour: Double,
    val clock: Double,
    /** Where it is one of the city's own, the one of ours that it stands on. */
    val name: LightName,
    val tone: Tone,
    val air: Air,
    /** How much daylight there is, 0..1. */
    val day: Double,
    val sun: Sun?,
    /** How far lamps are on that follow the sky, and those of the house, which have hours of their own. */
    val lamp: Double,
    val house: Double,
    /** How much of the moon is to be seen, and how far it is on its way. */
    val moonUp: Double,
    val moonWay: Double,
    val moonAge: Double,
    val beacon: Beacon,
    /** The dark band at the top: how strong, 0 where a city has none, and its colour. */
    val band: Double,
    val bandColour: DoubleArray?,
    /** What the city itself says about the lights that make this one. */
    val own: List<Share>,
    /** What it says about the one that has the [name]. */
    val named: OwnLight?,
    val wish: Wish?,
    /**
     * While a change of weather goes over the sheet as a front: the light before it and the light behind it, each whole; else empty. What belongs to the whole
     * sheet (wind, the ink of the words, who is there, clouds) is in this light itself.
     */
    val sides: List<Light> = emptyList(),
    /** The clock that sun and moon keep, and the day they make; see [Hours.skyClock]. */
    val skyClock: Double = clock,
    val sunlight: DayLight,
    /** The story by whose hours fronts, clouds and windows go; null in a forecast and in a chosen weather. */
    val story: Story? = null,
) {
    /** The city's own colour of an ink, each light by its share; null where none of them names it. */
    fun said(key: String): Said? = said(own) { it.ink(key) }

    /**
     * An ink of [noon] in this light, and then in the haze: far things take the colour of the foot of the sky. [own] is what the city says of it itself. With another [tone] it
     * is the same moment under another light. [drawn]: the colour the ink was drawn in, where the season gives it another. What the city says by name was said of the drawn one:
     * it keeps that, and goes as far from it as the rule of this light carries the season.
     */
    fun on(noon: DoubleArray, own: Said?, depth: Double, line: Boolean = false, people: Boolean = false, tone: Tone = this.tone, drawn: DoubleArray? = null): DoubleArray {
        fun rule(noon: DoubleArray): DoubleArray = when {
            line -> tone.colour(Tone.Part.line)
            else -> {
                val lo = tone[Tone.Part.lo]
                val hi = tone[Tone.Part.hi]
                val sat = tone[Tone.Part.sat]
                val l = lo + (hi - lo) * clamp(noon[0] / .93).pow(tone[Tone.Part.g]) * .93
                // People do not sink into the ground at night: lighter, and more of their own colour.
                val n = if (people) clamp((.80 - hi) / .35) else 0.0
                doubleArrayOf(
                    l + n * (.055 + .10 * noon[0]),
                    noon[1] * sat + tone[Tone.Part.ta] + n * noon[1] * .24,
                    noon[2] * sat + tone[Tone.Part.tb] + n * (noon[2] * .24 + .006),
                )
            }
        }
        val here = rule(noon)
        val c = when {
            own == null -> here
            drawn == null -> own.over(here)
            else -> rule(drawn).let { was -> DoubleArray(3) { own.part[it] + here[it] - was[it] * (1 - own.rest) } }
        }
        val haze = clamp(tone[Tone.Part.haze] * (1 - depth).pow(1.3) * (1 + .6 * air.heat + .5 * air.smoke))
        return Colour.mix(c, tone.sky(Tone.ROWS - 1), if (line) haze * .8 else haze)
    }

    companion object {
        fun said(own: List<Share>, of: (OwnLight) -> DoubleArray?): Said? {
            var part: DoubleArray? = null
            var rest = 1.0
            for (s in own) {
                val v = of(s.own) ?: continue
                val p = part ?: DoubleArray(v.size).also { part = it }
                for (k in p.indices) p[k] += v[k] * s.share
                rest -= s.share
            }
            return part?.let { Said(it, rest.let { r -> if (r < 1e-6) 0.0 else r }) }
        }
    }
}

/** The ink of the words at a moment, and that of the large number. [sure]: 0 where it turns, 1 from 18 minutes on. */
internal class Pen(val ink: WordInk, val sure: Double, val number: WordInk = ink, val numberSure: Double = sure)

/** `LIGHTS.at` of the kit: the light of any moment, by rule and by the few numbers of the city's own. */
internal class CityLight(private val numbers: CityNumbers) {
    private val city = numbers.city

    /** A light by name: one of ours, or one that the city has a name for, which stands on one of ours. [own] is what the city says of it. */
    private class Named(val like: LightName, val own: OwnLight?)

    /** Ours in their order, and those of the city behind them. The last one is for a name that nobody knows. */
    private val named: List<Named> = LightName.entries.map { Named(it, numbers.lights[it]) } + numbers.ownLights.values.map { Named(it.like, it.own) } + Named(LightName.Noon, null)
    private val places = numbers.ownLights.keys.withIndex().associate { (i, name) -> name to LightName.entries.size + i }

    private fun place(name: String): Int = LightName.of(name)?.ordinal ?: places[name] ?: named.lastIndex

    /** The lights of the day: which of them holds how many hours from sunrise, and from sunset. */
    private class Keys(val from: DoubleArray, val light: IntArray)

    private fun keys(own: List<ClockKey>?, unsaid: List<ClockKey>) = (own ?: unsaid).let { k -> Keys(DoubleArray(k.size) { k[it].from }, IntArray(k.size) { place(k[it].light) }) }

    private val rises = keys(city.sunriseKeys, RISES)
    private val sets = keys(city.sunsetKeys, SETS)
    /** The lights of a day in their order; behind them the first one of the next day. */
    private val clock = rises.light + LightName.Noon.ordinal + sets.light + rises.light[0]
    /** So many hours of day, with one for noon, and of night these lights need. Where there are fewer, they stand closer together. */
    private val longDay = maxOf(5.0, maxOf(0.0, rises.from.last()) + maxOf(0.0, -sets.from.first()) + 1)
    private val longNight = maxOf(3.5, maxOf(0.0, -rises.from.first()) + maxOf(0.0, sets.from.last()))
    private val hoursOfStory = numbers.story.lights.map { it to place(it.light) }

    fun at(hours: Hours, hour: Double, wish: Wish? = null): Light {
        val a = one(hours, hour, wish)
        return if (a.air.front == null) a else one(hours, hour, wish, sides = listOf(one(hours, hour, wish, 0), one(hours, hour, wish, 1)))
    }

    /** The light of the whole sheet, or while a front of weather passes that of one [side] of it. */
    fun one(hours: Hours, hour: Double, wish: Wish? = null, side: Int? = null, sides: List<Light> = emptyList()): Light {
        val c = wish?.clock ?: hours.skyClock(hour)
        val story = if (wish == null) hours.story else null
        val air = (wish?.let { Air.of(it.weather, it.amount, it.wind) } ?: hours.air(hour, side)).here(city, story?.lies, hour)
        val sunlight = hours.light(hour)
        val d = daylight(c, sunlight)
        val night = hours.night(hour) ?: city.moon.night
        val up = if (c >= night.from) c else c + 24
        // The moon's light comes and goes in a third of an hour outside its hours.
        val back = if (c >= night.from - .3 && c < night.from) c else up
        val moonUp = soft(-.3, 0.0, back - night.from) * soft(-.3, 0.0, night.to - back) * (1 - air.lid) * maxOf(0.0, 1 - air.fog * city.moon.fog) * (1 - air.smoke) * (1 - d)
        // A city's own colours turn softly: every light has a share, and between two lights it goes over in the middle of the way.
        val shares = DoubleArray(named.size)
        var (tone, name) = byClock(c, sunlight, moonUp, shares)
        fun share(t: Double, a: Int, b: Int = a, ofA: Double = 1.0) {
            for (k in shares.indices) shares[k] *= 1 - t
            shares[a] += t * ofA
            shares[b] += t * (1 - ofA)
        }

        // Grey weathers take the hour's own light away; a rest of it stays, so that a grey dawn is not a grey noon.
        val wet = maxOf(air.rain, air.drizzle * .7)
        val low = 1 - abs(2 * d - 1)
        fun grey(byDay: LightName, byNight: LightName, t: Double) {
            tone = Tone.mix(tone, Tone.mix(byNight.tone, byDay.tone, d), t)
            if (t > .5) name = (if (d > .5) byDay else byNight).ordinal
            share(turn(t), byDay.ordinal, byNight.ordinal, turn(d))
        }
        grey(LightName.Grey, LightName.GreyNight, air.lid * .92 * (1 - .25 * low) + air.fog * .55 * (1 - air.lid))
        grey(LightName.Rain, LightName.RainNight, wet * .85)
        grey(LightName.Snow, LightName.SnowNight, maxOf(air.fall * .9, air.far * .95, air.lie * .42 * (1 - air.lid * .4) * mix(1.0, .35, turn(d))))
        grey(LightName.Storm, LightName.RainNight, air.bolt * .8 * d)
        grey(LightName.Winter, LightName.WinterNight, air.lie * (1 - air.fall) * (1 - air.lid) * .95 * (1 - .62 * low))
        grey(LightName.Ice, LightName.GreyNight, air.ice * .85)
        if (air.heat != 0.0) {
            tone = Tone.mix(tone, LightName.Heat.tone, air.heat * .85 * d)
            if (air.heat * d > .5) name = LightName.Heat.ordinal
            share(turn(air.heat * d), LightName.Heat.ordinal)
        }
        grey(LightName.Smoke, LightName.SmokeNight, air.smoke * .9)
        // Hours of the story that have a light of their own. It comes and goes outside of them.
        if (story != null) for ((span, light) in hoursOfStory) {
            val t = soft(span.from - span.soft, span.from, hour) * (1 - soft(span.to, span.to + span.soft, hour))
            if (t <= 0) continue
            tone = Tone.mix(tone, named[light].like.tone, t)
            share(t, light)
            if (t > .5) name = light
        }
        // What is wet or frozen white is cold by day, never the yellow of our paper.
        if (air.lie > .02 || air.ice > .02) tone = tone.with { v -> Colour.mix(tone.colour(Tone.Part.snow), COLD, d * .8).copyInto(v, Tone.Part.snow.at) }

        val mine = named.mapIndexedNotNull { i, n -> n.own?.takeIf { shares[i] > 1e-6 }?.let { Share(it, shares[i]) } }
        tone = OwnLight.over(mine, tone)
        val top = tone.sky(0)
        return Light(
            hour, wish?.clock ?: hours.clock(hour), named[name].like, tone, air, d, sun(c, sunlight), soft(.25, .7, tone[Tone.Part.lamp]),
            numbers.story.lamps?.let { lampsBy(lampHours(it, city, sunlight, numbers.story.lampsSet, numbers.story.lampsAreFixed), c) } ?: soft(.25, .7, tone[Tone.Part.lamp]),
            moonUp, clamp((up - night.from) / (night.to - night.from)), night.age,
            wish?.let { Beacon.of(it.weather) } ?: Beacon.ahead(hours.spells, hour),
            // It is wiped from the edge down: the place names stand on it in pale letters. In fog there is none.
            if (city.band) (1 - soft(.35, .8, air.fog)) * (1 - mine.sumOf { if (it.own.hasBand) 0.0 else it.share }) else 0.0,
            if (!city.band) null else doubleArrayOf(minOf(.43, top[0] * mix(.86, .68, d)), top[1] * mix(.9, .55, d), top[2] * mix(.95, 1.1, d)).let { rule -> Light.said(mine) { it.band }?.over(rule) ?: rule },
            mine, named[name].own, wish, sides, c, sunlight, story,
        )
    }

    /** One light alone, whatever the hour: its numbers, but for the sky, and what the city says of inks in it. */
    class Alone(val tone: Tone, val own: List<Share>)

    fun alone(name: String): Alone = named[place(name)].let { n ->
        val own = listOfNotNull(n.own?.let { Share(it, 1.0) })
        Alone(OwnLight.over(own, n.like.tone, sky = false), own)
    }

    private fun byClock(c: Double, day: DayLight, moon: Double, shares: DoubleArray): Pair<Tone, Int> {
        fun between(a: Int, b: Int, t: Double) {
            shares[a] += 1 - turn(t)
            shares[b] += turn(t)
        }
        fun tone(n: Int) = if (n == LightName.Night.ordinal) Tone.mix(LightName.Night.tone, LightName.Moon.tone, moon) else named[n].like.tone
        if (!day.seen) {
            val night = LightName.Night.ordinal
            val dawn = LightName.Dawn.ordinal
            val t = clamp(1 - abs(day.near(c) - day.noon) / 3.5)
            between(night, dawn, t)
            return Tone.mix(tone(night), tone(dawn), t) to if (t > .5) dawn else night
        }
        val rise = day.sunrise
        val set = day.sunset
        // Where a day or a night is very short, its lights stand closer together, so that they still come one after the other.
        val short = minOf(1.0, (set - rise) / longDay)
        val dark = clamp((24 - set + rise) / longNight, .001, 1.0)
        val at = DoubleArray(clock.size)
        rises.from.forEachIndexed { i, h -> at[i] = rise + h * if (h < 0) dark else short }
        at[rises.from.size] = (rise + set) / 2
        sets.from.forEachIndexed { i, h -> at[rises.from.size + 1 + i] = set + h * if (h < 0) short else dark }
        at[at.lastIndex] = at[0] + 24
        // Round the clock from the first light of the day; on a day without an end from the middle of its night, where late light turns to morning.
        val start = if (day.ends) at[0] else day.noon - 12
        val t = if (c < start) c + 24 else if (c >= start + 24) c - 24 else c
        var i = 0
        while (i < at.size - 2 && t >= at[i + 1]) i++
        val f = if (at[i + 1] > at[i]) clamp((t - at[i]) / (at[i + 1] - at[i])) else 1.0
        between(clock[i], clock[i + 1], f)
        return Tone.mix(tone(clock[i]), tone(clock[i + 1]), f) to clock[if (f < .5) i else i + 1]
    }

    private fun daylight(c: Double, day: DayLight): Double {
        if (!day.seen) return .3 * clamp(1 - abs(day.near(c) - day.noon) / 3.5)
        fun at(c: Double) = soft(day.sunrise - 1.1, day.sunrise + .5, c) * (1 - soft(day.sunset - .3, day.sunset + 1, c))
        // Where the night is very short, dusk reaches over midnight.
        return maxOf(at(c), at(c - 24), at(c + 24))
    }

    private fun sun(clock: Double, day: DayLight): Sun? {
        val c = day.near(clock)
        val a = (c - day.sunrise) / (day.sunset - day.sunrise)
        if (!day.seen || a < -.03 || a > 1.03) return null
        val p = city.sun
        val foot = city.horizon + 18
        return Sun(
            mix(p.from, p.to, a), foot - (foot - p.top) * sin(PI * clamp(a, -.03, 1.03)), if (a < .5) 1 else -1, 1 - soft(0.0, .3, minOf(a, 1 - a)),
            soft(-.03, -.003, a) * soft(0.0, .04, .5 - a), soft(-.03, -.003, 1 - a) * soft(0.0, .04, a - .5),
        )
    }

    companion object {
        private val COLD = Colour.lab("#eef3f5")
        /** Every city's morning and evening, if it says nothing else. */
        private val RISES = listOf(ClockKey(-2.2, "night"), ClockKey(-.9, "dawn"), ClockKey(.15, "sunrise"), ClockKey(1.6, "morning"))
        private val SETS = listOf(ClockKey(-2.3, "late"), ClockKey(-.65, "gold"), ClockKey(.3, "dusk"), ClockKey(1.3, "night"))

        /** How far the colours have gone over where the light has gone the part [f] of its way. A light that stands has its own colours wholly. */
        private fun turn(f: Double) = soft(.28, .72, f)

        /**
         * [times] were written for the sun of the day a city was [drawn] on. On the day of [sun] whatever comes on from noon to midnight goes along with the sunset, and whatever goes off in the
         * morning, from three to noon, with the sunrise. Who gets up early, or goes to bed, goes by the clock. Where nothing is left between on and off that lamp stays dark. Where the sun does
         * not set, and where hours are [fixed], they are as written.
         * [set]: the sunset they were written for, where a city names another than its own.
         */
        fun lampHours(times: List<Double>, drawn: CityFacts, sun: DayLight, set: Double?, fixed: Boolean): List<Double> {
            val late = sun.sunset - (set ?: drawn.sunset)
            val early = sun.sunrise - drawn.sunrise
            if (fixed || !sun.ends || late == 0.0 && early == 0.0) return times
            return times.chunked(2).flatMap { (from, to) ->
                val end = if (to < from) to + 24 else to
                val on = if (from % 24 >= 12) from + late else from
                val off = if (end % 24 in 3.0..<12.0) end + early else end
                if (on < off) listOf(on, off) else emptyList()
            }
        }

        /** How far lamps are on that come on and go off by the clock: [times] is on, off, on, off. */
        fun lampsBy(times: List<Double>, c: Double): Double {
            var on = 0.0
            for (i in times.indices step 2) {
                val a = times[i]
                val b = if (times[i + 1] < a) times[i + 1] + 24 else times[i + 1]
                val x = if (c < a - .3) c + 24 else c
                on = maxOf(on, soft(a - .3, a + .2, x) * (1 - soft(b - .2, b + .3, x)))
            }
            return on
        }

        /** Pale or dark letters, by the sky behind them. */
        fun words(tone: Tone): WordInk = if (bright(tone) > EITHER) WordInk.Dark else WordInk.Pale

        /** A sky of this brightness carries pale letters as well as dark ones. */
        const val EITHER = .185

        /** How bright the sky is where the words stand. */
        fun bright(tone: Tone): Double {
            var sum = 0.0
            var n = 0
            for (i in 0 until Tone.ROWS) if (i / (Tone.ROWS - 1.0) in .1..0.62) {
                sum += Colour.brightness(Colour.rgb(tone.sky(i)))
                n++
            }
            return sum / n
        }
    }
}

/** What a city says itself about one light: numbers and colours laid over the rule, and the colour of single inks in it. */
internal class OwnLight(
    private val sky: DoubleArray?,
    private val parts: Map<Tone.Part, DoubleArray>,
    /** By the key of an ink, or by the last word of it. OKLab. */
    private val inks: Map<String, DoubleArray>,
    val band: DoubleArray?,
    val words: WordInks?,
    /** The dark band at the top is there in this light. */
    val hasBand: Boolean = true,
) {
    fun ink(key: String): DoubleArray? = inks[key] ?: inks[key.substringAfterLast('.')]

    companion object {
        /** The numbers of [own], each light by its share, laid over the rule; those of the [sky] too, or without them. */
        fun over(own: List<Share>, tone: Tone, sky: Boolean = true): Tone = if (own.all { it.own.sky == null && it.own.parts.isEmpty() }) tone else tone.with { v ->
            fun lay(at: Int, size: Int, of: (OwnLight) -> DoubleArray?) {
                if (own.none { of(it.own) != null }) return
                val rest = 1 - own.sumOf { if (of(it.own) != null) it.share else 0.0 }
                for (k in 0 until size) {
                    var x = v[at + k] * rest
                    for (s in own) of(s.own)?.let { x += it[k] * s.share }
                    v[at + k] = x
                }
            }
            if (sky) lay(0, Tone.ROWS * 3) { it.sky }
            for (part in Tone.Part.entries) lay(part.at, if (part.colour) 3 else 1) { it.parts[part] }
        }
    }
}

/** 1-based whole hour as the kit counts it: half up, also below nought. */
internal fun whole(x: Double): Long = floor(x + .5).toLong()
