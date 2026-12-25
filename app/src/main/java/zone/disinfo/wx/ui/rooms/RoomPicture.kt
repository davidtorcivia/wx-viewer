package zone.disinfo.wx.ui.rooms

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zone.disinfo.wx.WxState
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityLight
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.FinishedLooks
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.print.LivingPlace
import zone.disinfo.wx.print.NoScene
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.ui.city.hasCityPage
import zone.disinfo.wx.ui.city.pageStory
import zone.disinfo.wx.ui.land.rememberMotion

/** The window that a room leaves for its picture, in dp: its size, the lower edges of the names and of the words, and the upper edge of the foot. */
internal data class RoomWindow(val width: Float, val height: Float, val names: Float, val words: Float, val foot: Float, val dots: Float) : CityPage.Measure {
    override fun window(city: CityNumbers, forecast: CityForecast) =
        PressWindow(width.toDouble(), height.toDouble(), min(2f, dots).toDouble(), words.toDouble(), names.toDouble(), foot.toDouble(), 1.0, 24.0)
}

/** A picture of a place: [show] prints it, [isPale] says whether letters on it have to be pale; null while there is nothing to be seen yet. */
internal class RoomPicture(val isPale: () -> Boolean?, val show: @Composable (Modifier) -> Unit)

/** A small finished picture of [place] under [sky], for a print on a wall; null where it has none. Reads files. Like [roomPicture] the only place that is asked. */
internal suspend fun roomStill(context: Context, place: Place, sky: Hours): Bitmap? = withContext(Dispatchers.IO) {
    val cities = Cities.of(context)
    if (cities.kind(place) != CityNumbers.KIND) return@withContext null
    try {
        cities.open(place)?.use { pack ->
            val numbers = CityNumbers.of(pack)
            FinishedLooks.of(pack, numbers, PictureCase.System)?.at(CityLight(numbers).at(sky, 0.0))?.let(PictureCase.System::bitmap)
        }
    } catch (_: IOException) {
        // A broken pack is told by the page that opens it.
        null
    }
}

/**
 * The picture of [place] behind a room, at the [hour] that is read there, counted from the present one; null where it has none, and the room is paper. The only
 * place that is asked for a picture, so whatever other pictures of places there will be can answer here.
 */
@Composable
internal fun roomPicture(state: WxState, place: Place, window: RoomWindow, hour: () -> Float): RoomPicture? {
    var isBare by remember(place.id) { mutableStateOf(false) }
    if (isBare || !hasCityPage(place)) return null
    val context = LocalContext.current
    val units = state.settings.displayUnits
    val sky by produceState<CityForecast?>(null, place.id, state.forecast, state.rainNowcast) {
        value = withContext(Dispatchers.Default) { CityForecast(pageStory(place, state.forecast, state.rainNowcast, emptyList(), units, System.currentTimeMillis()).sky) }
    }
    // Nothing is printed before its sky is known.
    val told = sky ?: return null
    val newest by rememberUpdatedState(told)
    val page = remember(place.id) { CityPage() }
    val engine = remember(page) { SceneEngine.here(context, page) { newest } }
    LaunchedEffect(page, told) { page.forecast = told }
    LaunchedEffect(page, window) { page.measure = window }
    val motion = rememberMotion()
    return RoomPicture({ page.view?.run { words(light(hour(), null)) != WordInk.Dark } }) { modifier ->
        LivingPlace(NoScene, place, hour, modifier.fillMaxSize(), motion, engine = engine, onNone = { isBare = true })
    }
}
