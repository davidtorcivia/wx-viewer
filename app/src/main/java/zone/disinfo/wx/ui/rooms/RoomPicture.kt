package zone.disinfo.wx.ui.rooms

import android.content.Context
import android.graphics.Bitmap
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.ui.city.landOf

/** The window of a print of the wall, in dp: its size, the lower edges of the names and of the words, and the upper edge of the foot. */
private data class RoomWindow(val width: Float, val height: Float, val names: Float, val words: Float, val foot: Float, val dots: Float) : CityPage.Measure {
    override fun window(city: CityNumbers, forecast: CityForecast) = window(24.0)

    /** No number hangs over a print of the wall. */
    override fun window(number: Double) =
        PressWindow(width.toDouble(), height.toDouble(), min(2f, dots).toDouble(), words.toDouble(), names.toDouble(), foot.toDouble(), 1.0, min(number, 24.0))
}

/** One pack at a time is open for the prints of the wall, however many places hang there. */
private val stills = Mutex()

/** The whole of a page as it is printed for a wall; no words stand on it. */
private val WALL_PAGE = RoomWindow(412f, 752f, 0f, 0f, 752f, 1f)

/** Wall thumbnails never exceed this width, cutting bitmap RAM by ~60%. */
private const val MAX_WIDTH = 420

private fun shrink(bitmap: Bitmap): Bitmap {
    if (bitmap.width <= MAX_WIDTH) return bitmap
    val height = (bitmap.height * MAX_WIDTH / bitmap.width).coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(bitmap, MAX_WIDTH, height, true)
    if (scaled !== bitmap) bitmap.recycle()
    return scaled
}

/** A small finished picture of [place] under [sky], for a print on a wall; null where it has none. Reads files, one after the other. The only place that is asked. */
internal suspend fun roomStill(context: Context, place: Place, sky: Hours): Bitmap? = withContext(Dispatchers.IO) {
    val cities = Cities.of(context)
    val sheets = Sheets.of(context)
    stills.withLock {
        try {
            val raw = if (cities.kind(place) == CityNumbers.KIND) cities.open(place)?.use { pack ->
                val numbers = CityNumbers.of(pack)
                (FinishedLooks.sharp(pack, numbers, PictureCase.System) ?: FinishedLooks.of(pack, numbers, PictureCase.System))?.at(CityLight(numbers).at(sky, 0.0))?.let(PictureCase.System::bitmap)?.let {
                    // Under the scene lies the ground of the page's words and hours, which hangs on no wall.
                    val cropped = Bitmap.createBitmap(it, 0, 0, it.width, it.height * 3 / 4)
                    if (cropped !== it) it.recycle()
                    cropped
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
            raw?.let(::shrink)
        } catch (_: IOException) {
            // A broken pack is told by the page that opens it.
            null
        } catch (_: OutOfMemoryError) {
            // Bare paper hangs there as well.
            null
        }
    }
}
