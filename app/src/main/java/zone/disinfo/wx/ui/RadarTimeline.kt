package zone.disinfo.wx.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Place

/** Positions along the frame rail, 0 to 1. The rail is spaced by frame, not by clock time. */
internal data class RadarTimeline(
    /** Everything after this is forecast. */
    val observedEnd: Float,
    /** Null when the frames do not reach the present, as with a delayed radar feed. */
    val now: Float?,
    val start: String,
    val end: String,
)

internal val RadarFrame.observed: Boolean
    get() = if (field != null) source == "rtma" else leadMinutes == 0

internal fun radarTimeline(
    frames: List<RadarFrame>,
    now: Long,
    zone: String,
    units: DisplayUnits,
): RadarTimeline? {
    if (frames.size < 2) return null
    val last = frames.lastIndex.toFloat()
    val first = frames.first().time
    val end = frames.last().time
    val present =
        if (now !in first..end) null
        else {
            val i = frames.indexOfLast { it.time <= now }.coerceIn(0, frames.lastIndex - 1)
            val step = (frames[i + 1].time - frames[i].time).coerceAtLeast(1)
            (i + (now - frames[i].time) / step.toFloat()) / last
        }
    val h24 = units.clockFormat == ClockFormat.H24
    val pattern =
        if (end - first > 86_400) if (h24) "EEE HH:mm" else "EEE h a"
        else if (h24) "HH:mm" else "h:mm a"
    val endLabel = radarTime(end, zone, pattern)
    return RadarTimeline(
        frames.indexOfLast { it.observed }.coerceAtLeast(0) / last,
        present?.coerceIn(0f, 1f),
        radarTime(first, zone, pattern),
        if (frames.last().observed) "Latest $endLabel" else endLabel,
    )
}

/** Whether a frame was measured or predicted. The lead is counted from [now], when given. */
internal fun radarFrameKind(frame: RadarFrame, now: Long? = null): String {
    if (frame.observed) return "OBSERVED"
    val minutes = if (now == null) 0 else ((frame.time - now) / 60.0).roundToInt()
    val lead =
        if (frame.field == null) "${minutes}m" else "${(minutes / 60.0).roundToInt()}h"
    return if (lead.startsWith("0") || lead.startsWith("-")) "FORECAST" else "FORECAST +$lead"
}

internal fun radarClock(
    time: Long,
    zone: String,
    units: DisplayUnits,
    weekday: Boolean = false,
): String {
    val clock = if (units.clockFormat == ClockFormat.H24) "HH:mm z" else "h:mm a z"
    return radarTime(time, zone, if (weekday) "EEE $clock" else clock)
}

private fun radarTime(time: Long, zone: String, pattern: String): String =
    DateTimeFormatter.ofPattern(pattern, Locale.US)
        .withZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault()))
        .format(Instant.ofEpochSecond(time))

/** True once the place has drifted more than about a fingertip from the middle of the map. */
internal fun radarAwayFrom(place: Place, lat: Double, lon: Double, zoom: Double): Boolean {
    val dpPerDegree = 512 * 2.0.pow(zoom) / 360
    val x = abs(lon - place.lon).let { minOf(it, 360 - it) }
    val y = (lat - place.lat) / cos(Math.toRadians(place.lat)).coerceAtLeast(.01)
    return hypot(x, y) * dpPerDegree > 48
}

internal fun radarRecenterLabel(place: Place): String =
    "Back to ${if (place.isCurrent) "your location" else place.name.substringBefore(',')}"
