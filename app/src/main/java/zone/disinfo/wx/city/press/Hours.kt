package zone.disinfo.wx.city.press

/**
 * What the sky does, in numbers from 0 to 1 but for [wind] in miles an hour. [lid] is a closed cover, [few] fair clouds, [fall] falling
 * snow, [lie] lying snow.
 */
internal class Air(
    private val v: DoubleArray, val weather: Weather, /** 1 when a change of weather is done. */ val done: Double = 1.0, val before: Weather? = null,
    /** How much of each weather there is, by its amount: the city's own clouds come with it. */
    val has: Map<Weather, Double> = emptyMap(),
    /** The front by which the weather changes just now. */
    val front: FrontFacts? = null,
    /** Snow that lies on the flats the city names, and nowhere else; [lie] is 0 then. */
    val up: Double = 0.0,
    /** The snow that falls there, as far as it gives the page its light. */
    val far: Double = 0.0,
) {
    val few get() = v[0]
    val lid get() = v[1]
    val fog get() = v[2]
    val rain get() = v[3]
    val drizzle get() = v[4]
    val bolt get() = v[5]
    val fall get() = v[6]
    val lie get() = v[7]
    val ice get() = v[8]
    val smoke get() = v[9]
    val heat get() = v[10]
    val wind get() = v[11]
    val wet get() = v[12]

    /** Something falls that must be seen falling. */
    val falls get() = rain > .02 || drizzle > .04 || fall > .02

    /**
     * What a [city] makes of this air. Where its fog is low, sky and light know nothing of fog: it lies in the land as clouds of the city's own. Where snow stays only on
     * some flats, it rains everywhere else; [lies] is what the story says of the snow there at this [hour].
     */
    fun here(city: CityFacts, lies: LiesFacts?, hour: Double): Air {
        val mist = if (city.fogIsLow) has[Weather.Fog] ?: 0.0 else 0.0
        val isHigh = city.snowOn != null || lies != null
        if (mist <= 0 && !isHigh) return this
        val o = v.copyOf()
        if (mist > 0) o[FOG] = maxOf(0.0, fog - (.35 + .65 * mist) * if (weather == Weather.Fog) done else 1 - done)
        var high = 0.0
        if (isHigh) {
            high = lie
            o[LIE] = 0.0
            o[RAIN] = maxOf(rain, fall * .6)
            o[WET] = maxOf(wet, fall * .8)
            o[FALL] = 0.0
            if (lies != null) {
                val at = lies.at
                var i = 0
                while (i < at.size - 2 && hour >= at[i + 1][0]) i++
                val a = at[i]
                val b = at.getOrElse(i + 1) { a }
                high = maxOf(high, mix(a[1], b[1], clamp((hour - a[0]) / (b[0] - a[0]).let { if (it == 0.0) 1.0 else it })))
            }
        }
        return Air(o, weather, done, before, has, front, high, if (isHigh && city.hasSnowLight) fall else 0.0)
    }

    companion object {
        private const val FOG = 2
        private const val RAIN = 3
        private const val FALL = 6
        private const val LIE = 7
        private const val SMOKE = 9
        private const val WIND = 11
        private const val WET = 12

        /** [weather] by itself, [amount] 0..1 of it, with the [wind] it brings if none is told. */
        fun of(weather: Weather, amount: Double, wind: Double? = null, smoke: Double = 0.0): Air =
            Air(numbers(weather, amount, wind, smoke), weather, has = mapOf(weather to much(amount)))

        private fun much(amount: Double) = if (amount.isNaN()) .6 else amount.coerceIn(0.0, 1.0)

        private fun numbers(weather: Weather, amount: Double, wind: Double?, smoke: Double = 0.0): DoubleArray {
            val a = much(amount)
            fun air(few: Double = 0.0, lid: Double = 0.0, fog: Double = 0.0, rain: Double = 0.0, drizzle: Double = 0.0, bolt: Double = 0.0, fall: Double = 0.0, lie: Double = 0.0, ice: Double = 0.0, smoke: Double = 0.0, heat: Double = 0.0, wind: Double = 5.0, wet: Double = 0.0) =
                doubleArrayOf(few, lid, fog, rain, drizzle, bolt, fall, lie, ice, smoke, heat, wind, wet)
            val v = when (weather) {
                Weather.Clear -> air(few = .12 * a)
                Weather.Few -> air(few = .35 + .65 * a, wind = 7.0)
                Weather.Overcast -> air(lid = .5 + .5 * a, wind = 7.0)
                Weather.Fog -> air(fog = .35 + .65 * a, wet = .15, wind = 2.0)
                Weather.Drizzle -> air(lid = .8, drizzle = .3 + .7 * a, fog = .16 * a, wet = .55)
                Weather.Rain -> air(lid = 1.0, rain = .3 + .7 * a, fog = .10 * a, wet = .7 + .3 * a, wind = 12.0)
                Weather.Thunder -> air(lid = 1.0, rain = .45 + .55 * a, bolt = a, wet = 1.0, wind = 22.0)
                Weather.Snow -> air(lid = .92, fall = .25 + .75 * a, lie = .35 + .65 * a, fog = .14 * a)
                Weather.Snowy -> air(few = .25, lie = .4 + .6 * a, wind = 4.0)
                Weather.Wind -> air(few = .5, wind = 18 + 22 * a)
                Weather.Heat -> air(heat = .4 + .6 * a, few = .1, wind = 3.0)
                Weather.Ice -> air(lid = .85, drizzle = .35 * a, ice = .4 + .6 * a, wet = .4, wind = 6.0)
                Weather.Smoke -> air(smoke = .35 + .65 * a, wind = 3.0)
            }
            if (wind != null && wind.isFinite() && wind >= 0) v[WIND] = wind
            if (smoke > 0.0 && smoke.isFinite()) v[SMOKE] = maxOf(v[SMOKE], smoke.coerceIn(0.0, 1.0))
            return v
        }

        /**
         * The air at [hour]. A change begins 54 minutes before its hour and is done when the hour strikes, so words and picture agree on
         * every whole hour. Wet ground dries in three hours; snow lies until it has gone in seven.
         *
         * A change that one of the [fronts] brings lasts from the first to the last hour of its line, and is done as far as the front has gone over the sheet.
         * [side] 0 and 1: the air before that front, and behind it.
         */
        fun at(spells: List<Spell>, hour: Double, fronts: List<FrontFacts> = emptyList(), side: Int? = null): Air {
            val i = spellAt(spells, hour, fronts)
            val now = spells[i]
            val v = now.numbers()
            var done = 1.0
            var before: Spell? = null
            var passes: FrontFacts? = null
            val has = linkedMapOf(now.weather to much(now.amount))
            if (i > 0) {
                before = spells[i - 1]
                val b = before.numbers()
                val front = frontOf(spells[i], fronts)
                val gone = if (front == null) 0.0 else clamp((hour - front.begins) / (front.ends - front.begins))
                done = if (front == null) soft(-.9, 0.0, hour - now.from) else side?.toDouble() ?: gone
                // The wind belongs to the whole sheet.
                val wind = mix(b[WIND], v[WIND], if (front == null) done else gone)
                for (k in v.indices) v[k] = mix(b[k], v[k], done)
                v[WIND] = wind
                has[now.weather] = has.getValue(now.weather) * done
                has[before.weather] = (has[before.weather] ?: 0.0) + much(before.amount) * (1 - done)
                if (front != null && hour > front.begins && hour < front.ends) passes = front
            }
            for (j in 0 until i) {
                val w = spells[j].numbers()
                val since = hour - (frontOf(spells[j + 1], fronts)?.ends ?: spells[j + 1].from)
                v[WET] = maxOf(v[WET], w[WET] * clamp(1 - since / 3))
                v[LIE] = maxOf(v[LIE], w[LIE] * clamp(1 - since / 7))
            }
            if (now.weather == Weather.Snow && side != 0) {
                // Snow does not lie at once; it grows for three hours and a half.
                val grown = clamp((hour - now.from) / 3.5)
                v[LIE] = maxOf(v[LIE] * (if (i > 0) grown else 1.0), if (before != null) before.numbers()[LIE] * (1 - grown) else 0.0)
            }
            return Air(v, now.weather, done, before?.weather, has, passes)
        }

        /** The place of the spell whose name [hour] has: a change has it as soon as it begins, [ahead] of its hour or with its front. */
        fun spellAt(spells: List<Spell>, hour: Double, fronts: List<FrontFacts> = emptyList(), ahead: Double = .9): Int {
            var i = 0
            while (i < spells.size - 1 && hour >= (frontOf(spells[i + 1], fronts)?.begins ?: (spells[i + 1].from - ahead)) - 1e-9) i++
            return i
        }

        private fun frontOf(spell: Spell, fronts: List<FrontFacts>): FrontFacts? = if (fronts.isEmpty()) null else fronts.firstOrNull { it.at == spell.from }

        private fun Spell.numbers() = numbers(weather, amount, wind, smoke)
    }
}

/** One weather that lasts from hour [from] of the forecast to the next [Spell]. [wind] in miles an hour, null as the weather brings it. */
internal class Spell(val from: Double, val weather: Weather, val amount: Double = .6, val wind: Double? = null, val smoke: Double = 0.0)

/** One hour of a forecast as the app knows it. */
internal class HourSky(val weather: Weather, val amount: Double = .6, val wind: Double? = null, /** Degrees Fahrenheit. */ val temperature: Double? = null, val smoke: Double = 0.0)

/**
 * The sun of one day, by the clock of the place. Where the sun stands highest long after twelve, as in Alaska, [sunset] can lie over 24, after midnight, and elsewhere [sunrise]
 * under 0: so a clock that goes from 0 to 24 is held against them only through [near]. After midnight the light of the new day stands in for the evening
 * of the old one, which ended a few minutes earlier or later. Not [seen]: it stays under the edge of the land, and noon is no more than a dawn. Not [ends]: it does not set,
 * and [sunrise] and [sunset] are no hours of any clock but only say how flat its way is.
 */
internal class DayLight(val sunrise: Double, val sunset: Double, val seen: Boolean = true, val ends: Boolean = true) {
    init {
        require(sunrise < sunset) { "$sunrise to $sunset is no day" }
    }

    /** When the sun stands highest. */
    val noon: Double get() = (sunrise + sunset) / 2

    /** The same [clock] within twelve hours of [noon]: half past midnight is 24.5 for a sun that sets at 24.8. Whole days alone are added, so an hour of an ordinary day stays what it is to the last bit. */
    fun near(clock: Double): Double = if (clock < noon - 12) clock + 24 else if (clock >= noon + 12) clock - 24 else clock

    companion object {
        /** A day on which the sun does not set, and one on which it does not rise; it stands highest at [noon]. */
        fun always(noon: Double) = DayLight(noon - 15, noon + 15, ends = false)
        fun never(noon: Double) = DayLight(noon - 1, noon + 1, seen = false)

        val ALWAYS = always(12.0)
        val NEVER = never(12.0)
    }
}

/**
 * The moon of one night. It is told with the day on which that night begins, so [from] and [to] go from 12, noon, to 36, the next noon. [age] is 0 at new
 * moon, .5 when it is full.
 */
internal class MoonNight(val age: Double, val from: Double, val to: Double)

/**
 * The hours the press prints, however they were found: this and the moment are all that it is told about weather. [start] is the clock of
 * hour 0. [days] and [nights] begin with the day on which hour 0 lies; the last one goes on. No nights: the moon of the city's
 * own drawing. [temperatures], hour and degrees Fahrenheit, change nothing in the picture; they are for the number over it.
 * [gone] is how much of hour 0 is over, 0 to 1: people keep to whole hours, but a sky at five minutes to six must not be that of five.
 * [until] is the first hour of which nothing is told any more, [day] the day of the year of hour 0, 1 to 366: the strip of hours ends with the one
 * and has the leaves of the other.
 * [story] is there only with the hours of a city's own example: its fronts, clouds and windows go by these hours. A forecast has none.
 * [dressed] says of an hour of the page whether its day is kept there as a holiday: whoever makes the hours knows the date and the rules of the days, the press knows neither.
 */
internal class Hours(
    val start: Double, spells: List<Spell>, val days: List<DayLight>, val nights: List<MoonNight> = emptyList(), val temperatures: List<Pair<Double, Double>> = emptyList(),
    val gone: Double = 0.0, val until: Double = Double.POSITIVE_INFINITY, val day: Int? = null,
    val story: Story? = null,
    private val dressed: (Double) -> Boolean = { false },
) {
    val spells: List<Spell> = spells.sortedBy { it.from }

    init {
        require(start.isFinite() && start >= 0 && start < 24) { "clock $start" }
        require(spells.isNotEmpty() && spells.all { it.from.isFinite() }) { "no weather" }
        require(days.isNotEmpty()) { "no day" }
        require(gone in 0.0..1.0) { "$gone of an hour" }
        require(day == null || day in 1..366) { "day $day of the year" }
        require(temperatures.zipWithNext().all { (a, b) -> a.first < b.first }) { "temperatures go back" }
    }

    /** What a city has of [CityNumbers.dress] is worn at this hour. */
    fun isDressed(hour: Double): Boolean = dressed(hour)

    /** The same hours, kept where [by] says so. */
    fun keeping(by: (Double) -> Boolean) = Hours(start, spells, days, nights, temperatures, gone, until, day, story, by)

    fun clock(hour: Double): Double = ((hour + start) % 24 + 24) % 24

    /** The clock that sun and moon keep: at hour 0 that of the present minute, from hour 1 on the same as [clock]. */
    fun skyClock(hour: Double): Double = clock(hour + gone * clamp(1 - hour))

    private fun dayOf(hour: Double): Int = Math.floor((hour + start) / 24).toInt()

    fun light(hour: Double): DayLight = days[dayOf(hour).coerceIn(days.indices)]

    /** The night at [hour], which begins on the day before if it is before noon. */
    fun night(hour: Double): MoonNight? = if (nights.isEmpty()) null else nights[(dayOf(hour) - if (clock(hour) < 12) 1 else 0).coerceIn(nights.indices)]

    /** The air before ([side] 0) or behind (1) a front of weather, or as much of both as there is of each. */
    fun air(hour: Double, side: Int? = null): Air = Air.at(spells, hour, story?.fronts.orEmpty(), side)

    /** The weather whose name an hour has. */
    fun weather(hour: Double): Weather = spells[Air.spellAt(spells, hour, story?.fronts.orEmpty())].weather

    /** Softly from one told hour to the next, as the kit has it; null if none is told. */
    fun temperature(hour: Double): Double? {
        val i = temperatures.indexOfLast { it.first <= hour }
        val a = temperatures.getOrNull(i) ?: return temperatures.firstOrNull()?.second
        val b = temperatures.getOrNull(i + 1) ?: return a.second
        return mix(a.second, b.second, soft(a.first, b.first, hour))
    }

    companion object {
        /** From one entry an hour; hours of the same weather become one. */
        fun of(start: Double, hours: List<HourSky>, days: List<DayLight>, nights: List<MoonNight> = emptyList(), gone: Double = 0.0, day: Int? = null, dressed: (Double) -> Boolean = { false }): Hours {
            val spells = ArrayList<Spell>()
            var last: HourSky? = null
            hours.forEachIndexed { i, h ->
                val l = last
                if (l == null || l.weather != h.weather || l.amount != h.amount || l.wind != h.wind || l.smoke != h.smoke) spells += Spell(i.toDouble(), h.weather, h.amount, h.wind, h.smoke)
                last = h
            }
            return Hours(start, spells, days, nights, hours.mapIndexedNotNull { i, h -> h.temperature?.let { i.toDouble() to it } }, gone, hours.size.toDouble(), day, dressed = dressed)
        }

        /** The weather of a name; an unknown one is a grey sky, for that says least. */
        fun weather(name: String?): Weather = Weather.entries.find { it.name.equals(name, ignoreCase = true) } ?: Weather.Overcast
    }
}
