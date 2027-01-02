package zone.disinfo.wx.city.press

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/** Who comes, where the hours are not those of the city's own example. */
internal enum class Company {
    /** The story of the pack, hour by hour: right only for [CityNumbers.example]. */
    Story,
    /**
     * Those the city names for this weather and this hour of the clock. A person of the story belongs to the hours of the sample days (rowers to a dry
     * afternoon), so in a real forecast they would row through snow.
     */
    Weather,
}

/** Somebody at one moment, [CAST.at] of the kit. */
internal class Actor(val figure: Int, val x: Double, val y: Double, val pose: Int, /** From 1, the farthest. */ val flat: Int, val flip: Boolean, val bend: Double, val soft: Boolean, val plant: Boolean, val moves: Boolean, /** 1 as they are drawn. */ val size: Double = 1.0, /** See [Person]; null for a plant. */ val person: Person? = null) {
    /** On a page of so many dp. */
    fun isShown(wide: Double) = person == null || wide >= person.wide
}

/**
 * Who is there. Whoever walks goes on in whole steps of the pose, so feet do not slip. Trees sway with two slow waves; a boat glides on while the
 * finger rests, round a lane that is longer than the page.
 */
internal class CityCast(private val numbers: CityNumbers) {
    private val flatOf = numbers.flats.withIndex().associate { it.value.name to it.index }
    private val figureOf = numbers.figures.withIndex().associate { it.value.name to it.index }

    /** The way of a walk: how far each of its corners is from the start. */
    private val ways: Map<Person, DoubleArray> = (numbers.story.people + numbers.dress?.people.orEmpty()).filter { it.walk != null }.associateWith { p ->
        val w = p.walk!!
        DoubleArray(w.size).also { d -> for (k in 1 until w.size) d[k] = d[k - 1] + hypot(w[k][0] - w[k - 1][0], w[k][1] - w[k - 1][1]) }
    }
    private val windows = CityWindows(numbers)

    /** The dress, if it is worn at this [hour]. Only a forecast has days that are kept, never the city's own example. */
    private fun worn(hours: Hours, hour: Double, weather: Weather?): Worn? = numbers.dress?.takeIf { weather != null && hours.isDressed(hour) }

    private fun flat(name: String): Int = flatOf[name] ?: numbers.flats.lastIndex

    /** The weather and the clock by which people of a chosen weather come; null: those of the story do. */
    private fun byWeather(weather: Weather, wish: Wish?, company: Company): Weather? = if (wish != null) wish.weather else if (company == Company.Weather) weather else null

    /** [warmth] is null where nobody tells it, neither the hours nor the [Wish]. */
    private fun Person.isThere(hour: Double, clock: Double, weather: Weather?, warmth: Double?, wish: Wish?, lid: () -> Double): Boolean {
        // Somebody at home is there while that window is lit, and gone with its light.
        if (window != null) return (weather != null || hour >= from && hour <= to) && (windows.at(window, hour, clock, weather == null, lid = lid)?.on ?: 0.0) > 0
        if (weathers == null) return weather == null && hour >= from && hour <= to
        if (weather == null || weather !in weathers) return false
        // A weather that is only looked at is as warm as anybody likes, but for those who are dressed by the kit's own rule.
        if (warm != null && (wish == null || warmth != null) && !warm.holds(warmth ?: UNTOLD) || temp != null && !temp.holds(warmth ?: MILD)) return false
        val c = if (from <= to || clock >= from) clock else clock + 24
        return c >= from && c <= if (to < from) to + 24 else to
    }

    private fun ClosedFloatingPointRange<Double>.holds(warmth: Double) = warmth >= start && warmth < endInclusive

    /** Who is there at [hour] while nothing moves. [asUsual]: on a day that nobody keeps. */
    fun at(hours: Hours, hour: Double, company: Company, asUsual: Boolean = false): List<Actor> = at(hours, hour, hours.clock(hour), hours.air(hour), null, company, 0.0, false, 0.0, asUsual)

    fun at(hours: Hours, hour: Double, clock: Double, air: Air, wish: Wish?, company: Company, step: Double, moving: Boolean, slide: Double, asUsual: Boolean = false): List<Actor> {
        val out = ArrayList<Actor>()
        val weather = byWeather(weatherAt(hours, hour), wish, company)
        val worn = if (asUsual) null else worn(hours, hour, weather)
        val lull = 1 - exp(-air.wind / 22)
        val lee = if (numbers.city.windFromRight) -1 else 1
        numbers.figures.forEachIndexed { i, f ->
            val p = f.plant ?: return@forEachIndexed
            if (worn?.isGone(f.name) == true) return@forEachIndexed
            val j = flat(f.on)
            val gust = sin(step * .21 + p.x * .05) * .5 + sin(step * .13 + p.x * .11) * .5
            val bend = p.sway * p.size * (.02 * (if (moving) gust else 0.0) + lee * .11 * lull * (1 + if (moving) .35 * gust else 0.0))
            out += Actor(i, p.x + numbers.flats[j].slide[0] * slide, p.y + numbers.flats[j].slide[1] * slide, 0, j + 1, p.flip, bend, soft = false, plant = true, moves = p.sway != 0.0)
        }
        val warmth = if (wish == null) warmth(hours, hour) else wish.temperature
        fun come(p: Person) {
            val i = figureOf[p.who] ?: return
            if (!p.isThere(hour, clock, weather, warmth, wish) { air.lid }) return
            val f = numbers.figures[i]
            val j = flat(p.on)
            var x: Double
            val y: Double
            var pose: Int
            var flip = p.flip
            var size = p.size
            val walk = p.walk
            if (walk != null && p.sizes != null) {
                val s = growing(p, walk, p.sizes, if (f.step > 0) f.step else 4.0, share(p, hour, clock))
                x = s.x
                y = s.y
                size = s.size
                pose = s.steps % f.poses
                flip = s.right
            } else if (walk != null) {
                val d = ways.getValue(p)
                val way = d.last()
                val r = share(p, hour, clock)
                val pace = if (f.step > 0) f.step else 4.0
                val n = floor(r * way / pace).toInt()
                val gone = n * pace
                var k = 1
                while (k < walk.size - 1 && gone > d[k]) k++
                val t = (gone - d[k - 1]) / (d[k] - d[k - 1]).let { if (it == 0.0) 1.0 else it }
                x = mix(walk[k - 1][0], walk[k][0], t)
                y = mix(walk[k - 1][1], walk[k][1], t)
                pose = n % f.poses
                flip = walk[k][0] > walk[k - 1][0]
            } else {
                x = p.at!![0]
                y = p.at[1]
                pose = p.poses?.let { it[if (moving) (floor(step / p.beat) % it.size).toInt() else 0] } ?: p.pose
            }
            if (p.glide != 0.0 && step != 0.0) {
                val lane = p.laneTo - p.laneFrom
                x = ((x - p.laneFrom + p.glide * step) % lane + lane) % lane + p.laneFrom
            }
            out += Actor(i, x + numbers.flats[j].slide[0] * slide + (p.tall?.get(0) ?: 0.0) * (1 - slide), y + numbers.flats[j].slide[1] * slide + (p.tall?.get(1) ?: 0.0) * (1 - slide), pose % f.poses, j + 1, flip, 0.0, p.soft || p.window != null, plant = false, moves = p.glide != 0.0 || (p.poses?.distinct()?.size ?: 1) > 1, size = size, person = p)
        }
        for (p in numbers.story.people) if (worn?.sendsAway(p, clock) != true) come(p)
        worn?.people?.forEach(::come)
        out.sortWith { a, b -> if (a.flat != b.flat) a.flat - b.flat else a.y.compareTo(b.y) }
        return out
    }

    /** Which part of the way is done, 0 to 1. */
    private fun share(p: Person, hour: Double, clock: Double): Double {
        val r = if (p.weathers != null) ((clock - p.from) * 1.7 + .31) % 1 else (hour - p.from) / (p.to - p.from)
        return if (r < 0) r + 1 else r
    }

    private class Stand(val x: Double, val y: Double, val size: Double, val steps: Int, val right: Boolean)

    /** Away from us or towards us: a size at every corner of the way, and steps that grow and shrink with it, so that no foot slips. */
    private fun growing(p: Person, walk: List<DoubleArray>, sizes: DoubleArray, pace: Double, share: Double): Stand {
        val d = ways.getValue(p)
        val steps = DoubleArray(walk.size)
        for (k in 1 until walk.size) {
            val a = sizes[k - 1]
            val b = sizes[k]
            steps[k] = steps[k - 1] + (d[k] - d[k - 1]) / pace * if (abs(b - a) < 1e-4) 1 / a else ln(b / a) / (b - a)
        }
        val n = floor(share * steps.last())
        var k = 1
        while (k < walk.size - 1 && n > steps[k]) k++
        val a = sizes[k - 1]
        val b = sizes[k]
        val m = (n - steps[k - 1]) * pace / (d[k] - d[k - 1]).let { if (it == 0.0) 1.0 else it }
        val t = clamp(if (abs(b - a) < 1e-4) m * a else a * (exp(m * (b - a)) - 1) / (b - a))
        return Stand(mix(walk[k - 1][0], walk[k][0], t), mix(walk[k - 1][1], walk[k][1], t), mix(a, b, t), n.toInt(), walk[k][0] > walk[k - 1][0])
    }

    /** What [a] covers, in units. */
    fun box(a: Actor): DoubleArray {
        val f = numbers.figures[a.figure]
        val b = (f.each.getOrNull(a.pose) ?: f.box).let { b -> if (a.size == 1.0) b else DoubleArray(4) { b[it] * a.size } }
        return if (a.flip) doubleArrayOf(a.x - b[2], a.y + b[1], a.x - b[0], a.y + b[3]) else doubleArrayOf(a.x + b[0], a.y + b[1], a.x + b[2], a.y + b[3])
    }

    /**
     * How far each figure is from being needed, in hours, for those within [reach]; 0 is there now. Nobody looks past the ends of the forecast of
     * [last] hours. Of people that come with the weather or sit at a window it is known by quarters of an hour.
     */
    fun near(hours: Hours, hour: Double, wish: Wish?, company: Company, reach: Double, last: Double): Map<Int, Double> {
        val far = HashMap<Int, Double>()
        fun put(i: Int, d: Double) {
            if (d <= reach && d < (far[i] ?: Double.MAX_VALUE)) far[i] = d
        }
        numbers.figures.forEachIndexed { i, f -> if (f.plant != null) put(i, 0.0) }
        val told = wish == null && company == Company.Story
        /** Somebody of the city whom no dress sends away, or [ofTheDay] and that day is kept. */
        fun Person.comes(ofTheDay: Boolean, h: Double, clock: Double, weather: Weather?, warmth: Double?, wish: Wish?, lid: () -> Double): Boolean {
            val worn = worn(hours, h, weather)
            return (if (ofTheDay) worn != null else worn?.sendsAway(this, clock) != true) && isThere(h, clock, weather, warmth, wish, lid)
        }
        fun look(p: Person, ofTheDay: Boolean) {
            val i = figureOf[p.who] ?: return
            when {
                p.window == null && p.weathers == null -> if (told) put(i, if (hour < p.from) p.from - hour else if (hour > p.to) hour - p.to else 0.0)
                wish != null -> {
                    val lid = { Air.of(wish.weather, wish.amount, wish.wind).lid }
                    if (p.comes(ofTheDay, hour, wish.clock, wish.weather, wish.temperature, wish, lid)) put(i, 0.0)
                    else for (k in 1..(reach * 4).toInt()) for (d in doubleArrayOf(k / 4.0, -k / 4.0)) if (p.comes(ofTheDay, hour, (wish.clock + d + 24) % 24, wish.weather, wish.temperature, wish, lid)) put(i, k / 4.0)
                }
                told && p.weathers != null && p.window == null -> Unit
                else -> for (k in 0..(reach * 4).toInt()) for (d in doubleArrayOf(k / 4.0, -k / 4.0)) {
                    val h = hour + d
                    if (h == clamp(h, 0.0, max(last, hour)) && p.comes(ofTheDay, h, hours.clock(h), if (told) null else weatherAt(hours, h), warmth(hours, h), null) { hours.air(h).lid }) put(i, k / 4.0)
                }
            }
        }
        for (p in numbers.story.people) look(p, false)
        numbers.dress?.people?.forEach { look(it, true) }
        return far
    }

    companion object {
        private const val UNTOLD = 58.0
        /** The same for [Person.temp], as the kit has it. */
        const val MILD = 60.0
        /** People come and go at the half hour. */
        private const val HALF = .5

        /** How warm it is to them: as at the nearest whole hour, like their weather. Where nobody tells it they are dressed for a mild day. */
        private fun warmth(hours: Hours, hour: Double) = hours.temperature(floor(hour + HALF))

        /** The weather that people have at [hour]. */
        fun weatherAt(hours: Hours, hour: Double): Weather = weatherAt(hours.spells, hour, hours.story?.fronts.orEmpty())

        /**
         * That of the nearest whole hour. The sky begins to change earlier ([Hours.weather]), for clouds come before rain. A change that one of the [fronts] brings is seen on its
         * way, so they have it with the sky, as soon as it begins.
         */
        fun weatherAt(spells: List<Spell>, hour: Double, fronts: List<FrontFacts> = emptyList()): Weather = spells[Air.spellAt(spells, hour, fronts, HALF)].weather
    }
}
