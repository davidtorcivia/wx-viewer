package zone.disinfo.wx.data

import org.json.JSONArray
import org.json.JSONObject

/** The calibrated half of `/api/forecast`: ranges, odds, hazards and the storm under way. Inches, epoch ms. */
data class ValueRange(val low: Double, val high: Double)

/** Where half and eight in ten outcomes land around an hour's best estimate. */
data class HourSpread(val p10: Double?, val p25: Double?, val p75: Double?, val p90: Double?)

/** Chances run 0..1 and only rise: each is the chance of at least [inches] by that time. */
data class AmountChance(val inches: Double, val by: List<Double>) {
    val final: Double
        get() = by.last()
}

data class AmountOdds(
    val chances: List<AmountChance>,
    val lowIn: Double,
    val middleIn: Double,
    val highIn: Double,
)

data class PrecipitationOdds(
    val fromMillis: Long,
    val timesMillis: List<Long>,
    /** Includes melted snow. */
    val rain: AmountOdds?,
    val snow: AmountOdds?,
) {
    val endMillis: Long
        get() = timesMillis.last()
}

data class ChanceWindow(
    val startMillis: Long,
    val endMillis: Long,
    val chance: Double,
    /** The Storm Prediction Center's 15% contour or higher. */
    val elevated: Boolean = false,
)

data class GustOdds(val startMillis: Long, val over40: Double?, val over50: Double?)

data class Hazards(
    val thunder: List<ChanceWindow> = emptyList(),
    val hail: List<ChanceWindow> = emptyList(),
    val damagingWind: List<ChanceWindow> = emptyList(),
    val gusts: List<GustOdds> = emptyList(),
    /** NOAA's own chance; not calibrated by the server, so it is worded and never given as a number. */
    val ice: List<ChanceWindow> = emptyList(),
    val turnsToSnowAt: Long? = null,
    /** The high of the day before the first daily row, to tell a freeze from a cold spell. */
    val highBeforeF: Double? = null,
)

enum class StormState {
    SOON,
    ON,
    OVER,
}

data class Storm(
    val timeMillis: Long,
    val state: StormState,
    val soFarIn: Double,
    val toComeLowIn: Double,
    val toComeIn: Double,
    val toComeHighIn: Double,
    val startsFrom: Long? = null,
    val startsBy: Long? = null,
    val endsFrom: Long? = null,
    val endsBy: Long? = null,
    val heaviestAt: Long? = null,
    val heaviestNow: Boolean = false,
    val snowSoFar: ValueRange? = null,
    val snowTotal: ValueRange? = null,
    val mostlySnow: Boolean = false,
)

data class Lightning(
    val timeMillis: Long,
    val km: Double?,
    val bearing: Double?,
    /** Struck in the last five minutes, rather than the last thirty. */
    val recent: Boolean,
    val approaching: Boolean,
    /** Percent, within ten miles. */
    val chance30: Double,
    val chance60: Double,
)

data class AirReading(val aqi: Int, val site: String, val km: Double?)

data class AirQuality(val aqi: Int, val fineParticles: Boolean, val main: AirReading)

data class PollenDay(val date: String, val tree: Int?, val grass: Int?, val weed: Int?, val plants: List<String>)

data class AirReport(val air: AirQuality?, val pollen: List<PollenDay>, /** When the server said it. */ val fetchedAt: Long = 0)

internal object OutlookParser {
    private fun time(value: Double?): Long? =
        value?.takeIf { it > 0 && it < 253_402_300_800.0 }?.let { (it * 1000).toLong() }

    fun range(row: JSONObject, key: String): ValueRange? {
        val pair = row.optJSONArray(key) ?: return null
        val low = pair.number(0) ?: return null
        val high = pair.number(1) ?: return null
        return ValueRange(low, high).takeIf { low <= high }
    }

    internal class SpreadArrays(
        private val p10: JSONArray?,
        private val p25: JSONArray?,
        private val p75: JSONArray?,
        private val p90: JSONArray?,
    ) {
        fun at(index: Int): HourSpread? {
            val lo = p10.number(index) ?: return null
            val hi = p90.number(index) ?: return null
            return HourSpread(lo, p25.number(index), p75.number(index), hi)
        }
    }

    fun spreadArrays(hourly: JSONObject, name: String): SpreadArrays? {
        val rows = hourly.optJSONObject("range")?.optJSONObject(name) ?: return null
        return SpreadArrays(
            rows.optJSONArray("p10"),
            rows.optJSONArray("p25"),
            rows.optJSONArray("p75"),
            rows.optJSONArray("p90"),
        )
    }

    fun spread(hourly: JSONObject, name: String, index: Int): HourSpread? =
        spreadArrays(hourly, name)?.at(index)

    fun odds(root: JSONObject): PrecipitationOdds? {
        val odds = root.optJSONObject("odds") ?: return null
        val from = time(odds.number("from")) ?: return null
        val times = odds.optJSONArray("times") ?: return null
        val at = (0 until times.length()).map { time(times.number(it)) ?: return null }
        if (at.isEmpty()) return null
        return PrecipitationOdds(from, at, amounts(odds, "rain", at.size), amounts(odds, "snow", at.size))
            .takeIf { it.rain != null || it.snow != null }
    }

    private fun amounts(odds: JSONObject, kind: String, size: Int): AmountOdds? {
        val part = odds.optJSONObject(kind) ?: return null
        val chance = part.optJSONObject("chance") ?: return null
        val range = part.optJSONArray("range") ?: return null
        val rows =
            chance.keys().asSequence().mapNotNull { key ->
                val inches = key.toDoubleOrNull() ?: return@mapNotNull null
                val by = chance.optJSONArray(key)?.takeIf { it.length() == size } ?: return@mapNotNull null
                AmountChance(inches, (0 until size).map { by.number(it) ?: return@mapNotNull null })
            }
        return AmountOdds(
            rows.sortedBy { it.inches }.toList().ifEmpty { return null },
            range.number(0) ?: return null,
            range.number(1) ?: return null,
            range.number(2) ?: return null,
        )
    }

    fun hazards(root: JSONObject): Hazards? {
        val every = root.optJSONObject("everyday") ?: return null
        fun windows(rows: JSONArray?, key: String) =
            rows.objects().mapNotNull {
                ChanceWindow(
                    time(it.number("start")) ?: return@mapNotNull null,
                    time(it.number("end")) ?: return@mapNotNull null,
                    (it.number(key) ?: return@mapNotNull null) / 100,
                    (it.number("level") ?: 0.0) >= 15,
                )
            }
        val severe = every.optJSONArray("severe").objects().groupBy { it.string("hazard") }
        fun hazard(name: String) = windows(severe[name]?.let(::JSONArray), "chance")
        return Hazards(
            windows(every.optJSONArray("thunder"), "chance"),
            hazard("hail"),
            hazard("wind"),
            every.optJSONArray("gusts").objects().mapNotNull {
                val chance = it.optJSONObject("chance") ?: return@mapNotNull null
                GustOdds(time(it.number("start")) ?: return@mapNotNull null, chance.number("40"), chance.number("50"))
            },
            windows(every.optJSONArray("ice"), "pct"),
            time(every.number("to_snow")),
            every.number("hi_before"),
        )
    }

    fun storm(root: JSONObject): Storm? {
        val storm = root.optJSONObject("storm") ?: return null
        val state =
            when (storm.string("state")) {
                "soon" -> StormState.SOON
                "on" -> StormState.ON
                "over" -> StormState.OVER
                else -> return null
            }
        val come = storm.optJSONArray("come")
        val snow = storm.optJSONObject("snow")
        fun at(key: String, index: Int) = time(storm.optJSONArray(key).number(index))
        return Storm(
            timeMillis = time(storm.number("time")) ?: return null,
            state = state,
            soFarIn = storm.number("so") ?: return null,
            toComeLowIn = come.number(0) ?: return null,
            toComeIn = come.number(1) ?: return null,
            toComeHighIn = come.number(2) ?: return null,
            startsFrom = at("starts", 0),
            startsBy = at("starts", 1),
            endsFrom = at("ends", 0),
            endsBy = at("ends", 1),
            heaviestAt = time(storm.number("heavy")),
            heaviestNow = storm.string("heavy") == "now",
            snowSoFar = snow?.let { range(it, "so") },
            snowTotal = snow?.let { range(it, "total") },
            mostlySnow = snow?.booleanOrNull("mostly") == true,
        )
    }

    fun lightning(root: JSONObject): Lightning? {
        val strike = root.optJSONObject("lightning") ?: return null
        return Lightning(
            time(strike.number("time")) ?: return null,
            strike.number("km"),
            strike.number("bearing"),
            strike.booleanOrNull("recent") == true,
            strike.booleanOrNull("coming") == true,
            strike.number("p30") ?: 0.0,
            strike.number("p60") ?: 0.0,
        )
    }

    fun air(body: String, fetchedAt: Long = 0): AirReport {
        val root = JSONObject(body)
        val air = root.optJSONObject("air")
        val main = air?.string("main")
        val reading =
            main?.let { air.optJSONObject(it) }?.let {
                AirReading((it.number("aqi") ?: return@let null).toInt(), it.string("site").orEmpty(), it.number("km"))
            }
        return AirReport(
            reading?.let { AirQuality(it.aqi, main == "pm25", it) },
            root.optJSONArray("pollen").objects().mapNotNull { day ->
                val plants = day.optJSONArray("plants")
                PollenDay(
                    day.string("date") ?: return@mapNotNull null,
                    day.number("tree")?.toInt(),
                    day.number("grass")?.toInt(),
                    day.number("weed")?.toInt(),
                    (0 until (plants?.length() ?: 0)).mapNotNull { plants?.opt(it) as? String },
                )
            },
            fetchedAt,
        )
    }
}
