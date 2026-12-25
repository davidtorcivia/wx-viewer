package zone.disinfo.wx.ui.rooms

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.print.LivingPlace
import zone.disinfo.wx.print.NoScene
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.sheet.PageScene
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.ui.city.hasCityPage
import zone.disinfo.wx.ui.city.landOf
import zone.disinfo.wx.ui.city.pageStory
import zone.disinfo.wx.ui.land.rememberMotion

/** The window that a room leaves for its picture, in dp: its size, the lower edges of the names and of the words, and the upper edge of the foot. */
internal data class RoomWindow(val width: Float, val height: Float, val names: Float, val words: Float, val foot: Float, val dots: Float) : CityPage.Measure {
    override fun window(city: CityNumbers, forecast: CityForecast) = window(24.0)

    /** No number hangs over the picture of a room. */
    override fun window(number: Double) =
        PressWindow(width.toDouble(), height.toDouble(), min(2f, dots).toDouble(), words.toDouble(), names.toDouble(), foot.toDouble(), 1.0, min(number, 24.0))
}

/** A picture of a place: [show] prints it, [isPale] says whether letters on it have to be pale; null while there is nothing to be seen yet. [isNight]: at the hour that is read the sun is down. */
internal class RoomPicture(val isPale: () -> Boolean?, val isNight: () -> Boolean, val show: @Composable (Modifier) -> Unit)

/** One pack at a time is open for the prints of the wall, however many places hang there. */
private val stills = Mutex()

/** The whole of a page as it is printed for a wall; no words stand on it. */
private val WALL_PAGE = RoomWindow(412f, 752f, 0f, 0f, 752f, 1f)

/** A small finished picture of [place] under [sky], for a print on a wall; null where it has none. Reads files, one after the other. Like [roomPicture] the only place that is asked. */
internal suspend fun roomStill(context: Context, place: Place, sky: Hours): Bitmap? = withContext(Dispatchers.IO) {
    val cities = Cities.of(context)
    val sheets = Sheets.of(context)
    stills.withLock {
        try {
            if (cities.kind(place) == CityNumbers.KIND) cities.open(place)?.use { pack ->
                val numbers = CityNumbers.of(pack)
                FinishedLooks.of(pack, numbers, PictureCase.System)?.at(CityLight(numbers).at(sky, 0.0))?.let(PictureCase.System::bitmap)?.let {
                    // Under the scene lies the ground of the page's words and hours, which hangs on no wall.
                    Bitmap.createBitmap(it, 0, 0, it.width, it.height * 3 / 4)
                }
            } else landOf(place, cities, sheets)?.let { land ->
                val forecast = CityForecast(sky)
                sheets.source(land, place.lat, CityPage().also { it.measure = WALL_PAGE }) { forecast }.run {
                    try {
                        still(still(0f))
                    } finally {
                        close()
                    }
                }
            }
        } catch (_: IOException) {
            // A broken pack is told by the page that opens it.
            null
        } catch (_: OutOfMemoryError) {
            // Bare paper hangs there as well.
            null
        }
    }
}

/**
 * The picture of [place] behind a room, a city or the sheet of its land, at the [hour] that is read there, counted from the present one; null where it has none, and the room is paper. The only
 * place that is asked for a picture. The page of the weather has let go of its own press when this one comes, as when somebody goes from one place to another.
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
    val land = landOf(place)
    val engine = remember(page, land) { if (land == null) SceneEngine.here(context, page) { newest } else null }
    val river = remember(page, land) { if (land == null) NoScene else Sheets.of(context).source(land, place.lat, page) { newest } }
    DisposableEffect(river) { onDispose(river::close) }
    LaunchedEffect(page, told) { page.forecast = told }
    LaunchedEffect(page, window) { page.measure = window }
    val motion = rememberMotion()
    return RoomPicture({ page.scene?.isPale(hour(), window) }, { isNight(told.hours, hour().toDouble()) }) { modifier ->
        LivingPlace(river, place, hour, modifier.fillMaxSize(), motion, engine = engine, onNone = { if (land == null) isBare = true })
    }
}

private fun isNight(hours: Hours, hour: Double) = hours.light(hour).let { hours.clock(hour) !in it.sunrise..it.sunset }

/** Whether the words over the picture are pale. Under the edge of a storm they take the ink of the side on which their middle lies. */
private fun PageScene.isPale(hour: Float, window: RoomWindow): Boolean {
    val front = front(hour, null)
    val ink = if (front != null && (window.width * .3f < front.edge((window.names + window.words) / 2)) == front.isLeft) front.behind.words else inks(hour, null).words
    return ink and 255 > 128
}
