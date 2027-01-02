package zone.disinfo.wx.ui.city

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.dress.baseOf
import zone.disinfo.wx.print.LivingGlass
import zone.disinfo.wx.sheet.Sheets

/** What lies over the page while its land is opened again. */
internal class DressCover {
    /** From the first time on: the picture of the last visit has had its turn and must not come back. */
    var isLaid by mutableStateOf(false)
    var seen: Seen? by mutableStateOf(null)
}

/**
 * Opens the scene of a page again when it is to wear something else: only while the page is [active] and [isAtRest] on Now, so never under a hand. A city comes in over the one before it by itself. A
 * [land] does not, so what the glass shows is laid over it until it prints again.
 */
@Composable
internal fun rememberDressing(dress: PageDress, page: CityPage, glass: LivingGlass, active: Boolean, land: Boolean, isAtRest: () -> Boolean): DressCover {
    val cover = remember(page) { DressCover() }
    val isLand by rememberUpdatedState(land)
    val rests by rememberUpdatedState(isAtRest)
    LaunchedEffect(dress, active) {
        if (active) dress.changed.collectLatest {
            if (!withContext(Dispatchers.IO) { dress.isAnother() }) return@collectLatest
            // Not before the first picture either.
            snapshotFlow { page.scene != null && rests() }.first { it }
            val scene = page.scene
            if (isLand && scene != null) glass.copy()?.let {
                cover.seen = Seen(it.asImageBitmap(), SeenLook.of(scene, page.printed.takeIf { hour -> !hour.isNaN() } ?: 0f))
                cover.isLaid = true
            }
            dress.turn()
            if (cover.seen == null) return@collectLatest
            withTimeoutOrNull(AGAIN) {
                snapshotFlow { page.printed.isNaN() }.first { it }
                snapshotFlow { page.printed.isNaN() }.first { !it }
                delay(GONE)
            } ?: return@collectLatest
            // It is as large as the glass.
            cover.seen = null
        }
    }
    return cover
}

/** Has the dresses of [place] and of the saved ones fetched, when the page has its first picture and prints: never before, and only if they are [wanted]. Again with every other [key]. */
@Composable
internal fun FetchDresses(place: Place, saved: List<Place>, land: String?, page: CityPage, dresses: Dresses, wanted: Boolean, key: Any) {
    val context = LocalContext.current
    LaunchedEffect(page, place.lat, place.lon, saved, land, wanted, key) {
        if (!wanted) return@LaunchedEffect
        snapshotFlow { page.scene }.first { it != null }
        // A chip that cannot print has its finished picture by then.
        withTimeoutOrNull(FIRST) { snapshotFlow { page.printed }.first { !it.isNaN() } }
        withContext(Dispatchers.IO) {
            val cities = Cities.of(context)
            val sheets = Sheets.of(context)
            dresses.look(baseOf(place, cities, sheets, land), saved.mapNotNull { baseOf(it, cities, sheets) })
        }
    }
}

/** Milliseconds for which fetching waits for the press. */
private const val FIRST = 10_000L

/** In which a land prints again, and in which the picture over it has gone. */
private const val AGAIN = 20_000L
private const val GONE = 1_000L
