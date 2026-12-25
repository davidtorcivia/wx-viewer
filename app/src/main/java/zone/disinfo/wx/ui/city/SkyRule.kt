package zone.disinfo.wx.ui.city

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour
import zone.disinfo.wx.ui.feelsLike
import zone.disinfo.wx.ui.wetHour

/**
 * From a forecast to the weather that the press prints and the words speak of: there is only this one, so that they cannot disagree.
 *
 * An hour by itself, the first that is true, dearest first. A value that is missing decides nothing.
 * 1. Something falls: the limit is that of the whole app ([wetHour]), so that this page, the radar's hours and the widget speak of the same rain.
 *    - Snow where the forecast calls it so. Its flag is wrong over 40 degrees: that melts on the way.
 *    - Ice: not snow, and freezing at the ground. The hours do not tell freezing rain from sleet; only the radar does.
 *    - Thunder: the chance is told for six hours and ten miles around, so by itself it has to be better than even. A strong echo needs less, and one of 50 dBZ
 *      is a storm without being told.
 *    - Drizzle under .02 inches, for a hundredth is the least that the forecast can say. The rest is rain.
 * 2. Fog: air as good as full of water (within a degree) and hardly moving; or full to half a degree under a closed cover, which is how it comes in from the
 *    sea, wind or not. One such hour alone is a dawn with dew, not fog.
 * 3. Wind: 22 miles an hour or gusts of 36, where people lean and flags stand. Not under a closed cover: the press prints this weather with an open sky, and
 *    bends its trees by the wind of the hour in every weather.
 * 4. Heat, by day and with the sun out: 95 degrees, or an air that feels like 100.
 * 5. Clouds: under 12 percent clear, from 70 on closed. Models throw this number about from hour to hour, so it is the mean of three hours, the middle one twice. An hour of
 *    rain is not counted: its cover came with the rain.
 *
 * Then the hours look at their neighbours, for a picture that flickers says nothing:
 * - One dry hour in the rain stays in the rain, at its least; the words say "on and off" there. Not where the radar has spoken: that is seen from the window.
 * - An hour of drizzle in the rain is light rain; an hour of light rain in the drizzle is drizzle; one without lightning between two storms belongs to them.
 * - One hour of another dry weather between two of the same takes theirs, unless it is more than one step of cloud away.
 * - Snow that has fallen on this very axis lies until the warmth has eaten it. What lay before it nobody has told, so it is not there.
 */
internal object SkyRule {
    /** Where nobody has said anything: some cloud, the least of all weathers. */
    val UNKNOWN = HourSky(Weather.Few, .3)

    /** What comes down. */
    val FALLS = setOf(Weather.Drizzle, Weather.Rain, Weather.Thunder, Weather.Snow, Weather.Ice)
    private val CLOUDS = listOf(Weather.Clear, Weather.Few, Weather.Overcast)

    /** Kinds that only the radar names. The air at the ground may be a degree or two above freezing under them. */
    private val FROZEN = setOf(PrecipKind.SLEET.label, PrecipKind.FREEZING_RAIN.label)

    private const val CLEAR = 12.0
    const val CLOSED = 70.0

    fun windy(wind: Double?, gust: Double?) = (wind ?: 0.0) >= 22 || (gust ?: 0.0) >= 36

    /** [told] hour by hour, null where nothing is told; [night] in the same order. The radar has spoken of the first [seen] hours. */
    fun hours(told: List<WeatherHour?>, night: List<Boolean>, seen: Int = 0): List<HourSky?> {
        val clouds = told.indices.map { i -> cover(told, i) }
        val sky = told.indices.map { i -> told[i]?.let { alone(it, clouds[i], night[i]) } }.toMutableList()

        // Fog of one hour is none.
        for (i in sky.indices) if (sky[i] == Weather.Fog && sky.getOrNull(i - 1) != Weather.Fog && sky.getOrNull(i + 1) != Weather.Fog) sky[i] = cloud(clouds[i])
        for (i in 1 until sky.size - 1) {
            val before = sky[i - 1]
            val here = sky[i]
            val after = sky[i + 1]
            if (before == null || here == null || after == null || here == before && here == after) continue
            sky[i] = when {
                here !in FALLS && before in FALLS && after in FALLS -> if (i < seen) here else if (before == Weather.Thunder) after else before
                here in FALLS && before != after -> here
                here == Weather.Drizzle && before == Weather.Rain -> before
                here == Weather.Rain && before == Weather.Drizzle && (told[i]?.precipIn ?: 0.0) < .05 -> before
                (here == Weather.Rain || here == Weather.Drizzle) && before == Weather.Thunder && after == before -> before
                here !in FALLS && before !in FALLS && before == after && !(here in CLOUDS && before in CLOUDS && far(here, before)) -> before
                else -> here
            }
        }
        val deep = deep(told)
        return told.mapIndexed { i, h ->
            val weather = if (sky[i] in OPEN && deep[i] >= SHOWS) Weather.Snowy else sky[i]
            if (h == null || weather == null) null else HourSky(weather, if (weather == Weather.Fog) fog(sky, i) else amount(weather, h, clouds[i]), h.windMph, h.tempF)
        }
    }

    /** Fog goes as it does in the morning: thinner for its last two hours. */
    private fun fog(sky: List<Weather?>, i: Int): Double {
        fun ends(j: Int) = sky.getOrNull(j).let { it != null && it != Weather.Fog }
        return if (ends(i + 1)) .45 else if (ends(i + 2)) .7 else .85
    }

    private val OPEN = setOf(Weather.Clear, Weather.Few)

    private fun far(a: Weather, b: Weather) = kotlin.math.abs(CLOUDS.indexOf(a) - CLOUDS.indexOf(b)) > 1

    private fun alone(h: WeatherHour, cloud: Double?, night: Boolean): Weather {
        val temperature = h.tempF
        if (wetHour(h)) return when {
            h.text in FROZEN && (temperature ?: 32.0) < 40 -> Weather.Ice
            h.snowy == true && (temperature ?: 0.0) < 40 -> Weather.Snow
            // Freezing, and of what kind it is nobody says: seldom anything but snow.
            h.snowy == null && temperature != null && temperature <= 32 -> Weather.Snow
            temperature != null && temperature <= 32 -> Weather.Ice
            (h.thunder ?: 0.0) >= 50 || (h.reflectivityDbz ?: 0.0) >= 50 || (h.thunder ?: 0.0) >= 30 && (h.reflectivityDbz ?: 0.0) >= 40 -> Weather.Thunder
            (h.precipIn ?: 0.0) < .02 -> Weather.Drizzle
            else -> Weather.Rain
        }
        val short = if (temperature != null && h.dewpointF != null) temperature - h.dewpointF else 99.0
        val wind = h.windMph
        return when {
            wind != null && (short <= 1 && wind <= 4 || short <= .5 && wind <= 15 && (cloud ?: 0.0) >= 90) -> Weather.Fog
            windy(wind, h.gustMph) && (cloud ?: 0.0) < CLOSED -> Weather.Wind
            !night && temperature != null && (cloud ?: 0.0) < 60 && (temperature >= 95 || (feelsLike(temperature, h.dewpointF, wind) ?: 0.0) >= 100) -> Weather.Heat
            else -> cloud(cloud)
        }
    }

    private fun cover(told: List<WeatherHour?>, i: Int): Double? {
        val here = told[i]?.cloud ?: return null
        val beside = listOf(i - 1, i + 1).mapNotNull { told.getOrNull(it)?.takeUnless(::wetHour)?.cloud }
        return (here * 2 + beside.sum()) / (2 + beside.size)
    }

    private fun cloud(percent: Double?): Weather = when {
        percent == null -> Weather.Few
        percent < CLEAR -> Weather.Clear
        percent < CLOSED -> Weather.Few
        else -> Weather.Overcast
    }

    /** How much of it, 0 to 1, in the measure of the press. */
    private fun amount(weather: Weather, h: WeatherHour, cloud: Double?): Double {
        val inches = h.precipIn ?: 0.0
        return when (weather) {
            Weather.Clear, Weather.Few -> (cloud ?: 30.0) / 100
            Weather.Overcast -> ((cloud ?: 85.0) - 50) / 50
            // The press rains with .3 + .7 of the amount, and that is the root of .32 inches an hour.
            Weather.Rain -> (sqrt(inches / .32) - .3) / .7
            Weather.Thunder -> .5 + inches
            Weather.Snow -> (h.snowIn ?: (inches * 10)) / .8
            Weather.Drizzle -> .3 + inches * 20
            Weather.Ice -> .4 + inches * 6
            Weather.Wind -> .5
            else -> .6
        }.coerceIn(0.0, 1.0)
    }

    /** Inches of new snow that show. */
    private const val SHOWS = .5

    /** How much of the snow that has fallen on the axis lies there, in inches. An hour of 40 degrees takes a quarter of an inch, rain twice that. */
    fun deep(told: List<WeatherHour?>): List<Double> {
        var deep = 0.0
        return told.map { h ->
            if (h != null) {
                if (h.snowy == true && wetHour(h)) deep += h.snowIn ?: 0.0
                deep = (deep - thaw(h.tempF) * if (h.snowy != true && wetHour(h)) 2 else 1).coerceAtLeast(0.0)
            }
            deep
        }
    }

    private fun thaw(temperature: Double?) = ((temperature ?: 32.0) - 34).coerceAtLeast(0.0) * .04

    /** The days after the hours, one after the other, with [deep] inches of snow on the ground before them: it lies on by the rule of the hours. */
    fun days(sums: List<WeatherDay>, deep: Double): List<HourSky> {
        var lies = deep
        return sums.map { d ->
            val sky = day(d)
            if (sky.weather == Weather.Snow) lies += d.snowIn ?: 0.0
            val high = d.highF ?: 32.0
            val low = minOf(d.lowF ?: high, high)
            // Warmth goes up and down between the two; half of its way is behind it when the print is made.
            val gone = (0 until 24).sumOf { thaw((high + low) / 2 + (high - low) / 2 * cos(PI * it / 12)) } * if (sky.weather == Weather.Rain) 2 else 1
            val noon = lies - gone / 2
            lies = (lies - gone).coerceAtLeast(0.0)
            if (sky.weather in OPEN && noon >= SHOWS) HourSky(Weather.Snowy, sky.amount, sky.wind, sky.temperature) else sky
        }
    }

    /**
     * A whole day, for its print at noon. Of a day only sums are told: something falls in the picture when that is more likely than not, and the kind is the
     * one the forecast names. Limits of clouds and wind are those of the hours.
     */
    fun day(d: WeatherDay): HourSky {
        val sure = (d.pop ?: 0.0) >= 50
        val wind = d.windMph
        val weather = when {
            sure && snow(d) -> Weather.Snow
            sure && d.precipType == "ice" -> Weather.Ice
            sure && (d.thunder ?: 0.0) >= 50 -> Weather.Thunder
            sure -> Weather.Rain
            windy(wind, d.gustMph) && (d.cloud ?: 0.0) < CLOSED -> Weather.Wind
            (d.highF ?: 0.0) >= 95 && (d.cloud ?: 0.0) < 60 -> Weather.Heat
            else -> cloud(d.cloud)
        }
        val amount = when (weather) {
            Weather.Clear, Weather.Few -> (d.cloud ?: 30.0) / 100
            Weather.Overcast -> ((d.cloud ?: 85.0) - 50) / 50
            Weather.Rain -> .4 + .6 * (d.precipIn ?: .3)
            Weather.Snow -> .3 + .1 * (d.snowIn ?: 2.0)
            else -> .6
        }
        return HourSky(weather, amount.coerceIn(0.0, 1.0), wind, d.highF)
    }

    /** Whether what falls on this day is snow: the forecast calls it that, or most of its water is. Ten inches of snow are one of water. */
    fun snow(d: WeatherDay) = d.precipType == "snow" || flakes(d) && (d.highF ?: 32.0) < 45 && (d.snowIn ?: 0.0) / 10 * 2 > (d.precipIn ?: 0.0)

    /** Whether some snow is forecast at all. */
    fun flakes(d: WeatherDay) = (d.snowIn ?: 0.0) >= .1
}
