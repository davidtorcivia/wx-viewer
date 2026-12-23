package zone.disinfo.wx.ui

import android.content.Context
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.booleanOrNull
import zone.disinfo.wx.data.number

/** The last two days of visits per place, on this phone only. */
internal class SeenForecasts(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("seen_forecasts", Context.MODE_PRIVATE)

    // About five kilometers: a moving "Here" is not compared with where it used to be.
    private fun key(place: Place) = "%.1f,%.1f".format(Locale.US, place.lat, place.lon)

    fun read(place: Place): List<SeenForecast> =
        runCatching {
                val rows = JSONArray(store.getString(key(place), "[]"))
                (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    val days = row.getJSONObject("days")
                    SeenForecast(
                        row.getLong("at"),
                        days.keys().asSequence().associateWith { date ->
                            val day = days.getJSONObject(date)
                            SeenDay(
                                day.number("hi"),
                                day.number("lo"),
                                day.number("rain"),
                                day.number("snow"),
                                day.booleanOrNull("snowy") == true,
                            )
                        },
                    )
                }
            }
            .getOrDefault(emptyList())

    fun write(place: Place, seen: List<SeenForecast>) {
        val rows = JSONArray()
        seen.forEach { visit ->
            val days = JSONObject()
            visit.days.forEach { (date, day) ->
                days.put(
                    date,
                    JSONObject()
                        .put("hi", day.highF)
                        .put("lo", day.lowF)
                        .put("rain", day.rainIn)
                        .put("snow", day.snowIn)
                        .put("snowy", day.snowy),
                )
            }
            rows.put(JSONObject().put("at", visit.at).put("days", days))
        }
        store.edit().putString(key(place), rows.toString()).apply()
    }
}
