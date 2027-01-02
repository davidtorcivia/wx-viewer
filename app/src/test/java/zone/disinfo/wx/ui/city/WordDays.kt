package zone.disinfo.wx.ui.city

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.Observation
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.Units
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour
import zone.disinfo.wx.data.WindUnit

/** A forecast by name, and who reads it when. */
internal class WordDay(val name: String, val place: Place, val now: Long, val forecast: Forecast, val nowcast: RainNowcast? = null, val units: DisplayUnits = Units.IMPERIAL) {
    val zone: ZoneId = ZoneId.of(forecast.timeZone)
    val story by lazy { pageStory(place, forecast, nowcast, emptyList(), units, now) }
}

/** Days as they come, each thought through: what the words of the page are read against, one after the other. */
internal object WordDays {
    private const val HOUR = 3_600_000L
    private val NY = ZoneId.of("America/New_York")
    private val LA = ZoneId.of("America/Los_Angeles")
    private val BOSTON = Place("bos", "Boston, MA", 42.355, -71.07)
    private val NEW_YORK = Place("nyc", "New York, NY", 40.7128, -74.006)
    private val ATLANTA = Place("atl", "Atlanta, GA", 33.75, -84.39)
    private val AUGUSTA = Place("aug", "Augusta, GA", 33.47, -81.97)
    private val ANGELES = Place("la", "Los Angeles, CA", 34.05, -118.24)
    private val MIAMI = Place("mia", "Miami, FL", 25.77, -80.19)
    private val SEATTLE = Place("sea", "Seattle, WA", 47.6, -122.33)
    private val METRIC = UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)

    /** So many hours alike. [dry]: how far the dew point lies under the temperature. */
    private class S(
        val hours: Int, val cloud: Int?, val wind: Int?, val rain: Double? = 0.0, val snow: Double = 0.0, val dry: Double = 12.0, val gust: Int? = wind?.let { (it * 1.5).roundToInt() },
        val thunder: Double? = null, val dbz: Double? = if ((rain ?: 0.0) > 0) 30.0 else -10.0,
    )

    /** Temperatures at some hours; between them it goes evenly. */
    private fun hours(now: Long, temperatures: List<Pair<Int, Double>>, vararg spells: S): List<WeatherHour> {
        val origin = now - Math.floorMod(now, HOUR)
        return spells.flatMap { s -> List(s.hours) { s } }.mapIndexed { i, s ->
            val a = temperatures.last { it.first <= i }
            val b = temperatures.firstOrNull { it.first > i } ?: a
            val t = if (a === b) a.second else a.second + (b.second - a.second) * (i - a.first) / (b.first - a.first)
            WeatherHour(
                origin + i * HOUR, t, t - s.dry, s.wind?.toDouble(), s.gust?.toDouble(), 200.0, s.cloud?.toDouble(), s.rain, s.snow, s.snow > 0, s.dbz, thunder = s.thunder,
            )
        }
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int, zone: ZoneId, minute: Int = 0) = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun d(low: Int?, high: Int?, cloud: Int?, pop: Int? = 5, rain: Double = 0.0, snow: Double = 0.0, wind: Int? = 8, type: String? = null, night: Int? = null, thunder: Int? = null) =
        WeatherDay("", high?.toDouble(), low?.toDouble(), pop?.toDouble(), rain, snow, wind?.toDouble(), wind?.times(1.5), cloud?.toDouble(), type, night?.toDouble(), thunder = thunder?.toDouble())

    private fun make(name: String, place: Place, zone: ZoneId, now: Long, hours: List<WeatherHour>, days: List<WeatherDay>, units: DisplayUnits = Units.IMPERIAL, nowcast: RainNowcast? = null, seen: Observation? = null): WordDay {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return WordDay(name, place, now, Forecast(seen, hours, days.mapIndexed { i, d -> d.copy(date = today.plusDays(i.toLong()).toString()) }, zone.id, fetchedAt = now), nowcast, units)
    }

    /** Two hours of radar, begun two minutes ago. [wet] in minutes from now. */
    fun radar(now: Long, wet: IntRange?, rate: Double = 3.0, kind: PrecipKind = PrecipKind.RAIN): RainNowcast {
        fun falls(i: Int) = wet != null && i - 2 in wet
        return RainNowcast(
            now - 120_000, 60, List(121) { if (falls(it)) 30.0 else -10.0 }, List(121) { falls(it) && kind.isSnow }, null, now, rateMmH = List(121) { if (falls(it)) rate else 0.0 },
            kinds = List(121) { if (falls(it)) kind else null }, hasTypedRates = true,
        )
    }

    private val FAIR = arrayOf(d(60, 75, 20), d(58, 74, 5), d(57, 70, 55), d(55, 66, 95), d(54, 68, 60, 40, .1), d(52, 65, 88, 85, .7, type = "rain"), d(50, 63, 30), d(49, 64, 8), d(51, 66, 75), d(52, 67, 30))

    private val summer = List(48) { it }.let {
        listOf(0 to 90.0, 3 to 94.0, 5 to 80.0, 8 to 75.0, 17 to 71.0, 26 to 95.0, 28 to 81.0, 41 to 71.0, 47 to 86.0)
    }

    val all: List<WordDay> by lazy {
        listOf(
            WordDay("Boston, the example of the web page", BostonDays.PLACE, BostonDays.NOW, BostonDays.FORECAST),
            at(2026, 7, 15, 13, NY).let { now ->
                make(
                    "Atlanta, July: storms late in the day, twice", ATLANTA, NY, now,
                    hours(now, summer, S(3, 35, 6, dry = 19.0, thunder = 20.0), S(1, 80, 9, dry = 18.0, thunder = 60.0), S(2, 100, 18, .55, dry = 4.0, gust = 41, thunder = 70.0, dbz = 52.0), S(1, 95, 8, .06, dry = 3.0, thunder = 60.0), S(3, 60, 5, dry = 4.0), S(8, 10, 2, dry = 3.0), S(9, 25, 5, dry = 18.0, thunder = 10.0), S(1, 85, 12, .2, dry = 9.0, thunder = 55.0), S(1, 90, 8, 0.0, dry = 6.0, thunder = 55.0), S(2, 100, 14, .3, dry = 4.0, thunder = 55.0), S(16, 40, 4, dry = 8.0)),
                    listOf(d(73, 94, 45, 60, .5, type = "rain", thunder = 65), d(72, 95, 40, 55, .4, type = "rain", thunder = 60), d(73, 93, 50, 45, .2, thunder = 50), d(73, 96, 20, 20), d(74, 97, 15, 10), d(74, 94, 50, 55, .6, type = "rain", thunder = 55), d(72, 90, 75, 70, 1.1, type = "rain"), d(70, 88, 40, 35, .1), d(70, 90, 20, 15), d(71, 92, 25, 20)),
                )
            },
            at(2026, 5, 12, 6, NY).let { now ->
                make(
                    "Boston, May: fog from the sea, drizzle", BOSTON, NY, now,
                    hours(now, listOf(0 to 48.0, 8 to 52.0, 14 to 49.0, 26 to 47.0, 33 to 58.0, 47 to 50.0), S(4, 100, 9, dry = .3), S(3, 100, 9, .01, dry = .3, dbz = 12.0), S(1, 100, 9, dry = .5), S(2, 100, 10, .01, dry = .5, dbz = 12.0), S(6, 100, 8, dry = 1.6), S(9, 100, 7, dry = .2), S(4, 85, 8, dry = 4.0), S(6, 50, 9, dry = 9.0), S(13, 15, 5, dry = 7.0)),
                    listOf(d(46, 52, 100, 60, .05, type = "rain"), d(47, 58, 85, 20), d(50, 64, 30)) + FAIR.drop(3),
                )
            },
            at(2026, 1, 24, 15, NY).let { now ->
                make(
                    "Boston, January: a nor'easter, snow, then rain, then snow", BOSTON, NY, now,
                    hours(now, listOf(0 to 29.0, 8 to 27.0, 14 to 31.0, 18 to 37.0, 22 to 38.0, 27 to 31.0, 36 to 22.0, 47 to 26.0), S(5, 90, 14, gust = 26), S(4, 100, 20, .04, .4, dry = 2.0, gust = 34), S(8, 100, 27, .12, 1.2, dry = 1.5, gust = 48), S(6, 100, 28, .16, dry = 1.5, gust = 52), S(4, 100, 24, .05, .5, dry = 2.0, gust = 40), S(5, 95, 18, dry = 5.0, gust = 30), S(16, 10, 12, dry = 9.0)),
                    listOf(d(27, 30, 95, 80, .4, 4.0, 20, "snow"), d(30, 38, 100, 98, 1.4, 5.0, 28, "snow"), d(20, 28, 15, 5, wind = 14), d(14, 27, 20), d(18, 34, 60, 35, .05, .4, type = "snow"), d(28, 39, 90, 70, .6, 1.0, type = "snow"), d(30, 40, 50), d(27, 38, 20), d(25, 37, 10), d(24, 36, 40)),
                )
            },
            at(2026, 2, 11, 17, NY).let { now ->
                make(
                    "Augusta, February: freezing rain in the night", AUGUSTA, NY, now,
                    hours(now, listOf(0 to 38.0, 5 to 33.0, 8 to 31.0, 15 to 31.0, 18 to 35.0, 23 to 40.0, 35 to 33.0, 47 to 52.0), S(5, 100, 7, dry = 9.0), S(2, 100, 7, .02, dry = 4.0), S(9, 100, 8, .06, dry = 1.0), S(4, 100, 7, .09, dry = 1.5), S(4, 95, 6, dry = 2.0), S(24, 12, 5)),
                    listOf(d(33, 47, 90, 30, .05, night = 5), d(31, 40, 100, 90, .9, type = "ice", night = 95), d(32, 52, 20, night = 20), d(35, 58, 10)) + FAIR.drop(4),
                )
            },
            at(2026, 10, 21, 10, LA).let { now ->
                make(
                    "Los Angeles, October: Santa Ana", ANGELES, LA, now,
                    hours(now, listOf(0 to 78.0, 4 to 91.0, 8 to 80.0, 19 to 62.0, 28 to 90.0, 42 to 60.0, 47 to 74.0), S(9, 2, 26, gust = 46, dry = 60.0), S(4, 0, 16, gust = 27, dry = 55.0), S(8, 0, 11, gust = 17, dry = 50.0), S(5, 0, 24, gust = 38, dry = 58.0), S(22, 3, 5, gust = 8, dry = 40.0)),
                    listOf(d(62, 91, 2, 0, wind = 26), d(62, 90, 2, 0, wind = 23), d(60, 84, 5, 0), d(58, 77, 30, 0), d(57, 72, 60, 5), d(56, 70, 75, 10), d(55, 70, 35, 5), d(56, 74, 10, 0), d(57, 78, 5, 0), d(58, 80, 0, 0)),
                )
            },
            at(2026, 3, 18, 9, NY).let { now ->
                val whole = hours(now, listOf(0 to 44.0, 6 to 55.0, 20 to 40.0, 30 to 57.0, 44 to 42.0, 47 to 45.0), S(8, 30, 9), S(4, 90, 9), S(5, 100, 11, .12, dry = 3.0), S(6, 95, 9), S(25, 20, 6))
                make(
                    "New York, March: a day with holes", NEW_YORK, NY, now,
                    whole.mapIndexedNotNull { i, h ->
                        when (i) {
                            3, 4, 22 -> null
                            in 6..7 -> h.copy(tempF = null)
                            in 25..28 -> h.copy(windMph = null, gustMph = null, dewpointF = null)
                            in 29..31 -> h.copy(cloud = null)
                            in 36..38 -> WeatherHour(h.timeMillis)
                            else -> h
                        }
                    },
                    listOf(d(40, 55, 50, 60, .5, type = "rain"), d(null, 57, null, null, wind = null), d(41, 58, null, 40), d(null, null, 20), d(40, 60, 30, null)),
                )
            },
            at(2026, 9, 3, 11, NY).let { now ->
                make(
                    "Boston, September: the hours end after 30", BOSTON, NY, now,
                    hours(now, listOf(0 to 68.0, 4 to 74.0, 18 to 58.0, 28 to 76.0, 29 to 76.0), S(9, 8, 8), S(6, 20, 5), S(8, 45, 7), S(5, 90, 12), S(2, 100, 14, .08, dry = 4.0)),
                    listOf(d(58, 74, 15), d(58, 76, 60, 60, .4, type = "rain", night = 5), d(60, 70, 85, 80, .9, type = "rain", night = 85)) + FAIR.drop(3),
                )
            },
            at(2026, 3, 7, 16, NY).let { now ->
                make(
                    "New York, March: the clocks go forward", NEW_YORK, NY, now,
                    hours(now, listOf(0 to 52.0, 14 to 38.0, 23 to 55.0, 38 to 41.0, 47 to 58.0), S(6, 5, 10), S(5, 60, 6), S(4, 3, 3), S(12, 12, 14), S(8, 80, 12), S(13, 40, 9)), listOf(d(38, 53, 10), d(38, 55, 25), d(41, 58, 55)) + FAIR.drop(3),
                )
            },
            at(2026, 12, 27, 8, ZoneId.of("Pacific/Honolulu")).let { now ->
                make(
                    "Honolulu, December, read in Boston", Place("hnl", "Honolulu, HI", 21.31, -157.86), ZoneId.of("Pacific/Honolulu"), now,
                    hours(now, listOf(0 to 73.0, 5 to 81.0, 20 to 70.0, 29 to 82.0, 44 to 71.0, 47 to 76.0), S(4, 30, 14), S(1, 60, 16, .03, dry = 6.0), S(5, 40, 16), S(1, 60, 14, .02, dry = 6.0), S(3, 40, 12), S(1, 70, 12, .04, dry = 6.0), S(33, 25, 13)),
                    listOf(d(69, 81, 35, 40, .1, wind = 15), d(70, 82, 25, 20, wind = 14)) + FAIR.drop(2),
                )
            },
            at(2026, 4, 25, 12, NY).let { now ->
                make(
                    "Boston, April: a station that has no values", BOSTON, NY, now, hours(now, listOf(0 to 57.0, 3 to 60.0, 17 to 41.0, 27 to 63.0, 41 to 46.0, 47 to 58.0), S(20, 3, 15), S(28, 8, 14)),
                    listOf(d(43, 60, 5, wind = 15), d(41, 63, 8, wind = 15)) + FAIR.drop(2), seen = Observation(now - 20 * 60_000),
                )
            },
            at(2026, 9, 30, 8, NY).let { now ->
                fun row(values: String) = values.split(',').map(String::toDouble)
                val t = row("60,62,63,65,66,67,67,67,68,68,66,65,64,64,65,64,64,64,65,65,64,64,64,64,64,66,67,68,68,70,71,71,72,71,70,69,68,68,68,68,67,67,67,66,66,66,65,65,66,67,69,70")
                val dew = row("56,57,58,59,59,61,61,62,63,64,63,63,62,62,63,62,63,63,63,62,62,62,62,62,62,63,64,65,66,67,68,68,68,68,69,68,67,67,68,67,67,66,65,65,64,64,64,64,64,64,65,66")
                val wind = row("4,3,4,3,2,4,6,7,5,6,7,7,7,7,8,7,7,7,7,7,7,6,6,5,5,6,6,7,6,7,8,8,7,7,6,6,6,6,5,5,6,5,7,8,7,7,7,9,9,8,8,8")
                val gust = row("8,6,6,7,6,6,6,8,6,7,10,10,11,13,14,14,13,13,14,15,13,13,12,9,10,11,13,11,9,9,10,11,9,9,8,8,10,11,9,9,10,12,13,14,14,13,16,20,21,20,18,17")
                val cloud = row("0,5,49,10,8,16,18,57,33,5,29,41,100,73,100,99,100,100,100,92,100,100,100,100,79,72,100,93,88,97,14,32,67,75,70,94,21,26,76,29,49,74,53,100,83,58,68,100,100,100,99,100")
                val dbz = row("-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-17,-13,-19,-13,-4,-10,-5,6,9,14,12,9,-20,0,-6,-16,-16,-19,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-20,-17,-20,-20,-20,-20")
                make(
                    "New York, 30 September 2026, as the server sent it", NEW_YORK, NY, now + 3 * HOUR + 20 * 60_000,
                    t.indices.map { WeatherHour(now + it * HOUR, t[it], dew[it], wind[it], gust[it], 200.0, cloud[it], 0.0, 0.0, false, dbz[it]) },
                    listOf(d(null, 75, 63, 0, wind = 7), d(66, 76, 64, 5, night = 0), d(69, 81, 50, 11, wind = 12, night = 3), d(63, 72, 32, 3, wind = 13, night = 29), d(59, 69, 46, 29, .09, wind = 10, type = "rain", night = 5), d(60, 70, 36, 6, wind = 14, night = 23), d(51, 62, 9, 0, wind = 15, night = 0), d(49, 63, 13, 0, night = 0), d(54, 68, 40, 5, wind = 9, night = 1), d(57, 68, 37, 14, .04, wind = 10, type = "rain", night = 11)),
                    seen = Observation(now + 3 * HOUR, 67.65, 56.37, 4.5, 10.36, 306.0, 24.34),
                )
            },
            at(2026, 6, 9, 14, NY, 45).let { now ->
                make(
                    "New York, June: the radar sees rain in 35 minutes, the forecast none", NEW_YORK, NY, now, hours(now, listOf(0 to 77.0, 14 to 64.0, 25 to 80.0, 47 to 72.0), S(6, 60, 9), S(42, 30, 7)),
                    listOf(d(65, 78, 50, 30), d(64, 80, 30)) + FAIR.drop(2), nowcast = radar(now, 35..88, 8.5),
                )
            },
            at(2026, 6, 9, 14, NY, 10).let { now ->
                make(
                    "New York, June: a shower that ends in 25 minutes; the forecast rains on", NEW_YORK, NY, now, hours(now, listOf(0 to 70.0, 14 to 64.0, 25 to 80.0, 47 to 72.0), S(3, 90, 9, .12), S(45, 30, 7)),
                    listOf(d(65, 78, 50, 60, .2, type = "rain"), d(64, 80, 30)) + FAIR.drop(2), nowcast = radar(now, -2..24),
                )
            },
            at(2026, 8, 2, 9, LA).let { now ->
                make(
                    "Phoenix, August: heat", Place("phx", "Phoenix, AZ", 33.45, -112.07), ZoneId.of("America/Phoenix"), now,
                    hours(now, listOf(0 to 96.0, 7 to 114.0, 20 to 88.0, 31 to 112.0, 45 to 87.0, 47 to 95.0), S(20, 5, 6, dry = 55.0), S(14, 15, 7, dry = 50.0), S(14, 40, 9, dry = 40.0)),
                    listOf(d(88, 114, 5, 0), d(87, 112, 20, 5), d(86, 108, 45, 30, .05, thunder = 45), d(85, 106, 30, 10), d(85, 109, 5, 0)),
                )
            },
            at(2026, 1, 19, 19, ZoneId.of("America/Chicago")).let { now ->
                make(
                    "Minneapolis, January: clear and far below zero", Place("msp", "Minneapolis, MN", 44.98, -93.27), ZoneId.of("America/Chicago"), now,
                    hours(now, listOf(0 to -4.0, 12 to -17.0, 20 to -1.0, 36 to -9.0, 47 to 12.0), S(24, 0, 9, dry = 6.0), S(24, 50, 12, dry = 5.0)), listOf(d(-12, 1, 5, wind = 10), d(-17, -1, 10), d(-9, 14, 50), d(5, 22, 90, 60, .1, 1.5, type = "snow"), d(8, 20, 30)),
                )
            },
            at(2026, 8, 21, 7, NY).let { now ->
                make(
                    "Miami, August, metric: rain on and off", MIAMI, NY, now,
                    hours(now, listOf(0 to 80.0, 6 to 89.0, 16 to 80.0, 30 to 90.0, 47 to 82.0), S(4, 50, 8, dry = 8.0), S(1, 80, 10, .05, dry = 5.0), S(1, 80, 10, dry = 6.0), S(2, 90, 12, .1, dry = 4.0), S(1, 80, 10, dry = 6.0), S(1, 90, 12, .35, dry = 4.0), S(6, 60, 9, dry = 6.0), S(16, 45, 8, dry = 7.0), S(3, 95, 14, .2, dry = 4.0, thunder = 65.0), S(13, 40, 7, dry = 6.0)),
                    listOf(d(79, 89, 60, 70, .5, type = "rain"), d(80, 90, 50, 65, .6, type = "rain", thunder = 60)) + FAIR.drop(2), METRIC,
                )
            },
            at(2026, 11, 14, 10, LA).let { now ->
                make(
                    "Seattle, November: two days of rain without an end", SEATTLE, LA, now,
                    hours(now, listOf(0 to 48.0, 5 to 51.0, 20 to 45.0, 29 to 50.0, 47 to 46.0), S(4, 100, 9, .03, dry = 2.0), S(3, 100, 10, .01, dry = 2.0), S(9, 100, 14, .08, dry = 2.0), S(4, 100, 15, .32, dry = 1.5), S(28, 100, 12, .06, dry = 2.0)),
                    listOf(d(45, 51, 100, 95, .6, type = "rain", night = 90), d(45, 50, 100, 98, 1.8, type = "rain", night = 95), d(44, 49, 95, 85, .4, type = "rain", night = 95), d(42, 50, 80, 40, .1, night = 50)) + FAIR.drop(4),
                )
            },
            at(2026, 1, 6, 5, NY).let { now ->
                make(
                    "Boston, January, metric: new snow, then sun on it", BOSTON, NY, now,
                    hours(now, listOf(0 to 26.0, 9 to 30.0, 24 to 14.0, 32 to 25.0, 47 to 17.0), S(6, 100, 10, .05, .7, dry = 2.0), S(3, 80, 9, dry = 6.0), S(39, 6, 5, dry = 9.0)),
                    listOf(d(20, 30, 60, 90, .35, 4.0, type = "snow"), d(14, 25, 5), d(16, 30, 40)) + FAIR.drop(3).map { it.copy(highF = 35.0, lowF = 24.0, precipType = null) }, METRIC,
                )
            },
            at(2026, 12, 20, 12, ZoneId.of("America/Anchorage")).let { now ->
                make(
                    "Utqiagvik, December: no sun", Place("brw", "Utqiagvik, AK", 71.29, -156.79), ZoneId.of("America/Anchorage"), now,
                    hours(now, listOf(0 to -8.0, 24 to -14.0, 47 to -10.0), S(20, 10, 9, dry = 5.0), S(28, 60, 14, dry = 5.0)), listOf(d(-14, -8, 10), d(-15, -10, 60), d(-12, -6, 90, 40, .02, .3, type = "snow")),
                )
            },
            at(2026, 6, 21, 21, ZoneId.of("America/Anchorage")).let { now ->
                make(
                    "Fairbanks, June: the sun sets after midnight", Place("fai", "Fairbanks, AK", 64.84, -147.72), ZoneId.of("America/Anchorage"), now,
                    hours(now, listOf(0 to 74.0, 7 to 55.0, 19 to 78.0, 31 to 56.0, 43 to 80.0, 47 to 76.0), S(48, 3, 4, dry = 25.0)), listOf(d(54, 78, 5), d(55, 78, 5), d(56, 80, 10)) + FAIR.drop(3),
                )
            },
            at(2026, 11, 2, 21, NY).let { now ->
                make(
                    "Atlanta, November: a clear night, then haze and cloud", ATLANTA, NY, now,
                    hours(now, listOf(0 to 58.0, 9 to 44.0, 18 to 69.0, 33 to 50.0, 47 to 71.0), S(7, 2, 2), S(4, 5, 2, dry = .6), S(5, 30, 4), S(8, 78, 6), S(12, 55, 5), S(12, 10, 6)), listOf(d(48, 68, 5), d(44, 69, 50), d(50, 71, 25)) + FAIR.drop(3),
                )
            },
        )
    }

    /** Weather thrown together: nothing that a forecast can hold may break the page or make it lie. The same every time. */
    fun chance(seed: Int): WordDay {
        val r = java.util.Random(seed * 7919L + 13)
        val (place, zone) = listOf(BOSTON to NY, ATLANTA to NY, ANGELES to LA, SEATTLE to LA, MIAMI to NY, Place("anc", "Anchorage, AK", 61.2, -149.9) to ZoneId.of("America/Anchorage"))[r.nextInt(6)]
        val now = ZonedDateTime.of(LocalDate.of(2026, 1, 1).plusDays(r.nextInt(365).toLong()), java.time.LocalTime.of(r.nextInt(24), r.nextInt(60)), zone).toInstant().toEpochMilli()
        val many = if (r.nextInt(4) == 0) r.nextInt(49) else 52
        var t = r.nextInt(100) - 5.0
        var cloud = r.nextInt(101).toDouble()
        var wind = r.nextInt(20).toDouble()
        var rain = 0.0
        val holes = r.nextInt(3) == 0
        fun hole() = holes && r.nextInt(9) == 0
        val hours = List(many) { i ->
            t = (t + r.nextGaussian() * 1.6).coerceIn(-30.0, 118.0)
            cloud = (cloud + r.nextGaussian() * 25).coerceIn(0.0, 100.0)
            wind = (wind + r.nextGaussian() * 3).coerceIn(0.0, 55.0)
            rain = if (r.nextInt(6) == 0) r.nextInt(50) / 100.0 else if (r.nextInt(3) == 0) 0.0 else rain
            val short = if (r.nextInt(5) == 0) .3 else r.nextInt(25).toDouble()
            val snowy = rain > 0 && t < 34 && r.nextInt(5) > 0
            WeatherHour(
                now - Math.floorMod(now, HOUR) + i * HOUR, t.takeUnless { hole() }, (t - short).takeUnless { hole() }, wind.takeUnless { hole() }, (wind * (1.2 + r.nextDouble())).takeUnless { hole() }, 100.0, cloud.takeUnless { hole() },
                rain.takeUnless { hole() }, if (snowy) rain * 10 else 0.0, snowy.takeUnless { hole() }, (if (rain > 0) 15 + rain * 70 else -10.0).takeUnless { hole() }, thunder = if (t > 60) r.nextInt(80).toDouble() else null,
            )
        }.filterNot { holes && r.nextInt(12) == 0 }
        val days = List(r.nextInt(11)) {
            val low = r.nextInt(80) - 10
            d(low, low + r.nextInt(25), r.nextInt(101), r.nextInt(101), r.nextInt(150) / 100.0, if (low < 25 && r.nextBoolean()) r.nextInt(80) / 10.0 else 0.0, r.nextInt(35), if (low < 25) "snow" else "rain", r.nextInt(101), r.nextInt(80))
        }
        val units = listOf(Units.IMPERIAL, Units.IMPERIAL, METRIC, UnitPreferences(windUnit = WindUnit.KNOTS))[r.nextInt(4)]
        val from = r.nextInt(130) - 10
        val nowcast = if (r.nextInt(3) == 0) radar(now, (from..from + r.nextInt(90)).takeIf { r.nextInt(3) > 0 }, 1.0 + r.nextInt(12), if (t > 38) PrecipKind.RAIN else PrecipKind.entries[r.nextInt(5)]) else null
        return make("chance $seed", place, zone, now, hours, days, units, nowcast)
    }
}
