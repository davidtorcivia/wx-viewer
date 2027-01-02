package zone.disinfo.wx.sheet

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import zone.disinfo.wx.city.press.Air
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish
import zone.disinfo.wx.city.press.clamp
import zone.disinfo.wx.city.press.mix

/**
 * From the hours of the page to the hour a sheet is told, chapter 4 of FORMAT.md. Which picture an hour is, and how much falls in it, [SheetChoice] says, as it does for a single print; so words, strip and
 * picture speak of one weather. Between two whole hours everything goes straight from the one to the other: that is the way from picture to picture. Only the sun and the moon go by their own hour.
 *
 * A storm, and white ground, are there or not there at a whole hour. Some lands bring them over the page with an edge, and an edge that stood still in the middle of the page would be no weather.
 *
 * [lat] is asked for nothing but the height of the sun. [dress] says of any hour of the axis whether a day is kept in it; who knows the days answers, nobody here does. Never under a chosen weather, which is of no day.
 */
internal class SheetHours(private val hours: Hours, private val lat: Double, private val dress: (Double) -> Boolean = { false }) {
    /** One whole hour. */
    private class Told(
        val cloud: Double, val storm: Double, val rain: Double, val snow: Double, val white: Double, val fog: Double, val wind: Double, val wet: Double, val degrees: Double, val smoke: Double = 0.0,
    )

    private val last = if (hours.until.isInfinite()) MOST else hours.until.toInt().coerceIn(1, MOST) - 1

    private val told: List<Told> by lazy {
        val airs = List(last + 1) { hours.air(it.toDouble()) }
        val skies = airs.mapIndexed { i, a -> HourSky(a.weather, a.has[a.weather] ?: .6, a.wind, hours.temperature(i.toDouble())) }
        var isWhite = false
        val asked = airs.mapIndexed { i, a ->
            // Under a closed sky nobody says that snow still lies. It does so until it has thawed, or until an open sky is told without it.
            isWhite = when (a.weather) {
                Weather.Snow, Weather.Snowy, Weather.Ice -> true
                Weather.Clear, Weather.Few -> false
                else -> isWhite && (a.lie >= LIES || (skies[i].temperature ?: 99.0) <= FROST)
            }
            // Leaves and the bare picture are matters of the month here, and the sun has its own number: so neither is asked.
            ToldHour(skies[i], null, cover(skies[i]), if (isWhite) 1.0 else 0.0)
        }
        SheetChoice.hours(asked, emptySet()).mapIndexed { i, look -> told(look, skies[i], asked[i].cloud ?: 0.0, airs[i]) }
    }

    private fun told(look: SheetLook, sky: HourSky, cover: Double, air: Air) = Told(
        // Some cloud is a clear day with a little grey in it; a closed sky is grey throughout.
        if (sky.weather in FALLS) 1.0 else if (look.picture == SheetPicture.Grey) maxOf(.8, cover) else if (look.picture == SheetPicture.Snow || look.picture == SheetPicture.Fog) cover else cover * OPEN,
        if (sky.weather == Weather.Thunder || sky.weather == Weather.Rain && sky.amount >= HEAVY) 1.0 else 0.0,
        if (look.fall == SheetFall.Rain) look.strength.toDouble() else 0.0,
        if (look.fall == SheetFall.Snow) look.strength.toDouble() else 0.0,
        if (look.picture == SheetPicture.Snow) 1.0 else 0.0,
        if (look.picture == SheetPicture.Fog) maxOf(air.fog, air.smoke) else 0.0,
        // A storm bends the trees also where nobody has told of a wind.
        if (sky.weather == Weather.Thunder) maxOf(STORM_WIND, look.wind.toDouble()) else look.wind.toDouble(),
        clamp(air.wet), sky.temperature ?: MILD, clamp(air.smoke),
    )

    /** How much of the sky is closed: SkyRule has put it into the amount, each weather with its own measure. */
    private fun cover(sky: HourSky): Double = when (sky.weather) {
        Weather.Clear, Weather.Few -> sky.amount
        Weather.Overcast -> .5 + .5 * sky.amount
        Weather.Wind, Weather.Snowy -> .3
        Weather.Heat -> .1
        Weather.Fog, Weather.Smoke -> .6
        else -> 1.0
    }

    /* ---------------------------------------------------------------- the storm's course */

    /** From when to when a storm has the page: it takes it past the middle of its coming, and has gone a little before the middle of its going. The first may have begun before the first hour. */
    private val storms: List<ClosedFloatingPointRange<Double>> by lazy {
        val out = ArrayList<ClosedFloatingPointRange<Double>>()
        var from = if (told[0].storm > TAKES) -1.0 else null
        for (i in 0 until last) {
            val a = told[i].storm
            val b = told[i + 1].storm
            if (from == null && b > a && b > TAKES) from = i + (TAKES - a) / (b - a)
            else if (from != null && b < a && b < LEAVES) {
                out += from..(i + (a - LEAVES) / (a - b))
                from = null
            }
        }
        if (from != null) out += from..Double.MAX_VALUE
        out
    }

    /* ---------------------------------------------------------------- any hour */

    /** Of any [hour] of the axis; under a chosen weather, [wish], that weather by its own clock. */
    fun state(hour: Float, wish: Wish? = null): SheetState {
        val h = hour.toDouble().coerceIn(0.0, last.toDouble())
        val clock = wish?.clock ?: hours.clock(h)
        val sky = wish?.clock ?: hours.skyClock(h)
        val sun = hours.light(h)
        val at = sun.near(sky)
        val noon = wrapped(sky - (sun.sunrise + sun.sunset) / 2)
        val date = day(h)
        // The lands know the months of the north.
        val month = (month(date) + if (lat < 0) 6 else 0).let { if (it > 12) it - 12 else it }
        val i = minOf(floor(h).toInt(), last)
        val t = h - i
        val a = if (wish == null) told[i] else wished(wish)
        val b = if (wish == null) told[minOf(i + 1, last)] else a
        fun of(what: (Told) -> Double) = mix(what(a), what(b), t).toFloat()
        val storm = if (wish != null) null else storms.firstOrNull { h in it }
        val isStorm = storm != null || wish != null && a.storm > 0
        return SheetState(
            height(noon, date).toFloat(), noon < 0, if (sun.seen && at in sun.sunrise..sun.sunset) ((at - sun.sunrise) / (sun.sunset - sun.sunrise)).toFloat() else null, moon(h, sky),
            of { it.cloud }, of { it.storm }, of { it.rain }, of { it.snow }, 0f, of { it.white }, of { it.fog }, of { it.wind }, month, clock.toFloat(), of { it.degrees },
            stormGoes = b.storm < a.storm, whiteGoes = b.white < a.white, wet = of { it.wet },
            since = if (storm != null) (h - storm.start).toFloat() else if (isStorm) 1f else null, noon = noon.toFloat(),
            after = if (isStorm) null else storms.lastOrNull { it.endInclusive < h && wish == null }?.let { h - it.endInclusive }?.takeIf { it < REMEMBERED }?.toFloat() ?: SheetState.NEVER,
            smoke = of { it.smoke }, dress = wish == null && dress(h),
        )
    }

    private fun wished(wish: Wish): Told {
        val air = Air.of(wish.weather, wish.amount, wish.wind)
        val sky = HourSky(wish.weather, wish.amount, air.wind)
        val cover = cover(sky)
        return told(checkNotNull(SheetChoice.hour(ToldHour(sky, null, cover), emptySet())), sky, cover, air)
    }

    private fun day(hour: Double): Int = (((hours.day ?: SOLSTICE) - 1 + floor((hour + hours.start) / 24).toInt()) % 366 + 366) % 366 + 1

    private fun month(day: Int): Int = FIRST.indexOfLast { day >= it } + 1

    /** The sun's height in degrees, [noon] hours from the middle of its day: the formula of the library, by which its lights are named. */
    private fun height(noon: Double, day: Int): Double {
        val r = PI / 180
        val tilt = -23.44 * cos(2 * PI * (day + 10) / 365) * r
        return asin((sin(lat * r) * sin(tilt) + cos(lat * r) * cos(tilt) * cos(noon * 15 * r)).coerceIn(-1.0, 1.0)) / r
    }

    private fun moon(hour: Double, clock: Double): MoonAt? {
        val night = hours.night(hour) ?: return null
        val at = if (clock < 12) clock + 24 else clock
        if (at < night.from || at > night.to) return null
        return MoonAt(((at - night.from) / (night.to - night.from)).toFloat(), ((1 - cos(2 * PI * night.age)) / 2).toFloat(), night.age.toFloat())
    }

    private companion object {
        /** So many hours an axis without an end is looked at. */
        const val MOST = 400
        val FALLS = setOf(Weather.Thunder, Weather.Rain, Weather.Drizzle, Weather.Snow, Weather.Ice)
        /** So much of a rain is told as a storm: half an inch in two hours. */
        const val HEAVY = .9
        const val STORM_WIND = .8
        const val OPEN = .6
        const val MILD = 60.0
        const val FROST = 34.0
        /** The least [Air.lie] that still counts as snow on the ground. */
        const val LIES = .2
        const val TAKES = .44
        const val LEAVES = .7
        const val REMEMBERED = 12
        const val SOLSTICE = 172
        val FIRST = intArrayOf(1, 32, 60, 91, 121, 152, 182, 213, 244, 274, 305, 335)

        fun wrapped(hours: Double) = ((hours + 12) % 24 + 24) % 24 - 12
    }
}
