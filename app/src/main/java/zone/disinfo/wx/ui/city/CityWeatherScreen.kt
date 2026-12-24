package zone.disinfo.wx.ui.city

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import zone.disinfo.wx.WxState
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.WordInk
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.print.LivingPlace
import zone.disinfo.wx.print.NoScene
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.ui.WarningCard
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.severityRank

/** Whether [place] has a city that this page can show. Null for the moment in which nobody knows yet. */
@Composable
internal fun hasCityPage(place: Place?): Boolean? {
    val cities = Cities.of(LocalContext.current)
    val answer by produceState<Pair<Place, Boolean>?>(null, place?.lat, place?.lon) {
        // Again when a pack has come, and when one has turned out to be broken.
        if (place != null) cities.arrived.collect { value = place to (cities.kind(place) == CityNumbers.KIND) }
    }
    if (place == null) return false
    return answer?.takeIf { (of) -> of.lat == place.lat && of.lon == place.lon }?.second
}

/** The weather of a place that has a city: the page around its living picture, and the forecast in it. [onTop]: whether the names stand in pale letters. */
@Composable
internal fun CityWeatherScreen(state: WxState, doors: PageDoors, onTop: (Boolean) -> Unit) {
    val place = doors.here
    val context = LocalContext.current
    val units = state.settings.displayUnits
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(TICK - value % TICK)
            value = System.currentTimeMillis()
        }
    }
    val story = remember(place, state.forecast, state.rainNowcast, state.warnings, units, now) { pageStory(place, state.forecast, state.rainNowcast, state.warnings, units, now) }
    val page = remember(place.id) { CityPage() }
    // Words may change under a picture; another sky is another print.
    val engine = remember(page, key(story.sky)) { SceneEngine.here(context, page) { CityForecast(story.sky) } }
    var stop by rememberSaveable { mutableIntStateOf(0) }
    val turn = remember(story.stops.map { it.at }) { PageTurn(story.stops, stop) }
    LaunchedEffect(turn) { snapshotFlow { turn.stop }.collect { stop = it } }
    val top by rememberUpdatedState(onTop)
    LaunchedEffect(page, turn) { snapshotFlow { page.view?.run { top(light(turn.hour, page.wish)) } != WordInk.Dark }.distinctUntilChanged().collect { top(it) } }
    val motion = rememberMotion()
    PageView(story, turn, page, doors) { LivingPlace(NoScene, place, { turn.hour }, Modifier.fillMaxSize(), motion, engine = engine) }
}

/** The picture follows the clock in steps of so many milliseconds. */
private const val TICK = 15 * 60_000L

/** All that the press makes of [sky]. */
private fun key(sky: Hours) = listOf(sky.start, sky.gone, sky.spells.map { listOf(it.from, it.weather, it.amount, it.wind) }, sky.days.map { listOf(it.sunrise, it.sunset) }, sky.nights.map { listOf(it.age, it.from, it.to) })

/** The full text of the warnings in force, over the page of Alerts: the old weather page, which has it, is not there for a place with a city. */
@Composable
internal fun WarningTexts(state: WxState, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val now = System.currentTimeMillis()
    val inForce = state.warnings.filter { w: OfficialAlert -> w.expiresAt == null || w.expiresAt > now }.sortedBy(::severityRank)
    if (inForce.isEmpty()) LaunchedEffect(Unit) { onClose() }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (warning in inForce) WarningCard(warning, state.forecast?.timeZone ?: ZoneId.systemDefault().id, state.settings.displayUnits, now)
    }
}
