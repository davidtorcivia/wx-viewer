package zone.disinfo.wx.ui.rooms

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.ENSEMBLE_HOUR
import zone.disinfo.wx.data.EnsembleData
import zone.disinfo.wx.data.EnsemblePoint
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.ui.PlumeParameter
import zone.disinfo.wx.ui.members
import zone.disinfo.wx.ui.niceTicks
import zone.disinfo.wx.ui.plumeTime

/** What the river of Plumes can show, in the order of its row. */
internal enum class Subject(val word: String, val of: PlumeParameter) {
    Temperature("Temperature", PlumeParameter.TEMPERATURE),
    Rain("Rain", PlumeParameter.PRECIPITATION),
    /** Only where some is forecast: see [snowAhead]. */
    Snow("Snow", PlumeParameter.SNOW),
    Wind("Wind", PlumeParameter.WIND),
    RainBy3("Rain by 3 hours", PlumeParameter.PRECIPITATION_3H);

    val isTotal get() = this == Rain || this == Snow
    val falls get() = isTotal || this == RainBy3

    /** The figures of [value], which is already in the reader's unit; a temperature gets its degree sign elsewhere. */
    fun figures(value: Double, units: DisplayUnits): String = when {
        !falls -> value.roundToInt().toString()
        this == Snow -> fixed(value, 1)
        units.precipitationUnit == PrecipitationUnit.MM -> if (value >= .95) value.roundToInt().toString() else fixed(value, 1)
        this == Rain && value >= .095 -> fixed(value, 1)
        else -> fixed(value, 2)
    }.let { if (it == "0.0" || it == "0.00") "0" else it }

    /** What stands small beside the figures; nothing after a degree sign. */
    fun unit(units: DisplayUnits) = if (this == Temperature) "" else of.unit(units)

    /** A value as it is said in a line. */
    fun says(value: Double, units: DisplayUnits) = figures(value, units) + if (this == Temperature) "°" else " ${unit(units)}"
}

private fun fixed(value: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", value)

/** Hours that the river runs at most. */
internal const val RIVER_HOURS = 54

/** One hour of the river, in the reader's unit: the estimate, the banks between which eight of ten runs lie, and the deep channel of the middle half. */
internal class RiverHour(val hour: Float, val value: Double, val low: Double, val channelLow: Double, val channelHigh: Double, val high: Double)

/** The runs of one [subject] from some hours before [now] on, as they are drawn. Hours are counted from [now]. */
internal class River(val subject: Subject, val now: Long, val hours: List<RiverHour>, val runs: List<List<Pair<Float, Double>>>, /** The last hour that is shown. */ val last: Int, val floor: Double, val top: Double, val ticks: List<Double>) {
    /** Null outside of the river. */
    fun at(hour: Float): RiverHour? {
        val i = hours.indexOfLast { it.hour <= hour + 1e-4f }
        val a = hours.getOrNull(i) ?: return null
        val b = hours.getOrNull(i + 1) ?: return a.takeIf { hour - it.hour < .01f }
        val t = ((hour - a.hour) / (b.hour - a.hour)).toDouble()
        fun mix(of: (RiverHour) -> Double) = of(a) + (of(b) - of(a)) * t
        return RiverHour(hour, mix { it.value }, mix { it.low }, mix { it.channelLow }, mix { it.channelHigh }, mix { it.high })
    }

    /** The hour that is told while nobody reads another one: the end of a total, the end of the wettest three hours, else now. */
    val rest: Int = when (subject) {
        Subject.Rain, Subject.Snow -> last
        Subject.RainBy3 -> hours.filter { it.hour in 0f..last.toFloat() }.maxByOrNull { it.value }?.hour?.roundToInt() ?: last
        else -> 0
    }

    /** The strongest wind and its hour, if it is not the one of now. */
    val peak: RiverHour? = if (subject != Subject.Wind) null else hours.filter { it.hour in 0f..last.toFloat() }.maxByOrNull { it.value }?.takeIf { it.hour >= 1 && it.value.roundToInt() > (at(0f)?.value?.roundToInt() ?: 0) }

    /** Nothing falls in any run. */
    val isDry = subject.falls && hours.all { it.high < DRY }

    companion object {
        private const val DRY = .005
        private const val BEFORE = 5f

        /** Null if [data] reaches no further than now. */
        fun of(data: EnsembleData, subject: Subject, units: DisplayUnits, now: Long): River? {
            val p = subject.of
            fun hour(time: Long) = ((time - now).toDouble() / ENSEMBLE_HOUR).toFloat()
            val mean = data.mean.sortedBy { it.timeMillis }
            val last = minOf(RIVER_HOURS, hour(mean.lastOrNull()?.timeMillis ?: return null).toInt())
            if (last < 3) return null
            // Some hours before now, so that the river comes in from the edge of the page.
            fun shown(points: List<EnsemblePoint>) = points.sortedBy { it.timeMillis }.let { all ->
                val from = all.indexOfLast { hour(it.timeMillis) <= -BEFORE }.coerceAtLeast(0)
                all.drop(from).filter { hour(it.timeMillis) <= last + 3 }
            }
            val hours = shown(mean).map { at ->
                fun u(v: Double?) = p.convert(v ?: at.value, units)
                val low = u(at.p10)
                val high = max(low, u(at.p90))
                RiverHour(hour(at.timeMillis), u(at.value), low, u(at.p25).coerceIn(low, high), u(at.p75).coerceIn(low, high), high)
            }
            if (hours.size < 2) return null
            val runs = data.members.map { run -> shown(run).map { hour(it.timeMillis) to p.convert(it.value, units) } }.filter { it.size > 1 }
            val seen = hours.flatMap { listOf(it.low, it.high) } + runs.flatten().map { it.second }
            val low = if (subject == Subject.Temperature) seen.min() else 0.0
            val high = max(seen.max(), low + LEAST.getValue(subject) * if (subject.falls) subject.of.convert(1.0, units) else 1.0)
            return River(subject, now, hours, runs, last, low, high, niceTicks(low, high, 3).filter { it in low..high })
        }

        /** So much the scale shows at least, or a breath of air would look like a storm. */
        private val LEAST = mapOf(Subject.Temperature to 12.0, Subject.Rain to .3, Subject.Snow to 1.0, Subject.Wind to 12.0, Subject.RainBy3 to .2)
    }
}

/** Whether any run lets a tenth of an inch of snow fall after [now]. Where none does, nothing speaks of snow, not even with a zero. */
internal fun EnsembleData.snowAhead(now: Long): Boolean {
    fun falls(points: List<EnsemblePoint>, of: (EnsemblePoint) -> Double?): Boolean {
        val (before, after) = points.sortedBy { it.timeMillis }.partition { it.timeMillis <= now }
        return (after.mapNotNull(of).maxOrNull() ?: return false) - (before.lastOrNull()?.let(of) ?: 0.0) >= .1
    }
    return falls(mean) { it.p90 } || series.values.any { run -> falls(run) { it.value } }
}

/** The day and hour that the big number belongs to, [hour] hours from [now]. */
internal fun riverWhen(subject: Subject, hour: Int, now: Long, units: DisplayUnits, zone: String): String {
    fun day(h: Int) = plumeTime(now + h * ENSEMBLE_HOUR, zone, "EEEE")
    fun clock(h: Int) = units.hourText(now + h * ENSEMBLE_HOUR, zone)
    return when {
        hour <= 0 -> "Now"
        subject.isTotal -> "By ${day(hour)}, ${clock(hour)}"
        subject == Subject.RainBy3 && hour >= 3 -> "${day(hour)}, ${clock(hour - 3)} to ${clock(hour)}"
        else -> "${day(hour)}, ${clock(hour)}"
    }
}

/** The hours with a word under the river: now, and every midnight and noon that is far enough from it. */
internal fun riverMarks(now: Long, last: Int, units: DisplayUnits, zone: String): List<Pair<Int, String>> = listOf(0 to "Now") + (6..last).mapNotNull { h ->
    val time = now + h * ENSEMBLE_HOUR
    when (plumeTime(time, zone, "H")) {
        "0" -> h to units.hourText(time, zone)
        "12" -> h to "${plumeTime(time, zone, "EEE")} noon"
        else -> null
    }
}

/** What stands in place of the river, or beside the number, about the runs themselves; null when all is well. */
internal fun riverState(hasStation: Boolean, hasForecast: Boolean, isLoaded: Boolean, building: Boolean, failed: Boolean, saved: String): String? = when {
    !hasStation -> if (hasForecast) "No station near this place" else "No station for this place yet"
    isLoaded -> saved.substringBefore(" · ").takeIf { it.isNotEmpty() }
    building -> "Preparing this run"
    failed -> "No forecast data"
    else -> "Loading the forecast"
}
