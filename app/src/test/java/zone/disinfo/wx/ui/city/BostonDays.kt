package zone.disinfo.wx.ui.city

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.Observation
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour

/**
 * The days that Boston's web page is drawn with, as a server would send them: an October Wednesday, 2 PM, with the sun up at 7:01 AM and down at 5:58 PM;
 * rain from 8 PM to 2 AM, fog from 5 to 10 in the morning. The page of the app must say of them what that page says.
 */
internal object BostonDays {
    val PLACE = Place("boston", "Boston, MA", 42.355, -71.07)
    val ZONE: ZoneId = ZoneId.of("America/New_York")
    private val START: ZonedDateTime = ZonedDateTime.of(2023, 10, 18, 14, 0, 0, 0, ZONE)
    val NOW = START.toInstant().toEpochMilli()

    private class Spell(val hours: Int, val cloud: Double, val wind: Double, val gust: Double, val rain: Double = 0.0, val fog: Boolean = false)

    private val spells = listOf(
        Spell(3, 22.0, 7.0, 11.0), Spell(3, 1.0, 5.0, 8.0), Spell(6, 100.0, 12.0, 18.0, rain = .24), Spell(3, 2.0, 5.0, 8.0), Spell(5, 0.0, 2.0, 3.0, fog = true),
        Spell(4, 1.0, 5.0, 8.0), Spell(4, 28.0, 7.0, 11.0), Spell(13, 1.0, 5.0, 8.0), Spell(7, 23.0, 7.0, 11.0),
    )

    val TEMPERATURES = listOf(
        59, 59, 59, 58, 57, 55, 52, 51, 50, 49, 48, 47, 46, 45, 45, 46, 46, 46, 46, 47, 49, 52, 55, 57, 58, 58, 57, 57, 56, 54, 53, 52, 51, 49, 48, 48, 47, 47, 47, 48, 50, 52, 54, 55, 57, 59, 60, 60,
    )

    private val hours = spells.flatMap { s -> List(s.hours) { s } }.mapIndexed { i, s ->
        val temperature = TEMPERATURES[i].toDouble()
        WeatherHour(
            NOW + i * 3_600_000L, tempF = temperature, dewpointF = if (s.fog) temperature else temperature - 10, windMph = s.wind, gustMph = s.gust, cloud = s.cloud, precipIn = s.rain,
            snowIn = 0.0, snowy = false, reflectivityDbz = if (s.rain > 0) 32.0 else 0.0, thunder = 0.0,
        )
    }

    private fun day(i: Int, low: Int, high: Int, cloud: Double, chance: Double = 5.0, rain: Double = 0.0, wind: Double = 7.0) = WeatherDay(
        LocalDate.of(2023, 10, 18).plusDays(i.toLong()).toString(), high.toDouble(), low.toDouble(), pop = chance, precipIn = rain, snowIn = 0.0, windMph = wind, gustMph = wind * 1.5, cloud = cloud,
    )

    val FORECAST = Forecast(
        Observation(NOW, 59.0, 49.0, 7.0, 11.0, cloud = 22.0), hours,
        listOf(
            day(0, 49, 59, 30.0, 80.0, 1.0), day(1, 45, 58, 10.0, 80.0, .5), day(2, 47, 60, 23.0), day(3, 46, 65, 2.0), day(4, 51, 61, 100.0, 80.0, 1.9, 12.0),
            day(5, 49, 59, 75.0), day(6, 45, 63, 2.0), day(7, 47, 62, 19.0, wind = 29.0), day(8, 48, 64, 28.0), day(9, 46, 59, 20.0, wind = 2.0),
        ),
        timeZone = ZONE.id, fetchedAt = NOW,
    )
}
