package zone.disinfo.wx.ui.city

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zone.disinfo.wx.WxState
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayAt
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.data.AirReport
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipTypeHour
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.diag.WxDiag
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.print.LivingGlass
import zone.disinfo.wx.print.LivingPlace
import zone.disinfo.wx.print.NoScene
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.ui.WarningCard
import zone.disinfo.wx.ui.Wx
import zone.disinfo.wx.ui.findActivity
import zone.disinfo.wx.ui.land.rememberMotion
import zone.disinfo.wx.ui.positionAge
import zone.disinfo.wx.ui.rooms.OpenPage
import zone.disinfo.wx.ui.severityRank

/** Whether [place] has a city or a sheet that this page can show. The catalogues in the app say so at once: a place without one never sees this page. */
@Composable
internal fun hasCityPage(place: Place): Boolean = hasCity(place) || landOf(place) != null

/** The land whose sheets [place] gets where it has no city; null if there is none. Asked again when one has turned out to be broken. */
@Composable
internal fun landOf(place: Place): String? {
    val context = LocalContext.current
    val sheets = Sheets.of(context)
    val cities = Cities.of(context)
    val arrived by sheets.arrived.collectAsState()
    val packs by cities.arrived.collectAsState()
    return remember(place.lat, place.lon, arrived, packs) { landOf(place, cities, sheets) }
}

/** The circle of a city is its own, also of one that the page cannot print yet: such a place keeps the page it has. */
internal fun landOf(place: Place, cities: Cities, sheets: Sheets): String? = if (cities.kind(place) != null) null else sheets.land(place.lat, place.lon)

@Composable
private fun hasCity(place: Place): Boolean {
    val cities = Cities.of(LocalContext.current)
    // Again when a pack has come, and when one has turned out to be broken.
    val arrived by cities.arrived.collectAsState()
    return remember(place.lat, place.lon, arrived) { cities.kind(place) == CityNumbers.KIND }
}

/** All that a story is told from. */
private data class News(
    val place: Place,
    val forecast: Forecast?,
    val nowcast: RainNowcast?,
    val warnings: List<OfficialAlert>,
    val units: DisplayUnits,
    val now: Long,
    val airReport: AirReport? = null,
    val precipTypes: List<PrecipTypeHour> = emptyList(),
) {
    fun story() = pageStory(place, forecast, nowcast, warnings, units, now, airReport, precipTypes)
}

/**
 * The time of the clock, read anew with each opening of the app, already for its first picture ([openedAt]), whenever somebody comes back to the page, and every minute while live rain is active (else every
 * quarter hour).
 */
@Composable
private fun clock(minuteCadence: Boolean, openedAt: Long): Long {
    var now by remember(openedAt) { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    val step = if (minuteCadence) MINUTE_TICK else TICK
    LaunchedEffect(owner, step, openedAt) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(step - now % step)
            }
        }
    }
    return now
}

/**
 * The weather of a place that has a city or a sheet: the page around its living picture, and the forecast in it. [onTop]: whether the names stand in pale letters. [onNoPicture]: there is a city, and
 * nothing of it can be shown.
 */
@Composable
internal fun CityWeatherScreen(
    state: WxState,
    doors: PageDoors,
    onNoPicture: () -> Unit,
    onTop: (Boolean) -> Unit,
    active: Boolean = true,
    surfaceVisible: Boolean = active,
) {
    val place = doors.here
    val context = LocalContext.current
    val units = state.settings.displayUnits
    val hasActiveRain = state.rainNowcast?.activeRain(System.currentTimeMillis()) != null
    val now = clock(hasActiveRain, state.openedAt)
    val news = News(place, state.forecast, state.rainNowcast, state.warnings, units, now, state.airReport, state.precipTypes)
    // The first story of a place is there with its page, and so is that of an opening: in the morning nothing may say Now of the evening before. Every other one is made aside, while the one before it stays.
    var told by remember(place.id, quarter(state.openedAt)) { mutableStateOf(news to news.story()) }
    val story = told.second
    val page = remember(place.id) { CityPage() }
    // Words may change under a picture; another sky goes into the city that is there.
    val dresses = remember { Dresses.of(context) }
    val hoursNow = story.axis
    val dress = remember(page) { PageDress(dresses, hoursNow) }
    // Switched or refused, a dressed hour is another picture on the same page, and so is its print among the days.
    val dressAnswered by dress.answered.collectAsState()
    val forecast = remember(page, hoursNow, dressAnswered, key(story.sky), story.days.map { it.day to it.at }) { CityForecast(story.sky.keeping(dress.kept(hoursNow)), days = days(story)) }
    val newest by rememberUpdatedState(forecast)
    val cities = remember { Cities.of(context) }
    val sheets = remember { Sheets.of(context) }
    val citiesArrived by cities.arrived.collectAsState()
    val sheetsArrived by sheets.arrived.collectAsState()
    // If a city pack fails, seamlessly fall back to this place's regional painted land sheet instead of a plain page.
    var cityFailed by remember(place.id) { mutableStateOf(false) }
    val wantCity = !cityFailed && hasCity(place)
    val land = remember(place.lat, place.lon, wantCity, sheetsArrived) { if (wantCity) null else sheets.land(place.lat, place.lon) }
    val landReady = remember(land, sheetsArrived) { land != null && !sheets.isPending(land) }
    val scenePending = remember(place.lat, place.lon, wantCity, land, landReady, citiesArrived, sheetsArrived, state.networkAvailability) {
        state.networkAvailability != zone.disinfo.wx.data.NetworkAvailability.OFFLINE &&
            ((wantCity && cities.isPending(place)) || (land != null && !landReady))
    }
    val engine = remember(page, land) { if (land == null) SceneEngine.here(context, page, dress.wardrobe) { newest } else null }
    // Key strictly on (page, land, landReady) — NEVER on sheetsArrived — so background downloads for other saved places never reset the active scene.
    // And on what it wears, which changes only when the page itself has said so.
    val dressTurn by dress.turned.collectAsState()
    val river = remember(page, land, landReady, if (land == null) 0 else dressTurn) { if (land == null || !landReady) NoScene else sheets.source(land, place.lat, page, dress) { newest } }
    LaunchedEffect(active, surfaceVisible, wantCity, land, landReady, scenePending) {
        WxDiag.log("wx_screen", "active=$active surfVis=$surfaceVisible wantCity=$wantCity land=${land != null} landReady=$landReady pending=$scenePending")
    }
    DisposableEffect(river) { onDispose(river::close) }
    LaunchedEffect(dress, hoursNow) { dress.hours = hoursNow }
    LaunchedEffect(page, forecast) { page.forecast = forecast }
    // An hour that somebody looks at stays when the clock goes on; Now stays Now.
    var looked by rememberSaveable { mutableStateOf<String?>(null) }
    val turn = remember(story.hours.first().time, story.stops.map { it.at }) { PageTurn(story.stops, story.stops.indexOfFirst { it.key() == looked }.coerceAtLeast(0)) }
    val turned by rememberUpdatedState(turn)
    LaunchedEffect(place.id, news, active) {
        if (!active || told.first == news) return@LaunchedEffect
        val next = withContext(Dispatchers.Default) { news.story() }
        // Not out of the hand of somebody who is turning the hours.
        withTimeoutOrNull(HELD) { snapshotFlow { turned.rests }.first { it } }
        told = news to next
    }
    LaunchedEffect(turn, story) { snapshotFlow { turn.stop }.collect { looked = if (it > 0) story.stops[it].key() else null } }
    val glass = remember(page) { LivingGlass() }
    val seen = rememberSeen(place, story.sky, story.stops.size > 1, { story.stops[turn.stop].at.toFloat() }, page, turn, glass, dress)
    val cover = rememberDressing(dress, page, glass, active, land != null) { turned.rests && turned.stop == 0 }
    FetchDresses(place, state.places, land, page, dresses, active && state.settings.holidays, listOf(citiesArrived, sheetsArrived, hoursNow))
    var reportedDrawn by remember { mutableStateOf(false) }
    val readyToReport = seen != null || page.scene != null || state.forecast != null
    LaunchedEffect(readyToReport) {
        if (readyToReport && !reportedDrawn) {
            reportedDrawn = true
            runCatching { context.findActivity()?.reportFullyDrawn() }
        }
    }
    val top by rememberUpdatedState(onTop)
    var isWalled by remember { mutableStateOf(false) }
    val dark by rememberUpdatedState(Wx.colors.dark)
    LaunchedEffect(page, turn, seen, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow { if (isWalled) dark else page.scene?.run { isTopPale(turn.glass { hour(it.day.toEpochDay()) }, page.wish) } ?: seen?.look?.isTopPale(0f, null) != false }.distinctUntilChanged().collect { top(it) }
    }
    val motion = rememberMotion()
    LaunchedEffect(turn, motion, active) {
        // The first time of all the page shows that it can be turned.
        val seen = context.getSharedPreferences("city_page", Context.MODE_PRIVATE)
        if (!active || !motion || story.stops.size < 2 || seen.getBoolean(NODDED, false)) return@LaunchedEffect
        snapshotFlow { page.scene }.first { it != null }
        delay(1200)
        seen.edit().putBoolean(NODDED, true).apply()
        if (turn.place == 0f && !turn.runs) turn.nod(this)
    }
    val rainNotice = story.hours.firstOrNull()?.rainRibbon?.let { ribbon ->
        PageNotice(ribbon.line, "Radar" to { doors.onPage("Radar") }, matters = false)
    }
    val modelNotice = story.modelSplit?.let { cue ->
        PageNotice(cue, "Plumes" to { doors.onPage("Plumes") }, matters = false)
    }
    val resolvedNotice =
        doors.notice
            ?: notice(state, now, doors)
            ?: rainNotice
            ?: modelNotice
            ?: if (scenePending && page.scene == null && seen == null) PageNotice("Loading scene") else null
    PageView(story, turn, page, doors.copy(notice = resolvedNotice, unwarned = unwarned(state, doors)), seen = cover.seen?.look ?: seen?.look, onWall = { isWalled = it }, active = active) { hour, isSeen ->
        LivingPlace(
            river, place, hour, Modifier.fillMaxSize(), motion && isSeen,
            engine = engine,
            onNone = {
                if (land == null) {
                    if (sheets.land(place.lat, place.lon) != null) cityFailed = true else onNoPicture()
                }
            },
            seen = if (cover.isLaid) cover.seen?.picture else seen?.picture,
            glass = glass,
            visible = active,
            surfaceVisible = surfaceVisible,
            dress = dress,
        )
    }
}

/** All of Ten days, and the last hour, over which the wall of the days comes in. */
internal fun days(story: PageStory) = story.days.map { DayAt(it.day.toEpochDay(), it.at.coerceAtLeast(0)) } + if (story.stops.size > story.hours.size) listOf(DayAt(DayAt.EVE, story.hours.last().at)) else emptyList()

/** What names a stop however far the clock has gone on. */
private fun PageStop.key() = when (this) {
    is PageHour -> time.toString()
    is PageDay -> day.toString()
}

/** No warning on the page looks like an all-clear, so it is said when nobody could ask for them. */
internal fun unwarned(state: WxState, doors: PageDoors): PageNotice? =
    if (state.warningsUnavailable && state.warnings.isEmpty() && state.forecast != null && !state.refreshing) PageNotice("Official warnings unavailable", doors.onRefresh?.let { "Try again" to it }) else null

/**
 * What is to be said of the forecast itself: that a newer one is fetched, that there is none, how old it is, or how old the position is that it is for. An old one says so also while a newer
 * one is asked for: on a poor connection that takes half a minute.
 */
internal fun notice(state: WxState, now: Long, doors: PageDoors): PageNotice? {
    val again = doors.onRefresh?.let { "Try again" to it }
    val forecast = state.forecast
    return when {
        forecast != null && state.cached && now - forecast.fetchedAt >= OLD -> {
            val minutes = (now - forecast.fetchedAt) / 60_000
            val age = if (minutes < 60) "$minutes min" else if (minutes < 48 * 60) "${minutes / 60} h" else "${minutes / (24 * 60)} days"
            if (state.loading) PageNotice("Saved $age ago, updating", matters = true) else PageNotice("Saved $age ago", again)
        }
        state.refreshing -> PageNotice("Refreshing")
        state.loading -> null
        forecast == null -> state.error?.let { PageNotice(it, again) }
        else -> positionAge(doors.here, now)?.let { PageNotice("Your position $it", doors.onLocate?.let { "Update" to it }) }
    }
}

/** A saved forecast of so many milliseconds is still as good as a new one. */
private const val OLD = 30 * 60_000L
private const val NODDED = "nodded"

/** So many milliseconds a new story waits for a hand on the page. */
private const val HELD = 20_000L

/** The picture follows the clock in steps of so many milliseconds. */
private const val TICK = 15 * 60_000L
private const val MINUTE_TICK = 60_000L

/** Within one quarter of an hour of the clock the story that stands there is still that of now, and need not be made while somebody waits for the first picture. */
internal fun quarter(openedAt: Long) = Math.floorDiv(openedAt, TICK)

/** All that the press makes of [sky]. */
private fun key(sky: Hours) = listOf(sky.start, sky.gone, sky.spells.map { listOf(it.from, it.weather, it.amount, it.wind, it.smoke) }, sky.days.map { listOf(it.sunrise, it.sunset) }, sky.nights.map { listOf(it.age, it.from, it.to) })

/** The full text of the warnings in force, over the page of Alerts: the old weather page, which has it, is not there for a place with a city. */
@Composable
internal fun WarningTexts(state: WxState, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val now = System.currentTimeMillis()
    val inForce = state.warnings.filter { w: OfficialAlert -> w.expiresAt == null || w.expiresAt > now }.sortedBy(::severityRank)
    if (inForce.isEmpty()) LaunchedEffect(Unit) { onClose() }
    OpenPage("Warnings", "Close", onClose, "warnings_screen") {
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (warning in inForce) WarningCard(warning, state.forecast?.timeZone ?: ZoneId.systemDefault().id, state.settings.displayUnits, now)
        }
    }
}
