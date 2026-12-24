package zone.disinfo.wx.ui.city

import kotlin.math.sqrt
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour

/**
 * From a forecast to the weather that the press prints. The rule, dearest first: what falls, then storm, fog, wind and heat, then the clouds. A value that is
 * missing decides nothing.
 */
internal object SkyRule {
    /** Where nobody has said anything: some cloud, the least of all weathers. */
    val UNKNOWN = HourSky(Weather.Few, .3)
    private const val WET_IN = .01
    private const val WET_DBZ = 20.0

    fun hour(h: WeatherHour): HourSky {
        val inches = h.precipIn ?: 0.0
        val wet = inches >= WET_IN || (h.reflectivityDbz ?: 0.0) >= WET_DBZ
        val temperature = h.tempF
        val gust = h.gustMph ?: 0.0
        fun sky(weather: Weather, amount: Double) = HourSky(weather, amount.coerceIn(0.0, 1.0), h.windMph, temperature)
        return when {
            wet && h.snowy == true -> sky(Weather.Snow, (h.snowIn ?: .3) / .8)
            wet && temperature != null && temperature <= 32 -> sky(Weather.Ice, .6)
            wet && (h.thunder ?: 0.0) >= 50 -> sky(Weather.Thunder, .7)
            wet && inches < .02 -> sky(Weather.Drizzle, .5)
            // The press rains with .3 + .7 of the amount, and that is the root of .32 inches an hour.
            wet -> sky(Weather.Rain, (sqrt(inches / .32) - .3) / .7)
            temperature != null && h.dewpointF != null && temperature - h.dewpointF <= 1 && (h.windMph ?: 9.0) <= 4 -> sky(Weather.Fog, .8)
            (h.windMph ?: 0.0) >= 25 || gust >= 38 -> sky(Weather.Wind, .5)
            temperature != null && temperature >= 95 -> sky(Weather.Heat, .6)
            else -> sky(cloud(h.cloud), if ((h.cloud ?: 30.0) < 70) (h.cloud ?: 30.0) / 100 else .7)
        }
    }

    fun day(d: WeatherDay): HourSky = HourSky(
        when {
            (d.pop ?: 0.0) >= 50 && (d.snowIn ?: 0.0) > .1 -> Weather.Snow
            (d.pop ?: 0.0) >= 50 -> Weather.Rain
            (d.windMph ?: 0.0) >= 22 -> Weather.Wind
            else -> cloud(d.cloud)
        },
        .6, d.windMph,
    )

    private fun cloud(percent: Double?): Weather = when {
        percent == null -> Weather.Few
        percent < 12 -> Weather.Clear
        percent < 70 -> Weather.Few
        else -> Weather.Overcast
    }
}
