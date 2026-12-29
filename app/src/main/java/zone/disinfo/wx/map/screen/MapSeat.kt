package zone.disinfo.wx.map.screen

import android.content.Context
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.location.isSamePlace

/** Which places' views are remembered: the last [ROOM] of them, one for the person's own position, and nothing of where that was before. */
internal object MapSeats {
    const val ROOM = 12
    private const val HERE = "here"

    /** The position wherever it is has one seat; a chosen place has its own. */
    fun name(server: String, place: Place) = if (place.isCurrent) HERE else "$server|${place.id}".hashCode().toString()

    /** [order] with [name] as the latest, and the names that have to go. */
    fun take(order: List<String>, name: String): Pair<List<String>, List<String>> {
        val all = order.filter { it != name && it.isNotEmpty() } + name
        val stay = all.takeLast(ROOM)
        return stay to all - stay.toSet()
    }
}

/** Where the map of a place was left; it belongs to the place as the old radar's does. */
internal class MapSeat(context: Context, server: String, place: Place) {
    private val prefs = context.getSharedPreferences("painted_map", Context.MODE_PRIVATE)
    private val name = MapSeats.name(server, place)
    var lat = place.lat
    var lon = place.lon
    var zoom = HOME
    var speed: Int
        get() = prefs.getInt("speed", 0)
        set(value) = prefs.edit().putInt("speed", value).apply()

    /** What the map showed last, wherever it was: it is a habit of the person and not of the place. */
    var layer: MapLayer
        get() = MapLayer.of(prefs.getString("layer", null))
        set(value) = prefs.edit().putString("layer", value.name).apply()

    init {
        val order = prefs.getString("order", null)
        val edit = prefs.edit()
        if (order == null) {
            // Until now each position the phone was at left a seat of its own. They go.
            val speed = speed
            val layer = layer
            edit.clear().putInt("speed", speed).putString("layer", layer.name)
        } else {
            zoom = read("zoom", HOME)
            // The map had been left at the person's own place: then it opens where that is now.
            if (!prefs.getBoolean("$name-home", false)) {
                lat = read("lat", place.lat)
                lon = read("lon", place.lon)
            }
        }
        val (stay, go) = MapSeats.take(order.orEmpty().split(','), name)
        for (n in go) for (what in listOf("lat", "lon", "zoom", "home")) edit.remove("$n-$what")
        edit.putString("order", stay.joinToString(",")).apply()
    }

    /** Opens close by the place, wherever it was left. */
    fun closeTo(place: Place) {
        lat = place.lat
        lon = place.lon
        zoom = maxOf(zoom, NEAR)
    }

    private fun read(what: String, instead: Double) =
        java.lang.Double.longBitsToDouble(prefs.getLong("$name-$what", java.lang.Double.doubleToLongBits(instead)))

    fun save(place: Place) {
        // At home no coordinates are kept at all.
        val home = isSamePlace(place, place.copy(lat = lat, lon = lon))
        val edit = prefs.edit().putBoolean("$name-home", home).putLong("$name-zoom", java.lang.Double.doubleToLongBits(zoom))
        if (home) edit.remove("$name-lat").remove("$name-lon")
        else
            edit.putLong("$name-lat", java.lang.Double.doubleToLongBits(lat))
                .putLong("$name-lon", java.lang.Double.doubleToLongBits(lon))
        edit.apply()
    }

    companion object {
        /** A city and its suburbs. */
        const val HOME = 9.4
        /** The streets about a person. */
        const val NEAR = 12.0
    }
}
