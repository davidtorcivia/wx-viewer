package zone.disinfo.wx.data

import java.util.Locale
import zone.disinfo.wx.location.isSamePlace

/* What stays on the page when the server sends less than is there, or nothing. */

/** The younger of the forecast [shown] and the one that is [saved]; of two of the same age the one shown, so that nothing moves. */
internal fun younger(shown: Forecast?, saved: Forecast?): Forecast? =
    if (saved == null || shown != null && shown.fetchedAt >= saved.fetchedAt) shown else saved

/**
 * This answer, or what the page then shows of it. While the server is still cutting a new run it sends what it has, often no more than the
 * observation. That does not take hours or days from the page that are still to come: the forecast [shown], of the same place, then keeps them, and with
 * them its age, so that the page can go on saying how old it is. Only the observation is taken over.
 */
internal fun Forecast.orFuller(shown: Forecast?, now: Long = System.currentTimeMillis()): Forecast {
    val isWhole = !building && !dailyBuilding && (hours.isNotEmpty() || days.isNotEmpty())
    if (isWhole || shown == null) return this
    val keepsHours = shown.hoursAhead(now) > hoursAhead(now)
    val keepsDays = shown.daysAhead(now) > daysAhead(now)
    if (!keepsHours && !keepsDays) return this
    val first = if (keepsHours) shown else this
    val later = if (keepsDays) shown else this
    return first.copy(
        observation = listOfNotNull(observation, shown.observation).maxByOrNull { it.timeMillis },
        days = later.days,
        dailySourceRun = later.dailySourceRun,
        timeZone = if (isZoneTold) timeZone else shown.timeZone,
        isZoneTold = isZoneTold || shown.isZoneTold,
        building = building,
        dailyBuilding = dailyBuilding,
        fetchedAt = shown.fetchedAt,
        station = station ?: shown.station,
    )
}

private fun Forecast.hoursAhead(now: Long) = hours.count { it.timeMillis + hourlyStepMillis > now }

private fun Forecast.daysAhead(now: Long): Int {
    val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.of(timeZone)).toLocalDate().toString()
    return days.count { it.date >= today }
}

/** The live rain after a request that failed: what is known of it holds until its own time is over, however many requests fail. */
internal fun RainNowcast?.whileItHolds(now: Long = System.currentTimeMillis()): RainNowcast? = this?.takeIf { it.isFresh(now) }

/** The air of an earlier answer. Smoke of yesterday would else lie over the city for as long as no answer brings another air; nobody knows more of it after some hours. */
internal fun AirReport?.whileItHolds(now: Long = System.currentTimeMillis()): AirReport? = this?.takeIf { now - it.fetchedAt <= AIR_HOLDS_MILLIS }

private const val AIR_HOLDS_MILLIS = 3 * 3_600_000L

/** What is to be said of the live rain after a request that failed, when [kept] is what is left. */
internal fun rainTrouble(kept: RainNowcast?, isOffline: Boolean): String =
    when {
        kept != null -> "Live rain could not be renewed; showing the last scan"
        isOffline -> "Live precipitation unavailable"
        else -> "Live rain temporarily unavailable; showing model guidance"
    }

/** Whether the list names the same places in the same order. A new fix a few metres on, or a new name, makes no other place. */
internal fun areSamePlaces(a: List<Place>, b: List<Place>): Boolean =
    a.size == b.size && a.zip(b).all { (x, y) -> x.id == y.id && isSamePlace(x, y) }

/**
 * The point for which the weather of "Here" was last saved. What is saved is found by its point, and no two fixes of a phone are alike: without this nothing
 * would be found again a few metres on.
 */
internal object HereSaved {
    fun write(place: Place): ByteArray = "%.5f,%.5f".format(Locale.US, place.lat, place.lon).toByteArray()

    fun read(bytes: ByteArray): Place? {
        val (lat, lon) = bytes.toString(Charsets.UTF_8).split(',').map { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return null
        return if (lat == null || lon == null) null else Place("here", "", lat, lon, true)
    }

    /** [saved], if the weather of that point is also that of [place]. */
    fun standsFor(place: Place, saved: Place?): Place? = saved?.takeIf { place.isCurrent && isSamePlace(it, place) }
}
