package zone.disinfo.wx.map.words

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import zone.disinfo.wx.data.ClockFormat

/** The clock on the wall of the place the map speaks about, not of the phone. */
data class PlaceClock(
    val zone: ZoneId,
    val format: ClockFormat = ClockFormat.H12,
    val phoneZone: ZoneId = zone,
) {
    fun at(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone)

    /** 8:40, 08:40, noon, midnight: as it stands on the map and in the headline. */
    fun short(ms: Long): String {
        val t = at(ms)
        return when {
            format == ClockFormat.H24 -> t.format(H24)
            t.minute == 0 && t.hour == 12 -> "noon"
            t.minute == 0 && t.hour == 0 -> "midnight"
            else -> t.format(H12)
        }
    }

    /** 8:40 AM, 08:40, and the name of the zone where the phone lives by another. */
    fun full(ms: Long): String {
        val t = at(ms)
        val clock = t.format(if (format == ClockFormat.H24) H24 else H12_FULL)
        val elsewhere = phoneZone.rules.getOffset(t.toInstant()) != t.offset
        return if (elsewhere) "$clock ${t.format(ZONE)}" else clock
    }

    /** Whole [minutes] of the local clock, so that half hours stay half hours in every zone. */
    fun ceil(ms: Long, minutes: Int): Long {
        val step = minutes * MINUTE
        val shift = zone.rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds * 1000L
        return -Math.floorDiv(-(ms + shift), step) * step - shift
    }

    fun floor(ms: Long, minutes: Int): Long {
        val step = minutes * MINUTE
        val shift = zone.rules.getOffset(Instant.ofEpochMilli(ms)).totalSeconds * 1000L
        return Math.floorDiv(ms + shift, step) * step - shift
    }

    companion object {
        const val MINUTE = 60_000L
        private val H12 = DateTimeFormatter.ofPattern("h:mm", Locale.US)
        private val H12_FULL = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        private val H24 = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        private val ZONE = DateTimeFormatter.ofPattern("zzz", Locale.US)
    }
}
