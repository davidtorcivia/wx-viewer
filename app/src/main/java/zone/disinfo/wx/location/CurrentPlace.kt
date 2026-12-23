package zone.disinfo.wx.location

import kotlin.math.cos
import kotlin.math.hypot
import zone.disinfo.wx.data.Place

const val UNNAMED_CURRENT_PLACE = "Current location"

/** Within this distance a new device fix keeps the name and the weather already on screen. */
private const val SAME_PLACE_KM = 2.0

/** Flat-earth distance is ample at town scale; longitudes wrap at the antimeridian. */
fun isSamePlace(a: Place, b: Place): Boolean {
    val lon = Math.IEEEremainder(a.lon - b.lon, 360.0) * cos(Math.toRadians((a.lat + b.lat) / 2))
    return hypot(a.lat - b.lat, lon) * 111.2 <= SAME_PLACE_KM
}

fun currentPlace(lat: Double, lon: Double, measuredAt: Long, previous: Place?): Place {
    val fix = Place("here", UNNAMED_CURRENT_PLACE, lat, lon, true, measuredAt)
    return if (previous != null && isSamePlace(previous, fix)) fix.copy(name = previous.name)
    else fix
}
