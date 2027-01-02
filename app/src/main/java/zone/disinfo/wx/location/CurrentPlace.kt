package zone.disinfo.wx.location

import kotlin.math.cos
import kotlin.math.hypot
import zone.disinfo.wx.data.Place

const val UNNAMED_CURRENT_PLACE = "Current location"

/** Within this distance a new device fix keeps the name and the weather already on screen. */
private const val SAME_PLACE_KM = 2.0

/** Nearer than this to where the name was asked for, the server would only say the same again. */
private const val SAME_NAME_KM = .5

/** Flat-earth distance is ample at town scale; longitudes wrap at the antimeridian. */
private fun km(a: Place, b: Place): Double {
    val lon = Math.IEEEremainder(a.lon - b.lon, 360.0) * cos(Math.toRadians((a.lat + b.lat) / 2))
    return hypot(a.lat - b.lat, lon) * 111.2
}

fun isSamePlace(a: Place, b: Place): Boolean = km(a, b) <= SAME_PLACE_KM

/** Whether the server is asked what [fix] is called. [namedAt]: where it was last asked, and answered. Each opening brings a new fix, mostly of the same spot. */
internal fun needsName(fix: Place, namedAt: Place?) = fix.name == UNNAMED_CURRENT_PLACE || namedAt == null || km(fix, namedAt) > SAME_NAME_KM

/**
 * What an opening of the app does for the position. [takesKnown]: the last fix that Android has anyway is newer than the saved one, and is taken without any cost. [asks]: that one is too old as well, and a
 * single new one is asked for; what is saved stays meanwhile. Somebody may have driven to the next town since.
 */
internal data class FixAtOpening(val takesKnown: Boolean, val asks: Boolean, /** The satellites are left asleep: they take half a minute and much of the battery, and the cells are good enough. */ val isThrifty: Boolean) {
    companion object {
        /** A car is not yet out of the town whose weather is shown. */
        const val YOUNG_MILLIS = 2 * 60_000L
        const val THRIFTY_MILLIS = 15 * 60_000L

        /** All by the clock on the wall; null or a time that is still to come: there is none. */
        fun of(savedAt: Long?, knownAt: Long?, now: Long): FixAtOpening {
            val saved = savedAt?.takeIf { it in 1..now }
            val known = knownAt?.takeIf { it in 1..now }
            val takes = known != null && (saved == null || known > saved)
            val newest = if (takes) known else saved
            val age = newest?.let { now - it } ?: Long.MAX_VALUE
            return FixAtOpening(takes, age > YOUNG_MILLIS, isThrifty = age in YOUNG_MILLIS + 1..THRIFTY_MILLIS)
        }
    }
}

fun currentPlace(lat: Double, lon: Double, measuredAt: Long, previous: Place?): Place {
    val fix = Place("here", UNNAMED_CURRENT_PLACE, lat, lon, true, measuredAt)
    return if (previous != null && isSamePlace(previous, fix)) fix.copy(name = previous.name)
    else fix
}
