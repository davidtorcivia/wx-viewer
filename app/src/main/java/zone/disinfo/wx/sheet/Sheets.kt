package zone.disinfo.wx.sheet

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.print.SceneSource

/** The door to the settings. Which one a place has is decided on the phone; no place is sent anywhere. */
internal class Sheets {
    private val news = MutableStateFlow(0)

    /** Goes up when a setting has turned out to be broken: whoever shows a place must ask for its [land] again. */
    val arrived: StateFlow<Int> = news.asStateFlow()

    /** The setting of a place by its name, or null: then it has none that can be shown. Known at once, without reading a pack. Cities come first; that is asked elsewhere. NOT BUILT YET. */
    fun land(lat: Double, lon: Double): String? = null

    /** The scene of [land] for one page. Nothing is read before it is asked for a picture. Whoever takes it closes it. NOT BUILT YET. */
    fun source(land: String, page: CityPage, forecast: () -> CityForecast): SceneSource =
        SheetSource({ throw PackRefused(Refusal.Missing, "no sheets of $land") }, page, forecast)

    companion object {
        @Volatile private var one: Sheets? = null

        @Suppress("UNUSED_PARAMETER")
        fun of(context: Context): Sheets = one ?: synchronized(this) { one ?: Sheets().also { one = it } }
    }
}
