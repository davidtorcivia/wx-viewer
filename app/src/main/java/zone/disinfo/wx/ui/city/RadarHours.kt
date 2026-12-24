package zone.disinfo.wx.ui.city

import kotlin.math.pow
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainMinute
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.Storm
import zone.disinfo.wx.data.StormState
import zone.disinfo.wx.data.WET_RATE_MMH
import zone.disinfo.wx.data.WeatherHour

private const val HOUR = 3_600_000L
private const val MINUTE = 60_000L

/**
 * The first hours of a forecast after the radar has looked over them: about rain in the next two hours it knows better than any model, and it is what the
 * page of Radar shows.
 *
 * - Now is wet when something falls at this minute, and a later hour when something falls for a third of it.
 * - An hour of which the radar knows less than half, and a minute of which it says nothing, leave the forecast as it is.
 * - Dry under the radar is dry, but not in a snowstorm that is on: radar sees little of the snow in the mountains.
 */
internal class RadarHours(
    val hours: List<WeatherHour?>,
    /** So many of the first hours are as the radar has them. */
    val seen: Int = 0,
    /** By the number of an hour whose weather is another than that of the hour before: the minute at which it changes. */
    val turns: Map<Int, Long> = emptyMap(),
    /** A shower in what is left of the present hour, and which has not begun. */
    val shower: Shower? = null,
) {
    internal class Shower(val from: Long, val snow: Boolean)

    companion object {
        /** [hours] begin at [origin], one an hour. */
        fun of(hours: List<WeatherHour?>, nowcast: RainNowcast?, storm: Storm?, origin: Long, now: Long): RadarHours {
            val minutes = nowcast?.freshMinutes(now).orEmpty()
            if (nowcast == null || minutes.isEmpty()) return RadarHours(hours)
            fun rate(m: RainMinute): Double? = if (nowcast.hasTypedRates) m.rateMmH else m.dbz?.let { if (it < 20) 0.0 else (10.0.pow(it / 10) / 200).pow(1 / 1.6) }
            val spells = spells(minutes.filter { (rate(it) ?: 0.0) >= WET_RATE_MMH }.map { it.timeMillis }, now)
            val snowing = storm != null && storm.state != StormState.OVER && storm.mostlySnow
            var seen = 0
            val out = hours.mapIndexed { i, h ->
                val from = maxOf(origin + i * HOUR, now)
                val to = origin + (i + 1) * HOUR
                val mine = minutes.filter { it.timeMillis + MINUTE > from && it.timeMillis < to }
                val known = mine.filter { rate(it) != null }
                if (h == null || i > seen || known.size * MINUTE * 2 < to - from) return@mapIndexed h
                val wet = if (i == 0) spells.any { now in it } else spells.sumOf { (minOf(it.last, to) - maxOf(it.first, from)).coerceAtLeast(0) } * 3 >= to - from
                if (!wet && snowing) return@mapIndexed h
                seen = i + 1
                if (wet) wet(h, known, ::rate) else h.copy(precipIn = 0.0, snowIn = 0.0, snowy = false, reflectivityDbz = null)
            }
            val strike = nowcast.lightning?.takeIf { it.recent && (it.km ?: 99.0) <= 16 && now - it.timeMillis < 15 * MINUTE } != null
            val all = if (strike && seen > 0 && (out[0]?.precipIn ?: 0.0) > 0) listOf(out[0]?.copy(thunder = 100.0)) + out.drop(1) else out
            return RadarHours(all, seen, turns(all, spells, seen, origin, now, nowcast.coverageEndsAt), spells.firstOrNull { it.first > now }?.takeIf { it.first < origin + HOUR }?.let { s ->
                Shower(round(s.first).coerceAtMost(origin + HOUR - 300_000), minutes.first { it.timeMillis >= s.first }.run { kind?.isSnow ?: (snow == true) })
            })
        }

        /** Rain of less than five minutes is none, and a pause of less than ten is none. */
        private fun spells(wet: List<Long>, now: Long): List<LongRange> {
            val all = ArrayList<LongRange>()
            for (t in wet) {
                val last = all.lastOrNull()
                if (last != null && t - last.last < 10 * MINUTE) all[all.lastIndex] = last.first..t + MINUTE else all += t..t + MINUTE
            }
            return all.filter { it.last - it.first >= 5 * MINUTE || now in it }
        }

        private fun wet(h: WeatherHour, known: List<RainMinute>, rate: (RainMinute) -> Double?): WeatherHour {
            val falling = known.filter { (rate(it) ?: 0.0) >= WET_RATE_MMH }
            val inches = (falling.mapNotNull(rate).average().takeIf { it.isFinite() } ?: WET_RATE_MMH) / 25.4
            val kind = falling.mapNotNull { m -> m.kind?.takeIf { it != PrecipKind.UNKNOWN } ?: m.snow?.let { if (it) PrecipKind.SNOW else PrecipKind.RAIN } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val frozen = kind == PrecipKind.SLEET || kind == PrecipKind.FREEZING_RAIN
            return h.copy(
                precipIn = maxOf(inches, .01),
                snowIn = when {
                    kind == null -> h.snowIn
                    kind.isSnow -> inches * if (kind == PrecipKind.SNOW) 10 else 5
                    else -> 0.0
                },
                snowy = if (kind == null) h.snowy else kind.isSnow,
                reflectivityDbz = falling.mapNotNull { it.dbz }.maxOrNull(),
                text = if (frozen) kind?.label else null,
            )
        }

        private fun turns(hours: List<WeatherHour?>, spells: List<LongRange>, seen: Int, origin: Long, now: Long, end: Long): Map<Int, Long> {
            fun wet(i: Int) = (hours[i]?.precipIn ?: 0.0) > 0
            return (1 until minOf(seen + 1, hours.size)).filter { hours[it] != null && wet(it) != wet(it - 1) }.mapNotNull { i ->
                val hour = origin + i * HOUR
                val at = if (wet(i)) spells.map { it.first }.filter { it > now } else spells.map { it.last }.filter { it < end - MINUTE }
                at.filter { it > hour - HOUR && it < hour + HOUR }.minByOrNull { kotlin.math.abs(it - hour) }?.let { i to round(it) }
            }.toMap()
        }

        /** Nobody's watch and no radar is better than five minutes. */
        private fun round(time: Long) = (time + 150_000) / 300_000 * 300_000
    }
}
