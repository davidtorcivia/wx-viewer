package zone.disinfo.wx.ui.land

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlin.math.abs

private const val HOUR = 3_600_000L

/**
 * The only owner of "which moment" the Weather page speaks about.
 *
 * It keeps the moment a person picked, never a place on the land: that depends on the screen and
 * on when the land was laid out. What can be shown of it is asked anew from each forecast, so an
 * answer that is still being built does not make the page forget.
 */
@Stable
internal class WeatherTimeState private constructor(picked: Long?, private var restored: Boolean) {
    constructor() : this(null, false)

    /** Null follows the clock. */
    var picked: Long? by mutableStateOf(picked)
        private set

    fun pick(time: Long?) {
        picked = time
        restored = false
    }

    fun followNow() = pick(null)

    /**
     * The picked moment as far as [land] knows it, or null for now. Beyond the last known moment it
     * is that moment; an hour that is over counts only if a station reported it.
     */
    fun moment(land: LandForecast, now: Long): Long? {
        val time = picked ?: return null
        if (isOver(time, land, now)) return time.takeIf(land::hasReading)
        val axis = land.axis ?: return time
        return if (time < axis.end) time else axis.stops.last()
    }

    /**
     * Forgets a picked hour that is over and that no station reported, so it cannot come back later
     * by surprise. [readingsPending] keeps one restored from an earlier visit until readings arrive.
     */
    fun forgetIfOver(land: LandForecast, now: Long, readingsPending: Boolean) {
        val time = picked ?: return
        if (isOver(time, land, now) && !land.hasReading(time) && !(restored && readingsPending)) followNow()
    }

    /** What stands under the reading line. */
    fun time(land: LandForecast, now: Long): Long = moment(land, now) ?: now

    fun atNow(land: LandForecast, now: Long): Boolean = abs(time(land, now) - now) < HOUR / 2

    private fun isOver(time: Long, land: LandForecast, now: Long) =
        time + land.stepMillis.coerceAtLeast(HOUR) <= now

    companion object {
        val Saver: Saver<WeatherTimeState, Long> =
            Saver(save = { it.picked }, restore = { WeatherTimeState(it, true) })
    }
}

/** One state per place; it survives rotation, process death and a change of tab. */
@Composable
internal fun rememberWeatherTime(placeId: String): WeatherTimeState =
    rememberSaveable(placeId, saver = WeatherTimeState.Saver) { WeatherTimeState() }
